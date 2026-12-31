package java.io

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.checkBounds
import tf.tryptify.io.Lock

abstract class Writer : Appendable, Closeable, Flushable {
    abstract fun write(cbuf: CharArray, off: Int, len: Int)
    open fun write(c: Int) = write(charArrayOf(c.toChar()), 0, 1)
    open fun write(cbuf: CharArray) = write(cbuf, 0, cbuf.size)
    open fun write(str: String) = write(str, 0, str.length)
    open fun write(str: String, off: Int, len: Int) {
        checkBounds(off, len, str.length)
        write(str.toCharArray(off, off + len), 0, len)
    }
    override fun append(value: Char): Writer { write(value.code); return this }
    override fun append(value: CharSequence?): Writer { write(value.toString()); return this }
    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): Writer {
        write((value ?: "null").subSequence(startIndex, endIndex).toString())
        return this
    }
}

open class StringWriter(initialSize: Int = 16) : Writer() {
    private val text = StringBuilder(initialSize)

    override fun write(c: Int) { text.append(c.toChar()) }
    override fun write(cbuf: CharArray, off: Int, len: Int) {
        checkBounds(off, len, cbuf.size)
        text.appendRange(cbuf, off, off + len)
    }
    override fun write(str: String) { text.append(str) }
    override fun write(str: String, off: Int, len: Int) { text.append(str, off, off + len) }
    fun getBuffer(): StringBuilder = text
    override fun toString(): String = text.toString()
    override fun flush() {}
    override fun close() {}
}

open class OutputStreamWriter(private val out: OutputStream, private val charset: Charset = StandardCharsets.UTF_8) : Writer() {
    constructor(out: OutputStream, charsetName: String) : this(out, charsetNamed(charsetName))

    private var closed = false

    /** The first half of a pair whose second is in the next write. */
    private var half: Char? = null
    private var started = false

    fun getEncoding(): String? = if (closed) null else charset.name()

    override fun write(cbuf: CharArray, off: Int, len: Int) {
        checkBounds(off, len, cbuf.size)
        put(cbuf.concatToString(off, off + len))
    }
    override fun write(str: String) = put(str)
    override fun write(str: String, off: Int, len: Int) {
        checkBounds(off, len, str.length)
        put(str.substring(off, off + len))
    }

    private fun put(piece: String) {
        if (closed) throw IOException("Stream closed")
        if (piece.isEmpty()) return
        var s = half?.let { it + piece } ?: piece
        half = null
        if (s.last().isHighSurrogate()) {
            half = s.last()
            s = s.dropLast(1)
        }
        emit(s)
    }

    private fun emit(s: String) {
        if (s.isEmpty()) return
        // UTF-16 marks its start once, not at every write.
        val as16 = charset === StandardCharsets.UTF_16 && started
        started = true
        out.write((if (as16) StandardCharsets.UTF_16BE else charset).bytesOf(s))
    }

    override fun flush() {
        if (closed) throw IOException("Stream closed")
        out.flush()
    }
    override fun close() {
        if (closed) return
        try {
            half?.let { emit(it.toString()) }
            out.flush()
        } finally {
            closed = true
            out.close()
        }
    }
}

class FileWriter(file: File, charset: Charset, append: Boolean) : OutputStreamWriter(FileOutputStream(file, append), charset) {
    constructor(file: File, append: Boolean = false) : this(file, StandardCharsets.UTF_8, append)
    constructor(file: File, charset: Charset) : this(file, charset, false)
    constructor(path: String, append: Boolean = false) : this(File(path), append)
}

open class BufferedWriter(private val out: Writer, private val size: Int = 8192) : Writer() {
    init { require(size > 0) { "Buffer size <= 0" } }

    private val lock = Lock()
    private var text: StringBuilder? = StringBuilder(size)

    private fun open(): StringBuilder = text ?: throw IOException("Stream closed")
    private fun empty() {
        val t = open()
        if (t.isEmpty()) return
        val s = t.toString()
        t.setLength(0)
        out.write(s)
    }

    override fun write(c: Int) = lock.with { open().append(c.toChar()); if (open().length >= size) empty() }
    override fun write(cbuf: CharArray, off: Int, len: Int) {
        checkBounds(off, len, cbuf.size)
        lock.with { open().appendRange(cbuf, off, off + len); if (open().length >= size) empty() }
    }
    override fun write(str: String) = write(str, 0, str.length)
    override fun write(str: String, off: Int, len: Int) = lock.with {
        open().append(str, off, off + len)
        if (open().length >= size) empty()
    }
    fun newLine() = write("\n")
    override fun flush() = lock.with { empty(); out.flush() }
    override fun close() = lock.with {
        if (text == null) return@with
        try {
            empty()
        } finally {
            text = null
            out.close()
        }
    }
}

/** Never throws, as the JDK's: a fault is remembered for [checkError]. */
open class PrintWriter(private val out: Writer, private val autoFlush: Boolean = false) : Writer() {
    constructor(out: OutputStream, autoFlush: Boolean = false) : this(BufferedWriter(OutputStreamWriter(out)), autoFlush)
    constructor(file: File) : this(BufferedWriter(FileWriter(file)))
    constructor(path: String) : this(File(path))

    private var trouble = false

    private inline fun quietly(block: () -> Unit) {
        try { block() } catch (_: IOException) { trouble = true }
    }

    override fun write(c: Int) = quietly { out.write(c) }
    override fun write(cbuf: CharArray, off: Int, len: Int) = quietly { out.write(cbuf, off, len) }
    override fun write(str: String) = quietly { out.write(str) }
    override fun write(str: String, off: Int, len: Int) = quietly { out.write(str, off, len) }
    fun print(x: Any?) = write(x.toString())
    fun print(x: CharArray) = write(x)
    fun println() { write("\n"); if (autoFlush) flush() }
    fun println(x: Any?) { write(x.toString() + "\n"); if (autoFlush) flush() }
    fun checkError(): Boolean { flush(); return trouble }
    override fun flush() = quietly { out.flush() }
    override fun close() = quietly { out.close() }
}
