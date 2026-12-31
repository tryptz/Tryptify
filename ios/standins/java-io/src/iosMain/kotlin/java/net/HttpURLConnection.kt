package java.net

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * One request over iOS's NSURLSession, asked and answered in turn: the caller
 * waits, so never on the main thread, where it is an error as on Android. The
 * body is given as it arrives ([HttpExchange]).
 *
 * As Android's: redirects are followed only within http or within https; 400
 * and above throws from [inputStream] and is read from [errorStream]; a body
 * packed on the way is unpacked, and its length is then unknown.
 */
open class HttpURLConnection internal constructor(url: URL) : URLConnection(url) {
    var instanceFollowRedirects: Boolean = followRedirects
    var requestMethod: String = "GET"
        set(value) {
            check(!connected) { "Can't reset method: already connected" }
            if (value !in METHODS) throw ProtocolException("Expected one of $METHODS but was $value")
            field = value
        }

    private var body: ByteArrayOutputStream? = null
    private var exchange: HttpExchange? = null
    private var answer: HttpAnswer? = null
    private var failure: IOException? = null
    private var stream: InputStream? = null

    fun setChunkedStreamingMode(chunkLength: Int) {}
    fun setFixedLengthStreamingMode(contentLength: Int) {}
    fun setFixedLengthStreamingMode(contentLength: Long) {}
    fun usingProxy(): Boolean = false

    /** Nothing is sent before the answer is asked for: until then a body may still be written. */
    override fun connect() { if (!doOutput || body != null) answer() }

    override fun getOutputStream(): OutputStream {
        if (!doOutput) throw ProtocolException("cannot write to a URLConnection if doOutput=false - call setDoOutput(true)")
        if (answer != null) throw ProtocolException("cannot write request body after response has been read")
        if (requestMethod == "GET") requestMethod = "POST"
        return body ?: ByteArrayOutputStream().also { body = it }
    }

    private fun answer(): HttpAnswer {
        answer?.let { return it }
        failure?.let { throw it }
        val made = HttpExchange(
            address = url.toString().substringBefore('#'),
            method = requestMethod,
            headers = asked.toMap(),
            body = body?.toByteArray(),
            followRedirects = instanceFollowRedirects,
            // iOS tells of no moment when the connection was made, so the two waits are one.
            answerTimeout = if (connectTimeout == 0 || readTimeout == 0) 0L else connectTimeout.toLong() + readTimeout,
            readTimeout = readTimeout.toLong(),
        )
        exchange = made
        connected = true
        try {
            val got = made.answer()
            answer = got
            got.address?.let { address -> if (address != url.toString()) runCatching { url = URL(address) } }
            return got
        } catch (e: IOException) {
            failure = e
            throw e
        }
    }

    val responseCode: Int get() = answer().code
    val responseMessage: String? get() = REASONS[answer().code]

    private fun body(): InputStream = stream ?: (if (requestMethod == "HEAD") {
        ByteArrayInputStream(ByteArray(0))
    } else {
        exchange!!.body()
    }).also { stream = it }

    override fun getInputStream(): InputStream {
        val got = answer()
        if (got.code >= 400) throw FileNotFoundException(url.toString())
        return body()
    }

    /** The page that came with an error, or null when there was none. */
    val errorStream: InputStream?
        get() = answer?.let { if (it.code >= 400) body() else null }

    override fun getHeaderField(name: String?): String? {
        val got = try { answer() } catch (_: IOException) { return null }
        if (name == null) return "HTTP/1.1 ${got.code} ${REASONS[got.code].orEmpty()}".trim()
        return got.headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
    }
    fun getHeaderFieldKey(n: Int): String? = if (n == 0) null else runCatching { answer() }.getOrNull()?.headers?.keys?.elementAtOrNull(n - 1)
    fun getHeaderField(n: Int): String? =
        if (n == 0) getHeaderField(null) else runCatching { answer() }.getOrNull()?.headers?.values?.elementAtOrNull(n - 1)
    override val headerFields: Map<String?, List<String>>
        get() {
            val got = try { answer() } catch (_: IOException) { return emptyMap() }
            return buildMap {
                put(null, listOf(getHeaderField(null).orEmpty()))
                got.headers.forEach { (k, v) -> put(k, listOf(v)) }
            }
        }

    /** Ends it, and any read of its body that waits in another thread. */
    fun disconnect() { exchange?.cancel() }

    companion object {
        var followRedirects: Boolean = true
        fun setFollowRedirects(set: Boolean) { followRedirects = set }
        fun getFollowRedirects(): Boolean = followRedirects

        private val METHODS = listOf("OPTIONS", "GET", "HEAD", "POST", "PUT", "DELETE", "TRACE", "PATCH")

        const val HTTP_OK = 200
        const val HTTP_CREATED = 201
        const val HTTP_ACCEPTED = 202
        const val HTTP_NO_CONTENT = 204
        const val HTTP_PARTIAL = 206
        const val HTTP_MULT_CHOICE = 300
        const val HTTP_MOVED_PERM = 301
        const val HTTP_MOVED_TEMP = 302
        const val HTTP_SEE_OTHER = 303
        const val HTTP_NOT_MODIFIED = 304
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_PAYMENT_REQUIRED = 402
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_BAD_METHOD = 405
        const val HTTP_CLIENT_TIMEOUT = 408
        const val HTTP_CONFLICT = 409
        const val HTTP_GONE = 410
        const val HTTP_ENTITY_TOO_LARGE = 413
        const val HTTP_INTERNAL_ERROR = 500
        const val HTTP_BAD_GATEWAY = 502
        const val HTTP_UNAVAILABLE = 503
        const val HTTP_GATEWAY_TIMEOUT = 504

        private val REASONS = mapOf(
            200 to "OK", 201 to "Created", 202 to "Accepted", 204 to "No Content", 206 to "Partial Content",
            300 to "Multiple Choices", 301 to "Moved Permanently", 302 to "Found", 303 to "See Other", 304 to "Not Modified",
            307 to "Temporary Redirect", 308 to "Permanent Redirect", 400 to "Bad Request", 401 to "Unauthorized",
            402 to "Payment Required", 403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed", 408 to "Request Timeout",
            409 to "Conflict", 410 to "Gone", 413 to "Payload Too Large", 416 to "Range Not Satisfiable", 429 to "Too Many Requests",
            500 to "Internal Server Error", 501 to "Not Implemented", 502 to "Bad Gateway", 503 to "Service Unavailable",
            504 to "Gateway Timeout",
        )
    }
}
