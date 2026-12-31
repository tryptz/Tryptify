import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import tf.tryptify.net.toHttpUrlOrNull

/** What a server's password belongs to (ApiServerAccess.originOf). */
class HttpAddressTest {
    private fun of(url: String) = url.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }

    @Test fun origins() {
        assertEquals("https://example.com:443", of("https://Example.com/a/b?c=d"))
        assertEquals("http://example.com:80", of("HTTP://example.com"))
        assertEquals("http://192.168.1.4:3000", of(" http://192.168.1.4:3000/api "))
        assertEquals("https://example.com:8443", of("https://user:pw@example.com:8443/x"))
    }

    @Test fun notAddresses() {
        for (text in listOf("", "example.com", "ftp://example.com", "https://", "file:///a", "https://a b.com")) assertNull(of(text), text)
    }
}
