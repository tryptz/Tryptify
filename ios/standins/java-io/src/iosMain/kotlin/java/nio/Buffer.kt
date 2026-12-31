package java.nio

import kotlin.native.ref.createCleaner
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.posix.calloc
import platform.posix.free
import platform.posix.malloc
import tf.tryptify.jvm.NativeMemory

class BufferUnderflowException : RuntimeException()
class BufferOverflowException : RuntimeException()
class ReadOnlyBufferException : UnsupportedOperationException()
class InvalidMarkException : IllegalStateException()

class ByteOrder private constructor(private val name: String) {
    override fun toString(): String = name

    companion object {
        val BIG_ENDIAN = ByteOrder("BIG_ENDIAN")
        val LITTLE_ENDIAN = ByteOrder("LITTLE_ENDIAN")

        /** Every iPhone is little endian. */
        fun nativeOrder(): ByteOrder = LITTLE_ENDIAN
    }
}

/**
 * What every buffer is here: [base], the address of element 0, whether the
 * memory is a Kotlin array or was allocated. Reads and writes are plain loads
 * and stores through it, which is what lets audio go through these buffers.
 *
 * [owner] keeps the memory: the Kotlin array itself (Kotlin/Native never moves
 * an object, so its address holds for as long as it is referenced), or the
 * [NativeBlock] that frees the memory when the last buffer over it is gone.
 */
abstract class Buffer internal constructor(
    /** The address of element 0. Good only while this buffer is referenced. */
    val base: CPointer<ByteVar>,
    internal val owner: Any?,
    internal val cap: Int,
    val isDirect: Boolean,
    val isReadOnly: Boolean,
) : NativeMemory {
    internal var pos = 0
    internal var lim = cap
    internal var marked = -1

    /** For the C++, which may be given a direct buffer only. */
    override val nativeAddress: COpaquePointer? get() = if (isDirect) base else null
    override val nativeCapacity: Long get() = cap.toLong()

    fun capacity(): Int = cap
    fun position(): Int = pos
    fun limit(): Int = lim
    fun remaining(): Int = if (lim > pos) lim - pos else 0
    fun hasRemaining(): Boolean = pos < lim
    abstract fun hasArray(): Boolean
    abstract fun arrayOffset(): Int

    internal fun movePosition(newPosition: Int) {
        if (newPosition < 0 || newPosition > lim) {
            throw IllegalArgumentException("newPosition > limit: ($newPosition > $lim)")
        }
        if (marked > newPosition) marked = -1
        pos = newPosition
    }

    internal fun moveLimit(newLimit: Int) {
        if (newLimit < 0 || newLimit > cap) {
            throw IllegalArgumentException("newLimit > capacity: ($newLimit > $cap)")
        }
        lim = newLimit
        if (pos > newLimit) pos = newLimit
        if (marked > newLimit) marked = -1
    }

    internal fun backToMark() {
        if (marked < 0) throw InvalidMarkException()
        pos = marked
    }

    /** The element to read next, moving past [count]. */
    internal fun nextGet(count: Int): Int {
        val at = pos
        if (lim - at < count) throw BufferUnderflowException()
        pos = at + count
        return at
    }

    internal fun nextPut(count: Int): Int {
        if (isReadOnly) throw ReadOnlyBufferException()
        val at = pos
        if (lim - at < count) throw BufferOverflowException()
        pos = at + count
        return at
    }

    internal fun checkIndex(index: Int, count: Int) {
        if (index < 0 || count > lim - index) {
            throw IndexOutOfBoundsException("index $index, limit $lim")
        }
    }

    internal fun checkPutIndex(index: Int, count: Int) {
        if (isReadOnly) throw ReadOnlyBufferException()
        checkIndex(index, count)
    }

    override fun toString(): String = "${this::class.simpleName}[pos=$pos lim=$lim cap=$cap]"
}

internal fun checkBounds(offset: Int, length: Int, size: Int) {
    if (offset < 0 || length < 0 || length > size - offset) {
        throw IndexOutOfBoundsException("offset $offset, length $length, size $size")
    }
}

/** Zeroed memory outside Kotlin's heap, freed when nothing refers to it. */
internal class NativeBlock(size: Long) {
    val pointer: CPointer<ByteVar> = calloc(if (size > 0) size.toULong() else 1uL, 1uL)?.reinterpret()
        ?: throw OutOfMemoryError("could not allocate $size bytes")

    @Suppress("unused")
    private val cleaner = createCleaner(pointer) { free(it) }
}

/** An address to give an empty array, which has none. Nothing is read or written at it. */
internal val NOWHERE: CPointer<ByteVar> = malloc(16uL)!!.reinterpret()

internal fun ByteArray.base(): CPointer<ByteVar> =
    if (isEmpty()) NOWHERE else usePinned { it.addressOf(0) }
