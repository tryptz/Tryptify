package java.io

import java.nio.channels.FileChannel
import java.nio.checkBounds
import kotlin.concurrent.AtomicInt
import kotlin.native.ref.createCleaner
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.posix.EINTR
import platform.posix.EISDIR
import platform.posix.ENOENT
import platform.posix.EACCES
import platform.posix.F_FULLFSYNC
import platform.posix.O_APPEND
import platform.posix.O_CLOEXEC
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_SYNC
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.SEEK_CUR
import platform.posix.SEEK_SET
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.fstat
import platform.posix.fsync
import platform.posix.ftruncate
import platform.posix.lseek
import platform.posix.pread
import platform.posix.pwrite
import platform.posix.stat

class SyncFailedException(message: String) : IOException(message)

/** An open file of the system's. One made here from a stream is closed with the stream. */
class FileDescriptor internal constructor(number: Int) {
    constructor() : this(-1)

    private val fd = AtomicInt(number)

    /** The system's number, -1 when closed. */
    val int: Int get() = fd.value
    fun valid(): Boolean = fd.value >= 0

    /** Waits until what was written is on the disk itself, not in its cache. */
    fun sync() {
        val n = fd.value
        if (n < 0 || (fcntl(n, F_FULLFSYNC) != 0 && fsync(n) != 0)) throw SyncFailedException("sync failed")
    }

    internal fun close() {
        val n = fd.getAndSet(-1)
        if (n >= 0) platform.posix.close(n)
    }

    internal fun number(): Int {
        val n = fd.value
        if (n < 0) throw IOException("Stream Closed")
        return n
    }

    companion object {
        /** A descriptor someone else opened, for a stream over it. Closing the stream closes it. */
        fun of(number: Int): FileDescriptor = FileDescriptor(number)
    }
}

/** The system calls, with a call cut short by a signal made again. */
internal object Fd {
    fun open(file: File, flags: Int): FileDescriptor {
        if (file.path.isEmpty()) throw FileNotFoundException("open failed: ENOENT (No such file or directory)")
        val fd = openFd(file.real, flags or O_CLOEXEC, 438)
        if (fd < 0) throw missing(file, errno)
        val isDirectory = memScoped {
            val st = alloc<stat>()
            fstat(fd, st.ptr) == 0 && (st.st_mode.toInt() and S_IFMT.toInt()) == S_IFDIR.toInt()
        }
        if (isDirectory) {
            platform.posix.close(fd)
            throw missing(file, EISDIR)
        }
        return FileDescriptor(fd)
    }

    private fun missing(file: File, error: Int): FileNotFoundException {
        val name = when (error) { ENOENT -> "ENOENT "; EISDIR -> "EISDIR "; EACCES -> "EACCES "; else -> "" }
        return FileNotFoundException("${file.path}: open failed: $name(${systemError(error)})")
    }

    /** Bytes read, or -1 at the end. */
    fun read(fd: Int, b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (true) {
            val n = b.usePinned { platform.posix.read(fd, it.addressOf(off), len.convert()) }.toInt()
            if (n > 0) return n
            if (n == 0) return -1
            if (errno != EINTR) throw IOException("read failed: ${systemError(errno)}")
        }
    }

    fun write(fd: Int, b: ByteArray, off: Int, len: Int) {
        if (len == 0) return
        b.usePinned { writeAll(fd, it.addressOf(off), len, null) }
    }

    /** All of it, at [position] or where the file stands. */
    fun writeAll(fd: Int, from: CPointer<ByteVar>, len: Int, position: Long?) {
        var done = 0
        while (done < len) {
            val at = from + done
            val n = if (position == null) {
                platform.posix.write(fd, at, (len - done).convert())
            } else {
                pwrite(fd, at, (len - done).convert(), position + done)
            }
            if (n >= 0) {
                done += n.toInt()
            } else if (errno != EINTR) {
                throw IOException("write failed: ${systemError(errno)}")
            }
        }
    }

    fun readAt(fd: Int, to: CPointer<ByteVar>, len: Int, position: Long?): Int {
        if (len == 0) return 0
        while (true) {
            val n = (if (position == null) platform.posix.read(fd, to, len.convert()) else pread(fd, to, len.convert(), position)).toInt()
            if (n > 0) return n
            if (n == 0) return -1
            if (errno != EINTR) throw IOException("read failed: ${systemError(errno)}")
        }
    }

