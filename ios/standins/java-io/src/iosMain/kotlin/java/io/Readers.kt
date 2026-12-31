package java.io

import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.OnError
import java.nio.charset.StandardCharsets
import java.nio.checkBounds

abstract class Reader : Closeable {
    abstract fun read(cbuf: CharArray, off: Int, len: Int): Int
    open fun read(cbuf: CharArray): Int = read(cbuf, 0, cbuf.size)
    open fun read(): Int {
        val one = CharArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].code
    }
    open fun skip(n: Long): Long {
        require(n >= 0) { "skip value is negative" }
        val buffer = CharArray(minOf(n, 8192L).toInt())
        var left = n
        while (left > 0) {
            val got = read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (got < 0) break
            left -= got
        }
        return n - left
    }
    open fun ready(): Boolean = false
    open fun markSupported(): Boolean = false
    open fun mark(readAheadLimit: Int) { throw IOException("mark() not supported") }
    open fun reset() { throw IOException("reset() not supported") }
}

open class StringReader(s: String) : Reader() {
    private var text: String? = s
    private var next = 0
    private var marked = 0

    private fun open(): String = text ?: throw IOException("Stream closed")

    override fun read(): Int { val s = open(); return if (next < s.length) s[next++].code else -1 }
    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        checkBounds(off, len, cbuf.size)
        val s = open()
        if (len == 0) return 0
        if (next >= s.length) return -1
        val n = minOf(len, s.length - next)
        for (i in 0 until n) cbuf[off + i] = s[next + i]
        next += n
        return n
    }
    override fun ready(): Boolean { open(); return true }
    override fun markSupported(): Boolean = true
    override fun mark(readAheadLimit: Int) { open(); marked = next }
    override fun reset() { open(); next = marked }
    override fun close() { text = null }
}

/** Decodes as it reads: a character whose bytes come in two reads is put together. */
open class InputStreamReader private constructor(
    private val source: InputStream,
    charset: Charset,
    private val onError: OnError,
) : Reader() {
    constructor(source: InputStream) : this(source, StandardCharsets.UTF_8, OnError.REPLACE)
    constructor(source: InputStream, charset: Charset) : this(source, charset, OnError.REPLACE)
    constructor(source: InputStream, charsetName: String) : this(source, charsetNamed(charsetName), OnError.REPLACE)
    constructor(source: InputStream, decoder: CharsetDecoder) : this(source, decoder.charset(), decoder.onError())

    private var charset = charset
    private var bytes: ByteArray? = ByteArray(8192)
    private var held = 0
    private var ended = false
    private val chars = StringBuilder()
    private var next = 0

    fun getEncoding(): String? = if (bytes == null) null else charset.name()

    /** Decodes until there is a character to give; false at the end. */
    private fun more(): Boolean {
        val b = bytes ?: throw IOException("Stream closed")
        if (next < chars.length) return true
        chars.setLength(0)
        next = 0
        while (chars.isEmpty()) {
            if (ended) return false
            val got = source.read(b, held, b.size - held)
            if (got < 0) ended = true else held += got
            var from = 0
            if (charset === StandardCharsets.UTF_16) {
                if (held < 2 && !ended) continue
                // The mark at the start says the order; it holds for the rest.
                charset = StandardCharsets.UTF_16BE
                if (held >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) {
                    charset = StandardCharsets.UTF_16LE
                    from = 2
                } else if (held >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()) {
                    from = 2
                }
            }
            val used = charset.decode(b, from, held, ended, chars, onError)
            b.copyInto(b, 0, used, held)
            held -= used
        }
        return true
    }

    override fun read(): Int = if (more()) chars[next++].code else -1

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        checkBounds(off, len, cbuf.size)
        if (len == 0) return 0
        if (!more()) return -1
        val n = minOf(len, chars.length - next)
        for (i in 0 until n) cbuf[off + i] = chars[next + i]
        next += n
        return n
    }

    override fun ready(): Boolean {
        if (bytes == null) throw IOException("Stream closed")
        return next < chars.length || source.available() > 0
    }

    override fun close() {
        if (bytes == null) return
        bytes = null
        source.close()
    }
}

