package java.nio

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.ShortVar
import kotlinx.cinterop.plus
import kotlinx.cinterop.pointed
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import platform.posix.memcmp
import platform.posix.memcpy
import platform.posix.memmove

/** A direct buffer or one over an array: the same loads and stores either way (see [Buffer]). */
class ByteBuffer internal constructor(
    base: CPointer<ByteVar>,
    owner: Any?,
    private val heap: ByteArray?,
    private val heapOffset: Int,
    capacity: Int,
    direct: Boolean,
    readOnly: Boolean,
) : Buffer(base, owner, capacity, direct, readOnly), Comparable<ByteBuffer> {
    /** Whether values are in this phone's own order; false for the big endian every buffer starts in. */
    private var native = false

    fun order(): ByteOrder = if (native) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    fun order(order: ByteOrder): ByteBuffer { native = order === ByteOrder.LITTLE_ENDIAN; return this }

    fun position(newPosition: Int): ByteBuffer { movePosition(newPosition); return this }
    fun limit(newLimit: Int): ByteBuffer { moveLimit(newLimit); return this }
    fun mark(): ByteBuffer { marked = pos; return this }
    fun reset(): ByteBuffer { backToMark(); return this }
    fun clear(): ByteBuffer { pos = 0; lim = cap; marked = -1; return this }
    fun flip(): ByteBuffer { lim = pos; pos = 0; marked = -1; return this }
    fun rewind(): ByteBuffer { pos = 0; marked = -1; return this }

    override fun hasArray(): Boolean = heap != null && !isReadOnly
    override fun arrayOffset(): Int { array(); return heapOffset }
    fun array(): ByteArray {
        val array = heap ?: throw UnsupportedOperationException("a direct buffer has no array")
        if (isReadOnly) throw ReadOnlyBufferException()
        return array
    }

    private fun at(index: Int): CPointer<ByteVar> = (base + index)!!

    // One byte.
    fun get(): Byte = at(nextGet(1)).pointed.value
    operator fun get(index: Int): Byte { checkIndex(index, 1); return at(index).pointed.value }
    fun put(b: Byte): ByteBuffer { at(nextPut(1)).pointed.value = b; return this }
    fun put(index: Int, b: Byte): ByteBuffer { checkPutIndex(index, 1); at(index).pointed.value = b; return this }

    // Many bytes.
    fun get(dst: ByteArray): ByteBuffer = get(dst, 0, dst.size)
    fun get(dst: ByteArray, offset: Int, length: Int): ByteBuffer {
        checkBounds(offset, length, dst.size)
        val from = nextGet(length)
        if (length > 0) memcpy(dst.base() + offset, at(from), length.toULong())
        return this
    }
    fun get(index: Int, dst: ByteArray): ByteBuffer = get(index, dst, 0, dst.size)
    fun get(index: Int, dst: ByteArray, offset: Int, length: Int): ByteBuffer {
        checkBounds(offset, length, dst.size)
        checkIndex(index, length)
        if (length > 0) memcpy(dst.base() + offset, at(index), length.toULong())
        return this
    }
    fun put(src: ByteArray): ByteBuffer = put(src, 0, src.size)
    fun put(src: ByteArray, offset: Int, length: Int): ByteBuffer {
        checkBounds(offset, length, src.size)
        val to = nextPut(length)
        if (length > 0) memmove(at(to), src.base() + offset, length.toULong())
        return this
    }
    fun put(index: Int, src: ByteArray): ByteBuffer = put(index, src, 0, src.size)
    fun put(index: Int, src: ByteArray, offset: Int, length: Int): ByteBuffer {
        checkBounds(offset, length, src.size)
        checkPutIndex(index, length)
        if (length > 0) memmove(at(index), src.base() + offset, length.toULong())
        return this
    }
    fun put(src: ByteBuffer): ByteBuffer {
        if (src === this) throw IllegalArgumentException("the source buffer is this buffer")
        val count = src.remaining()
        val to = nextPut(count)
        if (count > 0) memmove(at(to), src.at(src.nextGet(count)), count.toULong())
        return this
    }
    fun put(index: Int, src: ByteBuffer, offset: Int, length: Int): ByteBuffer {
        checkPutIndex(index, length)
        src.checkIndex(offset, length)
        if (length > 0) memmove(at(index), src.at(offset), length.toULong())
        return this
    }

    // Values. A store at an odd address is fine on arm64.
    private fun loadShort(i: Int): Short {
        val v = at(i).reinterpret<ShortVar>().pointed.value
        return if (native) v else v.reverseBytes()
    }
    private fun loadInt(i: Int): Int {
        val v = at(i).reinterpret<IntVar>().pointed.value
        return if (native) v else v.reverseBytes()
    }
    private fun loadLong(i: Int): Long {
        val v = at(i).reinterpret<LongVar>().pointed.value
        return if (native) v else v.reverseBytes()
    }
    private fun loadFloat(i: Int): Float =
        if (native) at(i).reinterpret<FloatVar>().pointed.value else Float.fromBits(loadInt(i))
    private fun loadDouble(i: Int): Double =
        if (native) at(i).reinterpret<DoubleVar>().pointed.value else Double.fromBits(loadLong(i))
    private fun storeShort(i: Int, v: Short) {
        at(i).reinterpret<ShortVar>().pointed.value = if (native) v else v.reverseBytes()
    }
    private fun storeInt(i: Int, v: Int) {
        at(i).reinterpret<IntVar>().pointed.value = if (native) v else v.reverseBytes()
    }
    private fun storeLong(i: Int, v: Long) {
        at(i).reinterpret<LongVar>().pointed.value = if (native) v else v.reverseBytes()
    }
    private fun storeFloat(i: Int, v: Float) {
        if (native) at(i).reinterpret<FloatVar>().pointed.value = v else storeInt(i, v.toRawBits())
    }
    private fun storeDouble(i: Int, v: Double) {
        if (native) at(i).reinterpret<DoubleVar>().pointed.value = v else storeLong(i, v.toRawBits())
    }

    val short: Short get() = loadShort(nextGet(2))
    fun getShort(): Short = loadShort(nextGet(2))
    fun getShort(index: Int): Short { checkIndex(index, 2); return loadShort(index) }
    fun putShort(value: Short): ByteBuffer { storeShort(nextPut(2), value); return this }
    fun putShort(index: Int, value: Short): ByteBuffer { checkPutIndex(index, 2); storeShort(index, value); return this }

    val char: Char get() = getChar()
    fun getChar(): Char = (loadShort(nextGet(2)).toInt() and 0xFFFF).toChar()
    fun getChar(index: Int): Char = (getShort(index).toInt() and 0xFFFF).toChar()
    fun putChar(value: Char): ByteBuffer = putShort(value.code.toShort())
    fun putChar(index: Int, value: Char): ByteBuffer = putShort(index, value.code.toShort())

    val int: Int get() = loadInt(nextGet(4))
    fun getInt(): Int = loadInt(nextGet(4))
    fun getInt(index: Int): Int { checkIndex(index, 4); return loadInt(index) }
    fun putInt(value: Int): ByteBuffer { storeInt(nextPut(4), value); return this }
    fun putInt(index: Int, value: Int): ByteBuffer { checkPutIndex(index, 4); storeInt(index, value); return this }

    val long: Long get() = loadLong(nextGet(8))
    fun getLong(): Long = loadLong(nextGet(8))
    fun getLong(index: Int): Long { checkIndex(index, 8); return loadLong(index) }
    fun putLong(value: Long): ByteBuffer { storeLong(nextPut(8), value); return this }
    fun putLong(index: Int, value: Long): ByteBuffer { checkPutIndex(index, 8); storeLong(index, value); return this }

    val float: Float get() = loadFloat(nextGet(4))
    fun getFloat(): Float = loadFloat(nextGet(4))
    fun getFloat(index: Int): Float { checkIndex(index, 4); return loadFloat(index) }
    fun putFloat(value: Float): ByteBuffer { storeFloat(nextPut(4), value); return this }
    fun putFloat(index: Int, value: Float): ByteBuffer { checkPutIndex(index, 4); storeFloat(index, value); return this }

    val double: Double get() = loadDouble(nextGet(8))
    fun getDouble(): Double = loadDouble(nextGet(8))
    fun getDouble(index: Int): Double { checkIndex(index, 8); return loadDouble(index) }
    fun putDouble(value: Double): ByteBuffer { storeDouble(nextPut(8), value); return this }
    fun putDouble(index: Int, value: Double): ByteBuffer { checkPutIndex(index, 8); storeDouble(index, value); return this }

    // Views.
    private fun view(from: Int, size: Int, readOnly: Boolean) =
        ByteBuffer(at(from), owner, heap, heapOffset + from, size, isDirect, readOnly)

    /** Starts big endian, whatever this one's order, as the JDK's does. */
    fun duplicate(): ByteBuffer = view(0, cap, isReadOnly).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun asReadOnlyBuffer(): ByteBuffer = view(0, cap, true).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun slice(): ByteBuffer = view(pos, remaining(), isReadOnly)
    fun slice(index: Int, length: Int): ByteBuffer { checkBounds(index, length, lim); return view(index, length, isReadOnly) }

    fun asFloatBuffer() = FloatBuffer(at(pos), owner, null, 0, remaining() shr 2, isDirect, isReadOnly, native)
    fun asShortBuffer() = ShortBuffer(at(pos), owner, null, 0, remaining() shr 1, isDirect, isReadOnly, native)
    fun asIntBuffer() = IntBuffer(at(pos), owner, null, 0, remaining() shr 2, isDirect, isReadOnly, native)
    fun asLongBuffer() = LongBuffer(at(pos), owner, null, 0, remaining() shr 3, isDirect, isReadOnly, native)
    fun asDoubleBuffer() = DoubleBuffer(at(pos), owner, null, 0, remaining() shr 3, isDirect, isReadOnly, native)

    fun compact(): ByteBuffer {
        if (isReadOnly) throw ReadOnlyBufferException()
        val left = remaining()
        if (left > 0) memmove(base, at(pos), left.toULong())
        pos = left
        lim = cap
        marked = -1
        return this
    }

    override fun equals(other: Any?): Boolean = this === other || other is ByteBuffer &&
        remaining() == other.remaining() &&
        (!hasRemaining() || memcmp(at(pos), other.at(other.pos), remaining().toULong()) == 0)

    override fun hashCode(): Int {
        var h = 1
        for (i in lim - 1 downTo pos) h = 31 * h + at(i).pointed.value
        return h
    }

    override fun compareTo(other: ByteBuffer): Int {
        val n = minOf(remaining(), other.remaining())
        for (i in 0 until n) {
            val c = at(pos + i).pointed.value.compareTo(other.at(other.pos + i).pointed.value)
            if (c != 0) return c
        }
        return remaining() - other.remaining()
    }

    companion object {
        fun allocate(capacity: Int): ByteBuffer {
            if (capacity < 0) throw IllegalArgumentException("capacity < 0: ($capacity < 0)")
            return wrap(ByteArray(capacity))
        }

        fun allocateDirect(capacity: Int): ByteBuffer {
            if (capacity < 0) throw IllegalArgumentException("capacity < 0: ($capacity < 0)")
            val block = NativeBlock(capacity.toLong())
            return ByteBuffer(block.pointer, block, null, 0, capacity, direct = true, readOnly = false)
        }

        fun wrap(array: ByteArray): ByteBuffer =
            ByteBuffer(array.base(), array, array, 0, array.size, direct = false, readOnly = false)

        fun wrap(array: ByteArray, offset: Int, length: Int): ByteBuffer {
            checkBounds(offset, length, array.size)
            return wrap(array).also { it.lim = offset + length; it.pos = offset }
        }

        /** A direct buffer over memory someone else owns; [owner] is kept for as long as the buffer is. */
        fun over(pointer: CPointer<ByteVar>, capacity: Int, owner: Any?): ByteBuffer =
            ByteBuffer(pointer, owner, null, 0, capacity, direct = true, readOnly = false)
    }
}

internal fun Short.reverseBytes(): Short {
    val v = toInt()
    return ((v shl 8) or ((v ushr 8) and 0xFF)).toShort()
}
internal fun Int.reverseBytes(): Int =
    (this shl 24) or ((this and 0xFF00) shl 8) or ((this ushr 8) and 0xFF00) or (this ushr 24)
internal fun Long.reverseBytes(): Long =
    ((this.toInt().reverseBytes().toLong()) shl 32) or ((this ushr 32).toInt().reverseBytes().toLong() and 0xFFFFFFFFL)
