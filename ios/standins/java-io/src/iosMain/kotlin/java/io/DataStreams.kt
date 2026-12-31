package java.io

import java.nio.checkBounds

interface DataInput {
    fun readFully(b: ByteArray)
    fun readFully(b: ByteArray, off: Int, len: Int)
    fun skipBytes(n: Int): Int
    fun readBoolean(): Boolean
    fun readByte(): Byte
    fun readUnsignedByte(): Int
    fun readShort(): Short
    fun readUnsignedShort(): Int
    fun readChar(): Char
    fun readInt(): Int
    fun readLong(): Long
    fun readFloat(): Float
    fun readDouble(): Double
    fun readUTF(): String
}

interface DataOutput {
    fun write(b: Int)
    fun write(b: ByteArray)
    fun write(b: ByteArray, off: Int, len: Int)
    fun writeBoolean(v: Boolean)
    fun writeByte(v: Int)
    fun writeShort(v: Int)
    fun writeChar(v: Int)
    fun writeInt(v: Int)
    fun writeLong(v: Long)
    fun writeFloat(v: Float)
    fun writeDouble(v: Double)
    fun writeBytes(s: String)
    fun writeChars(s: String)
    fun writeUTF(s: String)
}

internal fun intAt(b: ByteArray, i: Int): Int =
    (b[i].toInt() shl 24) or ((b[i + 1].toInt() and 0xFF) shl 16) or ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)

internal fun longAt(b: ByteArray, i: Int): Long = (intAt(b, i).toLong() shl 32) or (intAt(b, i + 4).toLong() and 0xFFFFFFFFL)

internal fun putInt(b: ByteArray, i: Int, v: Int) {
    b[i] = (v ushr 24).toByte()
    b[i + 1] = (v ushr 16).toByte()
    b[i + 2] = (v ushr 8).toByte()
    b[i + 3] = v.toByte()
}

/** Java's own UTF-8: a NUL is two bytes, and each half of a pair is written by itself in three. */
internal fun modifiedUtf8(s: String): ByteArray {
    var size = 0L
    for (c in s) size += if (c.code in 1..0x7F) 1 else if (c.code < 0x800) 2 else 3
    if (size > 65535) throw UTFDataFormatException("encoded string too long: $size bytes")
    val out = ByteArray(size.toInt() + 2)
    out[0] = (size.toInt() ushr 8).toByte()
    out[1] = size.toByte()
    var n = 2
    for (ch in s) {
        val c = ch.code
        when {
            c in 1..0x7F -> out[n++] = c.toByte()
            c < 0x800 -> {
                out[n++] = (0xC0 or (c shr 6)).toByte()
                out[n++] = (0x80 or (c and 0x3F)).toByte()
            }
            else -> {
                out[n++] = (0xE0 or (c shr 12)).toByte()
                out[n++] = (0x80 or ((c shr 6) and 0x3F)).toByte()
                out[n++] = (0x80 or (c and 0x3F)).toByte()
            }
        }
    }
    return out
}

internal fun fromModifiedUtf8(b: ByteArray): String {
    val out = StringBuilder(b.size)
    var i = 0
    while (i < b.size) {
        val c = b[i].toInt() and 0xFF
        fun next(k: Int): Int {
            if (i + k >= b.size) throw UTFDataFormatException("malformed input: partial character at end")
            val x = b[i + k].toInt()
            if (x and 0xC0 != 0x80) throw UTFDataFormatException("malformed input around byte ${i + k}")
            return x and 0x3F
        }
        when (c shr 4) {
            in 0..7 -> { out.append(c.toChar()); i++ }
            12, 13 -> { out.append((((c and 0x1F) shl 6) or next(1)).toChar()); i += 2 }
            14 -> { out.append((((c and 0x0F) shl 12) or (next(1) shl 6) or next(2)).toChar()); i += 3 }
            else -> throw UTFDataFormatException("malformed input around byte $i")
        }
    }
    return out.toString()
}

class DataInputStream(source: InputStream) : FilterInputStream(source), DataInput {
    private val eight = ByteArray(8)

    override fun readFully(b: ByteArray) = readFully(b, 0, b.size)
    override fun readFully(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        var n = 0
        while (n < len) {
            val got = `in`.read(b, off + n, len - n)
            if (got < 0) throw EOFException()
            n += got
        }
    }
    override fun skipBytes(n: Int): Int {
        var total = 0
        while (total < n) {
            val k = `in`.skip((n - total).toLong()).toInt()
            if (k <= 0) break
            total += k
        }
        return total
    }
    override fun readUnsignedByte(): Int {
        val c = `in`.read()
        if (c < 0) throw EOFException()
        return c
    }
    override fun readBoolean(): Boolean = readUnsignedByte() != 0
    override fun readByte(): Byte = readUnsignedByte().toByte()
    override fun readUnsignedShort(): Int {
        readFully(eight, 0, 2)
        return ((eight[0].toInt() and 0xFF) shl 8) or (eight[1].toInt() and 0xFF)
    }
    override fun readShort(): Short = readUnsignedShort().toShort()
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
}

class DataOutputStream(out: OutputStream) : FilterOutputStream(out), DataOutput {
    private val eight = ByteArray(8)
    private var written = 0

    private fun count(n: Int) { written = if (written + n < 0) Int.MAX_VALUE else written + n }

    override fun write(b: Int) { out.write(b); count(1) }
    override fun write(b: ByteArray) = write(b, 0, b.size)
    override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count(len) }
    override fun writeBoolean(v: Boolean) = write(if (v) 1 else 0)
    override fun writeByte(v: Int) = write(v)
    override fun writeShort(v: Int) {
        eight[0] = (v ushr 8).toByte()
        eight[1] = v.toByte()
        write(eight, 0, 2)
    }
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
    fun size(): Int = written
}
