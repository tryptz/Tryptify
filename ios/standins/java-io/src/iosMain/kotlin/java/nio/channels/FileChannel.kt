package java.nio.channels

import java.io.Closeable
import java.io.Fd
import java.io.FileDescriptor
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlinx.cinterop.plus

open class ClosedChannelException : IOException()
class NonReadableChannelException : IllegalStateException()
class NonWritableChannelException : IllegalStateException()

interface Channel : Closeable {
    val isOpen: Boolean
}

interface ReadableByteChannel : Channel {
    fun read(dst: ByteBuffer): Int
}

interface WritableByteChannel : Channel {
    fun write(src: ByteBuffer): Int
}

interface ByteChannel : ReadableByteChannel, WritableByteChannel

/** The file of the stream it came from: the two share one position, and either one's close closes both. */
class FileChannel internal constructor(
    private val descriptor: FileDescriptor,
    private val readable: Boolean,
    private val writable: Boolean,
) : ByteChannel {
    override val isOpen: Boolean get() = descriptor.valid()

    private fun fd(): Int = if (descriptor.valid()) descriptor.number() else throw ClosedChannelException()

    override fun read(dst: ByteBuffer): Int = readInto(dst, null)
    fun read(dst: ByteBuffer, position: Long): Int {
        require(position >= 0) { "Negative position" }
        return readInto(dst, position)
    }

    private fun readInto(dst: ByteBuffer, position: Long?): Int {
        val fd = fd()
        if (!readable) throw NonReadableChannelException()
        val n = Fd.readAt(fd, (dst.base + dst.position())!!, dst.remaining(), position)
        if (n > 0) dst.position(dst.position() + n)
        return n
    }

    override fun write(src: ByteBuffer): Int = writeFrom(src, null)
    fun write(src: ByteBuffer, position: Long): Int {
        require(position >= 0) { "Negative position" }
        return writeFrom(src, position)
    }

    private fun writeFrom(src: ByteBuffer, position: Long?): Int {
        val fd = fd()
        if (!writable) throw NonWritableChannelException()
        val n = src.remaining()
        Fd.writeAll(fd, (src.base + src.position())!!, n, position)
        src.position(src.limit())
        return n
    }

    fun position(): Long = Fd.position(fd())
    fun position(newPosition: Long): FileChannel { Fd.seek(fd(), newPosition); return this }
    fun size(): Long = Fd.size(fd())
    fun truncate(size: Long): FileChannel {
        val fd = fd()
        if (!writable) throw NonWritableChannelException()
        if (size < Fd.size(fd)) Fd.truncate(fd, size)
        if (Fd.position(fd) > size) Fd.seek(fd, size)
        return this
    }
    fun force(@Suppress("UNUSED_PARAMETER") metaData: Boolean) { fd(); descriptor.sync() }

    fun transferTo(position: Long, count: Long, target: WritableByteChannel): Long {
        val buffer = ByteBuffer.allocate(65536)
        var done = 0L
        while (done < count) {
            buffer.clear()
            buffer.limit(minOf(count - done, buffer.capacity().toLong()).toInt())
            if (read(buffer, position + done) <= 0) break
            buffer.flip()
            while (buffer.hasRemaining()) done += target.write(buffer)
        }
        return done
    }
    fun transferFrom(src: ReadableByteChannel, position: Long, count: Long): Long {
        val buffer = ByteBuffer.allocate(65536)
        var done = 0L
        while (done < count) {
            buffer.clear()
            buffer.limit(minOf(count - done, buffer.capacity().toLong()).toInt())
            if (src.read(buffer) <= 0) break
            buffer.flip()
            done += write(buffer, position + done)
        }
        return done
    }

    override fun close() = descriptor.close()
}

object Channels {
    fun newChannel(input: InputStream): ReadableByteChannel = object : ReadableByteChannel {
        override var isOpen = true
        override fun read(dst: ByteBuffer): Int {
            val bytes = ByteArray(minOf(dst.remaining(), 65536))
            val n = input.read(bytes, 0, bytes.size)
            if (n > 0) dst.put(bytes, 0, n)
            return n
        }
        override fun close() { isOpen = false; input.close() }
    }

    fun newChannel(output: OutputStream): WritableByteChannel = object : WritableByteChannel {
        override var isOpen = true
        override fun write(src: ByteBuffer): Int {
            val bytes = ByteArray(src.remaining())
            src.get(bytes)
            output.write(bytes)
            return bytes.size
        }
        override fun close() { isOpen = false; output.close() }
    }

    fun newInputStream(channel: ReadableByteChannel): InputStream = object : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int = channel.read(ByteBuffer.wrap(b, off, len))
        override fun close() = channel.close()
    }
}
