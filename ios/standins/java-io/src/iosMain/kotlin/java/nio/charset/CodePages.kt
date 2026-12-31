package java.nio.charset

import kotlin.concurrent.Volatile
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreFoundation.CFIndexVar
import platform.CoreFoundation.CFRangeMake
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFStringCreateWithBytes
import platform.CoreFoundation.CFStringCreateWithCharacters
import platform.CoreFoundation.CFStringGetBytes
import platform.CoreFoundation.CFStringGetCharacterAtIndex
import platform.CoreFoundation.CFStringGetLength
import platform.CoreFoundation.CFStringIsEncodingAvailable

/** How many bytes a character of a two-byte code page takes, from its first one or two. */
internal enum class Wide {
    /** One byte always. */
    NONE,
    /** Shift_JIS: half-width kana are one byte above 0x7F. */
    SJIS,
    /** GBK, Big5, EUC-KR and Korean Windows: any lead byte starts a pair. */
    PAIR,
    /** GB18030: a pair, or four bytes when the second is a digit. */
    GB18030,
    /** EUC-JP: a pair, half-width kana after 0x8E, three bytes after 0x8F. */
    EUC_JP,
}

/**
 * A code page older than Unicode, by the tables iOS has (CFString). Each
 * character is asked for once and kept, so a file full of them costs one
 * lookup a character, and which bytes are wrong is known to the byte.
 */
internal class CodePage(name: String, aliases: Set<String>, private val encoding: UInt, private val wide: Wide) :
    Charset(name, aliases) {

    /** Code point + 1 by its bytes, 0 for not asked yet, -1 for none. A race writes the same value twice. */
    private val known = IntArray(if (wide == Wide.NONE) 256 else 65536)

    override fun decode(bytes: ByteArray, from: Int, to: Int, end: Boolean, out: StringBuilder, onError: OnError): Int {
        var i = from
        while (i < to) {
            val b = bytes[i].toInt() and 0xFF
            if (b < 0x80) {
                out.append(b.toChar())
                i++
                continue
            }
            val size = sizeAt(bytes, i, to, b)
            if (size < 0) { onError.malformed(out, 1); i++; continue }
            if (i + size > to) {
                if (!end) return i
                onError.malformed(out, to - i)
                return to
            }
            val cp = lookup(bytes, i, size)
            if (cp >= 0) {
                appendCodePoint(out, cp)
                i += size
            } else if (size > 1 && (bytes[i + 1].toInt() and 0xFF) < 0x40) {
                // The second byte is no trail byte: it is a character of its own.
                onError.malformed(out, 1)
                i++
            } else {
                onError.unmappable(out, size)
                i += size
            }
        }
        return i
    }

    /** The bytes of the character at [i]; -1 for a byte that starts none. More than is left when it is cut. */
    private fun sizeAt(bytes: ByteArray, i: Int, to: Int, b: Int): Int = when (wide) {
        Wide.NONE -> 1
        Wide.SJIS -> when (b) {
            in 0xA1..0xDF -> 1
            0x80, 0xA0, in 0xFD..0xFF -> -1
            else -> 2
        }
        Wide.PAIR -> if (b == 0x80 || b == 0xFF) -1 else 2
        Wide.GB18030 -> when {
            b == 0x80 || b == 0xFF -> -1
            i + 1 < to && (bytes[i + 1].toInt() and 0xFF) in 0x30..0x39 -> 4
            else -> 2
        }
        Wide.EUC_JP -> when (b) {
            0x8E -> 2
            0x8F -> 3
            in 0xA1..0xFE -> 2
            else -> -1
        }
    }

    private fun lookup(bytes: ByteArray, at: Int, size: Int): Int {
        if (size > 2) return ask(bytes, at, size)
        val b = bytes[at].toInt() and 0xFF
        val key = if (size == 1) b else (b shl 8) or (bytes[at + 1].toInt() and 0xFF)
        val kept = known[key]
        if (kept != 0) return if (kept < 0) -1 else kept - 1
        val cp = ask(bytes, at, size)
        known[key] = if (cp < 0) -1 else cp + 1
        return cp
    }

    private fun ask(bytes: ByteArray, at: Int, size: Int): Int = bytes.usePinned { pinned ->
        val text = CFStringCreateWithBytes(null, pinned.addressOf(at).reinterpret(), size.convert(), encoding, false)
            ?: return@usePinned oneByteControl(bytes, at, size)
        try {
            val length = CFStringGetLength(text).toInt()
            if (length == 0) return@usePinned oneByteControl(bytes, at, size)
            val first = CFStringGetCharacterAtIndex(text, 0.convert()).toInt()
            when {
                first == 0xFFFD -> -1
                length > 1 && first in 0xD800..0xDBFF ->
                    0x10000 + ((first - 0xD800) shl 10) + (CFStringGetCharacterAtIndex(text, 1.convert()).toInt() - 0xDC00)
                else -> first
            }
        } finally {
            CFRelease(text)
        }
    }

    /** A Windows page's unused bytes 0x80 to 0x9F are the control characters of the same number, as Android reads them. */
    private fun oneByteControl(bytes: ByteArray, at: Int, size: Int): Int {
        val b = bytes[at].toInt() and 0xFF
        return if (size == 1 && wide == Wide.NONE && b in 0x80..0x9F) b else -1
    }

    override fun bytesOf(text: String): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        val chars = text.toCharArray()
        return chars.usePinned { pinned ->
            val cf = CFStringCreateWithCharacters(null, pinned.addressOf(0).reinterpret(), chars.size.convert())
                ?: return@usePinned ByteArray(chars.size) { '?'.code.toByte() }
            try {
                memScoped {
                    val used = alloc<CFIndexVar>()
                    val out = ByteArray(chars.size * 4)
                    out.usePinned { to ->
                        CFStringGetBytes(
                            cf, CFRangeMake(0.convert(), chars.size.convert()), encoding, '?'.code.convert(), false,
                            to.addressOf(0).reinterpret<UByteVar>(), out.size.convert(), used.ptr,
                        )
                    }
                    out.copyOf(used.value.toInt())
                }
            } finally {
                CFRelease(cf)
            }
        }
    }

    companion object {
        fun available(encoding: UInt): Boolean = CFStringIsEncodingAvailable(encoding)
    }
}

