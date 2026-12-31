package java.net

import java.io.Serializable

class URISyntaxException(val input: String, val reason: String, val index: Int = -1) : Exception(
    reason + (if (index > -1) " at index $index" else "") + ": " + input,
)

/**
 * RFC 2396 as the JDK reads it, which is not how a browser does: a space or a
 * "|" is an error, and "a_b.com" is an authority with no host.
 */
class URI private constructor(parts: Parts) : Comparable<URI>, Serializable {
    private class Parts(
        val text: String,
        val scheme: String?,
        val specific: String,
        val authority: String?,
        val userInfo: String?,
        val host: String?,
        val port: Int,
        val path: String?,
        val query: String?,
        val fragment: String?,
    )

    private val text = parts.text
    val scheme: String? = parts.scheme
    val rawSchemeSpecificPart: String = parts.specific
    val rawAuthority: String? = parts.authority
    val rawUserInfo: String? = parts.userInfo
    val host: String? = parts.host
    val port: Int = parts.port
    val rawPath: String? = parts.path
    val rawQuery: String? = parts.query
    val rawFragment: String? = parts.fragment

    constructor(str: String) : this(parse(str))

    /** Each part is quoted where it must be, as the JDK's constructors quote. */
    constructor(scheme: String?, host: String?, path: String?, fragment: String?) :
        this(scheme, null, host, -1, path, null, fragment)

    constructor(scheme: String?, authority: String?, path: String?, query: String?, fragment: String?) :
        this(parse(build(scheme, authority?.let { quote(it, AUTHORITY + "[]", escaped = true) }, path, query, fragment)))

    constructor(scheme: String?, userInfo: String?, host: String?, port: Int, path: String?, query: String?, fragment: String?) :
        this(
            parse(
                build(
                    scheme,
                    if (host == null) {
                        if (userInfo != null || port != -1) throw URISyntaxException(path.orEmpty(), "Expected authority")
                        null
                    } else {
                        buildString {
                            userInfo?.let { append(quote(it, USER_INFO)).append('@') }
                            if (':' in host && !host.startsWith('[')) append('[').append(host).append(']') else append(host)
                            if (port != -1) append(':').append(port)
                        }
                    },
                    path, query, fragment,
                ),
            ),
        )

    constructor(scheme: String?, ssp: String, fragment: String?) :
        this(parse(buildString {
            scheme?.let { append(it).append(':') }
            append(quote(ssp, URIC + "[]"))
            fragment?.let { append('#').append(quote(it, "$URIC[]")) }
        }))

    val isAbsolute: Boolean get() = scheme != null
    val isOpaque: Boolean get() = rawPath == null
    val path: String? get() = rawPath?.let { decode(it) }
    val query: String? get() = rawQuery?.let { decode(it) }
    val fragment: String? get() = rawFragment?.let { decode(it) }
    val authority: String? get() = rawAuthority?.let { decode(it, brackets = true) }
    val userInfo: String? get() = rawUserInfo?.let { decode(it) }
    val schemeSpecificPart: String get() = decode(rawSchemeSpecificPart, brackets = true)

    fun normalize(): URI {
        val path = rawPath
        if (path.isNullOrEmpty()) return this
        val plain = normalizePath(path)
        return if (plain == path) this else withParts(scheme, rawAuthority, plain, rawQuery, rawFragment)
    }

    fun resolve(str: String): URI = resolve(create(str))

    /** RFC 2396 section 5.2, as the JDK does it. */
    fun resolve(given: URI): URI {
        if (given.isOpaque || isOpaque) return given
        val givenPath = given.rawPath!!
        if (given.scheme == null && given.rawAuthority == null && givenPath.isEmpty() && given.rawFragment != null && given.rawQuery == null) {
            if (given.rawFragment == rawFragment) return this
            return withParts(scheme, rawAuthority, rawPath, rawQuery, given.rawFragment)
        }
        if (given.scheme != null) return given
        if (given.rawAuthority != null) {
            return withParts(scheme, given.rawAuthority, givenPath, given.rawQuery, given.rawFragment)
        }
        val path = if (givenPath.startsWith('/')) {
            givenPath
        } else {
            val base = rawPath!!
            val slash = base.lastIndexOf('/')
            // What the base ends in gives way. The JDK keeps the last part for an empty path.
            val joined = when {
                givenPath.isEmpty() -> if (slash >= 0) base.substring(0, slash + 1) else ""
                slash >= 0 -> base.substring(0, slash + 1) + givenPath
                rawAuthority != null -> "/$givenPath"
                else -> givenPath
            }
            normalizePath(joined)
        }
        return withParts(scheme, rawAuthority, path, given.rawQuery, given.rawFragment)
    }

