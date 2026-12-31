package tf.tryptify.media

import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.Util
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ExecutionException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioChainTest {
    private fun shorts(vararg s: Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(s.size * 2).order(ByteOrder.nativeOrder())
        s.forEach { b.putShort(it.toShort()) }
        b.flip()
        return b
    }

    /** Holds the last frame back until the end, as a filter with a tail does. */
    private class OneBehind : BaseAudioProcessor() {
        private var held: Short? = null
        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat) = inputAudioFormat
        override fun queueInput(inputBuffer: ByteBuffer) {
            if (!inputBuffer.hasRemaining()) return
            val out = replaceOutputBuffer(inputBuffer.remaining() + 2)
            while (inputBuffer.hasRemaining()) {
                held?.let { out.putShort(it) }
                held = inputBuffer.getShort()
            }
            out.flip()
        }

        override fun onQueueEndOfStream() {
            held?.let { replaceOutputBuffer(2).putShort(it).flip() }
            held = null
        }
    }

    @Test
    fun theTailComesOutAtTheEnd() {
        val pipeline = AudioProcessingPipeline(listOf(OneBehind(), OneBehind()))
        pipeline.configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        pipeline.flush()
        val out = ArrayList<Int>()
        fun take() {
            while (true) {
                val b = pipeline.getOutput()
                if (!b.hasRemaining()) break
                while (b.hasRemaining()) out += b.getShort().toInt()
            }
        }
        val input = shorts(1, 2, 3, 4)
        while (input.hasRemaining()) { pipeline.queueInput(input); take() }
        assertEquals(listOf(1, 2), out)
        pipeline.queueEndOfStream()
        take()
        assertEquals(listOf(1, 2, 3, 4), out)
        assertTrue(pipeline.isEnded())
    }

    @Test
    fun anythingBecomes16Bit() {
        val p = ToInt16PcmAudioProcessor()
        p.configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_FLOAT))
        p.flush()
        val b = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder()).putFloat(0.5f).putFloat(-2f).putFloat(1f)
        b.flip()
        p.queueInput(b)
        val out = p.getOutput()
        assertEquals(listOf(16383, -32767, 32767), List(3) { out.getShort().toInt() })
    }

    @Test
    fun sonicChangesTheLengthAndNotThePitch() {
        for (floats in listOf(false, true)) {
            val rate = 44_100
            val sonic = SonicAudioProcessor()
            sonic.setSpeed(1.5f)
            sonic.configure(AudioProcessor.AudioFormat(rate, 1, if (floats) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT))
            sonic.flush()
            assertTrue(sonic.isActive())
            val out = ArrayList<Float>()
            fun take() {
                val b = sonic.getOutput()
                while (b.hasRemaining()) out += if (floats) b.getFloat() else b.getShort() / 32768f
            }
            var n = 0
            repeat(200) {
                val b = ByteBuffer.allocateDirect(882 * 4).order(ByteOrder.nativeOrder())
                repeat(882) {
                    val s = 0.5 * sin(2 * PI * 220 * n++ / rate)
                    if (floats) b.putFloat(s.toFloat()) else b.putShort((s * 32767).toInt().toShort())
                }
                b.flip()
                sonic.queueInput(b)
                take()
            }
            sonic.queueEndOfStream()
            take()
            assertTrue(sonic.isEnded())
            assertTrue(abs(out.size - n / 1.5) < 20, "${out.size} frames of $n")
            val crossings = (1 until out.size).count { out[it - 1] < 0 && out[it] >= 0 }
            val hz = crossings * rate.toDouble() / out.size
            assertTrue(abs(hz - 220) < 4, "$hz Hz")
        }
    }

    @Test
    fun bigNumbersScaleExactly() {
        assertEquals(1_000_000_000_000L / 3 * 2, Util.scaleLargeTimestamp(1_000_000_000_000L / 3 * 3, 2, 3))
        assertEquals(3_600_000_000L, Util.sampleCountToDurationUs(44_100L * 3600, 44_100))
        assertEquals(1, Util.durationUsToSampleCount(1, 44_100))
        assertEquals(1500, Util.getMediaDurationForPlayoutDuration(1000, 1.5f))
    }

    @Test
    fun valuesThatMustMatchAndroids() {
        assertEquals(0x18FC, Util.getAudioTrackChannelConfig(8))
        assertEquals(0xB58FC, Util.getAudioTrackChannelConfig(12))
        assertEquals("audio/eac3-joc", MimeTypes.AUDIO_E_AC3_JOC)
        assertEquals(MimeTypes.AUDIO_E_AC3, MimeTypes.getMediaMimeType("ec-3"))
        assertEquals(MimeTypes.AUDIO_AAC, MimeTypes.getMediaMimeType("mp4a.40.2"))
        assertEquals(PlaybackParameters(1.25f), PlaybackParameters(1.25f, 1f))
    }

    @Test
    fun metadataIsLaidOver() {
        val under = MediaMetadata.Builder().setTitle("stream").setArtist("x").setStation("fm").build()
        val over = MediaMetadata.Builder().setTitle("song").build()
        val both = under.buildUpon().populate(over).build()
        assertEquals("song", both.title)
        assertEquals("x", both.artist)
        assertEquals("fm", both.station)
        assertNull(both.albumTitle)
    }

    @Test
    fun futuresTellOnce() {
        var told = 0
        val inner = SettableFuture.create<Int>()
        val outer = SettableFuture.create<Int>()
        outer.addListener({ told++ }, MoreExecutors.directExecutor())
        assertTrue(outer.setFuture(inner))
        assertTrue(!outer.set(5))
        inner.set(7)
        assertEquals(7, outer.get())
        assertEquals(1, told)
        val doubled = Futures.transform(outer, { it * 2 }, MoreExecutors.directExecutor())
        assertEquals(14, doubled.get())
        assertFailsWith<ExecutionException> { Futures.immediateFailedFuture<Int>(IllegalStateException("no")).get() }
    }
}
