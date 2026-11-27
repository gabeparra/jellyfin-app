package dev.gabeparra.shieldfin.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.authenticationApi
import org.jellyfin.sdk.api.client.extensions.sessionApi
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.discovery.RecommendedServerInfoScore
import org.jellyfin.sdk.model.api.AuthenticateUserByName
import org.jellyfin.sdk.model.api.AuthenticationResult
import org.jellyfin.sdk.model.api.QuickConnectDto
import org.jellyfin.sdk.model.api.QuickConnectResult
import org.jellyfin.sdk.model.api.UserDto
import java.util.UUID

/** A signed-in user on a server, with an API client carrying their token. */
data class ActiveSession(val server: SavedServer, val user: SavedUser, val api: ApiClient) {
    val userId: UUID = UUID.fromString(user.id.toDashedUuid())
}

sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class SignedIn(val session: ActiveSession) : SessionState
}

class SessionManager(
    private val jellyfin: Jellyfin,
    private val store: SessionStore,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** Why the user is looking at the sign-in screen, when it wasn't their choice. */
    data class SignInNotice(val serverId: String, val message: String)

    private val _notice = MutableStateFlow<SignInNotice?>(null)
    val notice: StateFlow<SignInNotice?> = _notice.asStateFlow()

    val current: ActiveSession? get() = (state.value as? SessionState.SignedIn)?.session

    fun requireSession(): ActiveSession = checkNotNull(current) { "Not signed in" }

    val servers: Flow<List<SavedServer>> = store.state.map { it.servers }

    init {
        scope.launch {
            val stored = store.state.first()
            val server = stored.servers.find { it.id == stored.activeServerId }
            val user = stored.users.find { it.id == stored.activeUserId && it.serverId == server?.id }
            _state.value = if (server != null && user != null) {
                SessionState.SignedIn(ActiveSession(server, user, jellyfin.createApi(server.address, user.token)))
            } else {
                SessionState.SignedOut
            }
        }
    }

    fun usersFor(serverId: String): Flow<List<SavedUser>> =
        store.state.map { s -> s.users.filter { it.serverId == serverId } }

    /** Servers answering the UDP discovery broadcast on this network. */
    fun discoverLocal(): Flow<SavedServer> = jellyfin.discovery.discoverLocalServers().map {
        SavedServer(id = it.id, name = it.name, address = it.address)
    }

    /**
     * Finds the server behind what the user typed: "192.0.2.10", "myserver:8096",
     * "https://jf.example.com" all work, the SDK tries the usual schemes and ports.
     */
    suspend fun probe(input: String): SavedServer {
        val best = jellyfin.discovery
            .getRecommendedServers(input, RecommendedServerInfoScore.OK)
            .filter { it.systemInfo.isSuccess }
            // Declared best-first: GREAT, GOOD, OK, BAD.
            .minByOrNull { it.score.ordinal }
            ?: throw ServerNotFoundException(input)
        val info = best.systemInfo.getOrThrow()
        return SavedServer(
            id = checkNotNull(info.id),
            name = info.serverName ?: best.address,
            address = best.address,
            version = info.version,
        )
    }

    suspend fun rememberServer(server: SavedServer) = store.update { s ->
        s.copy(servers = s.servers.filterNot { it.id == server.id } + server)
    }

    private val anonymousApis = mutableMapOf<String, ApiClient>()

    @Synchronized
    private fun anonymousApi(server: SavedServer): ApiClient =
        anonymousApis.getOrPut(server.address) { jellyfin.createApi(server.address) }

    /** Builds a URL (e.g. a profile picture) before anyone is signed in. */
    fun anonymousImageUrl(server: SavedServer, build: (ApiClient) -> String): String = build(anonymousApi(server))

    suspend fun publicUsers(server: SavedServer): List<UserDto> =
        anonymousApi(server).userApi.getPublicUsers().content

    suspend fun quickConnectEnabled(server: SavedServer): Boolean =
        runCatching { anonymousApi(server).authenticationApi.getQuickConnectEnabled().content }.getOrDefault(false)

    suspend fun initiateQuickConnect(server: SavedServer): QuickConnectResult =
        anonymousApi(server).authenticationApi.initiateQuickConnect().content

    suspend fun quickConnectState(server: SavedServer, secret: String): QuickConnectResult =
        anonymousApi(server).authenticationApi.getQuickConnectState(secret).content

    suspend fun signInWithQuickConnect(server: SavedServer, secret: String): ActiveSession =
        signIn(server, anonymousApi(server).authenticationApi.authenticateWithQuickConnect(QuickConnectDto(secret)).content)

    suspend fun signInWithPassword(server: SavedServer, username: String, password: String): ActiveSession =
        signIn(
            server,
            anonymousApi(server).authenticationApi
                .authenticateUserByName(AuthenticateUserByName(username = username, pw = password))
                .content,
        )

    private suspend fun signIn(server: SavedServer, result: AuthenticationResult): ActiveSession {
        _notice.value = null
        val dto = checkNotNull(result.user)
        val user = SavedUser(
            serverId = server.id,
            id = dto.id.toString(),
            name = dto.name ?: "",
            token = checkNotNull(result.accessToken),
            imageTag = dto.primaryImageTag,
        )
        store.update { s ->
            s.copy(
                servers = s.servers.filterNot { it.id == server.id } + server,
                users = s.users.filterNot { it.id == user.id && it.serverId == server.id } + user,
                activeServerId = server.id,
                activeUserId = user.id,
            )
        }
        val session = ActiveSession(server, user, jellyfin.createApi(server.address, user.token))
        _state.value = SessionState.SignedIn(session)
        return session
    }

    /** Switches to a user who signed in on this device before; their token is still stored. */
    suspend fun switchTo(server: SavedServer, user: SavedUser) {
        store.update { it.copy(activeServerId = server.id, activeUserId = user.id) }
        _state.value = SessionState.SignedIn(ActiveSession(server, user, jellyfin.createApi(server.address, user.token)))
    }

    /** Leaves the profile signed in on this device but goes back to the user picker. */
    suspend fun switchUser() {
        store.update { it.copy(activeUserId = null) }
        _state.value = SessionState.SignedOut
    }

    /**
     * The server refused the signed-in user's token: it was revoked, usually because
     * their password changed (Jellyfin signs out every device then). Forget it and go
     * back to sign-in, once, however many requests failed at the same time.
     */
    fun tokenRejected(token: String) {
        val session = current ?: return
        if (session.user.token != token) return
        _notice.value = SignInNotice(
            session.server.id,
            "${session.user.name} was signed out by the server, usually because the password changed. Sign in again.",
        )
        _state.value = SessionState.SignedOut
        scope.launch {
            store.update { s ->
                s.copy(
                    users = s.users.filterNot { it.id == session.user.id && it.serverId == session.server.id },
                    activeUserId = null,
                )
            }
        }
    }

    /** Ends the server session and forgets the token. */
    suspend fun signOut() {
        val session = current ?: return
        runCatching { session.api.sessionApi.reportSessionEnded() }
        store.update { s ->
            s.copy(
                users = s.users.filterNot { it.id == session.user.id && it.serverId == session.server.id },
                activeUserId = null,
            )
        }
        _state.value = SessionState.SignedOut
    }
}

class ServerNotFoundException(input: String) : Exception("No Jellyfin server found at \"$input\"")

/** Jellyfin returns ids without dashes; java.util.UUID wants them. */
fun String.toDashedUuid(): String =
    if (length == 32 && '-' !in this) {
        "${substring(0, 8)}-${substring(8, 12)}-${substring(12, 16)}-${substring(16, 20)}-${substring(20)}"
    } else {
        this
    }
