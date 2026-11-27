package dev.gabeparra.shieldfin.ui.auth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import dev.gabeparra.shieldfin.appContainer
import dev.gabeparra.shieldfin.data.SavedServer
import dev.gabeparra.shieldfin.data.SessionManager
import dev.gabeparra.shieldfin.ui.components.ActionButton
import dev.gabeparra.shieldfin.ui.components.Spinner
import dev.gabeparra.shieldfin.ui.components.TvTextField
import dev.gabeparra.shieldfin.ui.theme.Palette
import dev.gabeparra.shieldfin.ui.userMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.model.api.UserDto

sealed interface QuickConnectUi {
    data object Starting : QuickConnectUi
    data class Code(val code: String) : QuickConnectUi
    data object Unavailable : QuickConnectUi
}

class LoginViewModel(private val sessions: SessionManager, val server: SavedServer) : ViewModel() {
    val publicUsers = MutableStateFlow<List<UserDto>>(emptyList())
    val signedInHere = sessions.usersFor(server.id).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val quickConnect = MutableStateFlow<QuickConnectUi>(QuickConnectUi.Starting)
    val busy = MutableStateFlow(false)
    val error = MutableStateFlow<String?>(null)
    private var poller: Job? = null

    init {
        viewModelScope.launch { publicUsers.value = runCatching { sessions.publicUsers(server) }.getOrDefault(emptyList()) }
        startQuickConnect()
    }

    /**
     * Shows a code and polls until someone approves it from another Jellyfin
     * app; codes expire after a few minutes, so a fresh one replaces it.
     */
    private fun startQuickConnect() {
        poller?.cancel()
        poller = viewModelScope.launch {
            if (!sessions.quickConnectEnabled(server)) {
                quickConnect.value = QuickConnectUi.Unavailable
                return@launch
            }
            while (isActive) {
                val request = runCatching { sessions.initiateQuickConnect(server) }.getOrElse {
                    quickConnect.value = QuickConnectUi.Unavailable
                    return@launch
                }
                quickConnect.value = QuickConnectUi.Code(request.code)
                val issued = System.currentTimeMillis()
                while (isActive && System.currentTimeMillis() - issued < CODE_LIFETIME_MS) {
                    delay(POLL_MS)
                    val state = runCatching { sessions.quickConnectState(server, request.secret) }.getOrNull() ?: break
                    if (state.authenticated) {
                        signIn { sessions.signInWithQuickConnect(server, request.secret) }
                        return@launch
                    }
                }
            }
        }
    }

    fun signInWithPassword(username: String, password: String) = signIn {
        sessions.signInWithPassword(server, username.trim(), password)
    }

    /** Signs in a profile that has a token stored on this device, or with no password. */
    fun pickUser(user: UserDto, onNeedsPassword: (String) -> Unit) {
        val saved = signedInHere.value.find { it.id == user.id.toString() }
        when {
            saved != null -> viewModelScope.launch { sessions.switchTo(server, saved) }
            // Unknown counts as "has a password", so an empty one is never tried by mistake.
            user.hasPassword != false -> onNeedsPassword(user.name.orEmpty())
            else -> signInWithPassword(user.name.orEmpty(), "")
        }
    }

    private fun signIn(block: suspend () -> Unit) {
        if (busy.value) return
        viewModelScope.launch {
            busy.value = true
            error.value = null
            try {
                block()
                poller?.cancel()
            } catch (e: Exception) {
                error.value = e.userMessage()
            } finally {
                busy.value = false
            }
        }
    }

    fun userImageUrl(user: UserDto): String? = user.primaryImageTag?.let { tag ->
        sessions.anonymousImageUrl(server) { it.imageApi.getUserImageUrl(userId = user.id, tag = tag) }
    }

    private companion object {
        const val POLL_MS = 3_000L
        const val CODE_LIFETIME_MS = 4 * 60_000L
    }
}

