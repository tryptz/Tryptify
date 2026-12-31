package java.net

import java.io.InputStream
import java.io.OutputStream

abstract class URLConnection protected constructor(url: URL) {
    /** Where the answer came from: another address than was asked for once a redirect was followed. */
    var url: URL = url
        protected set

    var connectTimeout: Int = 0
        set(value) { require(value >= 0) { "timeouts can't be negative" }; field = value }
    var readTimeout: Int = 0
        set(value) { require(value >= 0) { "timeouts can't be negative" }; field = value }
    var doInput: Boolean = true
    var doOutput: Boolean = false

    /** Taken and not used: nothing is kept between requests, as on Android without a response cache. */
    var useCaches: Boolean = true
    var ifModifiedSince: Long = 0

    protected var connected = false
    protected val asked = LinkedHashMap<String, String>()

    fun getURL(): URL = url

    private fun nameOf(key: String): String = asked.keys.firstOrNull { it.equals(key, ignoreCase = true) } ?: key
    private fun open() = check(!connected) { "Already connected" }
    fun setRequestProperty(key: String, value: String?) {
        open()
        if (value == null) asked.remove(nameOf(key)) else asked[nameOf(key)] = value
    }
    fun addRequestProperty(key: String, value: String) {
        open()
        val name = nameOf(key)
        asked[name] = asked[name]?.let { "$it, $value" } ?: value
    }
    fun getRequestProperty(key: String): String? = asked[nameOf(key)]
    val requestProperties: Map<String, List<String>> get() = asked.mapValues { listOf(it.value) }

    abstract fun connect()
    abstract fun getInputStream(): InputStream
    val inputStream: InputStream get() = getInputStream()
    open fun getOutputStream(): OutputStream = throw UnknownServiceException("protocol doesn't support output")
    val outputStream: OutputStream get() = getOutputStream()

    /** The answer's header, by a name in any case; null when it has none or when there was no answer. */
    abstract fun getHeaderField(name: String?): String?
    abstract val headerFields: Map<String?, List<String>>
    fun getHeaderFieldLong(name: String, default: Long): Long = getHeaderField(name)?.trim()?.toLongOrNull() ?: default
    fun getHeaderFieldInt(name: String, default: Int): Int = getHeaderField(name)?.trim()?.toIntOrNull() ?: default
    fun getHeaderFieldDate(name: String, default: Long): Long = try {
        getHeaderField(name)?.let {
            java.time.ZonedDateTime.parse(it.trim(), java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
        } ?: default
    } catch (_: java.time.DateTimeException) {
        default
    }

    /** -1 when the answer does not say, or was packed and is unpacked as it is read. */
    open val contentLengthLong: Long get() = getHeaderFieldLong("Content-Length", -1)
    val contentLength: Int get() = contentLengthLong.let { if (it > Int.MAX_VALUE) -1 else it.toInt() }
    val contentType: String? get() = getHeaderField("Content-Type")
    val contentEncoding: String? get() = getHeaderField("Content-Encoding")
    val lastModified: Long get() = getHeaderFieldDate("Last-Modified", 0)
    val date: Long get() = getHeaderFieldDate("Date", 0)

    override fun toString(): String = "${this::class.simpleName}:$url"

    companion object {
        /** By the end of the name, for the few a listener's own files have. */
        fun guessContentTypeFromName(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "m4a", "mp4" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/x-wav"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "zip" -> "application/zip"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "txt" -> "text/plain"
            "html", "htm" -> "text/html"
            else -> null
        }
    }
}
