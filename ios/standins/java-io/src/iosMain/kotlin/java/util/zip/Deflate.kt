package java.util.zip

import java.io.EOFException
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.checkBounds
import kotlin.native.ref.createCleaner
import kotlinx.cinterop.alloc
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.memset
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DATA_ERROR
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NEED_DICT
import platform.zlib.Z_OK
import platform.zlib.Z_PARTIAL_FLUSH
import platform.zlib.Z_STREAM_END
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.deflateParams
import platform.zlib.deflateReset
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.inflateReset
import platform.zlib.inflateSetDictionary
import platform.zlib.z_stream
import platform.zlib.zlibVersion

class DataFormatException(message: String? = null) : Exception(message)
open class ZipException(message: String? = null) : IOException(message)

/** zlib's state, outside Kotlin's heap: freed by end(), or when it is dropped without one. */
private class ZStream(private val inflating: Boolean) {
    val z = nativeHeap.alloc<z_stream>().also { memset(it.ptr, 0, sizeOf<z_stream>().convert()) }
    private var live = true

    fun end() {
        if (!live) return
        live = false
        if (inflating) inflateEnd(z.ptr) else deflateEnd(z.ptr)
        nativeHeap.free(z)
    }

    fun check() { if (!live) throw NullPointerException(if (inflating) "Inflater has been closed" else "Deflater has been closed") }
}

class Inflater(nowrap: Boolean = false) {
    private val stream = ZStream(inflating = true)
    @Suppress("unused")
    private val cleaner = createCleaner(stream) { it.end() }
    private var input = NOTHING
    private var at = 0
    private var left = 0
    private var done = false
    private var wantsDictionary = false
    private var read = 0L
    private var written = 0L

    init {
        val code = inflateInit2_(stream.z.ptr, if (nowrap) -15 else 15, zlibVersion()!!.toKString(), sizeOf<z_stream>().toInt())
        if (code != Z_OK) throw OutOfMemoryError("zlib could not start: $code")
    }

    fun setInput(b: ByteArray) = setInput(b, 0, b.size)
    fun setInput(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        input = b
        at = off
        left = len
    }
    fun setDictionary(b: ByteArray) {
        stream.check()
        if (b.isNotEmpty()) {
            val code = b.usePinned { inflateSetDictionary(stream.z.ptr, it.addressOf(0).reinterpret(), b.size.convert()) }
            if (code != Z_OK) throw IllegalArgumentException("not the dictionary this data was packed with")
        }
        wantsDictionary = false
    }

    fun inflate(b: ByteArray): Int = inflate(b, 0, b.size)

    /** Bytes written, 0 when it wants more input (or a dictionary) or is at its end. */
    fun inflate(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        stream.check()
        if (len == 0 || done) return 0
        val z = stream.z
        val from = if (left > 0) input else ONE
        val code = from.usePinned { source ->
            b.usePinned { target ->
                z.next_in = source.addressOf(if (left > 0) at else 0).reinterpret()
                z.avail_in = left.convert()
                z.next_out = target.addressOf(off).reinterpret()
                z.avail_out = len.convert()
                inflate(z.ptr, Z_PARTIAL_FLUSH)
            }
        }
        val used = left - z.avail_in.toInt()
        val out = len - z.avail_out.toInt()
        at += used
        left -= used
        read += used
        written += out
        when (code) {
            Z_OK, Z_BUF_ERROR -> Unit
            Z_STREAM_END -> done = true
            Z_NEED_DICT -> wantsDictionary = true
            Z_DATA_ERROR -> throw DataFormatException(z.msg?.toKString())
            else -> throw OutOfMemoryError(z.msg?.toKString() ?: "zlib failed: $code")
        }
        return out
    }

    fun finished(): Boolean = done
    fun needsInput(): Boolean = left <= 0
    fun needsDictionary(): Boolean = wantsDictionary
    val remaining: Int get() = left
    fun getRemaining(): Int = left
    val bytesRead: Long get() = read
    val bytesWritten: Long get() = written
    val totalIn: Int get() = read.toInt()
    val totalOut: Int get() = written.toInt()
    fun reset() {
        stream.check()
        inflateReset(stream.z.ptr)
        input = NOTHING
        at = 0
        left = 0
        done = false
        wantsDictionary = false
        read = 0
        written = 0
    }
    fun end() = stream.end()

    private companion object {
        val NOTHING = ByteArray(0)
        val ONE = ByteArray(1)
    }
}

class Deflater(private var level: Int = DEFAULT_COMPRESSION, nowrap: Boolean = false) {
    private val stream = ZStream(inflating = false)
    @Suppress("unused")
    private val cleaner = createCleaner(stream) { it.end() }
    private var strategy = DEFAULT_STRATEGY
    private var changed = false
    private var input = ByteArray(0)
    private var at = 0
    private var left = 0
    private var finishing = false
    private var done = false
    private var read = 0L
    private var written = 0L