    fun position(fd: Int): Long = moved(lseek(fd, 0, SEEK_CUR))
    fun seek(fd: Int, to: Long): Long = moved(lseek(fd, to, SEEK_SET))
    private fun moved(at: Long): Long {
        if (at < 0) throw IOException("seek failed: ${systemError(errno)}")
        return at
    }

    fun size(fd: Int): Long = memScoped {
        val st = alloc<stat>()
        if (fstat(fd, st.ptr) != 0) throw IOException("stat failed: ${systemError(errno)}")
        st.st_size
    }

    fun isRegular(fd: Int): Boolean = memScoped {
        val st = alloc<stat>()
        fstat(fd, st.ptr) == 0 && (st.st_mode.toInt() and S_IFMT.toInt()) == S_IFREG.toInt()
    }

    fun truncate(fd: Int, size: Long) {
        if (ftruncate(fd, size) != 0) throw IOException("truncate failed: ${systemError(errno)}")
    }
}

/** Closes a file its stream was dropped without closing, as Java's cleaner does. */
@Suppress("unused")
internal class Leak(fd: FileDescriptor) {
    private val cleaner = createCleaner(fd) { it.close() }
}

class FileInputStream private constructor(private val descriptor: FileDescriptor, owned: Boolean) : InputStream() {
    constructor(file: File) : this(Fd.open(file, O_RDONLY), true)
    constructor(path: String) : this(File(path))
    constructor(descriptor: FileDescriptor) : this(descriptor, false)

    private val leak = if (owned) Leak(descriptor) else null

    val fd: FileDescriptor get() = descriptor
    fun getFD(): FileDescriptor = descriptor
    val channel: FileChannel by lazy { FileChannel(descriptor, readable = true, writable = false) }
    fun getChannel(): FileChannel = channel

