package dev.gabeparra.shieldfin

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dev.gabeparra.shieldfin.data.IoApiClient
import dev.gabeparra.shieldfin.data.MediaRepository
import dev.gabeparra.shieldfin.data.Prefs
import dev.gabeparra.shieldfin.data.SessionManager
import dev.gabeparra.shieldfin.data.SessionStore
import dev.gabeparra.shieldfin.playback.DeviceCapabilities
import dev.gabeparra.shieldfin.playback.PlaybackResolver
import dev.gabeparra.shieldfin.playback.PlayerFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.createJellyfin
import org.jellyfin.sdk.model.ClientInfo
import java.util.concurrent.TimeUnit

/** Everything with application lifetime, built once in [ShieldfinApp]. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val apiFactory = IoApiClient.Factory()

    val jellyfin = createJellyfin {
        this.context = context
        clientInfo = ClientInfo(name = "Shieldfin", version = BuildConfig.VERSION_NAME)
        apiClientFactory = apiFactory
    }

    val prefs = Prefs(context)
    val sessionStore = SessionStore(context)
    val sessions = SessionManager(jellyfin, sessionStore, appScope).also { s ->
        apiFactory.onUnauthorized = s::tokenRejected
    }
    val repository = MediaRepository(sessions)
    val liveTv = dev.gabeparra.shieldfin.data.LiveTvRepository(sessions)
    val remote = dev.gabeparra.shieldfin.playback.RemoteControl(context, sessions, appScope)
    val tvHome = dev.gabeparra.shieldfin.data.TvHomeRows(context, sessions, repository, appScope)
    val capabilities by lazy { DeviceCapabilities(context) }

    /**
     * Adds the signed-in user's Authorization header to requests for their
     * server (streams, trickplay tiles, images), never to other hosts.
     */
    private val authInterceptor = Interceptor { chain ->
        val request = chain.request()
        val session = sessions.current
        val server = session?.server?.address?.toHttpUrlOrNull()
        if (session == null || server == null || request.url.host != server.host || request.url.port != server.port ||
            request.header("Authorization") != null
        ) {
            return@Interceptor chain.proceed(request)
        }
        val api = session.api
        val header = AuthorizationHeaderBuilder.buildHeader(
            clientName = api.clientInfo.name,
            clientVersion = api.clientInfo.version,
            deviceId = api.deviceInfo.id,
            deviceName = api.deviceInfo.name,
            accessToken = api.accessToken,
        )
        chain.proceed(request.newBuilder().header("Authorization", header).build())
    }

    /** Shared by Coil and the player, so image and video requests reuse connections. */
    val okHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .addInterceptor(authInterceptor)
        .build()

    val playerFactory by lazy { PlayerFactory(context, okHttp) }
    val playbackResolver by lazy { PlaybackResolver(sessions, prefs, capabilities) }

    val imageLoader: ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = { okHttp })) }
        .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.20).build() }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("images"))
                .maxSizeBytes(256L * 1024 * 1024)
                .build()
        }
        .crossfade(150)
        .build()
}
