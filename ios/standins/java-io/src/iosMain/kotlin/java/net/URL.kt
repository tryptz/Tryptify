package java.net

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.Serializable

class MalformedURLException(message: String? = null) : IOException(message)
open class SocketException(message: String? = null) : IOException(message)
class ConnectException(message: String? = null) : SocketException(message)
class NoRouteToHostException(message: String? = null) : SocketException(message)
class BindException(message: String? = null) : SocketException(message)
class SocketTimeoutException(message: String? = null) : java.io.InterruptedIOException(message)
class UnknownHostException(message: String? = null) : IOException(message)
class ProtocolException(message: String? = null) : IOException(message)
class UnknownServiceException(message: String? = null) : IOException(message)

/** Split, not checked: a URL takes nearly any text after "http:", as the JDK's does. */
class URL private constructor(private val parts: Parts) : Serializable {
    private class Parts(
        val protocol: String, val authority: String?, val userInfo: String?, val host: String, val port: Int,
        val path: String, val query: String?, val ref: String?,
    )

    constructor(spec: String) : this(split(null, spec))
    constructor(context: URL?, spec: String) : this(split(context?.parts, spec))
    constructor(protocol: String, host: String, file: String) : this(protocol, host, -1, file)
    constructor(protocol: String, host: String, port: Int, file: String) : this(
        split(null, "$protocol://" + (if (':' in host && !host.startsWith("[")) "[$host]" else host) + (if (port >= 0) ":$port" else "") + file),
    )

    val protocol: String get() = parts.protocol
    val authority: String? get() = parts.authority
    val userInfo: String? get() = parts.userInfo
    val host: String get() = parts.host
    val port: Int get() = parts.port
    val defaultPort: Int get() = when (protocol) { "http" -> 80; "https" -> 443; "ftp" -> 21; else -> -1 }
    val path: String get() = parts.path
    val query: String? get() = parts.query
    val file: String get() = if (query == null) path else "$path?$query"
    val ref: String? get() = parts.ref

    fun toExternalForm(): String = buildString {
        append(protocol).append(':')
        authority?.takeIf { it.isNotEmpty() }?.let { append("//").append(it) }
        append(path)
        query?.let { append('?').append(it) }
        ref?.let { append('#').append(it) }
    }

    fun toURI(): URI = URI(toString())

    fun openConnection(): URLConnection = when (protocol) {
        "http", "https" -> HttpURLConnection(this)
        "file" -> FileURLConnection(this)
        else -> throw IOException("no connection for $protocol")
    }
    fun openStream(): InputStream = openConnection().getInputStream()
    fun sameFile(other: URL): Boolean = protocol == other.protocol && file == other.file &&
        host.equals(other.host, ignoreCase = true) && port.or(defaultPort, port) == other.port.or(other.defaultPort, other.port)

    private fun Int.or(default: Int, own: Int) = if (own == -1) default else own

    override fun toString(): String = toExternalForm()
    override fun equals(other: Any?): Boolean = other is URL && sameFile(other) && ref == other.ref
    override fun hashCode(): Int = protocol.hashCode() + host.lowercase().hashCode() + file.hashCode()