    fun relativize(given: URI): URI {
        if (given.isOpaque || isOpaque) return given
        if (!scheme.equals(given.scheme, ignoreCase = true) || rawAuthority != given.rawAuthority) return given
        var base = normalizePath(rawPath!!)
        val other = normalizePath(given.rawPath!!)
        if (base != other) {
            if (!base.endsWith('/')) base += "/"
            if (!other.startsWith(base)) return given
        }
        return withParts(null, null, other.removePrefix(base), given.rawQuery, given.rawFragment)
    }

    fun toURL(): URL {
        if (!isAbsolute) throw IllegalArgumentException("URI is not absolute")
        return URL(text)
    }

    fun toASCIIString(): String = quoteOther(text)

    override fun toString(): String = text
    override fun equals(other: Any?): Boolean = other is URI && (
        text == other.text || scheme.equals(other.scheme, ignoreCase = true) &&
            isOpaque == other.isOpaque &&
            (if (isOpaque) rawSchemeSpecificPart == other.rawSchemeSpecificPart
            else rawPath == other.rawPath && rawQuery == other.rawQuery && sameAuthority(other)) &&
            rawFragment == other.rawFragment
        )

    private fun sameAuthority(other: URI): Boolean =
        if (host != null && other.host != null) {
            rawUserInfo == other.rawUserInfo && host.equals(other.host, ignoreCase = true) && port == other.port
        } else {
            rawAuthority == other.rawAuthority
        }

    override fun hashCode(): Int {
        var h = scheme?.lowercase().hashCode()
        h = 31 * h + rawFragment.hashCode()
        if (isOpaque) return 31 * h + rawSchemeSpecificPart.hashCode()
        h = 31 * h + rawPath.hashCode()
        h = 31 * h + rawQuery.hashCode()
        return 31 * h + (host?.lowercase() ?: rawAuthority).hashCode()
    }

    override fun compareTo(other: URI): Int = text.compareTo(other.text)

    fun getHost(): String? = host
    fun getPath(): String? = path
    fun getScheme(): String? = scheme

