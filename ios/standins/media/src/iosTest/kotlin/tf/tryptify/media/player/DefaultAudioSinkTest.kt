package tf.tryptify.media.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import tf.tryptify.media.AudioOutput
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The sink over an output that plays by the clock and makes no sound. */
class DefaultAudioSinkTest {

    private class Output : AudioOutput {
        var opened = ""
        var opens = 0
        var bytes = 0L
        private var rate = 1
        private var frame = 1
        private var room = 0
        private var written = 0L
        private var played = 0.0
        private var since = 0L
        private var playing = false

        private fun advance() {
            val now = SystemClock.elapsedRealtimeNanos()
            if (playing) played = minOf(written.toDouble(), played + (now - since) * rate / 1e9)
            since = now
        }

        override fun open(sampleRate: Int, channelCount: Int, encoding: Int, bufferFrames: Int) {
            opens++
            opened = "$sampleRate/$channelCount/$encoding"
            rate = sampleRate
            frame = channelCount * if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
            room = bufferFrames
        }

        override fun write(buffer: ByteBuffer): Boolean {
            advance()
            val n = minOf(buffer.remaining() / frame, room - (written - playedFrames).toInt())
            written += n
            bytes += n * frame
            buffer.position(buffer.position() + n * frame)
            return !buffer.hasRemaining()
        }

        override fun play() { advance(); playing = true }
        override fun pause() { advance(); playing = false }
        override fun flush() { written = 0; played = 0.0 }
        override fun drain() {}
        override val playedFrames: Long get() { advance(); return played.toLong() }
        override val pendingFrames: Long get() = written - playedFrames
        override val latencyUs = 20_000L
        override val underruns = 0
        override var volume = 1f
        override fun release() {}
    }

    private val outputs = ArrayList<Output>()
    private val sink = DefaultAudioSink.Builder().build()
    private var timeUs = 0L

    @BeforeTest
    fun setUp() {
        Parts.audioOutput = { Output().also { outputs += it } }
        sink.setListener(object : AudioSink.Listener {})
    }

    @AfterTest
    fun tearDown() = sink.release()

    private fun configure(rate: Int, encoding: Int = C.ENCODING_PCM_16BIT) = sink.configure(
        AudioSink.AudioSinkConfig.Builder(
            Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW).setSampleRate(rate).setChannelCount(1).setPcmEncoding(encoding).build(),
        ).build(),
    )

    private fun give(ms: Int, rate: Int) {
        repeat(ms / 10) {
            val buffer = ByteBuffer.allocateDirect(rate / 100 * 2).order(ByteOrder.nativeOrder())
            repeat(rate / 100) { buffer.putShort(1000) }
            buffer.flip()
            until { sink.handleBuffer(buffer, timeUs, 1) }
            timeUs += 10_000
        }
    }

    private fun until(done: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 5000
        while (!done()) {
            assertTrue(SystemClock.elapsedRealtime() < end, "waited in vain")
            SystemClock.sleep(2)
        }
    }

    @Test
    fun playsToTheLastFrameAndNoFurther() {
        configure(48_000)
        sink.play()
        give(700, 48_000)
        assertTrue(sink.hasPendingData())
        sink.playToEndOfStream()
        until { sink.isEnded() }
        assertEquals(48_000L * 7 / 10 * 2, outputs.single().bytes)
        assertEquals(700_000, sink.getCurrentPositionUs(true))
    }

    @Test
    fun aNewRateWaitsForTheOldSound() {
        configure(48_000)
        sink.play()
        give(200, 48_000)
        configure(44_100)
        give(200, 44_100)
        assertEquals(2, outputs.size)
        assertEquals("44100/1/${C.ENCODING_PCM_16BIT}", outputs[1].opened)
        until { sink.getCurrentPositionUs(false) > 300_000 }
    }

    @Test
    fun aFlushKeepsTheOutput() {
        configure(48_000)
        sink.play()
        give(100, 48_000)
        sink.flush()
        assertEquals(AudioSink.CURRENT_POSITION_NOT_SET, sink.getCurrentPositionUs(false))
        timeUs = 9_000_000
        give(100, 48_000)
        assertEquals(1, outputs.single().opens)
        assertTrue(sink.getCurrentPositionUs(false) >= 9_000_000)
    }

    @Test
    fun thePositionIsTheMediasAtDoubleSpeed() {
        configure(48_000)
        sink.setPlaybackParameters(PlaybackParameters(2f))
        sink.play()
        val began = SystemClock.elapsedRealtime()
        give(2000, 48_000)
        val heardMs = SystemClock.elapsedRealtime() - began
        val at = sink.getCurrentPositionUs(false) / 1000
        assertTrue(abs(at - 2 * heardMs) < 150, "$at ms of the song after $heardMs ms")
        assertEquals(2f, sink.getPlaybackParameters().speed)
    }
}
