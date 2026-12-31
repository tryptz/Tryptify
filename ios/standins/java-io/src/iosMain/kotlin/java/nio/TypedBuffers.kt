package java.nio

// The typed buffers are one text four or five times over: Kotlin has no class
// over "a primitive" that would not box each sample. A change to one is a
// change to all.

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.DoubleVar
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.LongVar
import kotlinx.cinterop.ShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import platform.posix.memcpy
import platform.posix.memmove

class FloatBuffer internal constructor(
    base: CPointer<ByteVar>,
    owner: Any?,
    private val heap: FloatArray?,
    private val heapOffset: Int,
    capacity: Int,
    direct: Boolean,
    readOnly: Boolean,
    private val native: Boolean,
) : Buffer(base, owner, capacity, direct, readOnly), Comparable<FloatBuffer> {
    private val cells: CPointer<FloatVar> get() = base.reinterpret()

    fun order(): ByteOrder = if (native) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    fun position(newPosition: Int): FloatBuffer { movePosition(newPosition); return this }
    fun limit(newLimit: Int): FloatBuffer { moveLimit(newLimit); return this }
    fun mark(): FloatBuffer { marked = pos; return this }
    fun reset(): FloatBuffer { backToMark(); return this }
    fun clear(): FloatBuffer { pos = 0; lim = cap; marked = -1; return this }
    fun flip(): FloatBuffer { lim = pos; pos = 0; marked = -1; return this }
    fun rewind(): FloatBuffer { pos = 0; marked = -1; return this }

    override fun hasArray(): Boolean = heap != null && !isReadOnly
    override fun arrayOffset(): Int { array(); return heapOffset }
    fun array(): FloatArray {
        val array = heap ?: throw UnsupportedOperationException("this buffer has no array")
        if (isReadOnly) throw ReadOnlyBufferException()
        return array
    }

    private fun load(i: Int): Float { val v = cells[i]; return if (native) v else Float.fromBits(v.toRawBits().reverseBytes()) }
    private fun store(i: Int, v: Float) { cells[i] = if (native) v else Float.fromBits(v.toRawBits().reverseBytes()) }

    fun get(): Float = load(nextGet(1))
    operator fun get(index: Int): Float { checkIndex(index, 1); return load(index) }
    fun put(v: Float): FloatBuffer { store(nextPut(1), v); return this }
    fun put(index: Int, v: Float): FloatBuffer { checkPutIndex(index, 1); store(index, v); return this }

    fun get(dst: FloatArray): FloatBuffer = get(dst, 0, dst.size)
    fun get(dst: FloatArray, offset: Int, length: Int): FloatBuffer {
        checkBounds(offset, length, dst.size)
        val from = nextGet(length)
        if (length == 0) return this
        if (native) {
            dst.usePinned { memcpy(it.addressOf(offset), cells + from, length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) dst[offset + i] = load(from + i)
        }
        return this
    }
    fun put(src: FloatArray): FloatBuffer = put(src, 0, src.size)
    fun put(src: FloatArray, offset: Int, length: Int): FloatBuffer {
        checkBounds(offset, length, src.size)
        val to = nextPut(length)
        if (length == 0) return this
        if (native) {
            src.usePinned { memmove(cells + to, it.addressOf(offset), length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) store(to + i, src[offset + i])
        }
        return this
    }
    fun put(src: FloatBuffer): FloatBuffer {
        if (src === this) throw IllegalArgumentException("the source buffer is this buffer")
        val count = src.remaining()
        val to = nextPut(count)
        val from = src.nextGet(count)
        if (count == 0) return this
        if (native == src.native) {
            memmove(cells + to, src.cells + from, count.toULong() * SIZE)
        } else {
            for (i in 0 until count) store(to + i, src.load(from + i))
        }
        return this
    }

    private fun view(from: Int, size: Int, readOnly: Boolean) =
        FloatBuffer((cells + from)!!.reinterpret(), owner, heap, heapOffset + from, size, isDirect, readOnly, native)

    fun duplicate(): FloatBuffer = view(0, cap, isReadOnly).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun asReadOnlyBuffer(): FloatBuffer = view(0, cap, true).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun slice(): FloatBuffer = view(pos, remaining(), isReadOnly)

    fun compact(): FloatBuffer {
        if (isReadOnly) throw ReadOnlyBufferException()
        val left = remaining()
        if (left > 0) memmove(cells, cells + pos, left.toULong() * SIZE)
        pos = left
        lim = cap
        marked = -1
        return this
    }

    override fun equals(other: Any?): Boolean =
        this === other || other is FloatBuffer && remaining() == other.remaining() && compareTo(other) == 0

    override fun hashCode(): Int {
        var h = 1
        for (i in lim - 1 downTo pos) h = 31 * h + load(i).toInt()
        return h
    }

    override fun compareTo(other: FloatBuffer): Int {
        val n = minOf(remaining(), other.remaining())
        for (i in 0 until n) {
            val c = load(pos + i).compareTo(other.load(other.pos + i))
            if (c != 0) return c
        }
        return remaining() - other.remaining()
    }

    companion object {
        private const val SIZE: ULong = 4uL

        fun allocate(capacity: Int): FloatBuffer {
            if (capacity < 0) throw IllegalArgumentException("capacity < 0: ($capacity < 0)")
            return wrap(FloatArray(capacity))
        }

        fun wrap(array: FloatArray): FloatBuffer {
            val base = if (array.isEmpty()) NOWHERE else array.usePinned { it.addressOf(0).reinterpret<ByteVar>() }
            return FloatBuffer(base, array, array, 0, array.size, direct = false, readOnly = false, native = true)
        }

        fun wrap(array: FloatArray, offset: Int, length: Int): FloatBuffer {
            checkBounds(offset, length, array.size)
            return wrap(array).also { it.lim = offset + length; it.pos = offset }
        }
    }
}

class ShortBuffer internal constructor(
    base: CPointer<ByteVar>,
    owner: Any?,
    private val heap: ShortArray?,
    private val heapOffset: Int,
    capacity: Int,
    direct: Boolean,
    readOnly: Boolean,
    private val native: Boolean,
) : Buffer(base, owner, capacity, direct, readOnly), Comparable<ShortBuffer> {
    private val cells: CPointer<ShortVar> get() = base.reinterpret()

    fun order(): ByteOrder = if (native) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    fun position(newPosition: Int): ShortBuffer { movePosition(newPosition); return this }
    fun limit(newLimit: Int): ShortBuffer { moveLimit(newLimit); return this }
    fun mark(): ShortBuffer { marked = pos; return this }
    fun reset(): ShortBuffer { backToMark(); return this }
    fun clear(): ShortBuffer { pos = 0; lim = cap; marked = -1; return this }
    fun flip(): ShortBuffer { lim = pos; pos = 0; marked = -1; return this }
    fun rewind(): ShortBuffer { pos = 0; marked = -1; return this }

    override fun hasArray(): Boolean = heap != null && !isReadOnly
    override fun arrayOffset(): Int { array(); return heapOffset }
    fun array(): ShortArray {
        val array = heap ?: throw UnsupportedOperationException("this buffer has no array")
        if (isReadOnly) throw ReadOnlyBufferException()
        return array
    }

    private fun load(i: Int): Short { val v = cells[i]; return if (native) v else v.reverseBytes() }
    private fun store(i: Int, v: Short) { cells[i] = if (native) v else v.reverseBytes() }

    fun get(): Short = load(nextGet(1))
    operator fun get(index: Int): Short { checkIndex(index, 1); return load(index) }
    fun put(v: Short): ShortBuffer { store(nextPut(1), v); return this }
    fun put(index: Int, v: Short): ShortBuffer { checkPutIndex(index, 1); store(index, v); return this }

    fun get(dst: ShortArray): ShortBuffer = get(dst, 0, dst.size)
    fun get(dst: ShortArray, offset: Int, length: Int): ShortBuffer {
        checkBounds(offset, length, dst.size)
        val from = nextGet(length)
        if (length == 0) return this
        if (native) {
            dst.usePinned { memcpy(it.addressOf(offset), cells + from, length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) dst[offset + i] = load(from + i)
        }
        return this
    }
    fun put(src: ShortArray): ShortBuffer = put(src, 0, src.size)
    fun put(src: ShortArray, offset: Int, length: Int): ShortBuffer {
        checkBounds(offset, length, src.size)
        val to = nextPut(length)
        if (length == 0) return this
        if (native) {
            src.usePinned { memmove(cells + to, it.addressOf(offset), length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) store(to + i, src[offset + i])
        }
        return this
    }
    fun put(src: ShortBuffer): ShortBuffer {
        if (src === this) throw IllegalArgumentException("the source buffer is this buffer")
        val count = src.remaining()
        val to = nextPut(count)
        val from = src.nextGet(count)
        if (count == 0) return this
        if (native == src.native) {
            memmove(cells + to, src.cells + from, count.toULong() * SIZE)
        } else {
            for (i in 0 until count) store(to + i, src.load(from + i))
        }
        return this
    }

    private fun view(from: Int, size: Int, readOnly: Boolean) =
        ShortBuffer((cells + from)!!.reinterpret(), owner, heap, heapOffset + from, size, isDirect, readOnly, native)

    fun duplicate(): ShortBuffer = view(0, cap, isReadOnly).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun asReadOnlyBuffer(): ShortBuffer = view(0, cap, true).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun slice(): ShortBuffer = view(pos, remaining(), isReadOnly)

    fun compact(): ShortBuffer {
        if (isReadOnly) throw ReadOnlyBufferException()
        val left = remaining()
        if (left > 0) memmove(cells, cells + pos, left.toULong() * SIZE)
        pos = left
        lim = cap
        marked = -1
        return this
    }

    override fun equals(other: Any?): Boolean =
        this === other || other is ShortBuffer && remaining() == other.remaining() && compareTo(other) == 0

    override fun hashCode(): Int {
        var h = 1
        for (i in lim - 1 downTo pos) h = 31 * h + load(i).toInt()
        return h
    }

    override fun compareTo(other: ShortBuffer): Int {
        val n = minOf(remaining(), other.remaining())
        for (i in 0 until n) {
            val c = load(pos + i).compareTo(other.load(other.pos + i))
            if (c != 0) return c
        }
        return remaining() - other.remaining()
    }

    companion object {
        private const val SIZE: ULong = 2uL

        fun allocate(capacity: Int): ShortBuffer {
            if (capacity < 0) throw IllegalArgumentException("capacity < 0: ($capacity < 0)")
            return wrap(ShortArray(capacity))
        }

        fun wrap(array: ShortArray): ShortBuffer {
            val base = if (array.isEmpty()) NOWHERE else array.usePinned { it.addressOf(0).reinterpret<ByteVar>() }
            return ShortBuffer(base, array, array, 0, array.size, direct = false, readOnly = false, native = true)
        }

        fun wrap(array: ShortArray, offset: Int, length: Int): ShortBuffer {
            checkBounds(offset, length, array.size)
            return wrap(array).also { it.lim = offset + length; it.pos = offset }
        }
    }
}

class IntBuffer internal constructor(
    base: CPointer<ByteVar>,
    owner: Any?,
    private val heap: IntArray?,
    private val heapOffset: Int,
    capacity: Int,
    direct: Boolean,
    readOnly: Boolean,
    private val native: Boolean,
) : Buffer(base, owner, capacity, direct, readOnly), Comparable<IntBuffer> {
    private val cells: CPointer<IntVar> get() = base.reinterpret()

    fun order(): ByteOrder = if (native) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    fun position(newPosition: Int): IntBuffer { movePosition(newPosition); return this }
    fun limit(newLimit: Int): IntBuffer { moveLimit(newLimit); return this }
    fun mark(): IntBuffer { marked = pos; return this }
    fun reset(): IntBuffer { backToMark(); return this }
    fun clear(): IntBuffer { pos = 0; lim = cap; marked = -1; return this }
    fun flip(): IntBuffer { lim = pos; pos = 0; marked = -1; return this }
    fun rewind(): IntBuffer { pos = 0; marked = -1; return this }

    override fun hasArray(): Boolean = heap != null && !isReadOnly
    override fun arrayOffset(): Int { array(); return heapOffset }
    fun array(): IntArray {
        val array = heap ?: throw UnsupportedOperationException("this buffer has no array")
        if (isReadOnly) throw ReadOnlyBufferException()
        return array
    }

    private fun load(i: Int): Int { val v = cells[i]; return if (native) v else v.reverseBytes() }
    private fun store(i: Int, v: Int) { cells[i] = if (native) v else v.reverseBytes() }

    fun get(): Int = load(nextGet(1))
    operator fun get(index: Int): Int { checkIndex(index, 1); return load(index) }
    fun put(v: Int): IntBuffer { store(nextPut(1), v); return this }
    fun put(index: Int, v: Int): IntBuffer { checkPutIndex(index, 1); store(index, v); return this }

    fun get(dst: IntArray): IntBuffer = get(dst, 0, dst.size)
    fun get(dst: IntArray, offset: Int, length: Int): IntBuffer {
        checkBounds(offset, length, dst.size)
        val from = nextGet(length)
        if (length == 0) return this
        if (native) {
            dst.usePinned { memcpy(it.addressOf(offset), cells + from, length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) dst[offset + i] = load(from + i)
        }
        return this
    }
    fun put(src: IntArray): IntBuffer = put(src, 0, src.size)
    fun put(src: IntArray, offset: Int, length: Int): IntBuffer {
        checkBounds(offset, length, src.size)
        val to = nextPut(length)
        if (length == 0) return this
        if (native) {
            src.usePinned { memmove(cells + to, it.addressOf(offset), length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) store(to + i, src[offset + i])
        }
        return this
    }
    fun put(src: IntBuffer): IntBuffer {
        if (src === this) throw IllegalArgumentException("the source buffer is this buffer")
        val count = src.remaining()
        val to = nextPut(count)
        val from = src.nextGet(count)
        if (count == 0) return this
        if (native == src.native) {
            memmove(cells + to, src.cells + from, count.toULong() * SIZE)
        } else {
            for (i in 0 until count) store(to + i, src.load(from + i))
        }
        return this
    }

    private fun view(from: Int, size: Int, readOnly: Boolean) =
        IntBuffer((cells + from)!!.reinterpret(), owner, heap, heapOffset + from, size, isDirect, readOnly, native)

    fun duplicate(): IntBuffer = view(0, cap, isReadOnly).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun asReadOnlyBuffer(): IntBuffer = view(0, cap, true).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun slice(): IntBuffer = view(pos, remaining(), isReadOnly)

    fun compact(): IntBuffer {
        if (isReadOnly) throw ReadOnlyBufferException()
        val left = remaining()
        if (left > 0) memmove(cells, cells + pos, left.toULong() * SIZE)
        pos = left
        lim = cap
        marked = -1
        return this
    }

    override fun equals(other: Any?): Boolean =
        this === other || other is IntBuffer && remaining() == other.remaining() && compareTo(other) == 0

    override fun hashCode(): Int {
        var h = 1
        for (i in lim - 1 downTo pos) h = 31 * h + load(i).toInt()
        return h
    }

    override fun compareTo(other: IntBuffer): Int {
        val n = minOf(remaining(), other.remaining())
        for (i in 0 until n) {
            val c = load(pos + i).compareTo(other.load(other.pos + i))
            if (c != 0) return c
        }
        return remaining() - other.remaining()
    }

    companion object {
        private const val SIZE: ULong = 4uL

        fun allocate(capacity: Int): IntBuffer {
            if (capacity < 0) throw IllegalArgumentException("capacity < 0: ($capacity < 0)")
            return wrap(IntArray(capacity))
        }

        fun wrap(array: IntArray): IntBuffer {
            val base = if (array.isEmpty()) NOWHERE else array.usePinned { it.addressOf(0).reinterpret<ByteVar>() }
            return IntBuffer(base, array, array, 0, array.size, direct = false, readOnly = false, native = true)
        }

        fun wrap(array: IntArray, offset: Int, length: Int): IntBuffer {
            checkBounds(offset, length, array.size)
            return wrap(array).also { it.lim = offset + length; it.pos = offset }
        }
    }
}

class LongBuffer internal constructor(
    base: CPointer<ByteVar>,
    owner: Any?,
    private val heap: LongArray?,
    private val heapOffset: Int,
    capacity: Int,
    direct: Boolean,
    readOnly: Boolean,
    private val native: Boolean,
) : Buffer(base, owner, capacity, direct, readOnly), Comparable<LongBuffer> {
    private val cells: CPointer<LongVar> get() = base.reinterpret()

    fun order(): ByteOrder = if (native) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    fun position(newPosition: Int): LongBuffer { movePosition(newPosition); return this }
    fun limit(newLimit: Int): LongBuffer { moveLimit(newLimit); return this }
    fun mark(): LongBuffer { marked = pos; return this }
    fun reset(): LongBuffer { backToMark(); return this }
    fun clear(): LongBuffer { pos = 0; lim = cap; marked = -1; return this }
    fun flip(): LongBuffer { lim = pos; pos = 0; marked = -1; return this }
    fun rewind(): LongBuffer { pos = 0; marked = -1; return this }

    override fun hasArray(): Boolean = heap != null && !isReadOnly
    override fun arrayOffset(): Int { array(); return heapOffset }
    fun array(): LongArray {
        val array = heap ?: throw UnsupportedOperationException("this buffer has no array")
        if (isReadOnly) throw ReadOnlyBufferException()
        return array
    }

    private fun load(i: Int): Long { val v = cells[i]; return if (native) v else v.reverseBytes() }
    private fun store(i: Int, v: Long) { cells[i] = if (native) v else v.reverseBytes() }

    fun get(): Long = load(nextGet(1))
    operator fun get(index: Int): Long { checkIndex(index, 1); return load(index) }
    fun put(v: Long): LongBuffer { store(nextPut(1), v); return this }
    fun put(index: Int, v: Long): LongBuffer { checkPutIndex(index, 1); store(index, v); return this }

    fun get(dst: LongArray): LongBuffer = get(dst, 0, dst.size)
    fun get(dst: LongArray, offset: Int, length: Int): LongBuffer {
        checkBounds(offset, length, dst.size)
        val from = nextGet(length)
        if (length == 0) return this
        if (native) {
            dst.usePinned { memcpy(it.addressOf(offset), cells + from, length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) dst[offset + i] = load(from + i)
        }
        return this
    }
    fun put(src: LongArray): LongBuffer = put(src, 0, src.size)
    fun put(src: LongArray, offset: Int, length: Int): LongBuffer {
        checkBounds(offset, length, src.size)
        val to = nextPut(length)
        if (length == 0) return this
        if (native) {
            src.usePinned { memmove(cells + to, it.addressOf(offset), length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) store(to + i, src[offset + i])
        }
        return this
    }
    fun put(src: LongBuffer): LongBuffer {
        if (src === this) throw IllegalArgumentException("the source buffer is this buffer")
        val count = src.remaining()
        val to = nextPut(count)
        val from = src.nextGet(count)
        if (count == 0) return this
        if (native == src.native) {
            memmove(cells + to, src.cells + from, count.toULong() * SIZE)
        } else {
            for (i in 0 until count) store(to + i, src.load(from + i))
        }
        return this
    }

    private fun view(from: Int, size: Int, readOnly: Boolean) =
        LongBuffer((cells + from)!!.reinterpret(), owner, heap, heapOffset + from, size, isDirect, readOnly, native)

    fun duplicate(): LongBuffer = view(0, cap, isReadOnly).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun asReadOnlyBuffer(): LongBuffer = view(0, cap, true).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun slice(): LongBuffer = view(pos, remaining(), isReadOnly)

    fun compact(): LongBuffer {
        if (isReadOnly) throw ReadOnlyBufferException()
        val left = remaining()
        if (left > 0) memmove(cells, cells + pos, left.toULong() * SIZE)
        pos = left
        lim = cap
        marked = -1
        return this
    }

    override fun equals(other: Any?): Boolean =
        this === other || other is LongBuffer && remaining() == other.remaining() && compareTo(other) == 0

    override fun hashCode(): Int {
        var h = 1
        for (i in lim - 1 downTo pos) h = 31 * h + load(i).toInt()
        return h
    }

    override fun compareTo(other: LongBuffer): Int {
        val n = minOf(remaining(), other.remaining())
        for (i in 0 until n) {
            val c = load(pos + i).compareTo(other.load(other.pos + i))
            if (c != 0) return c
        }
        return remaining() - other.remaining()
    }

    companion object {
        private const val SIZE: ULong = 8uL

        fun allocate(capacity: Int): LongBuffer {
            if (capacity < 0) throw IllegalArgumentException("capacity < 0: ($capacity < 0)")
            return wrap(LongArray(capacity))
        }

        fun wrap(array: LongArray): LongBuffer {
            val base = if (array.isEmpty()) NOWHERE else array.usePinned { it.addressOf(0).reinterpret<ByteVar>() }
            return LongBuffer(base, array, array, 0, array.size, direct = false, readOnly = false, native = true)
        }

        fun wrap(array: LongArray, offset: Int, length: Int): LongBuffer {
            checkBounds(offset, length, array.size)
            return wrap(array).also { it.lim = offset + length; it.pos = offset }
        }
    }
}

class DoubleBuffer internal constructor(
    base: CPointer<ByteVar>,
    owner: Any?,
    private val heap: DoubleArray?,
    private val heapOffset: Int,
    capacity: Int,
    direct: Boolean,
    readOnly: Boolean,
    private val native: Boolean,
) : Buffer(base, owner, capacity, direct, readOnly), Comparable<DoubleBuffer> {
    private val cells: CPointer<DoubleVar> get() = base.reinterpret()

    fun order(): ByteOrder = if (native) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
    fun position(newPosition: Int): DoubleBuffer { movePosition(newPosition); return this }
    fun limit(newLimit: Int): DoubleBuffer { moveLimit(newLimit); return this }
    fun mark(): DoubleBuffer { marked = pos; return this }
    fun reset(): DoubleBuffer { backToMark(); return this }
    fun clear(): DoubleBuffer { pos = 0; lim = cap; marked = -1; return this }
    fun flip(): DoubleBuffer { lim = pos; pos = 0; marked = -1; return this }
    fun rewind(): DoubleBuffer { pos = 0; marked = -1; return this }

    override fun hasArray(): Boolean = heap != null && !isReadOnly
    override fun arrayOffset(): Int { array(); return heapOffset }
    fun array(): DoubleArray {
        val array = heap ?: throw UnsupportedOperationException("this buffer has no array")
        if (isReadOnly) throw ReadOnlyBufferException()
        return array
    }

    private fun load(i: Int): Double { val v = cells[i]; return if (native) v else Double.fromBits(v.toRawBits().reverseBytes()) }
    private fun store(i: Int, v: Double) { cells[i] = if (native) v else Double.fromBits(v.toRawBits().reverseBytes()) }

    fun get(): Double = load(nextGet(1))
    operator fun get(index: Int): Double { checkIndex(index, 1); return load(index) }
    fun put(v: Double): DoubleBuffer { store(nextPut(1), v); return this }
    fun put(index: Int, v: Double): DoubleBuffer { checkPutIndex(index, 1); store(index, v); return this }

    fun get(dst: DoubleArray): DoubleBuffer = get(dst, 0, dst.size)
    fun get(dst: DoubleArray, offset: Int, length: Int): DoubleBuffer {
        checkBounds(offset, length, dst.size)
        val from = nextGet(length)
        if (length == 0) return this
        if (native) {
            dst.usePinned { memcpy(it.addressOf(offset), cells + from, length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) dst[offset + i] = load(from + i)
        }
        return this
    }
    fun put(src: DoubleArray): DoubleBuffer = put(src, 0, src.size)
    fun put(src: DoubleArray, offset: Int, length: Int): DoubleBuffer {
        checkBounds(offset, length, src.size)
        val to = nextPut(length)
        if (length == 0) return this
        if (native) {
            src.usePinned { memmove(cells + to, it.addressOf(offset), length.toULong() * SIZE) }
        } else {
            for (i in 0 until length) store(to + i, src[offset + i])
        }
        return this
    }
    fun put(src: DoubleBuffer): DoubleBuffer {
        if (src === this) throw IllegalArgumentException("the source buffer is this buffer")
        val count = src.remaining()
        val to = nextPut(count)
        val from = src.nextGet(count)
        if (count == 0) return this
        if (native == src.native) {
            memmove(cells + to, src.cells + from, count.toULong() * SIZE)
        } else {
            for (i in 0 until count) store(to + i, src.load(from + i))
        }
        return this
    }

    private fun view(from: Int, size: Int, readOnly: Boolean) =
        DoubleBuffer((cells + from)!!.reinterpret(), owner, heap, heapOffset + from, size, isDirect, readOnly, native)

    fun duplicate(): DoubleBuffer = view(0, cap, isReadOnly).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun asReadOnlyBuffer(): DoubleBuffer = view(0, cap, true).also { it.pos = pos; it.lim = lim; it.marked = marked }
    fun slice(): DoubleBuffer = view(pos, remaining(), isReadOnly)

    fun compact(): DoubleBuffer {
        if (isReadOnly) throw ReadOnlyBufferException()
        val left = remaining()
        if (left > 0) memmove(cells, cells + pos, left.toULong() * SIZE)
        pos = left
        lim = cap
        marked = -1
        return this
    }

    override fun equals(other: Any?): Boolean =
        this === other || other is DoubleBuffer && remaining() == other.remaining() && compareTo(other) == 0

    override fun hashCode(): Int {
        var h = 1
        for (i in lim - 1 downTo pos) h = 31 * h + load(i).toInt()
        return h
    }

    override fun compareTo(other: DoubleBuffer): Int {
        val n = minOf(remaining(), other.remaining())
        for (i in 0 until n) {
            val c = load(pos + i).compareTo(other.load(other.pos + i))
            if (c != 0) return c
        }
        return remaining() - other.remaining()
    }

    companion object {
        private const val SIZE: ULong = 8uL

        fun allocate(capacity: Int): DoubleBuffer {
            if (capacity < 0) throw IllegalArgumentException("capacity < 0: ($capacity < 0)")
            return wrap(DoubleArray(capacity))
        }

        fun wrap(array: DoubleArray): DoubleBuffer {
            val base = if (array.isEmpty()) NOWHERE else array.usePinned { it.addressOf(0).reinterpret<ByteVar>() }
            return DoubleBuffer(base, array, array, 0, array.size, direct = false, readOnly = false, native = true)
        }

        fun wrap(array: DoubleArray, offset: Int, length: Int): DoubleBuffer {
            checkBounds(offset, length, array.size)
            return wrap(array).also { it.lim = offset + length; it.pos = offset }
        }
    }
}