    companion object {
        private val KNOWN = setOf("http", "https", "file", "ftp", "jar")

        private fun split(context: Parts?, given: String): Parts {
            var spec = given.trim { it <= ' ' }
            if (spec.startsWith("url:", ignoreCase = true)) spec = spec.substring(4)
            var protocol: String? = null
            if (!spec.startsWith('#')) {
                val stop = spec.indexOfFirst { it == ':' || it == '/' }
                if (stop >= 0 && spec[stop] == ':') {
                    val name = spec.substring(0, stop)
                    if (name.isNotEmpty() && name[0].isAsciiLetter() && name.all { it.isAsciiLetter() || it in '0'..'9' || it in ".+-" }) {
                        protocol = name.lowercase()
                        spec = spec.substring(stop + 1)
                    }
                }
            }
            val base = context?.takeIf { protocol == null || protocol == it.protocol && !spec.startsWith('/') }
            val scheme = protocol ?: base?.protocol ?: throw MalformedURLException("no protocol: $given")
            if (scheme !in KNOWN) throw MalformedURLException("unknown protocol: $scheme")

            var ref: String? = null
            val hash = spec.indexOf('#')
            if (hash >= 0) { ref = spec.substring(hash + 1); spec = spec.substring(0, hash) }
            // Nothing but a "#part": the same page.
            if (base != null && spec.isEmpty()) {
                return Parts(scheme, base.authority, base.userInfo, base.host, base.port, base.path, base.query, ref ?: base.ref.takeIf { hash < 0 })
            }

            var query: String? = null
            val question = spec.indexOf('?')
            val onlyQuery = question == 0
            if (question >= 0) { query = spec.substring(question + 1); spec = spec.substring(0, question) }

            var authority = base?.authority
            var userInfo = base?.userInfo
            var host = base?.host ?: ""
            var port = base?.port ?: -1
            var path = base?.path ?: ""
            if (spec.startsWith("//")) {
                val end = spec.indexOf('/', 2).let { if (it < 0) spec.length else it }
                authority = spec.substring(2, end)
                spec = spec.substring(end)
                val at = authority.lastIndexOf('@')
                userInfo = if (at >= 0) authority.substring(0, at) else null
                host = authority.substring(at + 1)
                port = -1
                if (host.startsWith('[')) {
                    val close = host.indexOf(']')
                    if (close < 0) throw MalformedURLException("Invalid authority field: $authority")
                    val rest = host.substring(close + 1)
                    host = host.substring(0, close + 1)
                    if (rest.isNotEmpty()) port = portOf(rest.removePrefix(":"), given)
                } else {
                    val colon = host.indexOf(':')
                    if (colon >= 0) { port = portOf(host.substring(colon + 1), given); host = host.substring(0, colon) }
                }
                path = ""
            }
            var relative = false
            path = when {
                spec.startsWith('/') -> spec
                spec.isNotEmpty() -> {
                    relative = path.isNotEmpty()
                    val slash = path.lastIndexOf('/')
                    val folder = if (slash >= 0) path.substring(0, slash + 1) else if (!authority.isNullOrEmpty()) "/" else ""
                    folder + spec
                }
                onlyQuery -> path.substring(0, path.lastIndexOf('/').coerceAtLeast(0)) + "/"
                else -> path
            }
            return Parts(scheme, authority, userInfo, host, port, if (relative) withoutDots(path) else path, query, ref)
        }

        private fun portOf(digits: String, spec: String): Int {
            if (digits.isEmpty()) return -1
            val port = digits.toIntOrNull() ?: throw MalformedURLException("For input string: \"$digits\"")
            if (port < -1) throw MalformedURLException("Invalid port number :$port")
            return port
        }

        /** The JDK's, for an address given as part of another: "/./" and "/x/../" go, and what is left of a ".." at the root stays. */
        private fun withoutDots(given: String): String {
            var file = given
            while (true) {
                val i = file.indexOf("/./")
                if (i < 0) break
                file = file.substring(0, i) + file.substring(i + 2)
            }
            var i = 0
            while (true) {
                i = file.indexOf("/../", i)
                if (i < 0) break
                val before = if (i > 0) file.lastIndexOf('/', i - 1) else -1
                if (before >= 0 && file.indexOf("/../", before) != before) {
                    file = file.substring(0, before) + file.substring(i + 3)
                    i = 0
                } else {
                    i += 3
                }
            }
            while (file.endsWith("/..")) {
                val end = file.length - 3
                val before = if (end > 0) file.lastIndexOf('/', end - 1) else -1
                if (before < 0) break
                file = file.substring(0, before + 1)
            }
            if (file.startsWith("./") && file.length > 2) file = file.substring(2)
            if (file.endsWith("/.")) file = file.dropLast(1)
            return file
        }

        private fun Char.isAsciiLetter() = this in 'a'..'z' || this in 'A'..'Z'
    }
}

private class FileURLConnection(url: URL) : URLConnection(url) {
    private val file = File(URLDecoder.decode(url.path.replace("+", "%2B")))
    override fun connect() {}
    override fun getInputStream(): InputStream = java.io.FileInputStream(file)
    override fun getHeaderField(name: String?): String? = null
    override val headerFields: Map<String?, List<String>> get() = emptyMap()
    override val contentLengthLong: Long get() = if (file.isFile) file.length() else -1L
}
