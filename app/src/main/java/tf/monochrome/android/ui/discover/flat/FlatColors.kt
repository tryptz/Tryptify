package tf.monochrome.android.ui.discover.flat

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import tf.monochrome.android.ui.theme.LARGE_CONTRAST
import tf.monochrome.android.ui.theme.blend
import tf.monochrome.android.ui.theme.ensureContrast
import tf.monochrome.android.ui.theme.readableOn
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The flat map's colours, all from two: the theme's page and its accent, which
 * is the playing cover's while Dynamic Colours is on. So the map is light in a
 * light theme, and leans the way the app does.
 *
 * The families keep the hues the web player's map gives them, turned a little
 * toward the accent, and each is made readable on the pill its name is on.
 */
@Immutable
internal class FlatColors(
    val ground: Color,
    /** The middle of the map, a trace of the accent in it. */
    val middle: Color,
    /** Words and marks on the map itself. */
    val ink: Color,
    /** What a name stands on. */
    val name: Color,
    val tie: Color,
    val ring: Color,
    val heart: Color,
    val families: Map<String, Color>,
) {
    /** The words on a name filled with [color]. */
    fun on(color: Color): Color = readableOn(ground, listOf(color))

    companion object {
        fun of(background: Color, accent: Color, onBackground: Color): FlatColors {
            val ground = background.copy(alpha = 1f)
            val dark = ground.luminance() <= 0.5f
            val middle = blend(ground, accent, if (dark) 0.14f else 0.09f)
            val ink = readableOn(onBackground.copy(alpha = 1f), listOf(ground, middle))
            val name = blend(middle, ink, if (dark) 0.05f else 0.03f)
            val under = listOf(name, middle, ground)
            return FlatColors(
                ground = ground,
                middle = middle,
                ink = ink,
                name = name,
                tie = ink.copy(alpha = if (dark) 0.17f else 0.22f),
                ring = blend(ink, accent, 0.5f).copy(alpha = 0.16f),
                heart = readableOn(HEART, listOf(ground, middle), LARGE_CONTRAST),
                families = FLAT_FAMILY_HUES.mapValues { (_, color) ->
                    val turned = turnedToward(color, accent)
                    // On a light page a colour is deepened, which keeps its hue;
                    // blended toward black it would go to mud.
                    val fit = if (dark) turned else under.fold(turned) { c, on -> ensureContrast(c, on) }
                    readableOn(fit, under)
                },
            )
        }

        /** [color] with its hue a quarter of the way to [accent]'s, ten degrees at most: twelve must stay twelve. */
        internal fun turnedToward(color: Color, accent: Color): Color {
            val from = hsl(color)
            val to = hsl(accent)
            if (to[1] < 0.12f) return color // A grey accent has no way to lean.
            val gap = ((to[0] - from[0] + 540f) % 360f) - 180f
            val turn = (gap * 0.25f).coerceIn(-MAX_TURN, MAX_TURN)
            return Color.hsl((from[0] + turn + 360f) % 360f, from[1], from[2])
        }

        private fun hsl(c: Color): FloatArray {
            val hi = max(c.red, max(c.green, c.blue))
            val lo = min(c.red, min(c.green, c.blue))
            val d = hi - lo
            val l = (hi + lo) / 2f
            if (d < 1e-4f) return floatArrayOf(0f, 0f, l)
            val h = when (hi) {
                c.red -> ((c.green - c.blue) / d + 6f) % 6f
                c.green -> (c.blue - c.red) / d + 2f
                else -> (c.red - c.green) / d + 4f
            } * 60f
            return floatArrayOf(h, (d / (1f - abs(2f * l - 1f))).coerceIn(0f, 1f), l)
        }

        private const val MAX_TURN = 10f
        private val HEART = Color(0xFFFF6F91)
    }
}

/**
 * The web player's colour for each family. The galaxy's are its own: a star is
 * told from its neighbours by its light and its depth too, while here two
 * families side by side have only their colour, and Electronic and Global are
 * nearly the same blue there.
 */
internal val FLAT_FAMILY_HUES: Map<String, Color> = mapOf(
    "electronic" to Color(0xFF50E6D5),
    "hiphop" to Color(0xFFF2B562),
    "rock" to Color(0xFFFD83AA),
    "metal" to Color(0xFFFE7967),
    "pop" to Color(0xFFB5A1FF),
    "jazz" to Color(0xFF5CBDFF),
    "classical" to Color(0xFFA7D4FD),
    "folk" to Color(0xFFD2E578),
    "soul" to Color(0xFFFF975C),
    "latin" to Color(0xFFFFDF60),
    "global" to Color(0xFF6EE59D),
    "experimental" to Color(0xFFDE9BFF),
)
