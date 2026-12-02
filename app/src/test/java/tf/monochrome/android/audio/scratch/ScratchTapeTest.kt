package tf.monochrome.android.audio.scratch

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The scratch's tape: a pass-through that keeps the last seconds heard as
 * stereo, knows which of its frames is being heard, and reads between them.
 */
class ScratchTapeTest {
    private fun tape(rate: Int, channels: Int, encoding: Int = C.ENCODING_PCM_FLOAT): ScratchTape =
        ScratchTape().apply {
            configure(AudioFormat(rate, channels, encoding))
            flush()
        }

    private fun floats(frames: Int, channels: Int, value: (Int, Int) -> Float): ByteBuffer {
        val b = ByteBuffer.allocateDirect(frames * channels * 4).order(ByteOrder.nativeOrder())
        for (f in 0 until frames) for (c in 0 until channels) b.putFloat(value(f, c))
        b.flip()
        return b
    }

    private fun drain(t: ScratchTape): ByteArray {
        val out = t.output
        return ByteArray(out.remaining()).also { out.get(it) }
    }

    @Test
    fun `it passes the sound through untouched, recording or not`() {
        for (recording in listOf(false, true)) for (channels in listOf(1, 2, 6)) {
            val t = tape(48_000, channels)
            t.recording = recording
            val input = floats(500, channels) { f, c -> (f * 7 + c * 3) % 11 / 11f - 0.5f }
            val expected = ByteArray(input.remaining()).also { input.duplicate().get(it) }
            t.queueInput(input)
            assertArrayEquals(expected, drain(t))
            assertEquals(0, input.remaining())
        }
        val shorts = tape(44_100, 2, C.ENCODING_PCM_16BIT).apply { recording = true }
        val b = ByteBuffer.allocateDirect(400).order(ByteOrder.nativeOrder())
        repeat(200) { b.putShort((it * 97).toShort()) }
        b.flip()
        val expected = ByteArray(400).also { b.duplicate().get(it) }
        shorts.queueInput(b)
        assertArrayEquals(expected, drain(shorts))
    }

    @Test
    fun `it keeps nothing until it records, and lets the ring go after`() {
        val t = tape(48_000, 2)
        t.queueInput(floats(1000, 2) { _, _ -> 0.5f }); drain(t)
        assertEquals(0L, t.written)
        assertEquals(0L, t.capacityFrames())
        t.recording = true
        t.queueInput(floats(1000, 2) { _, _ -> 0.5f }); drain(t)
        assertEquals(1000L, t.written)
        assertEquals(ScratchTape.SECONDS * 48_000L, t.capacityFrames())
        t.recording = false
        assertEquals(0L, t.capacityFrames())
        assertNull(t.heardFrame())
    }

    @Test
    fun `stereo is kept as it is, and a wider stream gives its fronts with the centre in both`() {
        val out = FloatArray(2)
        val stereo = tape(48_000, 2).apply { recording = true }
        stereo.queueInput(floats(100, 2) { f, c -> if (c == 0) f / 100f else -f / 100f }); drain(stereo)
        assertTrue(stereo.read(50.0, stereo.generation, out))
        assertEquals(0.5f, out[0], 1e-6f); assertEquals(-0.5f, out[1], 1e-6f)
        val wide = tape(48_000, 6).apply { recording = true }
        wide.queueInput(floats(100, 6) { _, c -> when (c) { 0 -> 0.1f; 1 -> 0.2f; 2 -> 0.4f; else -> 0.9f } }); drain(wide)
        assertTrue(wide.read(50.0, wide.generation, out))
        assertEquals(0.1f + ScratchTape.CENTRE * 0.4f, out[0], 1e-6f)
        assertEquals(0.2f + ScratchTape.CENTRE * 0.4f, out[1], 1e-6f)
    }

    @Test
    fun `a rate over 48 kHz is kept at an integer fraction of itself`() {
        assertEquals(1, ScratchTape.decimationFor(44_100))
        assertEquals(1, ScratchTape.decimationFor(48_000))
        assertEquals(2, ScratchTape.decimationFor(88_200))
        assertEquals(2, ScratchTape.decimationFor(96_000))
        assertEquals(4, ScratchTape.decimationFor(176_400))
        assertEquals(4, ScratchTape.decimationFor(192_000))
        val t = tape(96_000, 2).apply { recording = true }
        assertEquals(48_000, t.rate)
        // In buffers of odd sizes, every second frame, without a gap at the seams.
        var f0 = 0
        for (size in listOf(3, 5, 1, 7, 64, 33)) {
            val start = f0
            t.queueInput(floats(size, 2) { f, _ -> (start + f).toFloat() }); drain(t)
            f0 += size
        }
        assertEquals((f0 + 1) / 2L, t.written)
        val out = FloatArray(2)
        for (k in 1L until t.written - 3) {
            assertTrue(t.read(k.toDouble(), t.generation, out))
            assertEquals("kept frame $k", 2f * k, out[0], 1e-4f)
        }
    }

    @Test
    fun `it knows which of its frames is being heard, from the sink's times`() {
        val t = tape(48_000, 2).apply { recording = true }
        assertNull(t.heardFrame())
        // Buffers of 0.1 s from 10 s on; the sink hears 0.35 s behind the newest.
        for (i in 0 until 10) {
            t.noteInput(10_000_000L + i * 100_000L)
            t.queueInput(floats(4800, 2) { _, _ -> 0f }); drain(t)
        }
        t.noteHeard(10_000_000L + 1_000_000L - 350_000L)
        val heard = t.heardFrame()
        assertNotNull(heard)
        assertEquals(48_000.0 - 0.35 * 48_000, heard!!, 1.0)
        // Ahead of the newest or behind the oldest, it is held to what is kept.
        t.noteHeard(30_000_000L)
        assertEquals((t.written - 1).toDouble(), t.heardFrame()!!, 0.0)
        // A flush is a seek: nothing kept is that place any more.
        val before = t.generation
        t.flush()
        assertTrue(t.generation != before)
        assertEquals(0L, t.written)
        assertNull(t.heardFrame())
        assertFalse(t.read(10.0, before, FloatArray(2)))
    }

    @Test
    fun `it reads between frames smoothly, and not where it has written over`() {
        val t = tape(48_000, 1).apply { recording = true }
        val total = ScratchTape.SECONDS * 48_000 + 20_000
        var done = 0
        while (done < total) {
            val n = minOf(4800, total - done)
            val s = done
            t.queueInput(floats(n, 1) { f, _ -> kotlin.math.sin((s + f) * 0.01).toFloat() }); drain(t)
            done += n
        }
        assertEquals(total.toLong(), t.written)
        val oldest = t.oldest()
        assertTrue(oldest > 0)
        val out = FloatArray(2)
        assertFalse(t.read(oldest - 10.0, t.generation, out))
        assertFalse(t.read(t.written + 1.0, t.generation, out))
        // Between frames, a sine read back as the sine.
        for (frame in listOf(oldest + 100.25, total - 1000.5, total - 10.75)) {
            assertTrue(t.read(frame, t.generation, out))
            assertEquals(kotlin.math.sin(frame * 0.01).toFloat(), out[0], 1e-4f)
            assertEquals(out[0], out[1], 0f)
        }
    }
}