@Composable
fun LoginScreen(server: SavedServer, onBack: () -> Unit) {
    val container = LocalContext.current.appContainer
    val vm = viewModel(key = server.id) { LoginViewModel(container.sessions, server) }
    val users by vm.publicUsers.collectAsState()
    val qc by vm.quickConnect.collectAsState()
    val busy by vm.busy.collectAsState()
    val error by vm.error.collectAsState()
    val notice by container.sessions.notice.collectAsState()
    var showPassword by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val firstFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }

    BackHandler { if (showPassword) showPassword = false else onBack() }

    Row(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(Palette.Background, Palette.Surface)))
            .padding(horizontal = 64.dp, vertical = 40.dp),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
    ) {
        Column(Modifier.weight(1.2f).fillMaxHeight(), verticalArrangement = Arrangement.Center) {
            notice?.takeIf { it.serverId == server.id }?.let {
                Text(it.message, style = MaterialTheme.typography.bodyLarge, color = Palette.Warning, modifier = Modifier.padding(bottom = 20.dp))
            }
            Text(server.name, style = MaterialTheme.typography.labelLarge, color = Palette.TextMuted)
            Text(
                if (showPassword) "Sign in" else "Who's watching?",
                style = MaterialTheme.typography.displaySmall,
                color = Palette.Text,
                modifier = Modifier.padding(top = 4.dp, bottom = 24.dp),
            )
            if (!showPassword) {
                if (users.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        items(users, key = { it.id }) { user ->
                            UserTile(
                                user = user,
                                imageUrl = vm.userImageUrl(user),
                                onClick = {
                                    vm.pickUser(user) { name ->
                                        username = name
                                        password = ""
                                        showPassword = true
                                    }
                                },
                                modifier = if (user == users.first()) Modifier.focusRequester(firstFocus) else Modifier,
                            )
                        }
                    }
                }
                ActionButton(
                    "Sign in with username",
                    icon = Icons.AutoMirrored.Filled.Login,
                    onClick = { showPassword = true },
                    modifier = Modifier
                        .padding(top = 28.dp)
                        .then(if (users.isEmpty()) Modifier.focusRequester(firstFocus) else Modifier),
                )
            } else {
                Column(Modifier.width(380.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    TvTextField(username, { username = it }, "Username", modifier = Modifier.fillMaxWidth())
                    TvTextField(
                        password,
                        { password = it },
                        "Password",
                        password = true,
                        imeAction = ImeAction.Done,
                        onSubmit = { vm.signInWithPassword(username, password) },
                        modifier = Modifier.fillMaxWidth().focusRequester(passwordFocus),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        ActionButton("Sign in", onClick = { vm.signInWithPassword(username, password) })
                        if (busy) Spinner(size = 28.dp)
                    }
                }
                LaunchedEffect(Unit) {
                    runCatching { if (username.isNotEmpty()) passwordFocus.requestFocus() }
                }
            }
            error?.let { Text(it, color = Palette.Danger, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 16.dp)) }
        }
        QuickConnectPanel(qc, Modifier.weight(1f).fillMaxHeight())
    }
    LaunchedEffect(users.isEmpty()) { runCatching { if (!showPassword) firstFocus.requestFocus() } }
}

@Composable
private fun UserTile(user: UserDto, imageUrl: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(104.dp)) {
        Surface(
            onClick = onClick,
            modifier = modifier.size(88.dp),
            shape = ClickableSurfaceDefaults.shape(CircleShape),
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1.1f),
            border = ClickableSurfaceDefaults.border(
                focusedBorder = Border(androidx.compose.foundation.BorderStroke(3.dp, Palette.Focus), shape = CircleShape),
            ),
            colors = ClickableSurfaceDefaults.colors(containerColor = Palette.SurfaceHighest, focusedContainerColor = Palette.SurfaceHighest),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(user.name.orEmpty().take(1).uppercase(), fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = Palette.Text)
                if (imageUrl != null) {
                    AsyncImage(model = imageUrl, contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape))
                }
            }
        }
        Text(
            user.name.orEmpty(),
            style = MaterialTheme.typography.titleMedium,
            color = Palette.TextMuted,
            maxLines = 1,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun QuickConnectPanel(state: QuickConnectUi, modifier: Modifier = Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Palette.Surface)
            .border(1.dp, Palette.SurfaceHighest, RoundedCornerShape(16.dp))
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Quick Connect", style = MaterialTheme.typography.titleLarge, color = Palette.Text)
        when (state) {
            QuickConnectUi.Starting -> Spinner(Modifier.padding(32.dp))
            QuickConnectUi.Unavailable -> Text(
                "Quick Connect is turned off on this server. An admin can enable it in Dashboard → General.",
                style = MaterialTheme.typography.bodyMedium,
                color = Palette.TextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 16.dp),
            )
            is QuickConnectUi.Code -> {
                Text(
                    state.code.chunked(3).joinToString(" "),
                    fontSize = 52.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 4.sp,
                    color = Palette.Text,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
                Text(
                    "On your phone or computer, open Jellyfin, go to your profile, choose Quick Connect and enter this code.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.TextMuted,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
