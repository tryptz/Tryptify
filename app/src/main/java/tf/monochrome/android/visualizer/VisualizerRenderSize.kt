package tf.monochrome.android.visualizer

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The Resolution setting at 1×, in percent: one pixel drawn for each one the phone shows. */
const val VISUALIZER_RESOLUTION_NATIVE = 100

/**
 * What the Resolution setting offers, in percent of the phone's own pixels.
 *
 * Nothing over 150: an upright view is drawn on a square canvas as tall as it
 * is (ProjectMBridge::Resize), over twice the pixels it shows, and twice a tall
 * phone's height squared is more than a gigabyte of textures while two presets
 * blend.
 */
val VISUALIZER_RESOLUTIONS = listOf(25, 50, 75, VISUALIZER_RESOLUTION_NATIVE, 150)

/** The longest side ever drawn, whatever the setting: that canvas is this squared. */
private const val MAX_SIDE = 4096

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
 * This is what is seen; the canvas it is the middle of is the bridge's business.
 */
internal fun visualizerRenderSize(viewWidth: Int, viewHeight: Int, percent: Int): VisualizerRenderSize {
    if (viewWidth <= 0 || viewHeight <= 0) return VisualizerRenderSize(viewWidth, viewHeight)
    val scale = min(percent / 100f, MAX_SIDE / max(viewWidth, viewHeight).toFloat())
    fun scaled(side: Int) = max(1, (side * scale).roundToInt())
    return VisualizerRenderSize(scaled(viewWidth), scaled(viewHeight))
}
