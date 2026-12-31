package androidx.palette.graphics

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** What a [Palette] looks for: how much colour and how much light, and how much each matters. */
class Target internal constructor(
    val minimumSaturation: Float = 0f,
    val targetSaturation: Float = 0.5f,
    val maximumSaturation: Float = 1f,
    val minimumLightness: Float = 0f,
    val targetLightness: Float = 0.5f,
    val maximumLightness: Float = 1f,
    /** Whether a colour given to this target is given to no later one. */
    val isExclusive: Boolean = true,
) {
    // Divided by their sum, as androidx does before each use.
    private val sum = SATURATION + LUMA + POPULATION
    val saturationWeight: Float = SATURATION / sum
    val lightnessWeight: Float = LUMA / sum
    val populationWeight: Float = POPULATION / sum

    companion object {
        private const val SATURATION = 0.24f
        private const val LUMA = 0.52f
        private const val POPULATION = 0.24f

        private fun vibrant(minL: Float, l: Float, maxL: Float) = Target(0.35f, 1f, 1f, minL, l, maxL)
        private fun muted(minL: Float, l: Float, maxL: Float) = Target(0f, 0.3f, 0.4f, minL, l, maxL)

        val LIGHT_VIBRANT: Target = vibrant(0.55f, 0.74f, 1f)
        val VIBRANT: Target = vibrant(0.3f, 0.5f, 0.7f)
        val DARK_VIBRANT: Target = vibrant(0f, 0.26f, 0.45f)
        val LIGHT_MUTED: Target = muted(0.55f, 0.74f, 1f)
        val MUTED: Target = muted(0.3f, 0.5f, 0.7f)
        val DARK_MUTED: Target = muted(0f, 0.26f, 0.45f)
    }
}

/**
 * androidx's `Palette`: the colours that stand for a picture. A port of its
 * sums and its order, since the app's themes are made of the answers.
 */
class Palette internal constructor(val swatches: List<Swatch>, targets: List<Target>) {
    fun interface Filter {
        fun isAllowed(rgb: Int, hsl: FloatArray): Boolean
    }

    class Swatch(val rgb: Int, val population: Int) {
        /** Hue 0..360, saturation and lightness 0..1. */
        val hsl: FloatArray = FloatArray(3).also { ColorUtils.colorToHSL(rgb, it) }

        private val text: Pair<Int, Int> by lazy { textColors() }
        val titleTextColor: Int get() = text.first
        val bodyTextColor: Int get() = text.second

        private fun textColors(): Pair<Int, Int> {
            // White first: most colours are dark.
            val lightBody = ColorUtils.calculateMinimumAlpha(Color.WHITE, rgb, MIN_CONTRAST_BODY_TEXT)
            val lightTitle = ColorUtils.calculateMinimumAlpha(Color.WHITE, rgb, MIN_CONTRAST_TITLE_TEXT)
            if (lightBody != -1 && lightTitle != -1) return white(lightTitle) to white(lightBody)
            val darkBody = ColorUtils.calculateMinimumAlpha(Color.BLACK, rgb, MIN_CONTRAST_BODY_TEXT)
            val darkTitle = ColorUtils.calculateMinimumAlpha(Color.BLACK, rgb, MIN_CONTRAST_TITLE_TEXT)
            if (darkBody != -1 && darkTitle != -1) return black(darkTitle) to black(darkBody)
            // Neither does for both, so one of each.
            return (if (lightTitle != -1) white(lightTitle) else black(darkTitle)) to
                (if (lightBody != -1) white(lightBody) else black(darkBody))
        }

        private fun white(alpha: Int) = ColorUtils.setAlphaComponent(Color.WHITE, alpha)
        private fun black(alpha: Int) = ColorUtils.setAlphaComponent(Color.BLACK, alpha)

        override fun equals(other: Any?): Boolean = other is Swatch && other.population == population && other.rgb == rgb
        override fun hashCode(): Int = 31 * rgb + population
        override fun toString(): String =
            "Swatch [RGB: #${rgb.toUInt().toString(16)}] [HSL: ${hsl.toList()}] [Population: $population]"
    }

    val targets: List<Target> = targets.toList()

    /** The colour there is most of. */
    val dominantSwatch: Swatch? = swatches.maxByOrNull { it.population }

    private val selected = HashMap<Target, Swatch?>()

    init {
        val used = HashSet<Int>()
        for (target in targets) {
            val best = best(target, used)
            if (best != null && target.isExclusive) used += best.rgb
            selected[target] = best
        }
    }

    private fun best(target: Target, used: Set<Int>): Swatch? {
        var maxScore = 0f
        var best: Swatch? = null
        for (swatch in swatches) {
            val (_, s, l) = swatch.hsl
            val fits = s >= target.minimumSaturation && s <= target.maximumSaturation &&
                l >= target.minimumLightness && l <= target.maximumLightness && swatch.rgb !in used
            if (!fits) continue
            val score = score(swatch, target)
            if (best == null || score > maxScore) {
                best = swatch
                maxScore = score
            }
        }
        return best
    }

