package tf.tryptify.io

import java.nio.BufferOverflowException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ReadOnlyBufferException
import java.nio.ShortBuffer
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BufferTest {
    @Test
    fun startsBigEndianAndReadsEitherWay() {
        val b = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        assertEquals(ByteOrder.BIG_ENDIAN, b.order())
        assertEquals(0x01020304, b.int)
        assertEquals(4, b.position())
        b.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x0807060504030201, b.getLong(0))
        assertEquals(0x0605.toShort(), b.short)
        assertEquals(6, b.position())
    }

    @Test
    fun everyValueComesBackInBothOrders() {
        for (order in listOf(ByteOrder.BIG_ENDIAN, ByteOrder.LITTLE_ENDIAN)) for (direct in listOf(true, false)) {
            val b = (if (direct) ByteBuffer.allocateDirect(64) else ByteBuffer.allocate(64)).order(order)
            // At odd places too: tags and packets are read so.
            b.put(7).putShort(-12345).putInt(-123456789).putLong(Long.MIN_VALUE + 5).putFloat(-0.1f).putDouble(1e300).putChar('é')
            b.flip()
            assertEquals(1 + 2 + 4 + 8 + 4 + 8 + 2, b.remaining())
            assertEquals(7, b.get())
            assertEquals(-12345, b.short)
            assertEquals(-123456789, b.int)
            assertEquals(Long.MIN_VALUE + 5, b.long)
            assertEquals(-0.1f, b.float)
            assertEquals(1e300, b.double)
            assertEquals('é', b.char)
            assertFailsWith<BufferUnderflowException> { b.get() }
        }
    }

    @Test
    fun aWrappedArrayIsTheSameMemory() {
        val array = ByteArray(8)
        val b = ByteBuffer.wrap(array, 2, 4)
        assertEquals(2, b.position())
        assertEquals(6, b.limit())
        b.put(9)
        assertEquals(9, array[2])
        array[3] = 5
        assertEquals(5, b.get())
        assertTrue(b.array() === array)
        assertNull(b.nativeAddress)
        val s = b.slice()
        assertEquals(4, s.arrayOffset())
        assertFalse(s.isDirect)
    }

    @Test
    fun viewsShareMemoryAndKeepTheirOwnPlace() {
        val b = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder())
        assertNotNull(b.nativeAddress)
        assertEquals(16L, b.nativeCapacity)
        val floats = b.asFloatBuffer()
        floats.put(floatArrayOf(1f, 2f, 3f, 4f))
        assertEquals(0, b.position())
        assertEquals(3f, b.getFloat(8))
        val d = b.duplicate()
        assertEquals(ByteOrder.BIG_ENDIAN, d.order())
        d.position(8)
        assertEquals(0, b.position())
        assertEquals(2f, d.slice().order(ByteOrder.nativeOrder()).asFloatBuffer().run { limit() }.toFloat())
        assertEquals(4, floats.capacity())
    }

    @Test
    fun bulkFloatsInTheOtherOrder() {
        val bytes = ByteBuffer.allocate(12)
        bytes.asFloatBuffer().put(floatArrayOf(1f, -2.5f, 3f))
        assertEquals(0x3F, bytes.get(0))
        val out = FloatArray(4)
        bytes.asFloatBuffer().get(out, 1, 3)
        assertContentEquals(floatArrayOf(0f, 1f, -2.5f, 3f), out)
        assertEquals(1, FloatBuffer.wrap(out, 1, 2).position())
        assertFailsWith<BufferOverflowException> { ShortBuffer.allocate(2).put(ShortArray(3)) }
    }

    @Test
    fun compactMarkAndReadOnly() {
        val b = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4))
        b.get(); b.mark(); b.get()
        b.reset()
        assertEquals(1, b.position())
        b.get()
        b.compact()
        assertEquals(2, b.position())
        assertEquals(4, b.limit())
        assertEquals(3, b.get(0))
        assertFailsWith<ReadOnlyBufferException> { b.asReadOnlyBuffer().put(0, 1) }
        assertFailsWith<IllegalArgumentException> { b.position(5) }
        assertFailsWith<IndexOutOfBoundsException> { b.getInt(1) }
        assertEquals(ByteBuffer.wrap(byteArrayOf(1, 2)), ByteBuffer.wrap(byteArrayOf(0, 1, 2), 1, 2))
    }

    @Test
    fun emptyBuffersHaveNothingToRead() {
        assertFalse(ByteBuffer.wrap(ByteArray(0)).hasRemaining())
        assertEquals(0, ByteBuffer.allocateDirect(0).get(ByteArray(0)).remaining())
        assertEquals(0, FloatBuffer.wrap(FloatArray(0)).get(FloatArray(0)).remaining())
    }
}
