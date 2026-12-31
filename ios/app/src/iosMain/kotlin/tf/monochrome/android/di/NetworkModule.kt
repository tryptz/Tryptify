package tf.monochrome.android.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.api.ClientPlugin
import io.ktor.client.plugins.api.Send
import io.ktor.client.plugins.api.SendingRequest
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.http.HttpStatusCode
import io.ktor.http.isWebsocket
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.AttributeKey
import io.ktor.utils.io.InternalAPI
import java.io.IOException
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import tf.monochrome.android.data.api.ApiServerAccess
import tf.monochrome.android.data.cloud.HifiProAccess
import tf.monochrome.android.data.cloud.HifiProRules
import tf.monochrome.android.data.net.CleartextPolicy

/**
 * The app's HTTP on iPhone: Ktor over Apple's URLSession, with every rule the
 * phone's NetworkModule gives OkHttp. A rule changed there is changed here.
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideHttpClient(
        json: Json,
        access: ApiServerAccess,
        // Lazy: Tryptify Stream asks Cloud through this very client.
        hifiPro: dagger.Lazy<HifiProAccess>,
    ): HttpClient = HttpClient(Darwin) {
        install(ContentNegotiation) {
            json(json)
        }
        install(Logging) {
            level = LogLevel.NONE
        }
        // Shared by Connect, listening parties and multiplayer rooms.
        install(WebSockets)
        // No timeouts of its own: every request keeps the session's 30 s below,
        // unless it asks for longer with timeout {}.
        install(HttpTimeout)
        install(serverRules(access) { hifiPro.get() })
        engine {
            configureSession {
                // Seconds without a byte either way, as OkHttp's read and write
                // timeouts are, and the longest a connection may take.
                setTimeoutIntervalForRequest(TIMEOUT_SECONDS)
                // A Trypt Mania batch sends a song to every replica of its
                // chart server at once (StepManiaGenerationWorker.MAX_LANES).
                setHTTPMaximumConnectionsPerHost(48)
                // The app keeps its own caches; OkHttp has none here either.
                setURLCache(null)
                setRequestCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
                setURLCredentialStorage(null)
            }
            configureRequest {
                // A socket is quiet for as long as nobody says anything:
                // OkHttp's 30 s end once it is open, and URLSession's do not.
                if (URL?.scheme?.lowercase()?.startsWith("ws") == true) setTimeoutInterval(SOCKET_SECONDS)
            }
        }
    }

    private const val TIMEOUT_SECONDS = 30.0
    private const val SOCKET_SECONDS = 7 * 24 * 3600.0

    /** The password this put on a request, which a redirect elsewhere must not carry along. */
    private val PutOn = AttributeKey<String>("TryptifyServerPassword")

    /**
     * The rules every request goes through, on every hop: Ktor follows
     * redirects itself, so each one comes back through both hooks.
     */
    @OptIn(InternalAPI::class)
    internal fun serverRules(
        access: ApiServerAccess,
        hifiPro: () -> HifiProAccess,
    ): ClientPlugin<Unit> = serverRules(
        passwordFor = access::passwordFor,
        renew = { sent -> hifiPro().renewAfterRefusal(sent) },
    )

    @OptIn(InternalAPI::class)
    internal fun serverRules(
        passwordFor: (String) -> String?,
        renew: suspend (String) -> Boolean,
    ): ClientPlugin<Unit> = createClientPlugin("TryptifyServerRules") {
        on(SendingRequest) { request, _ ->
            // The first look at the passwords waits for the store: never on the main thread.
            withContext(Dispatchers.IO) {
                val url = httpUrl(request)
                // http:// only to servers at home (CleartextPolicy).
                CleartextPolicy.require(url)
                // A server's password to its own origin, and never to another.
                request.attributes.getOrNull(PutOn)?.let { before ->
                    if (request.headers[ApiServerAccess.HEADER] == before) request.headers.remove(ApiServerAccess.HEADER)
                    request.attributes.remove(PutOn)
                }
                passwordFor(url)?.let {
                    request.headers[ApiServerAccess.HEADER] = it
                    request.attributes.put(PutOn, it)
                }
            }
        }
        on(Send) { request ->
            val call = try {
                if (request.url.protocol.isWebsocket()) {
                    withTimeoutOrNull((TIMEOUT_SECONDS * 1000).toLong()) { proceed(request) }
                        ?: throw SocketTimeoutException("no answer to the socket's opening")
                } else {
                    proceed(request)
                }
            } catch (e: DarwinHttpRequestException) {
                // In words a screen can show, as OkHttp's are.
                throw IOException(e.origin.localizedDescription, e)
            }
            // A Tryptify Stream pass TrypT HiFi refused (it ended while the
            // phone slept): Cloud is asked for another, once for all the
            // requests refused together, and this one goes again with it, once.
            val sent = call.request.headers[ApiServerAccess.HEADER]
            if (call.response.status == HttpStatusCode.Unauthorized && HifiProRules.mayAnswerRefusal(sent, isRetry = false) && renew(sent!!)) {
                proceed(HttpRequestBuilder().takeFromWithExecutionContext(request))
            } else {
                call
            }
        }
    }

    /** The address as OkHttp's interceptors see it: a socket's is http too. */
    private fun httpUrl(request: HttpRequestBuilder): String {
        val url = request.url.buildString()
        return when {
            url.startsWith("ws://", ignoreCase = true) -> "http" + url.substring(2)
            url.startsWith("wss://", ignoreCase = true) -> "https" + url.substring(3)
            else -> url
        }
    }
}