internal fun appendCodePoint(out: StringBuilder, cp: Int) {
    if (cp < 0x10000) {
        out.append(cp.toChar())
    } else {
        out.append((0xD7C0 + (cp ushr 10)).toChar()).append((0xDC00 or (cp and 0x3FF)).toChar())
    }
}

/** Every charset [Charset.forName] knows, by name and by the names the JDK and Android take for it. */
internal object KnownCharsets {
    val ASCII: Charset = Latin1Charset("US-ASCII", setOf("ASCII", "ISO646-US", "ANSI_X3.4-1968", "646"), 0x7F)
    val LATIN1: Charset = Latin1Charset("ISO-8859-1", setOf("ISO8859_1", "ISO8859-1", "latin1", "l1", "8859_1", "ISO_8859-1", "cp819"), 0xFF)
    val UTF8: Charset = Utf8Charset()
    val UTF16BE: Charset = Utf16Charset("UTF-16BE", setOf("UTF_16BE", "X-UTF-16BE", "UnicodeBigUnmarked"), 1)
    val UTF16LE: Charset = Utf16Charset("UTF-16LE", setOf("UTF_16LE", "X-UTF-16LE", "UnicodeLittleUnmarked"), -1)
    val UTF16: Charset = Utf16Charset("UTF-16", setOf("UTF_16", "unicode", "UnicodeBig", "utf16"), 0)

    private class Entry(val name: String, val encoding: Int, val wide: Wide, vararg val aliases: String)

