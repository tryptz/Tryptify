package java.util.zip

import java.nio.checkBounds
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.zlib.adler32
import platform.zlib.crc32

interface Checksum {
    val value: Long
    fun update(b: Int)
    fun update(b: ByteArray) = update(b, 0, b.size)
    fun update(b: ByteArray, off: Int, len: Int)
    fun reset()
}

class CRC32 : Checksum {
    private var sum = 0uL
    override val value: Long get() = sum.toLong()
    fun getValue(): Long = value
    override fun update(b: Int) = update(byteArrayOf(b.toByte()), 0, 1)
    override fun update(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        if (len > 0) sum = b.usePinned { crc32(sum.convert(), it.addressOf(off).reinterpret(), len.convert()) }.convert()
    }
    override fun reset() { sum = 0uL }
}

class Adler32 : Checksum {
    private var sum = 1uL
    override val value: Long get() = sum.toLong()
    fun getValue(): Long = value
    override fun update(b: Int) = update(byteArrayOf(b.toByte()), 0, 1)
    override fun update(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        if (len > 0) sum = b.usePinned { adler32(sum.convert(), it.addressOf(off).reinterpret(), len.convert()) }.convert()
    }
    override fun reset() { sum = 1uL }
}

class CheckedInputStream(source: java.io.InputStream, val checksum: Checksum) : java.io.FilterInputStream(source) {
    override fun read(): Int = super.read().also { if (it >= 0) checksum.update(it) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) checksum.update(b, off, it) }
}

class CheckedOutputStream(out: java.io.OutputStream, val checksum: Checksum) : java.io.FilterOutputStream(out) {
    override fun write(b: Int) { out.write(b); checksum.update(b) }
    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); checksum.update(b, off, len) }
}