    private fun score(swatch: Swatch, target: Target): Float {
        val most = dominantSwatch?.population ?: 1
        val saturation = target.saturationWeight * (1f - abs(swatch.hsl[1] - target.targetSaturation))
        val lightness = target.lightnessWeight * (1f - abs(swatch.hsl[2] - target.targetLightness))
        val population = target.populationWeight * (swatch.population / most.toFloat())
        return saturation + lightness + population
    }

    fun getSwatchForTarget(target: Target): Swatch? = selected[target]
    fun getColorForTarget(target: Target, defaultColor: Int): Int = selected[target]?.rgb ?: defaultColor

    val vibrantSwatch: Swatch? get() = getSwatchForTarget(Target.VIBRANT)
    val lightVibrantSwatch: Swatch? get() = getSwatchForTarget(Target.LIGHT_VIBRANT)
    val darkVibrantSwatch: Swatch? get() = getSwatchForTarget(Target.DARK_VIBRANT)
    val mutedSwatch: Swatch? get() = getSwatchForTarget(Target.MUTED)
    val lightMutedSwatch: Swatch? get() = getSwatchForTarget(Target.LIGHT_MUTED)
    val darkMutedSwatch: Swatch? get() = getSwatchForTarget(Target.DARK_MUTED)

    fun getVibrantColor(defaultColor: Int): Int = getColorForTarget(Target.VIBRANT, defaultColor)
    fun getLightVibrantColor(defaultColor: Int): Int = getColorForTarget(Target.LIGHT_VIBRANT, defaultColor)
    fun getDarkVibrantColor(defaultColor: Int): Int = getColorForTarget(Target.DARK_VIBRANT, defaultColor)
    fun getMutedColor(defaultColor: Int): Int = getColorForTarget(Target.MUTED, defaultColor)
    fun getLightMutedColor(defaultColor: Int): Int = getColorForTarget(Target.LIGHT_MUTED, defaultColor)
    fun getDarkMutedColor(defaultColor: Int): Int = getColorForTarget(Target.DARK_MUTED, defaultColor)
    fun getDominantColor(defaultColor: Int): Int = dominantSwatch?.rgb ?: defaultColor

    class Builder(private val bitmap: Bitmap) {
        private var maxColors = 16
        private var resizeArea = 112 * 112
        private val filters = mutableListOf(DEFAULT_FILTER)

        init {
            require(!bitmap.isRecycled) { "Bitmap is not valid" }
        }

        fun maximumColorCount(colors: Int): Builder = apply { maxColors = colors }

        /** 0 or less: the picture is counted whole. */
        fun resizeBitmapArea(area: Int): Builder = apply { resizeArea = area }
        fun clearFilters(): Builder = apply { filters.clear() }
        fun addFilter(filter: Filter?): Builder = apply { if (filter != null) filters += filter }

        /** Takes a moment: not on the main thread. */
        fun generate(): Palette {
            val small = smaller()
            val pixels = IntArray(small.width * small.height)
            small.getPixels(pixels, 0, small.width, 0, 0, small.width, small.height)
            if (small !== bitmap) small.recycle()
            return Palette(ColorCutQuantizer(pixels, maxColors, filters).quantizedColors, TARGETS)
        }

        private fun smaller(): Bitmap {
            val area = bitmap.width * bitmap.height
            if (resizeArea <= 0 || area <= resizeArea) return bitmap
            val ratio = sqrt(resizeArea / area.toDouble())
            return Bitmap.createScaledBitmap(
                bitmap, ceil(bitmap.width * ratio).toInt(), ceil(bitmap.height * ratio).toInt(), false,
            )
        }
    }

    companion object {
        private const val MIN_CONTRAST_TITLE_TEXT = 3.0f
        private const val MIN_CONTRAST_BODY_TEXT = 4.5f

        /** The order matters: a colour the first takes is not there for the next. */
        private val TARGETS = listOf(
            Target.LIGHT_VIBRANT, Target.VIBRANT, Target.DARK_VIBRANT,
            Target.LIGHT_MUTED, Target.MUTED, Target.DARK_MUTED,
        )

        /** Neither black, nor white, nor the colours of skin. */
        private val DEFAULT_FILTER = Filter { _, hsl ->
            val white = hsl[2] >= 0.95f
            val black = hsl[2] <= 0.05f
            val skin = hsl[0] >= 10f && hsl[0] <= 37f && hsl[1] <= 0.82f
            !white && !black && !skin
        }

        fun from(bitmap: Bitmap): Builder = Builder(bitmap)
        fun from(swatches: List<Swatch>): Palette = Palette(swatches, TARGETS)
    }
}
