package java.nio.charset

// The charsets that need no table: pure Kotlin, so a test on any machine holds them.

internal class Latin1Charset(name: String, aliases: Set<String>, private val highest: Int) : Charset(name, aliases) {
    override fun decode(bytes: ByteArray, from: Int, to: Int, end: Boolean, out: StringBuilder, onError: OnError): Int {
        for (i in from until to) {
            val b = bytes[i].toInt() and 0xFF
            if (b <= highest) out.append(b.toChar()) else onError.malformed(out, 1)
        }
        return to
    }

    override fun bytesOf(text: String): ByteArray {
        var i = 0
        var n = 0
        val out = ByteArray(text.length)
        while (i < text.length) {
            val c = text[i++]
            // A pair is one character this charset lacks, so one "?".
            if (c.isHighSurrogate() && i < text.length && text[i].isLowSurrogate()) i++
            out[n++] = if (c.code <= highest) c.code.toByte() else '?'.code.toByte()
        }
        return if (n == out.size) out else out.copyOf(n)
    }
}

internal class Utf8Charset : Charset("UTF-8", setOf("UTF8", "unicode-1-1-utf-8")) {
    override fun string(bytes: ByteArray, offset: Int, length: Int): String {
        // The runtime's own decoder is much the faster, and right for text that is right.
        try {
            return bytes.decodeToString(offset, offset + length, throwOnInvalidSequence = true)
        } catch (_: kotlin.text.CharacterCodingException) {
            return super.string(bytes, offset, length)
        }
    }

    override fun decode(bytes: ByteArray, from: Int, to: Int, end: Boolean, out: StringBuilder, onError: OnError): Int {
        var i = from
        while (i < to) {
            val b0 = bytes[i].toInt() and 0xFF
            if (b0 < 0x80) {
                out.append(b0.toChar())
                i++
                continue
            }
            val need: Int
            var low = 0x80
            var high = 0xBF
            var cp: Int
            when (b0) {
                in 0xC2..0xDF -> { need = 1; cp = b0 and 0x1F }
                in 0xE0..0xEF -> {
                    need = 2; cp = b0 and 0x0F
                    if (b0 == 0xE0) low = 0xA0
                    if (b0 == 0xED) high = 0x9F
                }
                in 0xF0..0xF4 -> {
                    need = 3; cp = b0 and 0x07
                    if (b0 == 0xF0) low = 0x90
                    if (b0 == 0xF4) high = 0x8F
                }
                else -> { onError.malformed(out, 1); i++; continue }
            }
            var good = 0
            var bad = false
            while (good < need && i + 1 + good < to) {
                val b = bytes[i + 1 + good].toInt() and 0xFF
                if (b < low || b > high) { bad = true; break }
                cp = (cp shl 6) or (b and 0x3F)
                low = 0x80
                high = 0xBF
                good++
            }
            if (good == need) {
                if (cp < 0x10000) {
                    out.append(cp.toChar())
                } else {
                    out.append((0xD7C0 + (cp ushr 10)).toChar()).append((0xDC00 or (cp and 0x3FF)).toChar())
                }
                i += 1 + need
            } else {
                if (!bad && !end) return i
                onError.malformed(out, 1 + good)
                i += 1 + good
            }
        }
        return i
    }

    override fun bytesOf(text: String): ByteArray = if (loneSurrogateIn(text)) encodeLoose(text) else text.encodeToByteArray()

    private fun loneSurrogateIn(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            if (!c.isSurrogate()) continue
            if (c.isLowSurrogate() || i >= text.length || !text[i].isLowSurrogate()) return true
            i++
        }
        return false
    }

    /** Java writes "?" for half a pair where Kotlin/Native writes U+FFFD. */
    private fun encodeLoose(text: String): ByteArray {
        val whole = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i++]
            when {
                !c.isSurrogate() -> whole.append(c)
                c.isHighSurrogate() && i < text.length && text[i].isLowSurrogate() -> whole.append(c).append(text[i++])
                else -> whole.append('?')
            }
        }
        return whole.toString().encodeToByteArray()
    }
}

/** [order]: 1 big endian, -1 little endian, 0 by the mark at the start (big endian without one). */
internal class Utf16Charset(name: String, aliases: Set<String>, private val order: Int) : Charset(name, aliases) {
    override fun string(bytes: ByteArray, offset: Int, length: Int): String {
        val out = StringBuilder(length / 2)
        decode(bytes, offset, offset + length, true, out, OnError.REPLACE)
        return out.toString()
    }

    override fun decode(bytes: ByteArray, from: Int, to: Int, end: Boolean, out: StringBuilder, onError: OnError): Int {
        var i = from
        var big = order >= 0
        // Only at the very start of the text; a reader fed in pieces asks with its first piece.
        if (order == 0 && out.isEmpty() && to - i >= 2) {
            val mark = unit(bytes, i, true)
            if (mark == 0xFEFF || mark == 0xFFFE) { big = mark == 0xFEFF; i += 2 }
        }
        while (to - i >= 2) {
            val c = unit(bytes, i, big)
            if (c !in 0xD800..0xDFFF) {
                out.append(c.toChar())
                i += 2
                continue
            }
            if (c >= 0xDC00) { onError.malformed(out, 2); i += 2; continue }
            if (to - i < 4) {
                if (!end) return i
                onError.malformed(out, to - i)
                return to
            }
            val low = unit(bytes, i + 2, big)
            if (low in 0xDC00..0xDFFF) {
                out.append(c.toChar()).append(low.toChar())
                i += 4
            } else {
                // The JDK takes the two for one bad character.
                onError.malformed(out, 4)
                i += 4
            }
        }
        if (i < to && end) { onError.malformed(out, 1); return to }
        return i
    }

    private fun unit(b: ByteArray, i: Int, big: Boolean): Int {
        val x = b[i].toInt() and 0xFF
        val y = b[i + 1].toInt() and 0xFF
        return if (big) (x shl 8) or y else (y shl 8) or x
    }

    override fun bytesOf(text: String): ByteArray {
        val mark = if (order == 0 && text.isNotEmpty()) 2 else 0
        val out = ByteArray(mark + text.length * 2)
        if (mark > 0) { out[0] = 0xFE.toByte(); out[1] = 0xFF.toByte() }
        for (i in text.indices) {
            val c = text[i]
            val lone = c.isSurrogate() && !(
                c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() ||
                    c.isLowSurrogate() && i > 0 && text[i - 1].isHighSurrogate()
                )
            val v = if (lone) 0xFFFD else c.code
            val at = mark + i * 2
            out[at + if (order >= 0) 0 else 1] = (v ushr 8).toByte()
            out[at + if (order >= 0) 1 else 0] = v.toByte()
        }
        return out
    }
}
