package androidx.core.graphics

import android.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** androidx's `ColorUtils`, sum for sum: the themes' text colours hang on its last digits. */
object ColorUtils {
    /** [foreground] laid over [background]. */
    fun compositeColors(foreground: Int, background: Int): Int {
        val bgAlpha = Color.alpha(background)
        val fgAlpha = Color.alpha(foreground)
        val a = 0xFF - ((0xFF - bgAlpha) * (0xFF - fgAlpha)) / 0xFF
        fun mix(fg: Int, bg: Int): Int =
            if (a == 0) 0 else (0xFF * fg * fgAlpha + bg * bgAlpha * (0xFF - fgAlpha)) / (a * 0xFF)
        return Color.argb(
            a,
            mix(Color.red(foreground), Color.red(background)),
            mix(Color.green(foreground), Color.green(background)),
            mix(Color.blue(foreground), Color.blue(background)),
        )
    }

    /** 0 for black to 1 for white. */
    fun calculateLuminance(color: Int): Double {
        val xyz = DoubleArray(3)
        colorToXYZ(color, xyz)
        return xyz[1] / 100
    }

    fun colorToXYZ(color: Int, outXyz: DoubleArray) = RGBToXYZ(Color.red(color), Color.green(color), Color.blue(color), outXyz)

    fun RGBToXYZ(r: Int, g: Int, b: Int, outXyz: DoubleArray) {
        require(outXyz.size == 3) { "outXyz must have a length of 3." }
        fun linear(v: Int): Double {
            val s = v / 255.0
            return if (s < 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        val sr = linear(r)
        val sg = linear(g)
        val sb = linear(b)
        outXyz[0] = 100 * (sr * 0.4124 + sg * 0.3576 + sb * 0.1805)
        outXyz[1] = 100 * (sr * 0.2126 + sg * 0.7152 + sb * 0.0722)
        outXyz[2] = 100 * (sr * 0.0193 + sg * 0.1192 + sb * 0.9505)
    }

    fun calculateContrast(foreground: Int, background: Int): Double {
        opaque(background)
        val front = if (Color.alpha(foreground) < 255) compositeColors(foreground, background) else foreground
        val luminance1 = calculateLuminance(front) + 0.05
        val luminance2 = calculateLuminance(background) + 0.05
        return max(luminance1, luminance2) / min(luminance1, luminance2)
    }

    /** The faintest alpha of [foreground] that still has the contrast; -1 when none has. */
    fun calculateMinimumAlpha(foreground: Int, background: Int, minContrastRatio: Float): Int {
        opaque(background)
        if (calculateContrast(setAlphaComponent(foreground, 255), background) < minContrastRatio) return -1
        var tries = 0
        var minAlpha = 0
        var maxAlpha = 255
        while (tries <= 10 && maxAlpha - minAlpha > 1) {
            val testAlpha = (minAlpha + maxAlpha) / 2
            if (calculateContrast(setAlphaComponent(foreground, testAlpha), background) < minContrastRatio) {
                minAlpha = testAlpha
            } else {
                maxAlpha = testAlpha
            }
            tries++
        }
        return maxAlpha
    }

    private fun opaque(background: Int) =
        require(Color.alpha(background) == 255) { "background can not be translucent: #${background.toUInt().toString(16)}" }

    fun setAlphaComponent(color: Int, alpha: Int): Int {
        require(alpha in 0..255) { "alpha must be between 0 and 255." }
        return (color and 0x00ffffff) or (alpha shl 24)
    }

    fun colorToHSL(color: Int, outHsl: FloatArray) = RGBToHSL(Color.red(color), Color.green(color), Color.blue(color), outHsl)

    fun RGBToHSL(r: Int, g: Int, b: Int, outHsl: FloatArray) {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val most = max(rf, max(gf, bf))
        val least = min(rf, min(gf, bf))
        val delta = most - least
        var h: Float
        val s: Float
        val l = (most + least) / 2f
        if (most == least) {
            h = 0f
            s = 0f
        } else {
            h = when (most) {
                rf -> ((gf - bf) / delta) % 6f
                gf -> ((bf - rf) / delta) + 2f
                else -> ((rf - gf) / delta) + 4f
            }
            s = delta / (1f - abs(2f * l - 1f))
        }
        h = (h * 60f) % 360f
        if (h < 0) h += 360f
        outHsl[0] = h.coerceIn(0f, 360f)
        outHsl[1] = s.coerceIn(0f, 1f)
        outHsl[2] = l.coerceIn(0f, 1f)
    }

    fun HSLToColor(hsl: FloatArray): Int {
        val h = hsl[0]
        val s = hsl[1]
        val l = hsl[2]
        val c = (1f - abs(2 * l - 1f)) * s
        val m = l - 0.5f * c
        val x = c * (1f - abs((h / 60f % 2f) - 1f))
        fun byte(v: Float): Int = kotlin.math.floor(255 * v + 0.5f).toInt().coerceIn(0, 255)
        val full = byte(c + m)
        val part = byte(x + m)
        val none = byte(m)
        return when (h.toInt() / 60) {
            0 -> Color.rgb(full, part, none)
            1 -> Color.rgb(part, full, none)
            2 -> Color.rgb(none, full, part)
            3 -> Color.rgb(none, part, full)
            4 -> Color.rgb(part, none, full)
            5, 6 -> Color.rgb(full, none, part)
            else -> Color.rgb(0, 0, 0)
        }
    }

    fun blendARGB(color1: Int, color2: Int, ratio: Float): Int {
        val inverse = 1 - ratio
        val a = Color.alpha(color1) * inverse + Color.alpha(color2) * ratio
        val r = Color.red(color1) * inverse + Color.red(color2) * ratio
        val g = Color.green(color1) * inverse + Color.green(color2) * ratio
        val b = Color.blue(color1) * inverse + Color.blue(color2) * ratio
        return Color.argb(a.toInt(), r.toInt(), g.toInt(), b.toInt())
    }
}
