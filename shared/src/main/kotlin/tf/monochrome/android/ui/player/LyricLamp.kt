package tf.monochrome.android.ui.player

import androidx.compose.ui.graphics.Color

/**
 * Aims [lamp] at what the lyric view is singing: the sung word where the
 * light follows the word, else the middle of the lyric surface (a line's band
 * has no ends of its own), in [color], as much on as the lyric light is.
 * Leaves the lamp off while nothing is sung or no lyric surface is laid out.
 */
internal fun LyricLetterCapture.aim(lamp: SpectrogramLamp, color: Color) {
    val box = boxInRoot ?: return
    // The lamp's own feed where the lyric view gives one (the sung word, on
    // and off with it); else the god rays' light.
    val band = (lampInRoot ?: bandInRoot)() ?: return
    val whole = band.left <= -GodRayGeometry.UNBOUNDED / 2f || band.right >= GodRayGeometry.UNBOUNDED / 2f
    lamp.x = if (whole) box.center.x else band.center.x
    lamp.width = if (whole) box.width * 0.55f else band.width
    lamp.strength = (lampLevel ?: lightLevel)().coerceIn(0f, 1f)
    lamp.red = color.red
    lamp.green = color.green
    lamp.blue = color.blue
}
