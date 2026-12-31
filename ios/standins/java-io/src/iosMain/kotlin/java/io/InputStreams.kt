package java.io

import java.nio.checkBounds
import tf.tryptify.io.Lock

abstract class InputStream : Closeable {
    /** The next byte as 0..255, or -1 at the end. */
    abstract fun read(): Int

    open fun read(b: ByteArray): Int = read(b, 0, b.size)

    open fun read(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        if (len == 0) return 0
        val first = read()
        if (first == -1) return -1
        b[off] = first.toByte()
        var n = 1
        try {
            while (n < len) {
                val c = read()
                if (c == -1) break
                b[off + n++] = c.toByte()
            }
        } catch (_: IOException) {
            // What was read is given now; the next read meets the fault again.
        }
        return n
    }

    open fun skip(n: Long): Long {
        if (n <= 0) return 0
        val buffer = ByteArray(minOf(n, 8192L).toInt())
        var left = n
        while (left > 0) {
            val got = read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (got < 0) break
            left -= got
        }
        return n - left
    }

    open fun skipNBytes(n: Long) {
        var left = n
        while (left > 0) {
            val skipped = skip(left)
            if (skipped > 0) {
                left -= skipped
            } else {
                if (read() == -1) throw EOFException()
                left--
            }
        }
    }

    open fun available(): Int = 0
    override fun close() {}
    open fun mark(readlimit: Int) {}
    open fun reset() { throw IOException("mark/reset not supported") }
    open fun markSupported(): Boolean = false

    open fun readAllBytes(): ByteArray = readNBytes(Int.MAX_VALUE)

    open fun readNBytes(len: Int): ByteArray {
        if (len < 0) throw IllegalArgumentException("len < 0")
        var buffer = ByteArray(minOf(len, maxOf(8192, available())))
        var n = 0
        while (n < len) {
            if (n == buffer.size) {
                // One read tells a stream that ended here from one with more, before the array is doubled.
                val next = read()
                if (next == -1) break
                buffer = buffer.copyOf(minOf(len.toLong(), maxOf(buffer.size * 2L, 8192L)).toInt())
                buffer[n++] = next.toByte()
                continue
            }
            val got = read(buffer, n, buffer.size - n)
            if (got < 0) break
            n += got
        }
        return if (n == buffer.size) buffer else buffer.copyOf(n)
    }

    open fun readNBytes(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        var n = 0
        while (n < len) {
            val got = read(b, off + n, len - n)
            if (got < 0) break
            n += got
        }
        return n
    }

    open fun transferTo(out: OutputStream): Long {
        val buffer = ByteArray(16384)
        var total = 0L
        while (true) {
            val got = read(buffer, 0, buffer.size)
            if (got < 0) return total
            out.write(buffer, 0, got)
            total += got
        }
    }

    companion object {
        fun nullInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))
    }
}

open class ByteArrayInputStream(protected val buf: ByteArray, offset: Int, length: Int) : InputStream() {
    constructor(buf: ByteArray) : this(buf, 0, buf.size)

    protected var pos = offset
    protected var mark = offset
    protected val count = minOf(offset.toLong() + length, buf.size.toLong()).toInt()

    override fun read(): Int = if (pos < count) buf[pos++].toInt() and 0xFF else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        if (pos >= count) return if (len == 0) 0 else -1
        val n = minOf(len, count - pos)
        buf.copyInto(b, off, pos, pos + n)
        pos += n
        return n
    }

    override fun skip(n: Long): Long {
        val k = n.coerceIn(0, (count - pos).toLong())
        pos += k.toInt()
        return k
    }

    override fun available(): Int = count - pos
    override fun markSupported(): Boolean = true
    override fun mark(readlimit: Int) { mark = pos }
    override fun reset() { pos = mark }
    override fun close() {}
}

open class FilterInputStream(`in`: InputStream?) : InputStream() {
    private var source: InputStream? = `in`

    /** The stream underneath, by the name the JDK gives it. */
    protected var `in`: InputStream
        get() = source ?: throw IOException("Stream closed")
        set(value) { source = value }

    override fun read(): Int = `in`.read()
    override fun read(b: ByteArray): Int = read(b, 0, b.size)
    override fun read(b: ByteArray, off: Int, len: Int): Int = `in`.read(b, off, len)
    override fun skip(n: Long): Long = `in`.skip(n)
    override fun available(): Int = `in`.available()
    override fun close() { source?.close() }
    override fun mark(readlimit: Int) { source?.mark(readlimit) }
    override fun reset() { `in`.reset() }
    override fun markSupported(): Boolean = source?.markSupported() ?: false
}

open class BufferedInputStream(source: InputStream, size: Int = 8192) : FilterInputStream(source) {
    init { require(size > 0) { "Buffer size <= 0" } }

