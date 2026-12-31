package tf.tryptify.io

import java.net.HttpURLConnection
import java.net.URL
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.SOCK_STREAM
import platform.posix.accept
import platform.posix.bind
import platform.posix.close
import platform.posix.getsockname
import platform.posix.listen
import platform.posix.recv
import platform.posix.send
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.usleep
import tf.tryptify.jvm.Thread

/** HttpURLConnection against a small server on this machine. */
class HttpTest {
    private val big = ByteArray(9_000_000) { (it * 7).toByte() }

    private fun reply(path: String, request: String): ByteArray {
        fun head(status: String, vararg more: String, length: Int) =
            ("HTTP/1.1 $status\r\nContent-Length: $length\r\nConnection: close\r\n" + more.joinToString("") { "$it\r\n" } + "\r\n").encodeToByteArray()
        return when (path) {
            "/big" -> head("200 OK", "X-Kind: big", length = big.size) + big
            "/moved" -> head("302 Found", "Location: /big", length = 0)
            "/gone" -> head("404 Not Found", length = 4) + "gone".encodeToByteArray()
            "/echo" -> request.encodeToByteArray().let { head("200 OK", length = it.size) + it }
            else -> ByteArray(0)
        }
    }

    /** A socket that listens on this machine, and its port. */
    private fun listening(): Pair<Int, Int> = memScoped {
        val server = socket(AF_INET, SOCK_STREAM, 0)
        val address = alloc<sockaddr_in>()
        address.sin_family = AF_INET.convert()
        address.sin_len = sizeOf<sockaddr_in>().convert()
        address.sin_addr.s_addr = 0x0100007Fu
        address.sin_port = 0u
        check(bind(server, address.ptr.reinterpret(), sizeOf<sockaddr_in>().convert()) == 0)
        check(listen(server, 5) == 0)
        val size = alloc<socklen_tVar>()
        size.value = sizeOf<sockaddr_in>().convert()
        getsockname(server, address.ptr.reinterpret<sockaddr>(), size.ptr)
        server to address.sin_port.toInt().let { ((it and 0xFF) shl 8) or (it shr 8) }
    }

    /** Answers [count] requests, one after another, on a thread of its own; "/slow" is never answered. */
    private fun serving(count: Int, block: (String) -> Unit) {
        val (server, port) = listening()
        val answering = Thread { answerAll(server, count, ::reply) }
        answering.start()
        // The connection may not be used on the main thread, where a test runs.
        var outcome: Result<Unit>? = null
        val calling = Thread { outcome = runCatching { block("http://127.0.0.1:$port") } }
        calling.start()
        calling.join()
        close(server)
        outcome!!.getOrThrow()
    }

    private fun open(url: String) = URL(url).openConnection() as HttpURLConnection

    @Test
    fun aLargeBodyComesWholeAndRedirectsAreFollowed() = serving(2) { base ->
        val c = open("$base/moved")
        assertEquals(200, c.responseCode)
        assertEquals("big", c.getHeaderField("x-kind"))
        assertEquals(big.size.toLong(), c.contentLengthLong)
        assertEquals("$base/big", c.url.toString())
        assertContentEquals(big, c.inputStream.use { it.readAllBytes() })
    }

    @Test
    fun aRedirectNotFollowedIsTheAnswer() = serving(1) { base ->
        val c = open("$base/moved").apply { instanceFollowRedirects = false }
        assertEquals(302, c.responseCode)
        assertEquals("/big", c.getHeaderField("Location"))
        c.disconnect()
    }

    @Test
    fun anErrorHasItsPage() = serving(1) { base ->
        val c = open("$base/gone")
        assertEquals(404, c.responseCode)
        assertFailsWith<java.io.FileNotFoundException> { c.inputStream }
        assertEquals("gone", assertNotNull(c.errorStream).readAllBytes().decodeToString())
    }

    @Test
    fun whatIsSent() = serving(1) { base ->
        val c = open("$base/echo")
        c.setRequestProperty("X-Asked", "yes")
        c.doOutput = true
        c.outputStream.use { it.write("body!".encodeToByteArray()) }
        val sent = c.inputStream.use { it.readAllBytes().decodeToString() }
        assertEquals("POST /echo HTTP/1.1", sent.lineSequence().first().trim())
        assertEquals(true, "X-Asked: yes" in sent)
        assertNull(c.errorStream)
    }

    @Test
    fun aSilentServerRunsOutOfTime() = serving(1) { base ->
        val c = open("$base/slow").apply { connectTimeout = 200; readTimeout = 300 }
        assertFailsWith<java.net.SocketTimeoutException> { c.responseCode }
        assertFailsWith<java.net.ConnectException> { open("http://127.0.0.1:1/").responseCode }
    }
}

private fun answerAll(socket: Int, times: Int, reply: (String, String) -> ByteArray) {
    repeat(times) {
        val client = accept(socket, null, null)
        if (client < 0) return@repeat
        val buffer = ByteArray(65536)
        val n = buffer.usePinned { recv(client, it.addressOf(0), buffer.size.convert(), 0) }.toInt()
        val request = buffer.decodeToString(0, maxOf(0, n))
        val path = request.split(' ').getOrElse(1) { "" }
        val out = reply(path, request)
        if (out.isEmpty()) usleep(1_500_000u)
        var sent = 0
        out.usePinned { p ->
            while (sent < out.size) {
                val k = send(client, p.addressOf(sent), (out.size - sent).convert(), 0).toInt()
                if (k <= 0) break
                sent += k
            }
        }
        close(client)
    }
}
