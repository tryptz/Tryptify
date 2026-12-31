package tf.tryptify.media.decode

import android.net.Uri
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import kotlin.math.min
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_UNSPEC
import platform.posix.EAGAIN
import platform.posix.EINPROGRESS
import platform.posix.EINTR
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.O_NONBLOCK
import platform.posix.POLLIN
import platform.posix.POLLOUT
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.SO_NOSIGPIPE
import platform.posix.addrinfo
import platform.posix.close
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.freeaddrinfo
import platform.posix.getaddrinfo
import platform.posix.getsockopt
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.socket
import platform.posix.strerror
import tf.tryptify.jvm.Thread

/**
 * A plain socket for the radio servers whose answer starts "ICY 200 OK"
 * (Shoutcast 1): Android's HTTP takes that for an answer and iOS's does not.
 * One GET, no redirects.
 */
internal class IcyStream private constructor(
    private val socket: Int,
    private val readTimeoutMs: Int,
    override val address: String,
) : HttpStream() {
    override var status: Int = -1
        private set
    override var message: String? = null
        private set
    override var headers: Map<String, List<String>> = emptyMap()
        private set

    private var early = ByteArray(0)  // sound that came with the headers
    private var earlyAt = 0
    private var open = true

    private fun readHead() {
        var head = ByteArray(0)
        val buffer = ByteArray(4096)
        while (true) {
            val n = receive(buffer, 0, buffer.size)
            if (n < 0) throw HttpFailure("The server closed the line", 0)
            head += buffer.copyOf(n)
            val end = endOfHead(head)
            if (end > 0) {
                early = head.copyOfRange(end, head.size)
                parse(head.decodeToString(0, end))
                return
            }
            if (head.size > 64 * 1024) throw HttpFailure("No answer that makes sense", 0, connection = false)
        }
    }

    private fun parse(head: String) {
        val lines = head.split("\n").map { it.trimEnd('\r') }
        val first = lines.first().split(' ', limit = 3)
        status = first.getOrNull(1)?.toIntOrNull() ?: throw HttpFailure("No answer that makes sense", 0, connection = false)
        message = first.getOrNull(2)
        val fields = LinkedHashMap<String, List<String>>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim()
            fields[name] = fields[name].orEmpty() + line.substring(colon + 1).trim()
        }
        headers = fields
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (earlyAt < early.size) {
            val n = min(length, early.size - earlyAt)
            early.copyInto(buffer, offset, earlyAt, earlyAt + n)
            earlyAt += n
            return n
        }
        return receive(buffer, offset, length)
    }

    private fun receive(buffer: ByteArray, offset: Int, length: Int): Int {
        while (true) {
            if (!open) return -1
            waitFor(socket, POLLIN, readTimeoutMs)
            val n = buffer.usePinned { recv(socket, it.addressOf(offset), length.convert(), 0) }.toInt()
            if (n > 0) return n
            if (n == 0) return -1
            if (errno != EINTR && errno != EAGAIN) throw HttpFailure(strerror(errno)?.toKString(), errno)
        }
    }

    override fun close() {
        if (!open) return
        open = false
        close(socket)
    }

    companion object {
        fun open(address: String, headers: Map<String, String>, connectTimeoutMs: Int, readTimeoutMs: Int): IcyStream {
            val uri = Uri.parse(address)
            val host = uri.host?.trim('[', ']') ?: throw HttpFailure("Not an address", 0, connection = false)
            val port = uri.port.takeIf { it > 0 } ?: 80
            val made = connectTo(host, port, connectTimeoutMs)
            val stream = IcyStream(made, readTimeoutMs, address)
            try {
                val path = (uri.encodedPath?.ifEmpty { null } ?: "/") + (uri.encodedQuery?.let { "?$it" } ?: "")
                val request = StringBuilder("GET $path HTTP/1.0\r\nHost: ${uri.host}${if (port != 80) ":$port" else ""}\r\n")
                for ((name, value) in headers) if ('\n' !in value && '\r' !in value) request.append("$name: $value\r\n")
                request.append("Connection: close\r\n\r\n")
                stream.sendAll(request.toString().encodeToByteArray(), connectTimeoutMs)
                stream.readHead()
                return stream
            } catch (e: Throwable) {
                stream.close()
                throw e
            }
        }

        /** Where the empty line that ends the headers is over, or -1. */
        internal fun endOfHead(bytes: ByteArray): Int {
            for (i in bytes.indices) {
                if (bytes[i] != '\n'.code.toByte()) continue
                if (i + 1 < bytes.size && bytes[i + 1] == '\n'.code.toByte()) return i + 2
                if (i + 2 < bytes.size && bytes[i + 1] == '\r'.code.toByte() && bytes[i + 2] == '\n'.code.toByte()) return i + 3
            }
            return -1
        }

        private fun connectTo(host: String, port: Int, timeoutMs: Int): Int = memScoped {
            val hints = alloc<addrinfo>()
            hints.ai_flags = 0
            hints.ai_family = AF_UNSPEC
            hints.ai_socktype = SOCK_STREAM
            hints.ai_protocol = 0
            hints.ai_addrlen = 0u
            hints.ai_canonname = null
            hints.ai_addr = null
            hints.ai_next = null
            val found = alloc<CPointerVar<addrinfo>>()
            if (getaddrinfo(host, port.toString(), hints.ptr, found.ptr) != 0) throw HttpFailure("The server was not found", 0)
            var failure: java.io.IOException = HttpFailure("No connection", 0)
            try {
                var at: CPointer<addrinfo>? = found.value
                while (at != null) {
                    val one = at.pointed
                    at = one.ai_next
                    val fd = socket(one.ai_family, one.ai_socktype, one.ai_protocol)
                    if (fd < 0) continue
                    try {
                        val on = alloc<IntVar>()
                        on.value = 1
                        setsockopt(fd, SOL_SOCKET, SO_NOSIGPIPE, on.ptr, sizeOf<IntVar>().convert())
                        fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) or O_NONBLOCK)
                        if (connect(fd, one.ai_addr, one.ai_addrlen) != 0) {
                            if (errno != EINPROGRESS) throw HttpFailure(strerror(errno)?.toKString(), errno)
                            waitFor(fd, POLLOUT, timeoutMs)
                            val error = alloc<IntVar>()
                            val size = alloc<platform.posix.socklen_tVar>()
                            size.value = sizeOf<IntVar>().convert()
                            getsockopt(fd, SOL_SOCKET, SO_ERROR, error.ptr, size.ptr)
                            if (error.value != 0) throw HttpFailure(strerror(error.value)?.toKString(), error.value)
                        }
                        return@memScoped fd
                    } catch (e: java.io.IOException) {
                        close(fd)
                        if (Thread.currentThread().isInterrupted) throw e
                        failure = e
                    }
                }
            } finally {
                freeaddrinfo(found.value)
            }
            throw failure
        }

        /** Waits in short turns, to notice an interrupt. */
        private fun waitFor(fd: Int, what: Int, timeoutMs: Int) = memScoped {
            val one = alloc<pollfd>()
            var left = timeoutMs
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedIOException("interrupted")
                one.fd = fd
                one.events = what.toShort()
                one.revents = 0
                if (poll(one.ptr, 1u, TURN_MS) != 0) return@memScoped
                left -= TURN_MS
                if (left <= 0) throw SocketTimeoutException("The server said nothing for ${timeoutMs / 1000} s")
            }
        }

        private const val TURN_MS = 100
    }

    private fun sendAll(bytes: ByteArray, timeoutMs: Int) {
        var at = 0
        while (at < bytes.size) {
            val n = bytes.usePinned { send(socket, it.addressOf(at), (bytes.size - at).convert(), 0) }.toInt()
            if (n > 0) at += n
            else if (errno == EAGAIN) waitFor(socket, POLLOUT, timeoutMs)
            else if (errno != EINTR) throw HttpFailure(strerror(errno)?.toKString(), errno)
        }
    }
}