    // The numbers are CFStringEncodingExt.h's.
    private val pages = listOf(
        Entry("windows-1250", 0x0501, Wide.NONE, "cp1250"),
        Entry("windows-1251", 0x0502, Wide.NONE, "cp1251"),
        Entry("windows-1252", 0x0500, Wide.NONE, "cp1252"),
        Entry("windows-1253", 0x0503, Wide.NONE, "cp1253"),
        Entry("windows-1254", 0x0504, Wide.NONE, "cp1254"),
        Entry("windows-1255", 0x0505, Wide.NONE, "cp1255"),
        Entry("windows-1256", 0x0506, Wide.NONE, "cp1256"),
        Entry("windows-1257", 0x0507, Wide.NONE, "cp1257"),
        Entry("windows-1258", 0x0508, Wide.NONE, "cp1258"),
        Entry("windows-874", 0x041D, Wide.NONE, "x-windows-874", "ms874", "cp874"),
        Entry("TIS-620", 0x020B, Wide.NONE, "tis620", "ISO-8859-11", "x-iso-8859-11"),
        Entry("ISO-8859-2", 0x0202, Wide.NONE, "latin2", "ISO8859_2"),
        Entry("ISO-8859-3", 0x0203, Wide.NONE, "latin3", "ISO8859_3"),
        Entry("ISO-8859-4", 0x0204, Wide.NONE, "latin4", "ISO8859_4"),
        Entry("ISO-8859-5", 0x0205, Wide.NONE, "cyrillic", "ISO8859_5"),
        Entry("ISO-8859-6", 0x0206, Wide.NONE, "arabic", "ISO8859_6"),
        Entry("ISO-8859-7", 0x0207, Wide.NONE, "greek", "ISO8859_7"),
        Entry("ISO-8859-8", 0x0208, Wide.NONE, "hebrew", "ISO8859_8", "ISO-8859-8-I"),
        Entry("ISO-8859-9", 0x0209, Wide.NONE, "latin5", "ISO8859_9"),
        Entry("ISO-8859-13", 0x020D, Wide.NONE, "ISO8859_13"),
        Entry("ISO-8859-15", 0x020F, Wide.NONE, "latin9", "ISO8859_15"),
        Entry("KOI8-R", 0x0A02, Wide.NONE, "koi8", "koi8_r"),
        Entry("KOI8-U", 0x0A08, Wide.NONE, "koi8_u"),
        Entry("IBM866", 0x0419, Wide.NONE, "cp866", "866"),
        Entry("IBM437", 0x0400, Wide.NONE, "cp437", "437"),
        Entry("windows-31j", 0x0420, Wide.SJIS, "MS932", "windows-932", "csWindows31J"),
        Entry("Shift_JIS", 0x0A01, Wide.SJIS, "sjis", "shift-jis", "x-sjis", "ms_kanji"),
        Entry("EUC-JP", 0x0920, Wide.EUC_JP, "eucjp", "euc_jp", "x-euc-jp"),
        Entry("GBK", 0x0421, Wide.PAIR, "CP936", "windows-936", "x-GBK", "MS936"),
        Entry("GB2312", 0x0930, Wide.PAIR, "EUC-CN", "gb2312-80", "euccn", "x-EUC-CN"),
        Entry("GB18030", 0x0632, Wide.GB18030, "gb18030-2000", "gb18030-2022"),
        Entry("Big5", 0x0A03, Wide.PAIR, "csBig5", "big-5", "x-x-big5"),
        Entry("Big5-HKSCS", 0x0A06, Wide.PAIR, "Big5_HKSCS", "big5hk", "big5hkscs"),
        Entry("x-windows-950", 0x0423, Wide.PAIR, "ms950", "windows-950", "cp950"),
        Entry("x-windows-949", 0x0422, Wide.PAIR, "ms949", "windows-949", "windows949", "cp949", "ms_949"),
        Entry("EUC-KR", 0x0940, Wide.PAIR, "euckr", "euc_kr", "ksc5601", "ks_c_5601-1987", "KS_C_5601-1987"),
    )

    @Volatile
    private var made: Map<String, Charset> = buildMap {
        for (charset in listOf(ASCII, LATIN1, UTF8, UTF16BE, UTF16LE, UTF16)) {
            put(charset.name().lowercase(), charset)
            charset.aliases().forEach { put(it.lowercase(), charset) }
        }
    }

    fun find(name: String): Charset? {
        val key = name.lowercase()
        made[key]?.let { return it }
        val entry = pages.firstOrNull { p -> p.name.lowercase() == key || p.aliases.any { it.lowercase() == key } } ?: return null
        if (!CodePage.available(entry.encoding.toUInt())) return null
        val charset = CodePage(entry.name, entry.aliases.toSet(), entry.encoding.toUInt(), entry.wide)
        // Two threads that make the same one at once each get an equal one; the table keeps either.
        made = made + buildMap {
            put(charset.name().lowercase(), charset)
            charset.aliases().forEach { put(it.lowercase(), charset) }
        }
        return charset
    }
}
