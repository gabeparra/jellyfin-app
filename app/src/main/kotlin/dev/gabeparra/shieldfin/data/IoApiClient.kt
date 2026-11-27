package dev.gabeparra.shieldfin.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClientFactory
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.client.HttpMethod
import org.jellyfin.sdk.api.client.RawResponse
import org.jellyfin.sdk.api.client.exception.InvalidStatusException
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.api.sockets.SocketApi
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo

/**
 * The SDK's OkHttp client reads response bodies on whatever thread the caller
 * resumes on; from a ViewModel that's the main thread, where Android forbids
 * network reads. This runs every request on the IO dispatcher instead.
 *
 * It also reports a signed-in request the server answers with 401: the token was
 * revoked (password changed, device removed on the dashboard), so the app can send
 * the user back to sign-in instead of showing errors everywhere.
 */
class IoApiClient(
    private val inner: ApiClient,
    private val onUnauthorized: (token: String) -> Unit = {},
) : ApiClient() {
    override val baseUrl: String? get() = inner.baseUrl
    override val accessToken: String? get() = inner.accessToken
    override val clientInfo: ClientInfo get() = inner.clientInfo
    override val deviceInfo: DeviceInfo get() = inner.deviceInfo
    override val httpClientOptions: HttpClientOptions get() = inner.httpClientOptions
    override val webSocket: SocketApi get() = inner.webSocket

    override fun update(baseUrl: String?, accessToken: String?, clientInfo: ClientInfo, deviceInfo: DeviceInfo) =
        inner.update(baseUrl, accessToken, clientInfo, deviceInfo)

    override fun createUrl(
        pathTemplate: String,
        pathParameters: Map<String, Any?>,
        queryParameters: Map<String, Any?>,
        ignorePathParameters: Boolean,
    ): String = inner.createUrl(pathTemplate, pathParameters, queryParameters, ignorePathParameters)

    override suspend fun request(
        method: HttpMethod,
        pathTemplate: String,
        pathParameters: Map<String, Any?>,
        queryParameters: Map<String, Any?>,
        requestBody: Any?,
    ): RawResponse = withContext(Dispatchers.IO) {
        try {
            inner.request(method, pathTemplate, pathParameters, queryParameters, requestBody)
        } catch (e: InvalidStatusException) {
            val token = inner.accessToken
            if (e.status == 401 && token != null) onUnauthorized(token)
            throw e
        }
    }

    class Factory(private val base: OkHttpFactory = OkHttpFactory()) : ApiClientFactory {
        /** Set once the session manager exists (it's built after the SDK). */
        var onUnauthorized: (token: String) -> Unit = {}

        override fun create(
            baseUrl: String?,
            accessToken: String?,
            clientInfo: ClientInfo,
            deviceInfo: DeviceInfo,
            httpClientOptions: HttpClientOptions,
            socketConnectionFactory: SocketConnectionFactory,
        ): ApiClient = IoApiClient(
            base.create(baseUrl, accessToken, clientInfo, deviceInfo, httpClientOptions, socketConnectionFactory),
        ) { token -> onUnauthorized(token) }
    }
}
