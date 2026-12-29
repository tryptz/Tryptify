package tf.monochrome.android.visualizer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualizerRenderSizeTest {

    @Test
    fun `1x draws the phone's own pixels, on any phone`() {
        for ((width, height) in listOf(1080 to 2400, 1216 to 2688, 1440 to 3120, 1081 to 1079)) {
            assertEquals(
                VisualizerRenderSize(width, height),
                visualizerRenderSize(width, height, VISUALIZER_RESOLUTION_NATIVE),
            )
        }
    }

    @Test
    fun `the setting multiplies both sides`() {
        assertEquals(VisualizerRenderSize(720, 1560), visualizerRenderSize(1440, 3120, 50))
        assertEquals(VisualizerRenderSize(1620, 3600), visualizerRenderSize(1080, 2400, 150))
    }

    @Test
    fun `no side is drawn longer than 4096, and the shape is kept`() {
        assertEquals(VisualizerRenderSize(1890, 4096), visualizerRenderSize(1440, 3120, 150))
    }

    @Test
    fun `it reads as the pixels drawn`() {
        assertEquals("720 × 1560", visualizerRenderSize(1440, 3120, 50).toString())
    }

    @Test
    fun `every choice draws a different size, and 1x is one of them`() {
        val sizes = VISUALIZER_RESOLUTIONS.map { visualizerRenderSize(1080, 1080, it) }
        assertEquals(sizes.size, sizes.toSet().size)
        assertTrue(VISUALIZER_RESOLUTION_NATIVE in VISUALIZER_RESOLUTIONS)
    }

    @Test
    fun `a thin view keeps at least a pixel, and one with no size stays that way`() {
        assertEquals(VisualizerRenderSize(1, 750), visualizerRenderSize(1, 3000, 25))
        assertEquals(VisualizerRenderSize(0, 0), visualizerRenderSize(0, 0, 50))
    }
}
