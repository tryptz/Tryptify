import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import tf.monochrome.android.data.api.ApiServerAccess
import tf.monochrome.android.data.net.CleartextPolicy
import tf.monochrome.android.di.NetworkModule

/** The phone's rules for a request, on every hop (NetworkModule). */
class ServerRulesTest {
    private val sent = ArrayList<Pair<String, String?>>()
    private var pass = "hp2.old"

    private fun client(renew: suspend (String) -> Boolean = { false }, answer: MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) = HttpClient(
        MockEngine { request ->
            sent += request.url.toString() to request.headers[ApiServerAccess.HEADER]
            answer(request)
        },
    ) {
        install(NetworkModule.serverRules({ if (it.startsWith("https://mine.example/")) pass else null }, renew))
    }

    private fun MockRequestHandleScope.moved(to: String) = respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, to))

    @Test fun aPasswordGoesToItsOwnServerOnly() = runBlocking {
        val http = client { if (it.url.host == "mine.example") moved("https://other.example/b") else respond("ok") }
        assertEquals("ok", http.get("https://mine.example/a").bodyAsText())
        assertEquals(listOf("https://mine.example/a" to "hp2.old", "https://other.example/b" to null), sent.toList())
    }

    @Test fun aRedirectToPlainHttpIsRefused(): Unit = runBlocking {
        val http = client { if (it.url.protocol.name == "https") moved("http://203.0.113.9/b") else respond("read by anyone") }
        // Ktor keeps the answer it has when a redirect gives up https; either way nothing goes out in the clear.
        runCatching { http.get("https://mine.example/a") }
        assertEquals(1, sent.size)
        assertFailsWith<CleartextPolicy.CleartextRefused> { http.get("http://203.0.113.9/a") }
        assertEquals(1, sent.size)
    }

    @Test fun aServerAtHomeMayUsePlainHttp() = runBlocking {
        assertEquals("ok", client { respond("ok") }.get("http://192.168.1.4:3000/a").bodyAsText())
    }

    private fun refusesTheOld(): MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = {
        if (it.headers[ApiServerAccess.HEADER] == "hp2.new") respond("ok") else respond("", HttpStatusCode.Unauthorized)
    }

    @Test fun aRefusedPassIsRenewedOnce() = runBlocking {
        val asked = ArrayList<String>()
        val http = client({ asked += it; pass = "hp2.new"; true }, refusesTheOld())
        assertEquals("ok", http.get("https://mine.example/a").bodyAsText())
        assertEquals(listOf("hp2.old"), asked.toList())
        assertEquals(listOf<String?>("hp2.old", "hp2.new"), sent.map { it.second })
    }

    @Test fun aSecondRefusalIsTheAnswer() = runBlocking {
        val http = client({ true }) { respond("", HttpStatusCode.Unauthorized) }
        assertEquals(HttpStatusCode.Unauthorized, http.get("https://mine.example/a").status)
        assertEquals(2, sent.size)
    }

    @Test fun anothers401IsLeftAlone() = runBlocking {
        val http = client({ error("not asked") }) { respond("", HttpStatusCode.Unauthorized) }
        assertEquals(HttpStatusCode.Unauthorized, http.get("https://other.example/a").status)
        assertEquals(1, sent.size)
    }
}
