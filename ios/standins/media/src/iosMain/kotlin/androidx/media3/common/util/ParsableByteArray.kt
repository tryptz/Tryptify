package androidx.media3.common.util

/** Bytes with a place in them, read big endian unless the name says otherwise. */
class ParsableByteArray(data: ByteArray, limit: Int) {
    constructor() : this(ByteArray(0), 0)
    constructor(limit: Int) : this(ByteArray(limit), limit)
    constructor(data: ByteArray) : this(data, data.size)

    private var bytes: ByteArray = data
    private var place = 0
    private var end = limit

    fun getData(): ByteArray = bytes
    val data: ByteArray get() = bytes
    fun getPosition(): Int = place
    var position: Int
        get() = place
        set(value) = setPosition(value)

    fun setPosition(position: Int) {
        require(position in 0..end)
        place = position
    }

    fun limit(): Int = end
    fun setLimit(limit: Int) {
        require(limit in 0..bytes.size)
        end = limit
    }

    fun capacity(): Int = bytes.size
    fun bytesLeft(): Int = end - place

    fun reset(limit: Int) = reset(if (bytes.size < limit) ByteArray(limit) else bytes, limit)
    fun reset(data: ByteArray) = reset(data, data.size)
    fun reset(data: ByteArray, limit: Int) {
        bytes = data
        end = limit
        place = 0
    }

    fun ensureCapacity(requiredCapacity: Int) {
        if (requiredCapacity > bytes.size) bytes = bytes.copyOf(requiredCapacity)
    }

    fun skipBytes(bytes: Int) = setPosition(place + bytes)

    fun readBytes(buffer: ByteArray, offset: Int, length: Int) {
        if (length > bytesLeft()) throw IndexOutOfBoundsException()
        bytes.copyInto(buffer, offset, place, place + length)
        place += length
    }

    private fun next(): Int {
        if (place >= end) throw IndexOutOfBoundsException()
        return bytes[place++].toInt() and 0xFF
    }

    fun peekUnsignedByte(): Int = bytes[place].toInt() and 0xFF
    fun readUnsignedByte(): Int = next()
    fun readUnsignedShort(): Int = (next() shl 8) or next()
    fun readLittleEndianUnsignedShort(): Int = next() or (next() shl 8)
    fun readShort(): Short = readUnsignedShort().toShort()
    fun readUnsignedInt24(): Int = (next() shl 16) or (next() shl 8) or next()
    fun readInt(): Int = (next() shl 24) or (next() shl 16) or (next() shl 8) or next()
    fun readLittleEndianInt(): Int = next() or (next() shl 8) or (next() shl 16) or (next() shl 24)
    fun readUnsignedInt(): Long = readInt().toLong() and 0xFFFFFFFFL
    fun readLittleEndianUnsignedInt(): Long = readLittleEndianInt().toLong() and 0xFFFFFFFFL
    fun readLong(): Long = (readUnsignedInt() shl 32) or readUnsignedInt()
    fun readLittleEndianLong(): Long = readLittleEndianUnsignedInt() or (readLittleEndianUnsignedInt() shl 32)

    fun readString(length: Int): String {
        if (length > bytesLeft()) throw IndexOutOfBoundsException()
        return bytes.decodeToString(place, place + length).also { place += length }
    }

    fun readNullTerminatedString(length: Int): String {
        val s = readString(length)
        return if (s.endsWith('\u0000')) s.dropLast(1) else s
    }
}
