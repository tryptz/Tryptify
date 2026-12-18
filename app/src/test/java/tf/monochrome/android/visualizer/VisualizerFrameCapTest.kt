package tf.monochrome.android.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualizerFrameCapTest {
    @Test
    fun onlyPauseOrShutdownCanStopContinuousRendering() {
        for (playing in listOf(false, true)) {
            for (requested in listOf(false, true)) {
                assertFalse(shouldWaitForPlayback(false, playing, requested))
                if (playing || requested) assertFalse(shouldWaitForPlayback(true, playing, requested))
                else assertTrue(shouldWaitForPlayback(true, playing, requested))
            }
        }
    }

    @Test
    fun refreshVoteFollowsTheDisplayOnlyDuringVisiblePlayback() {
        for (hz in listOf(60f, 120f, 165f, 185f)) {
            assertEquals(hz, visualizerRefresh(true, true, true) { hz }, 0f)
        }
        assertEquals(0f, visualizerRefresh(false, true, true) { error("paused") }, 0f)
        assertEquals(0f, visualizerRefresh(true, false, true) { error("hidden") }, 0f)
        assertEquals(0f, visualizerRefresh(true, true, false) { error("detached") }, 0f)
    }
}