    init {
        require(level in -1..9) { "invalid compression level" }
        val code = deflateInit2_(
            stream.z.ptr, level, Z_DEFLATED, if (nowrap) -15 else 15, 8, DEFAULT_STRATEGY, zlibVersion()!!.toKString(), sizeOf<z_stream>().toInt(),
        )
        if (code != Z_OK) throw OutOfMemoryError("zlib could not start: $code")
    }

    fun setInput(b: ByteArray) = setInput(b, 0, b.size)
    fun setInput(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        input = b
        at = off
        left = len
    }
    fun setLevel(level: Int) {
        require(level in -1..9) { "invalid compression level" }
        if (level != this.level) { this.level = level; changed = true }
    }
    fun setStrategy(strategy: Int) { if (strategy != this.strategy) { this.strategy = strategy; changed = true } }
    fun finish() { finishing = true }
    fun finished(): Boolean = done
    fun needsInput(): Boolean = left <= 0

    fun deflate(b: ByteArray): Int = deflate(b, 0, b.size)
    fun deflate(b: ByteArray, off: Int, len: Int): Int = deflate(b, off, len, NO_FLUSH)
    fun deflate(b: ByteArray, off: Int, len: Int, flush: Int): Int {
        checkBounds(off, len, b.size)
        stream.check()
        if (len == 0) return 0
        val z = stream.z
        val from = if (left > 0) input else ONE
        val code = from.usePinned { source ->
            b.usePinned { target ->
                z.next_in = source.addressOf(if (left > 0) at else 0).reinterpret()
                z.avail_in = left.convert()
                z.next_out = target.addressOf(off).reinterpret()
                z.avail_out = len.convert()
                if (changed) {
                    val c = deflateParams(z.ptr, level, strategy)
                    // Out of room: the same is asked at the next call.
                    if (c == Z_OK) changed = false
                    c
                } else {
                    deflate(z.ptr, if (finishing) Z_FINISH else flush)
                }
            }
        }
        val used = left - z.avail_in.toInt()
        val out = len - z.avail_out.toInt()
        at += used
        left -= used
        read += used
        written += out
        when (code) {
            Z_OK, Z_BUF_ERROR -> Unit
            Z_STREAM_END -> done = true
            else -> throw IllegalStateException(z.msg?.toKString() ?: "zlib failed: $code")
        }
        return out
    }

    val bytesRead: Long get() = read
    val bytesWritten: Long get() = written
    val totalIn: Int get() = read.toInt()
    val totalOut: Int get() = written.toInt()
    fun reset() {
        stream.check()
        deflateReset(stream.z.ptr)
        input = ByteArray(0)
        at = 0
        left = 0
        finishing = false
        done = false
        read = 0
        written = 0
    }
    fun end() = stream.end()

    companion object {
        const val DEFLATED = 8
        const val NO_COMPRESSION = 0
        const val BEST_SPEED = 1
        const val BEST_COMPRESSION = 9
        const val DEFAULT_COMPRESSION = -1
        const val FILTERED = 1
        const val HUFFMAN_ONLY = 2
        const val DEFAULT_STRATEGY = 0
        const val NO_FLUSH = 0
        const val SYNC_FLUSH = 2
        const val FULL_FLUSH = 3
        private val ONE = ByteArray(1)
    }
}

open class InflaterInputStream(source: InputStream, protected val inf: Inflater, size: Int = 8192) : FilterInputStream(source) {
    constructor(source: InputStream) : this(source, Inflater()) { ownsInflater = true }

    init { require(size > 0) { "buffer size <= 0" } }

    protected val buf = ByteArray(size)

    /** How much of [buf] the last read filled. */
    protected var len = 0
    internal var ownsInflater = false
    private var closed = false
    private var ended = false

    protected fun ensureOpen() { if (closed) throw IOException("Stream closed") }

    protected open fun fill() {
        ensureOpen()
        len = `in`.read(buf, 0, buf.size)
        if (len == -1) throw EOFException("Unexpected end of ZLIB input stream")
        inf.setInput(buf, 0, len)
    }

    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        ensureOpen()
        checkBounds(off, len, b.size)
        if (len == 0) return 0
        try {
            while (true) {
                val n = inf.inflate(b, off, len)
                if (n > 0) return n
                if (inf.finished() || inf.needsDictionary()) { ended = true; return -1 }
                if (inf.needsInput()) fill()
            }
        } catch (e: DataFormatException) {
            throw ZipException(e.message ?: "Invalid ZLIB data format")
        }
    }

    override fun available(): Int { ensureOpen(); return if (ended) 0 else 1 }
    override fun skip(n: Long): Long {
        require(n >= 0) { "negative skip length" }
        val b = ByteArray(minOf(n, 8192L).toInt())
        var done = 0L
        while (done < n) {
            val got = read(b, 0, minOf(n - done, b.size.toLong()).toInt())
            if (got < 0) break
            done += got
        }
        return done
    }
    override fun markSupported(): Boolean = false
    override fun mark(readlimit: Int) {}
    override fun reset() { throw IOException("mark/reset not supported") }
    override fun close() {
        if (closed) return
        closed = true
        if (ownsInflater) inf.end()
        super.close()
    }
}