    companion object {
        /** [URI] for text known to be one: a fault is an IllegalArgumentException. */
        fun create(str: String): URI = try {
            URI(str)
        } catch (e: URISyntaxException) {
            throw IllegalArgumentException(e.message, e)
        }

        private const val UNRESERVED_MARKS = "_-!.~'()*"
        private const val PCHAR = "$UNRESERVED_MARKS:@&=+$,"
        private const val PATH = "$PCHAR;/"
        private const val URIC = "$UNRESERVED_MARKS;/?:@&=+$,"
        private const val USER_INFO = "$UNRESERVED_MARKS;:&=+$,"
        private const val AUTHORITY = "$UNRESERVED_MARKS$,;:@&=+"

        private fun isAlpha(c: Char) = c in 'a'..'z' || c in 'A'..'Z'
        private fun isDigit(c: Char) = c in '0'..'9'
        private fun isHex(c: Char) = isDigit(c) || c in 'a'..'f' || c in 'A'..'F'

        /** The JDK's "other" characters: any beyond ASCII that is no control and no space. */
        private fun isOther(c: Char) = c.code >= 0x80 && !c.isISOControl() && !c.isSpaceChar()

        private fun Char.isSpaceChar() =
            category == CharCategory.SPACE_SEPARATOR || category == CharCategory.LINE_SEPARATOR || category == CharCategory.PARAGRAPH_SEPARATOR

        private fun check(s: String, from: Int, to: Int, legal: String, what: String, offset: Int = 0, whole: String = s) {
            var i = from
            while (i < to) {
                val c = s[i]
                if (c == '%') {
                    if (i + 2 < to && isHex(s[i + 1]) && isHex(s[i + 2])) { i += 3; continue }
                    throw URISyntaxException(whole, "Malformed escape pair", i + offset)
                }
                if (!isAlpha(c) && !isDigit(c) && c !in legal && !isOther(c)) {
                    throw URISyntaxException(whole, "Illegal character in $what", i + offset)
                }
                i++
            }
        }

        private fun parse(s: String): Parts {
            if (s.isEmpty()) return Parts("", null, "", null, null, null, -1, "", null, null)
            var at = 0
            var scheme: String? = null
            val stop = s.indexOfAny(charArrayOf('/', '?', '#', ':'))
            if (stop >= 0 && s[stop] == ':') {
                if (stop == 0) throw URISyntaxException(s, "Expected scheme name", 0)
                if (!isAlpha(s[0])) throw URISyntaxException(s, "Illegal character in scheme name", 0)
                for (i in 1 until stop) {
                    if (!isAlpha(s[i]) && !isDigit(s[i]) && s[i] !in "+-.") throw URISyntaxException(s, "Illegal character in scheme name", i)
                }
                scheme = s.substring(0, stop)
                at = stop + 1
                if (at == s.length || s[at] == '#') throw URISyntaxException(s, "Expected scheme-specific part", at)
            }
            val hash = s.indexOf('#', at).let { if (it < 0) s.length else it }
            val fragment = if (hash < s.length) {
                check(s, hash + 1, s.length, "$URIC[]", "fragment")
                s.substring(hash + 1)
            } else {
                null
            }
            val specific = s.substring(at, hash)
            if (scheme != null && s[at] != '/') {
                check(s, at, hash, "$URIC[]", "opaque part")
                return Parts(s, scheme, specific, null, null, null, -1, null, null, fragment)
            }
            var authority: String? = null
            var userInfo: String? = null
            var host: String? = null
            var port = -1
            var p = at
            if (s.startsWith("//", at)) {
                p = at + 2
                var end = p
                while (end < hash && s[end] != '/' && s[end] != '?') end++
                if (end > p) {
                    authority = s.substring(p, end)
                    val server = server(s, p, end)
                    if (server != null) {
                        userInfo = server.first
                        host = server.second
                        port = server.third
                    } else {
                        check(s, p, end, AUTHORITY, "authority")
                    }
                } else if (end >= s.length) {
                    throw URISyntaxException(s, "Expected authority", p)
                }
                p = end
            }
            val question = s.indexOf('?', p).let { if (it < 0 || it > hash) hash else it }
            check(s, p, question, PATH, "path")
            val query = if (question < hash) {
                check(s, question + 1, hash, "$URIC[]", "query")
                s.substring(question + 1, hash)
            } else {
                null
            }
            return Parts(s, scheme, specific, authority, userInfo, host, port, s.substring(p, question), query, fragment)
        }

        /** [user@]host[:port], or null when it is some other authority, which has no host. */
        private fun server(s: String, from: Int, to: Int): Triple<String?, String, Int>? {
            var p = from
            var user: String? = null
            val at = s.indexOf('@', from)
            if (at in from until to) {
                try {
                    check(s, from, at, USER_INFO, "user info")
                } catch (e: URISyntaxException) {
                    return null
                }
                user = s.substring(from, at)
                p = at + 1
            }
            val hostStart = p
            val host: String
            if (p < to && s[p] == '[') {
                val close = s.indexOf(']', p)
                if (close !in p until to) throw URISyntaxException(s, "Expected closing bracket for IPv6 address", to)
                val inner = s.substring(p + 1, close).substringBefore('%')
                if (!isIpv6(inner)) throw URISyntaxException(s, "Malformed IPv6 address", p + 1)
                p = close + 1
                host = s.substring(hostStart, p)
            } else {
                while (p < to && s[p] != ':') p++
                host = s.substring(hostStart, p)
                if (!isIpv4(host) && !isHostname(host)) return null
            }
            var port = -1
            if (p < to) {
                if (s[p] != ':') return null
                val digits = s.substring(p + 1, to)
                if (digits.isNotEmpty()) {
                    if (!digits.all(::isDigit)) return null
                    port = digits.toIntOrNull() ?: return null
                }
            }
            return Triple(user, host, port)
        }

        private fun isIpv4(s: String): Boolean {
            val parts = s.split('.')
            return parts.size == 4 && parts.all { it.length in 1..3 && it.all(::isDigit) && it.toInt() <= 255 }
        }

        private fun isIpv6(s: String): Boolean {
            if (!s.all { isHex(it) || it == ':' || it == '.' } || ':' !in s) return false
            val halves = s.split("::")
            if (halves.size > 2) return false
            var words = 0
            for ((h, half) in halves.withIndex()) {
                if (half.isEmpty()) continue
                val groups = half.split(':')
                for ((i, g) in groups.withIndex()) {
                    if (h == halves.lastIndex && i == groups.lastIndex && '.' in g) {
                        if (!isIpv4(g)) return false
                        words += 2
                    } else {
                        if (g.length !in 1..4 || !g.all(::isHex)) return false
                        words++
                    }
                }
            }
            return if (halves.size == 2) words < 8 else words == 8
        }

        /** Labels of letters, digits and inner hyphens; of several, the last starts with a letter. */
        private fun isHostname(s: String): Boolean {
            val name = s.removeSuffix(".")
            if (name.isEmpty()) return false
            val labels = name.split('.')
            for (label in labels) {
                if (label.isEmpty() || !label.all { isAlpha(it) || isDigit(it) || it == '-' }) return false
                if (label.first() == '-' || label.last() == '-') return false
            }
            return labels.size == 1 || isAlpha(labels.last()[0])
        }

        private fun build(scheme: String?, authority: String?, path: String?, query: String?, fragment: String?): String = buildString {
            if (scheme != null) {
                if (!path.isNullOrEmpty() && path[0] != '/') throw URISyntaxException("$scheme:$path", "Relative path in absolute URI")
                append(scheme).append(':')
            }
            if (authority != null) append("//").append(authority)
            path?.let { append(quote(it, PATH)) }
            query?.let { append('?').append(quote(it, "$URIC[]")) }
            fragment?.let { append('#').append(quote(it, "$URIC[]")) }
        }

        private fun withParts(scheme: String?, authority: String?, path: String?, query: String?, fragment: String?): URI =
            URI(
                buildString {
                    scheme?.let { append(it).append(':') }
                    authority?.let { append("//").append(it) }
                    path?.let { append(it) }
                    query?.let { append('?').append(it) }
                    fragment?.let { append('#').append(it) }
                },
            )

        /** What is not [legal] is written as escapes, "%" too: only an authority may hold escapes already. */
        private fun quote(s: String, legal: String, escaped: Boolean = false): String {
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '%' && escaped && i + 2 < s.length && isHex(s[i + 1]) && isHex(s[i + 2]) -> out.append(c)
                    c != '%' && (isAlpha(c) || isDigit(c) || c in legal || isOther(c)) -> out.append(c)
                    else -> c.toString().encodeToByteArray().forEach { appendEscape(out, it) }
                }
                i++
            }
            return out.toString()
        }

        private fun quoteOther(s: String): String {
            if (s.all { it.code < 0x80 }) return s
            val out = StringBuilder(s.length)
            var i = 0
            while (i < s.length) {
                if (s[i].code < 0x80) { out.append(s[i++]); continue }
                var end = i
                while (end < s.length && s[end].code >= 0x80) end++
                java.text.Normalizer.normalize(s.substring(i, end), java.text.Normalizer.Form.NFC)
                    .encodeToByteArray().forEach { appendEscape(out, it) }
                i = end
            }
            return out.toString()
        }

        private fun appendEscape(out: StringBuilder, b: Byte) {
            val v = b.toInt() and 0xFF
            out.append('%').append("0123456789ABCDEF"[v shr 4]).append("0123456789ABCDEF"[v and 15])
        }

        /** With [brackets], what stands in "[]" is left: an address's zone. */
        private fun decode(s: String, brackets: Boolean = false): String {
            if ('%' !in s) return s
            val out = StringBuilder(s.length)
            var i = 0
            var inside = false
            while (i < s.length) {
                if (s[i] == '[') inside = brackets else if (s[i] == ']') inside = false
                if (s[i] != '%' || inside) { out.append(s[i++]); continue }
                val bytes = ArrayList<Byte>()
                while (i < s.length && s[i] == '%') {
                    bytes.add(s.substring(i + 1, i + 3).toInt(16).toByte())
                    i += 3
                }
                out.append(java.nio.charset.StandardCharsets.UTF_8.string(bytes.toByteArray(), 0, bytes.size))
            }
            return out.toString()
        }

        /** Without "." and "x/..", as RFC 2396 says it: a ".." with nothing before it stays. */
        internal fun normalizePath(path: String): String {
            if (path.isEmpty()) return path
            val rooted = path.startsWith('/')
            val out = ArrayList<String>()
            var folder = false
            val named = path.split('/').filter { it.isNotEmpty() }
            for ((i, part) in named.withIndex()) {
                val last = i == named.lastIndex
                folder = false
                when (part) {
                    "." -> if (last) folder = true
                    ".." -> if (out.isNotEmpty() && out.last() != "..") {
                        out.removeAt(out.lastIndex)
                        if (last) folder = true
                    } else {
                        out.add(part)
                    }
                    else -> out.add(part)
                }
            }
            if (path.endsWith('/')) folder = true
            val body = out.joinToString("/")
            // A first part with a ":" would read as a scheme.
            val guard = if (!rooted && out.isNotEmpty() && ':' in out[0] && named.first() != out[0]) "./" else ""
            return (if (rooted) "/" else guard) + body + (if (folder && out.isNotEmpty()) "/" else "")
        }
    }
}
