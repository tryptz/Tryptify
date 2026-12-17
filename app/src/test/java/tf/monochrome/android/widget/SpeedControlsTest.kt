package tf.monochrome.android.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.audio.PitchRatio
import tf.monochrome.android.audio.SpeedUnit

class SpeedControlsTest {
    private fun SpeedControls.tap(tap: SpeedTap, bpm: Float? = 160f) = edit(tap, bpm, false)

    @Test fun `step to the adjacent whole bpm like the player panel`() {
        val start = SpeedControls()
        val up = start.tap(SpeedTap.FASTER, 127.6f)
        val down = start.tap(SpeedTap.SLOWER, 127.6f)
        assertEquals(128f, up.ratio * 127.6f, .0001f)
        assertEquals(127f, down.ratio * 127.6f, .0001f)
    }

    @Test fun `rapid taps accumulate and reverse without drift`() {
        var controls = SpeedControls()
        repeat(50) { controls = controls.tap(SpeedTap.FASTER) }
        assertEquals(210f, controls.ratio * 160f, .0001f)
        repeat(50) { controls = controls.tap(SpeedTap.SLOWER) }
        assertEquals(SpeedControls(), controls)
    }

    @Test fun `ratio fallback remains useful with no tempo`() {
        for (missing in listOf(null, 0f, -2f, Float.NaN, Float.POSITIVE_INFINITY, 2000f)) {
            val step = SpeedControls().tap(SpeedTap.FASTER, missing)
            assertEquals(1.01f, step.ratio, .0001f)
            assertEquals(1f, step.tap(SpeedTap.SLOWER, missing).ratio, .0001f)
        }
    }

    @Test fun `track changes use the next track tempo and keep speed`() {
        val step = SpeedControls().tap(SpeedTap.FASTER, 100f)
        assertEquals(151.5f, SpeedUnit.playedBpm(step.ratio, 150f)!!, .001f)
        assertEquals(152f, step.tap(SpeedTap.FASTER, 150f).ratio * 150f, .001f)
    }

    @Test fun `semitone speed is identical with either correction setting`() {
        for (correct in listOf(false, true)) {
            val start = SpeedControls(correct = correct)
            val up = start.tap(SpeedTap.HIGHER)
            assertEquals(169.5141f, SpeedUnit.playedBpm(up.ratio, 160f)!!, .0001f)
            assertEquals(correct, up.correct)
            assertEquals(1, PitchRatio.nearestSemitone(up.ratio))
            assertEquals(start, up.tap(SpeedTap.LOWER))
            assertEquals(151.0199f, start.tap(SpeedTap.LOWER).ratio * 160f, .001f)
        }
    }

    @Test fun `semitones work before detection and do not drift across octaves`() {
        var state = SpeedControls()
        repeat(12) { state = state.tap(SpeedTap.HIGHER, null) }
        assertEquals(2f, state.ratio, 0f)
        repeat(12) { state = state.tap(SpeedTap.LOWER, null) }
        assertEquals(SpeedControls(), state)
    }

    @Test fun `both controls share the same speed as the player`() {
        val up = SpeedControls().tap(SpeedTap.HIGHER).tap(SpeedTap.FASTER)
        assertEquals(170f, up.ratio * 160f, .0001f)
        assertEquals(PitchRatio.step(up.ratio, 1), up.tap(SpeedTap.HIGHER).ratio, 0f)
        val vinyl = up.tap(SpeedTap.CORRECT)
        assertFalse(vinyl.correct)
        assertEquals(up.ratio, vinyl.ratio, 0f)
        assertEquals(SpeedControls(correct = false), vinyl.tap(SpeedTap.RESET))
    }

    @Test fun `speed limits never cause plus to slow playback`() {
        for (bpm in listOf(null, 80f, 178.3f)) {
            val high = SpeedControls(PitchRatio.MAX_SPEED)
            val low = SpeedControls(PitchRatio.MIN_SPEED)
            assertEquals(high, high.tap(SpeedTap.FASTER, bpm).tap(SpeedTap.HIGHER))
            assertEquals(low, low.tap(SpeedTap.SLOWER, bpm).tap(SpeedTap.LOWER))
            val top = SpeedControls(PitchRatio.ratioFor(19))
            assertEquals(top, top.tap(SpeedTap.HIGHER, bpm))
        }
    }

    @Test fun `temporary override locks both speed controls and reset`() {
        val start = SpeedControls(1.21f, false)
        for (tap in SpeedTap.entries) assertEquals(start, start.edit(tap, 150f, true))
    }

    @Test fun `read safely handles missing and corrupt persisted values`() {
        assertEquals(SpeedControls(), SpeedControls.read(null, null))
        assertEquals(SpeedControls(), SpeedControls.read("NaN", null))
        assertEquals(SpeedControls(3f, false), SpeedControls.read("99", false))
        assertTrue(SpeedControls.read("1.0594631", true).correct)
    }
}
