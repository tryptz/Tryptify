package tf.monochrome.android.visualizer

import kotlin.math.max
import kotlin.math.roundToInt

/** The Resolution setting at 1×, in percent: one pixel drawn for each one the phone shows. */
const val VISUALIZER_RESOLUTION_NATIVE = 100

/**
 * What the Resolution setting offers, in percent of the phone's own pixels.
 *
 * Nothing over 200: the picture is shrunk back to the view with one bilinear
 * read, which blends two by two pixels. What is drawn beyond that is skipped,
 * not blended, so it would cost the GPU more and shimmer instead of looking finer.
 */
val VISUALIZER_RESOLUTIONS = listOf(25, 50, 75, VISUALIZER_RESOLUTION_NATIVE, 150, 200)

data class VisualizerRenderSize(val width: Int, val height: Int) {
    /** "720 × 1560", the same in every language. */
    override fun toString() = "$width × $height"
}

/**
 * The size to draw MilkDrop at in a view of [viewWidth] by [viewHeight] of the
 * phone's pixels, with the Resolution setting at [percent]. Both sides by the
 * same amount, so a circle stays a circle.
 *
 * projectM has no texture size of its own. Every texture a preset draws into
 * is made at the window size it is told, so the surface's size is the setting.
 */
internal fun visualizerRenderSize(viewWidth: Int, viewHeight: Int, percent: Int): VisualizerRenderSize {
    if (viewWidth <= 0 || viewHeight <= 0) return VisualizerRenderSize(viewWidth, viewHeight)
    fun scaled(side: Int) = max(1, (side * percent / 100f).roundToInt())
    return VisualizerRenderSize(scaled(viewWidth), scaled(viewHeight))
}
