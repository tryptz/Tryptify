package tf.monochrome.android.audio.tempo

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class TrackSoundTest {
    @Test fun tempoAndBassAttacks() {
        for ((pattern, bpm) in listOf(SyntheticDrums.HOUSE to 128f, SyntheticDrums.HARDSTYLE to 150f,
            SyntheticDrums.DNB to 174f, SyntheticDrums.HARDCORE to 200f)) {
            fun analyze(gain: Float) = requireNotNull(TrackSound.analyze(
                SyntheticDrums.render(pattern, bpm, 12f, 16000, gain = mapOf(SyntheticDrums.Voice.KICK to gain)), 16000))
            val normal = analyze(1f)
            val quiet = analyze(.04f)
            assertEquals(pattern.name, bpm, requireNotNull(normal.bpm), .5f)
            assertTrue(pattern.name, normal.kick > quiet.kick + .1f)
            assertTrue(normal.energy in 0f..1f)
            assertEquals(1f, normal.similarity(normal), .001f)
        }
    }

    @Test fun noGuessOnSilenceOrConflictingWindows() {
        assertNull(TrackSound.analyze(FloatArray(160000), 16000))
        assertNull(TrackSound.analyze(FloatArray(160000) { Float.NaN }, 16000))
        fun sound(bpm: Float) = TrackSound(bpm, .3f, .5f, FloatArray(32) { if (it == 3) 1f else 0f })
        assertNull(TrackSound.combine(listOf(sound(87f), sound(174f))).bpm)
        assertEquals(174f, TrackSound.combine(listOf(sound(87f), sound(173f), sound(175f))).bpm!!, .01f)
    }

    @Test fun tapDoesNotConsumeOrModifyDecoderBuffers() {
        val samples = SyntheticDrums.render(SyntheticDrums.HOUSE, 128f, 13f, 16000)
        for (floating in listOf(true, false)) {
            val block = ByteBuffer.allocate(1600 * 8).order(ByteOrder.nativeOrder())
            val capture = SoundWindow()
            for (start in samples.indices step 1600) {
                block.clear()
                for (i in start until start + 1600) repeat(2) {
                    if (floating) block.putFloat(samples[i]) else block.putShort((samples[i] * 30000).toInt().toShort())
                }
                block.flip()
                val view = block.asReadOnlyBuffer().order(block.order())
                capture.push(view, 16000, 2, floating, 1600)
                assertEquals(0, view.position())
            }
            assertTrue(capture.ready)
            assertEquals(128f, capture.analyze()!!.bpm!!, .5f)
        }
    }
}
