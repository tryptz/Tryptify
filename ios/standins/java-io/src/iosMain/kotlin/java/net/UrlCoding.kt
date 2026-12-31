package java.net

import java.io.UnsupportedEncodingException
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

private fun named(name: String): Charset = try {
    Charset.forName(name)
} catch (_: IllegalArgumentException) {
    throw UnsupportedEncodingException(name)
}

/** application/x-www-form-urlencoded: a space is "+", and only letters, digits and ".-*_" stay. */
object URLEncoder {
    fun encode(s: String): String = encode(s, StandardCharsets.UTF_8)
    fun encode(s: String, enc: String): String = encode(s, named(enc))
    fun encode(s: String, charset: Charset): String {
        val out = StringBuilder(s.length + 16)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (stays(c)) { out.append(c); i++; continue }
            if (c == ' ') { out.append('+'); i++; continue }
            // A run is encoded as one, so a pair is not cut in two.
            var end = i
            while (end < s.length && !stays(s[end]) && s[end] != ' ') end++
            for (b in charset.bytesOf(s.substring(i, end))) {
                val v = b.toInt() and 0xFF
                out.append('%').append("0123456789ABCDEF"[v shr 4]).append("0123456789ABCDEF"[v and 15])
            }
            i = end
        }
        return out.toString()
    }

    private fun stays(c: Char) = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '.' || c == '-' || c == '*' || c == '_'
}

object URLDecoder {
    fun decode(s: String): String = decode(s, StandardCharsets.UTF_8)
    fun decode(s: String, enc: String): String {
        if (enc.isEmpty()) throw UnsupportedEncodingException("URLDecoder: empty string enc parameter")
        return decode(s, named(enc))
    }

    /** Throws IllegalArgumentException for a "%" that starts no escape. */
    fun decode(s: String, charset: Charset): String {
        val out = StringBuilder(s.length)
        var i = 0
        var bytes: ByteArray? = null
        while (i < s.length) {
            val c = s[i]
            if (c == '+') { out.append(' '); i++; continue }
            if (c != '%') { out.append(c); i++; continue }
            val b = bytes ?: ByteArray((s.length - i) / 3 + 1).also { bytes = it }
            var n = 0
            while (i < s.length && s[i] == '%') {
                if (i + 2 >= s.length) throw IllegalArgumentException("URLDecoder: Incomplete trailing escape (%) pattern")
                val high = s[i + 1].digitToIntOrNull(16)
                val low = s[i + 2].digitToIntOrNull(16)
                if (high == null || low == null) {
                    throw IllegalArgumentException("URLDecoder: Illegal hex characters in escape (%) pattern - \"${s.substring(i + 1, i + 3)}\"")
                }
                b[n++] = (high * 16 + low).toByte()
                i += 3
            }
            out.append(charset.string(b, 0, n))
        }
        return out.toString()
    }
}
