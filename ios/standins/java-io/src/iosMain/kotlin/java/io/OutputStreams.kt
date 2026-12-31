package java.io

import java.nio.charset.Charset
import java.nio.checkBounds
import tf.tryptify.io.Lock

abstract class OutputStream : Closeable, Flushable {
    abstract fun write(b: Int)
    open fun write(b: ByteArray) = write(b, 0, b.size)
    open fun write(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        for (i in off until off + len) write(b[i].toInt())
    }
    override fun flush() {}
    override fun close() {}

    companion object {
        fun nullOutputStream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) {}
            override fun write(b: ByteArray, off: Int, len: Int) {}
        }
    }
}

open class ByteArrayOutputStream(size: Int = 32) : OutputStream() {
    init { require(size >= 0) { "Negative initial size: $size" } }

    protected var buf = ByteArray(size)
    protected var count = 0

    private fun room(extra: Int) {
        val need = count.toLong() + extra
        if (need > Int.MAX_VALUE - 8) throw OutOfMemoryError("Required length exceeds implementation limit")
        if (need > buf.size) buf = buf.copyOf(minOf(maxOf(buf.size * 2L, need), Int.MAX_VALUE - 8L).toInt())
    }

    override fun write(b: Int) { room(1); buf[count++] = b.toByte() }
    override fun write(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        room(len)
        b.copyInto(buf, count, off, off + len)
        count += len
    }
    fun writeBytes(b: ByteArray) = write(b, 0, b.size)
    fun writeTo(out: OutputStream) = out.write(buf, 0, count)
    open fun reset() { count = 0 }
    open fun toByteArray(): ByteArray = buf.copyOf(count)
    fun size(): Int = count
    override fun toString(): String = java.nio.charset.StandardCharsets.UTF_8.string(buf, 0, count)
    fun toString(charset: Charset): String = charset.string(buf, 0, count)
    fun toString(charsetName: String): String = toString(charsetNamed(charsetName))
}

internal fun charsetNamed(name: String): Charset = try {
    Charset.forName(name)
} catch (_: IllegalArgumentException) {
    throw UnsupportedEncodingException(name)
}

open class FilterOutputStream(
    /** The stream underneath, by the name the JDK gives it. */
    protected val out: OutputStream,
) : OutputStream() {
    private var closed = false

    override fun write(b: Int) = out.write(b)
    override fun write(b: ByteArray) = write(b, 0, b.size)
    override fun write(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        for (i in off until off + len) write(b[i].toInt())
    }
    override fun flush() = out.flush()

    /** Flushes, and closes what is underneath even when that fails. */
    override fun close() {
        if (closed) return
        closed = true
        var failure: Throwable? = null
        try {
            flush()
        } catch (e: Throwable) {
            failure = e
        }
        try {
            out.close()
        } catch (e: Throwable) {
            if (failure == null) failure = e else failure.addSuppressed(e)
        }
        failure?.let { throw it }
    }
}

open class BufferedOutputStream(out: OutputStream, size: Int = 8192) : FilterOutputStream(out) {
    init { require(size > 0) { "Buffer size <= 0" } }

    private val lock = Lock()
    private val buffer = ByteArray(size)
    private var count = 0

    private fun empty() {
        if (count > 0) {
            val n = count
            count = 0
            out.write(buffer, 0, n)
        }
    }

    override fun write(b: Int) = lock.with {
        if (count >= buffer.size) empty()
        buffer[count++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        lock.with {
            if (len >= buffer.size) {
                empty()
                out.write(b, off, len)
            } else {
                if (len > buffer.size - count) empty()
                b.copyInto(buffer, count, off, off + len)
                count += len
            }
        }
    }

    override fun flush() = lock.with { empty(); out.flush() }
}

/** Never throws, as the JDK's: a fault is remembered for [checkError]. */
open class PrintStream(out: OutputStream, private val autoFlush: Boolean = false, private val charset: Charset = Charset.defaultCharset()) :
    FilterOutputStream(out) {
    private var trouble = false

    private inline fun quietly(block: () -> Unit) {
        try { block() } catch (_: IOException) { trouble = true }
    }

    override fun write(b: Int) = quietly { out.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) = quietly { out.write(b, off, len); if (autoFlush) out.flush() }
    override fun flush() = quietly { out.flush() }
    override fun close() = quietly { super.close() }
    fun checkError(): Boolean { flush(); return trouble }
    fun print(x: Any?) = charset.bytesOf(x.toString()).let { write(it, 0, it.size) }
    fun println() = print("\n")
    fun println(x: Any?) = print(x.toString() + "\n")
}