open class DeflaterOutputStream(out: OutputStream, protected val def: Deflater, size: Int = 8192, private val syncFlush: Boolean = false) :
    FilterOutputStream(out) {
    constructor(out: OutputStream) : this(out, Deflater()) { ownsDeflater = true }

    protected val buf = ByteArray(size)
    internal var ownsDeflater = false
    private var shut = false

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        if (def.finished()) throw IOException("write beyond end of stream")
        if (len == 0) return
        def.setInput(b, off, len)
        while (!def.needsInput()) deflate()
    }
    protected open fun deflate() {
        val n = def.deflate(buf, 0, buf.size)
        if (n > 0) out.write(buf, 0, n)
    }
    open fun finish() {
        if (def.finished()) return
        def.finish()
        while (!def.finished()) deflate()
    }
    override fun flush() {
        if (syncFlush && !def.finished()) {
            while (true) {
                val n = def.deflate(buf, 0, buf.size, Deflater.SYNC_FLUSH)
                if (n <= 0) break
                out.write(buf, 0, n)
                if (n < buf.size) break
            }
        }
        out.flush()
    }
    override fun close() {
        if (shut) return
        shut = true
        try {
            finish()
            if (ownsDeflater) def.end()
        } finally {
            out.close()
        }
    }
}

/** One gzip file, or several joined, which read as one. */
class GZIPInputStream(source: InputStream, size: Int = 8192) : InflaterInputStream(source, Inflater(true), size) {
    private val crc = CRC32()
    private var eos = false

    init {
        ownsInflater = true
        header(source)
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        ensureOpen()
        if (eos) return -1
        val n = super.read(b, off, len)
        if (n >= 0) {
            crc.update(b, off, n)
            return n
        }
        if (trailer()) eos = true else return read(b, off, len)
        return -1
    }

    override fun close() { eos = true; super.close() }

    private fun header(from: InputStream) {
        val sum = CRC32()
        fun byte(): Int {
            val c = from.read()
            if (c < 0) throw EOFException()
            sum.update(c)
            return c
        }
        val magic = byte() or (byte() shl 8)
        if (magic != GZIP_MAGIC) throw ZipException("Not in GZIP format")
        if (byte() != 8) throw ZipException("Unsupported compression method")
        val flags = byte()
        repeat(6) { byte() }
        if (flags and 4 != 0) repeat(byte() or (byte() shl 8)) { byte() }
        if (flags and 8 != 0) while (byte() != 0) Unit
        if (flags and 16 != 0) while (byte() != 0) Unit
        if (flags and 2 != 0) {
            val expected = (sum.value and 0xFFFF).toInt()
            if (byte() or (byte() shl 8) != expected) throw ZipException("Corrupt GZIP header")
        }
        crc.reset()
    }

    /** Checks the sums at the end; true when nothing follows. */
    private fun trailer(): Boolean {
        val left = inf.remaining
        // What the inflater read ahead comes first.
        val rest: InputStream = if (left > 0) java.io.SequenceInputStream(java.io.ByteArrayInputStream(buf, len - left, left), Unclosed(`in`)) else `in`
        fun four(): Long {
            var v = 0L
            for (i in 0 until 4) {
                val c = rest.read()
                if (c < 0) throw EOFException()
                v = v or (c.toLong() shl (8 * i))
            }
            return v
        }
        if (four() != crc.value || four() != inf.bytesWritten and 0xFFFFFFFFL) throw ZipException("Corrupt GZIP trailer")
        // Another file follows only when there is more to be had now.
        if (`in`.available() > 0 || left > 26) {
            val used: Int
            try {
                val counted = Counted(rest)
                header(counted)
                used = counted.count + 8
            } catch (_: IOException) {
                return true
            }
            inf.reset()
            if (left > used) inf.setInput(buf, len - left + used, left - used)
            return false
        }
        return true
    }

    private class Unclosed(source: InputStream) : FilterInputStream(source) {
        override fun close() {}
    }
    private class Counted(source: InputStream) : FilterInputStream(source) {
        var count = 0
        override fun read(): Int = super.read().also { if (it >= 0) count++ }
    }

    companion object {
        const val GZIP_MAGIC = 0x8b1f
    }
}

class GZIPOutputStream(out: OutputStream, size: Int = 8192, syncFlush: Boolean = false) :
    DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true), size, syncFlush) {
    private val crc = CRC32()

    init {
        ownsDeflater = true
        out.write(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0, 0, 0, 0, 0))
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        super.write(b, off, len)
        crc.update(b, off, len)
    }

    override fun finish() {
        if (def.finished()) return
        super.finish()
        val sum = crc.value
        val size = def.bytesRead
        out.write(ByteArray(8) { i -> ((if (i < 4) sum else size) ushr (8 * (i and 3))).toByte() })
    }
}
