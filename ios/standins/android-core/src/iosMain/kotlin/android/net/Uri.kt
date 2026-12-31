package android.net

import android.os.Parcelable
import java.io.File

/**
 * Android's Uri, to the letter: where a part starts and ends, what is encoded
 * and how a broken escape is read. A link is kept as its text and cut up on
 * demand, as Android's StringUri does.
 */
class Uri private constructor(private val text: String) : Parcelable, Comparable<Uri> {

    private val schemeEnd: Int = text.indexOf(':')
    private val fragmentStart: Int = text.indexOf('#', if (schemeEnd < 0) 0 else schemeEnd)

    val isHierarchical: Boolean
        get() = schemeEnd < 0 || (schemeEnd + 1 < text.length && text[schemeEnd + 1] == '/')
    val isOpaque: Boolean get() = !isHierarchical
    val isRelative: Boolean get() = schemeEnd < 0
    val isAbsolute: Boolean get() = !isRelative

    val scheme: String? get() = if (schemeEnd < 0) null else text.substring(0, schemeEnd)

    val encodedSchemeSpecificPart: String
        get() = text.substring(schemeEnd + 1, if (fragmentStart < 0) text.length else fragmentStart)
    val schemeSpecificPart: String get() = decode(encodedSchemeSpecificPart)

    val encodedAuthority: String?
        get() {
            if (!hasAuthority()) return null
            val start = schemeEnd + 3
            var end = start
            while (end < text.length && text[end] !in "/\\?#") end++
            return text.substring(start, end)
        }
    val authority: String? get() = encodedAuthority?.let { decode(it) }

    private fun hasAuthority() =
        text.length > schemeEnd + 2 && text[schemeEnd + 1] == '/' && text[schemeEnd + 2] == '/'

    val encodedUserInfo: String?
        get() {
            val authority = encodedAuthority ?: return null
            val end = authority.lastIndexOf('@')
            return if (end < 0) null else authority.substring(0, end)
        }
    val userInfo: String? get() = encodedUserInfo?.let { decode(it) }

    val host: String?
        get() {
            val authority = encodedAuthority ?: return null
            val start = authority.lastIndexOf('@') + 1
            val end = portSeparator(authority)
            return decode(authority.substring(start, if (end < 0) authority.length else end))
        }

    val port: Int
        get() {
            val authority = encodedAuthority ?: return -1
            val at = portSeparator(authority)
            return if (at < 0) -1 else authority.substring(at + 1).toIntOrNull() ?: -1
        }

    /** From the end, over digits, to a colon: an IPv6 host has colons of its own. */
    private fun portSeparator(authority: String): Int {
        for (i in authority.indices.reversed()) {
            val c = authority[i]
            if (c == ':') return i
            if (c !in '0'..'9') return -1
        }
        return -1
    }

    val encodedPath: String?
        get() {
            if (schemeEnd >= 0 && (schemeEnd + 1 == text.length || text[schemeEnd + 1] != '/')) return null
            var start = schemeEnd + 1
            if (hasAuthority()) {
                start = schemeEnd + 3
                while (start < text.length) {
                    when (text[start]) {
                        '?', '#' -> return ""
                        '/', '\\' -> break
                    }
                    start++
                }
            }
            var end = start
            while (end < text.length && text[end] != '?' && text[end] != '#') end++
            return text.substring(start, end)
        }
    val path: String? get() = encodedPath?.let { decode(it) }

