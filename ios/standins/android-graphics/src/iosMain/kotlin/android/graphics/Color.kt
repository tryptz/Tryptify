package android.graphics

import kotlin.math.max
import kotlin.math.min

/** Android's `Color`: colours as ARGB ints, and its HSV and hex, to the same last bit. */
class Color private constructor(private val argb: Int) {
    fun red(): Float = (argb shr 16 and 0xFF) / 255f
    fun green(): Float = (argb shr 8 and 0xFF) / 255f
    fun blue(): Float = (argb and 0xFF) / 255f
    fun alpha(): Float = (argb ushr 24) / 255f
    fun toArgb(): Int = argb
    override fun equals(other: Any?): Boolean = other is Color && other.argb == argb
    override fun hashCode(): Int = argb

    companion object {
        const val BLACK = 0xFF000000.toInt()
        const val DKGRAY = 0xFF444444.toInt()
        const val GRAY = 0xFF888888.toInt()
        const val LTGRAY = 0xFFCCCCCC.toInt()
        const val WHITE = 0xFFFFFFFF.toInt()
        const val RED = 0xFFFF0000.toInt()
        const val GREEN = 0xFF00FF00.toInt()
        const val BLUE = 0xFF0000FF.toInt()
        const val YELLOW = 0xFFFFFF00.toInt()
        const val CYAN = 0xFF00FFFF.toInt()
        const val MAGENTA = 0xFFFF00FF.toInt()
        const val TRANSPARENT = 0

        fun alpha(color: Int): Int = color ushr 24
        fun red(color: Int): Int = color shr 16 and 0xFF
        fun green(color: Int): Int = color shr 8 and 0xFF
        fun blue(color: Int): Int = color and 0xFF

        fun rgb(red: Int, green: Int, blue: Int): Int = 0xFF000000.toInt() or (red shl 16) or (green shl 8) or blue
        fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int = (alpha shl 24) or (red shl 16) or (green shl 8) or blue

        fun rgb(red: Float, green: Float, blue: Float): Int = argb(1f, red, green, blue)
        fun argb(alpha: Float, red: Float, green: Float, blue: Float): Int =
            ((alpha * 255.0f + 0.5f).toInt() shl 24) or
                ((red * 255.0f + 0.5f).toInt() shl 16) or
                ((green * 255.0f + 0.5f).toInt() shl 8) or
                (blue * 255.0f + 0.5f).toInt()

        fun valueOf(color: Int): Color = Color(color)

        fun luminance(color: Int): Float {
            fun linear(v: Int): Double {
                val c = v / 255.0
                return if (c <= 0.04045) c / 12.92 else kotlin.math.exp(2.4 * kotlin.math.ln((c + 0.055) / 1.055))
            }
            return (0.2126 * linear(red(color)) + 0.7152 * linear(green(color)) + 0.0722 * linear(blue(color))).toFloat()
        }

        /** "#RRGGBB", "#AARRGGBB" or a colour's name; anything else is an IllegalArgumentException. */
        fun parseColor(colorString: String): Int {
            if (colorString.isNotEmpty() && colorString[0] == '#') {
                // toLong takes a sign, as Java's parseLong does; the length then lets "#+12345" through there too.
                var color = colorString.substring(1).toLong(16)
                if (colorString.length == 7) {
                    color = color or 0xff000000L
                } else if (colorString.length != 9) {
                    throw IllegalArgumentException("Unknown color")
                }
                return color.toInt()
            }
            return NAMES[colorString.lowercase()] ?: throw IllegalArgumentException("Unknown color")
        }

        private val NAMES = mapOf(
            "black" to BLACK, "darkgray" to DKGRAY, "gray" to GRAY, "lightgray" to LTGRAY,
            "white" to WHITE, "red" to RED, "green" to GREEN, "blue" to BLUE, "yellow" to YELLOW,
            "cyan" to CYAN, "magenta" to MAGENTA, "aqua" to 0xFF00FFFF.toInt(), "fuchsia" to 0xFFFF00FF.toInt(),
            "darkgrey" to DKGRAY, "grey" to GRAY, "lightgrey" to LTGRAY, "lime" to 0xFF00FF00.toInt(),
            "maroon" to 0xFF800000.toInt(), "navy" to 0xFF000080.toInt(), "olive" to 0xFF808000.toInt(),
            "purple" to 0xFF800080.toInt(), "silver" to 0xFFC0C0C0.toInt(), "teal" to 0xFF008080.toInt(),
        )

        fun colorToHSV(color: Int, hsv: FloatArray) = RGBToHSV(red(color), green(color), blue(color), hsv)

        fun RGBToHSV(red: Int, green: Int, blue: Int, hsv: FloatArray) {
            if (hsv.size < 3) throw RuntimeException("3 components required for hsv")
            val lo = min(red, min(green, blue))
            val hi = max(red, max(green, blue))
            val delta = hi - lo
            val v = hi / 255f
            if (delta == 0) {
                hsv[0] = 0f
                hsv[1] = 0f
                hsv[2] = v
                return
            }
            val s = delta.toFloat() / hi
            var h = when {
                red == hi -> (green - blue).toFloat() / delta
                green == hi -> 2 + (blue - red).toFloat() / delta
                else -> 4 + (red - green).toFloat() / delta
            }
            h *= 60
            if (h < 0) h += 360
            hsv[0] = h
            hsv[1] = s
            hsv[2] = v
        }

        fun HSVToColor(hsv: FloatArray): Int = HSVToColor(0xFF, hsv)

        fun HSVToColor(alpha: Int, hsv: FloatArray): Int {
            if (hsv.size < 3) throw RuntimeException("3 components required for hsv")
            val s = hsv[1].coerceIn(0f, 1f)
            val v = hsv[2].coerceIn(0f, 1f)
            val vByte = byte(v)
            if (s <= NEARLY_ZERO) return argb(alpha, vByte, vByte, vByte)
            val hx = if (hsv[0] < 0 || hsv[0] >= 360f) 0f else hsv[0] / 60
            val w = kotlin.math.floor(hx)
            val f = hx - w
            val p = byte((1f - s) * v)
            val q = byte((1f - s * f) * v)
            val t = byte((1f - s * (1f - f)) * v)
            return when (w.toInt()) {
                0 -> argb(alpha, vByte, t, p)
                1 -> argb(alpha, q, vByte, p)
                2 -> argb(alpha, p, vByte, t)
                3 -> argb(alpha, p, q, vByte)
                4 -> argb(alpha, t, p, vByte)
                else -> argb(alpha, vByte, p, q)
            }
        }

        private fun byte(unit: Float): Int = kotlin.math.floor(unit * 255 + 0.5f).toInt()

        private const val NEARLY_ZERO = 1f / (1 shl 12)
    }
}