class FileReader(file: File, charset: Charset = StandardCharsets.UTF_8) : InputStreamReader(FileInputStream(file), charset) {
    constructor(path: String) : this(File(path))
}

open class BufferedReader(private val source: Reader, size: Int = 8192) : Reader() {
    init { require(size > 0) { "Buffer size <= 0" } }

    private var buffer: CharArray? = CharArray(size)
    private var pos = 0
    private var count = 0
    private var markPos = -1
    private var markLimit = 0

    /** Set after a line that ended in "\r": a "\n" right after it is part of that end. */
    private var skipNewline = false
    private var markedSkip = false

    private fun open(): CharArray = buffer ?: throw IOException("Stream closed")

    private fun fill(): Boolean {
        var b = open()
        if (markPos < 0) {
            pos = 0
            count = 0
        } else if (count >= b.size) {
            if (pos - markPos >= markLimit) {
                markPos = -1
                pos = 0
                count = 0
            } else if (markPos > 0) {
                b.copyInto(b, 0, markPos, count)
                count -= markPos
                pos -= markPos
                markPos = 0
            } else {
                b = b.copyOf(minOf(b.size * 2, maxOf(markLimit, b.size + 1)))
                buffer = b
            }
        }
        while (true) {
            val got = source.read(b, count, b.size - count)
            if (got == 0) continue
            if (got < 0) return false
            count += got
            return true
        }
    }

    private fun ready1(): Boolean {
        while (true) {
            if (pos >= count && !fill()) return false
            if (skipNewline) {
                skipNewline = false
                if (open()[pos] == '\n') { pos++; continue }
            }
            return true
        }
    }

    override fun read(): Int { open(); return if (ready1()) open()[pos++].code else -1 }

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        checkBounds(off, len, cbuf.size)
        open()
        if (len == 0) return 0
        var n = 0
        while (n < len) {
            if (n > 0 && pos >= count && !source.ready()) break
            if (!ready1()) break
            val take = minOf(len - n, count - pos)
            open().copyInto(cbuf, off + n, pos, pos + take)
            pos += take
            n += take
        }
        return if (n == 0) -1 else n
    }

    /** The next line without its end ("\n", "\r" or both), or null at the end. */
    open fun readLine(): String? {
        open()
        if (!ready1()) return null
        var line: StringBuilder? = null
        while (true) {
            if (pos >= count && !fill()) return line?.toString() ?: ""
            val b = open()
            var i = pos
            while (i < count && b[i] != '\n' && b[i] != '\r') i++
            val piece = b.concatToString(pos, i)
            if (i < count) {
                pos = i + 1
                if (b[i] == '\r') skipNewline = true
                return if (line == null) piece else line.append(piece).toString()
            }
            pos = i
            if (line == null) line = StringBuilder()
            line.append(piece)
            // Nothing after this piece: it is the last line, unless it is empty too.
            if (!fill()) return line.toString()
        }
    }

    override fun ready(): Boolean {
        open()
        if (skipNewline && (pos < count || source.ready())) {
            if (pos >= count && !fill()) return false
            if (open()[pos] == '\n') pos++
            skipNewline = false
        }
        return pos < count || source.ready()
    }
    override fun markSupported(): Boolean = true
    override fun mark(readAheadLimit: Int) {
        require(readAheadLimit >= 0) { "Read-ahead limit < 0" }
        open()
        markLimit = readAheadLimit
        markPos = pos
        markedSkip = skipNewline
    }
    override fun reset() {
        open()
        if (markPos < 0) throw IOException("Stream not marked")
        pos = markPos
        skipNewline = markedSkip
    }
    override fun close() {
        if (buffer == null) return
        buffer = null
        source.close()
    }
}