    override fun read(): Int {
        val one = ByteArray(1)
        return if (Fd.read(descriptor.number(), one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        return Fd.read(descriptor.number(), b, off, len)
    }
    override fun skip(n: Long): Long {
        if (n < 0) throw IOException("skip < 0")
        val fd = descriptor.number()
        if (!Fd.isRegular(fd)) return super.skip(n)
        val at = Fd.position(fd)
        return Fd.seek(fd, at + n) - at
    }
    override fun available(): Int {
        val fd = descriptor.number()
        if (!Fd.isRegular(fd)) return 0
        return (Fd.size(fd) - Fd.position(fd)).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }
    override fun close() = descriptor.close()
}

class FileOutputStream private constructor(private val descriptor: FileDescriptor, owned: Boolean) : OutputStream() {
    constructor(file: File, append: Boolean = false) :
        this(Fd.open(file, O_WRONLY or O_CREAT or (if (append) O_APPEND else O_TRUNC)), true)
    constructor(path: String, append: Boolean = false) : this(File(path), append)
    constructor(descriptor: FileDescriptor) : this(descriptor, false)

    private val leak = if (owned) Leak(descriptor) else null

    val fd: FileDescriptor get() = descriptor
    fun getFD(): FileDescriptor = descriptor
    val channel: FileChannel by lazy { FileChannel(descriptor, readable = false, writable = true) }
    fun getChannel(): FileChannel = channel

    override fun write(b: Int) = Fd.write(descriptor.number(), byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        Fd.write(descriptor.number(), b, off, len)
    }
    override fun close() = descriptor.close()
}

class RandomAccessFile(file: File, mode: String) : DataInput, DataOutput, Closeable {
    constructor(path: String, mode: String) : this(File(path), mode)

    private val writable = mode != "r"
    private val descriptor = Fd.open(
        file,
        when (mode) {
            "r" -> O_RDONLY
            "rw" -> O_RDWR or O_CREAT
            "rws", "rwd" -> O_RDWR or O_CREAT or O_SYNC
            else -> throw IllegalArgumentException("Illegal mode \"$mode\" must be one of \"r\", \"rw\", \"rws\", or \"rwd\"")
        },
    )
    private val leak = Leak(descriptor)
    private val eight = ByteArray(8)

    val fd: FileDescriptor get() = descriptor
    fun getFD(): FileDescriptor = descriptor
    val channel: FileChannel by lazy { FileChannel(descriptor, readable = true, writable = writable) }
    fun getChannel(): FileChannel = channel

    val filePointer: Long get() = Fd.position(descriptor.number())
    fun getFilePointer(): Long = filePointer
    fun length(): Long = Fd.size(descriptor.number())
    fun seek(pos: Long) {
        if (pos < 0) throw IOException("offset < 0: $pos")
        Fd.seek(descriptor.number(), pos)
    }
    fun setLength(newLength: Long) {
        val fd = descriptor.number()
        val at = Fd.position(fd)
        Fd.truncate(fd, newLength)
        if (at > newLength) Fd.seek(fd, newLength)
    }

    fun read(): Int = if (Fd.read(descriptor.number(), eight, 0, 1) < 0) -1 else eight[0].toInt() and 0xFF
    fun read(b: ByteArray): Int = read(b, 0, b.size)
    fun read(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        return Fd.read(descriptor.number(), b, off, len)
    }
    override fun readFully(b: ByteArray) = readFully(b, 0, b.size)
    override fun readFully(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        var n = 0
        while (n < len) {
            val got = Fd.read(descriptor.number(), b, off + n, len - n)
            if (got < 0) throw EOFException()
            n += got
        }
    }
    override fun skipBytes(n: Int): Int {
        if (n <= 0) return 0
        val at = filePointer
        val to = minOf(at + n, length())
        if (to <= at) return 0
        seek(to)
        return (to - at).toInt()
    }
    override fun readBoolean(): Boolean = readUnsignedByte() != 0
    override fun readByte(): Byte = readUnsignedByte().toByte()
    override fun readUnsignedByte(): Int { val c = read(); if (c < 0) throw EOFException(); return c }
    override fun readShort(): Short = readUnsignedShort().toShort()
    override fun readUnsignedShort(): Int {
        readFully(eight, 0, 2)
        return ((eight[0].toInt() and 0xFF) shl 8) or (eight[1].toInt() and 0xFF)
    }
    override fun readChar(): Char = readUnsignedShort().toChar()
    override fun readInt(): Int { readFully(eight, 0, 4); return intAt(eight, 0) }
    override fun readLong(): Long { readFully(eight, 0, 8); return longAt(eight, 0) }
    override fun readFloat(): Float = Float.fromBits(readInt())
    override fun readDouble(): Double = Double.fromBits(readLong())
    override fun readUTF(): String {
        val bytes = ByteArray(readUnsignedShort())
        readFully(bytes)
        return fromModifiedUtf8(bytes)
    }
    fun readLine(): String? {
        val out = StringBuilder()
        while (true) {
            when (val c = read()) {
                -1 -> return if (out.isEmpty()) null else out.toString()
                '\n'.code -> return out.toString()
                '\r'.code -> {
                    val at = filePointer
                    if (read() != '\n'.code) seek(at)
                    return out.toString()
                }
                else -> out.append(c.toChar())
            }
        }
    }

    override fun write(b: Int) { eight[0] = b.toByte(); write(eight, 0, 1) }
    override fun write(b: ByteArray) = write(b, 0, b.size)
    override fun write(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        Fd.write(descriptor.number(), b, off, len)
    }
    override fun writeBoolean(v: Boolean) = write(if (v) 1 else 0)
    override fun writeByte(v: Int) = write(v)
    override fun writeShort(v: Int) { eight[0] = (v ushr 8).toByte(); eight[1] = v.toByte(); write(eight, 0, 2) }
    override fun writeChar(v: Int) = writeShort(v)
    override fun writeInt(v: Int) { putInt(eight, 0, v); write(eight, 0, 4) }
    override fun writeLong(v: Long) {
        putInt(eight, 0, (v ushr 32).toInt())
        putInt(eight, 4, v.toInt())
        write(eight, 0, 8)
    }
    override fun writeFloat(v: Float) = writeInt(v.toBits())
    override fun writeDouble(v: Double) = writeLong(v.toBits())
    override fun writeBytes(s: String) = write(ByteArray(s.length) { s[it].code.toByte() })
    override fun writeChars(s: String) = s.forEach { writeChar(it.code) }
    override fun writeUTF(s: String) = write(modifiedUtf8(s))

    override fun close() = descriptor.close()
}