    val pathSegments: List<String> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        encodedPath.orEmpty().split('/').filter { it.isNotEmpty() }.map { decode(it) }
    }
    val lastPathSegment: String? get() = pathSegments.lastOrNull()

    val encodedQuery: String?
        get() {
            val at = text.indexOf('?', if (schemeEnd < 0) 0 else schemeEnd)
            if (at < 0) return null
            if (fragmentStart < 0) return text.substring(at + 1)
            return if (fragmentStart < at) null else text.substring(at + 1, fragmentStart)
        }
    val query: String? get() = encodedQuery?.let { decode(it) }

    val encodedFragment: String? get() = if (fragmentStart < 0) null else text.substring(fragmentStart + 1)
    val fragment: String? get() = encodedFragment?.let { decode(it) }

    fun getQueryParameter(key: String): String? {
        requireHierarchical()
        val query = encodedQuery ?: return null
        val wanted = encode(key)
        eachParameter(query) { name, value ->
            // As Android: '+' is a space in a value, and nowhere else.
            if (name == wanted) return if (value == null) "" else decodeText(value, plusIsSpace = true)
        }
        return null
    }

    fun getQueryParameters(key: String): List<String> {
        requireHierarchical()
        val query = encodedQuery ?: return emptyList()
        val wanted = encode(key)
        val values = ArrayList<String>()
        eachParameter(query) { name, value -> if (name == wanted) values += value?.let { decode(it) } ?: "" }
        return values
    }

    fun getBooleanQueryParameter(key: String, defaultValue: Boolean): Boolean {
        val flag = getQueryParameter(key)?.lowercase() ?: return defaultValue
        return flag != "false" && flag != "0"
    }

    val queryParameterNames: Set<String>
        get() {
            requireHierarchical()
            val query = encodedQuery ?: return emptySet()
            val names = LinkedHashSet<String>()
            eachParameter(query) { name, _ -> names += decode(name) }
            return names
        }

    private inline fun eachParameter(query: String, each: (name: String, value: String?) -> Unit) {
        if (query.isEmpty()) return
        var start = 0
        while (start <= query.length) {
            val next = query.indexOf('&', start)
            val end = if (next < 0) query.length else next
            var separator = query.indexOf('=', start)
            if (separator < 0 || separator > end) separator = end
            each(query.substring(start, separator), if (separator == end) null else query.substring(separator + 1, end))
            if (next < 0) break
            start = next + 1
        }
    }

    private fun requireHierarchical() {
        if (isOpaque) throw UnsupportedOperationException("This isn't a hierarchical URI.")
    }

    fun buildUpon(): Builder {
        val builder = Builder()
        builder.scheme = scheme
        if (isHierarchical) {
            builder.authority = encodedAuthority
            builder.path = encodedPath
            builder.query = encodedQuery
        } else {
            builder.opaque = encodedSchemeSpecificPart
        }
        builder.fragment = encodedFragment
        return builder
    }

    fun normalizeScheme(): Uri {
        val scheme = scheme ?: return this
        val lower = scheme.lowercase()
        return if (scheme == lower) this else buildUpon().scheme(lower).build()
    }

    override fun toString(): String = text
    override fun equals(other: Any?): Boolean = other is Uri && other.text == text
    override fun hashCode(): Int = text.hashCode()
    override fun compareTo(other: Uri): Int = text.compareTo(other.text)

    class Builder {
        internal var scheme: String? = null
        internal var opaque: String? = null
        internal var authority: String? = null
        internal var path: String? = null
        internal var query: String? = null
        internal var fragment: String? = null

        fun scheme(scheme: String?) = apply { this.scheme = scheme }
        fun opaquePart(opaquePart: String?) = apply { opaque = opaquePart?.let { encode(it) } }
        fun encodedOpaquePart(opaquePart: String?) = apply { opaque = opaquePart }
        fun authority(authority: String?) = apply { opaque = null; this.authority = authority?.let { encode(it) } }
        fun encodedAuthority(authority: String?) = apply { opaque = null; this.authority = authority }
        fun path(path: String?) = apply { opaque = null; this.path = path?.let { encode(it, "/") } }
        fun encodedPath(path: String?) = apply { opaque = null; this.path = path }
        fun appendPath(newSegment: String) = appendEncodedPath(encode(newSegment))

        fun appendEncodedPath(newSegment: String) = apply {
            opaque = null
            val old = path
            path = when {
                old.isNullOrEmpty() -> if (newSegment.startsWith("/") || newSegment.isEmpty()) newSegment else "/$newSegment"
                newSegment.isEmpty() -> if (old.endsWith("/")) old else "$old/"
                old.endsWith("/") -> if (newSegment.startsWith("/")) old + newSegment.substring(1) else old + newSegment
                newSegment.startsWith("/") -> old + newSegment
                else -> "$old/$newSegment"
            }
        }

        fun query(query: String?) = apply { opaque = null; this.query = query?.let { encode(it) } }
        fun encodedQuery(query: String?) = apply { opaque = null; this.query = query }
        fun fragment(fragment: String?) = apply { this.fragment = fragment?.let { encode(it) } }
        fun encodedFragment(fragment: String?) = apply { this.fragment = fragment }
        fun clearQuery() = encodedQuery(null)

        fun appendQueryParameter(key: String, value: String?) = apply {
            opaque = null
            val parameter = encode(key) + "=" + encode(value ?: "null")
            query = query?.takeIf { it.isNotEmpty() }?.let { "$it&$parameter" } ?: parameter
        }

        fun build(): Uri {
            val out = StringBuilder()
            scheme?.let { out.append(it).append(':') }
            val opaque = opaque
            if (opaque != null) {
                if (scheme == null) throw UnsupportedOperationException("An opaque URI must have a scheme.")
                out.append(opaque)
            } else {
                authority?.let { out.append("//").append(it) }
                var path = path
                // A link with a scheme or a host has an absolute path.
                if (!path.isNullOrEmpty() && (scheme != null || !authority.isNullOrEmpty()) && !path.startsWith("/")) {
                    path = "/$path"
                }
                path?.let { out.append(it) }
                query?.let { out.append('?').append(it) }
            }
            fragment?.takeIf { it.isNotEmpty() }?.let { out.append('#').append(it) }
            return Uri(out.toString())
        }

        override fun toString(): String = build().toString()
    }

    companion object {
        val EMPTY: Uri = Uri("")

        fun parse(uriString: String): Uri = Uri(uriString)

        fun fromFile(file: File): Uri = Uri("file://" + encode(file.absolutePath, "/"))

        fun fromParts(scheme: String, ssp: String, fragment: String?): Uri =
            Uri(scheme + ":" + encode(ssp) + if (fragment.isNullOrEmpty()) "" else "#" + encode(fragment))

        fun withAppendedPath(baseUri: Uri, pathSegment: String): Uri =
            baseUri.buildUpon().appendEncodedPath(pathSegment).build()

        fun encode(s: String?): String = encode(s, null)

        fun encode(s: String?, allow: String?): String {
            if (s == null) return "null"
            if (s.all { isPlain(it, allow) }) return s
            val out = StringBuilder(s.length + 16)
            var i = 0
            while (i < s.length) {
                if (isPlain(s[i], allow)) {
                    out.append(s[i++])
                    continue
                }
                val start = i
                while (i < s.length && !isPlain(s[i], allow)) i++
                for (byte in s.substring(start, i).encodeToByteArray()) {
                    val b = byte.toInt() and 0xFF
                    out.append('%').append(HEX[b shr 4]).append(HEX[b and 15])
                }
            }
            return out.toString()
        }

        fun decode(s: String?): String = if (s == null) "null" else decodeText(s, plusIsSpace = false)

        private const val HEX = "0123456789ABCDEF"

        private fun isPlain(c: Char, allow: String?): Boolean =
            c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "_-!.~'()*" || (allow != null && c in allow)

        private fun digit(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }

        /** A broken escape becomes the replacement character, never an error. */
        private fun decodeText(s: String, plusIsSpace: Boolean): String {
            if ('%' !in s && !(plusIsSpace && '+' in s)) return s
            val out = StringBuilder(s.length)
            val bytes = ByteArray(s.length)
            var count = 0
            fun flush() {
                if (count > 0) out.append(bytes.decodeToString(0, count))
                count = 0
            }
            var i = 0
            while (i < s.length) {
                val c = s[i++]
                when {
                    c == '%' -> {
                        var value = 0
                        var good = true
                        for (n in 0 until 2) {
                            val d = if (i < s.length) digit(s[i]) else -1
                            if (d < 0) {
                                // The character that broke it is dropped too, as Android's UriCodec does.
                                if (i < s.length) i++
                                good = false
                                break
                            }
                            value = value * 16 + d
                            i++
                        }
                        if (good) bytes[count++] = value.toByte() else { flush(); out.append('\uFFFD') }
                    }
                    c == '+' && plusIsSpace -> { flush(); out.append(' ') }
                    else -> { flush(); out.append(c) }
                }
            }
            flush()
            return out.toString()
        }
    }
}