    private val lock = Lock()
    private var buffer: ByteArray? = ByteArray(size)
    private var count = 0
    private var pos = 0
    private var markPos = -1
    private var markLimit = 0

    private fun open(): ByteArray = buffer ?: throw IOException("Stream closed")

    /** Reads more into the buffer, keeping what a mark may go back to. */
    private fun fill() {
        var b = open()
        if (markPos < 0) {
            pos = 0
        } else if (pos >= b.size) {
            if (markPos > 0) {
                val kept = pos - markPos
                b.copyInto(b, 0, markPos, pos)
                pos = kept
                markPos = 0
            } else if (b.size >= markLimit) {
                markPos = -1
                pos = 0
            } else {
                b = b.copyOf(minOf(b.size * 2, maxOf(markLimit, b.size + 1)))
                buffer = b
            }
        }
        count = pos
        val got = `in`.read(b, pos, b.size - pos)
        if (got > 0) count = pos + got
    }

    override fun read(): Int = lock.with {
        open()
        if (pos >= count) {
            fill()
            if (pos >= count) return@with -1
        }
        open()[pos++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        return lock.with {
            open()
            if (len == 0) return@with 0
            var n = 0
            while (n < len) {
                var ready = count - pos
                if (ready <= 0) {
                    // A big read with nothing marked goes past the buffer.
                    if (len - n >= open().size && markPos < 0) {
                        val got = `in`.read(b, off + n, len - n)
                        if (got > 0) n += got
                        if (got <= 0) return@with if (n == 0) got else n
                        if (`in`.available() <= 0) break
                        continue
                    }
                    fill()
                    ready = count - pos
                    if (ready <= 0) return@with if (n == 0) -1 else n
                }
                val take = minOf(ready, len - n)
                open().copyInto(b, off + n, pos, pos + take)
                pos += take
                n += take
                if (n < len && `in`.available() <= 0) break
            }
            n
        }
    }

    override fun skip(n: Long): Long = lock.with {
        open()
        if (n <= 0) return@with 0L
        if (count - pos <= 0) {
            if (markPos < 0) return@with `in`.skip(n)
            fill()
        }
        val k = minOf((count - pos).toLong(), n)
        pos += k.toInt()
        k
    }

    override fun available(): Int = lock.with { minOf(count - pos + `in`.available().toLong(), Int.MAX_VALUE.toLong()).toInt() }
    override fun markSupported(): Boolean = true
    override fun mark(readlimit: Int) = lock.with { markLimit = readlimit; markPos = pos }
    override fun reset() = lock.with {
        open()
        if (markPos < 0) throw IOException("Resetting to invalid mark")
        pos = markPos
    }

    /** Not under the lock: closing is how another thread ends a read that waits. */
    override fun close() {
        buffer = null
        super.close()
    }
}

class PushbackInputStream(source: InputStream, size: Int = 1) : FilterInputStream(source) {
    private val held = ByteArray(size)
    private var at = size

    override fun read(): Int = if (at < held.size) held[at++].toInt() and 0xFF else super.read()
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        if (len == 0) return 0
        val n = minOf(held.size - at, len)
        held.copyInto(b, off, at, at + n)
        at += n
        if (n == len) return n
        val got = super.read(b, off + n, len - n)
        return if (got < 0) (if (n == 0) -1 else n) else n + got
    }
    fun unread(b: Int) {
        if (at == 0) throw IOException("Push back buffer is full")
        held[--at] = b.toByte()
    }
    fun unread(b: ByteArray, off: Int, len: Int) {
        if (len > at) throw IOException("Push back buffer is full")
        at -= len
        b.copyInto(held, at, off, off + len)
    }
    fun unread(b: ByteArray) = unread(b, 0, b.size)
    override fun available(): Int = held.size - at + super.available()
    override fun skip(n: Long): Long {
        val k = n.coerceIn(0, (held.size - at).toLong())
        at += k.toInt()
        return if (k < n) k + super.skip(n - k) else k
    }
    override fun markSupported(): Boolean = false
}

class SequenceInputStream(first: InputStream, second: InputStream) : InputStream() {
    private val rest = ArrayDeque(listOf(first, second))

    override fun read(): Int {
        while (rest.isNotEmpty()) {
            val c = rest.first().read()
            if (c != -1) return c
            rest.removeFirst().close()
        }
        return -1
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        if (len == 0) return 0
        while (rest.isNotEmpty()) {
            val n = rest.first().read(b, off, len)
            if (n > 0) return n
            rest.removeFirst().close()
        }
        return -1
    }
    override fun available(): Int = rest.firstOrNull()?.available() ?: 0
    override fun close() {
        while (rest.isNotEmpty()) rest.removeFirst().close()
    }
}
