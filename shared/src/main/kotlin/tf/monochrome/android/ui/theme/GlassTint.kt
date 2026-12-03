package tf.monochrome.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * What colour a sheet of glass should be tinted.
 *
 * A tint the listener set by hand wins outright — they picked it, and nothing
 * else is entitled to overrule them. Otherwise the current scheme's primary.
 *
 * Deliberately *not* the album palette directly. Reading it here made every
 * pane in the app drift with what was playing, menus and search bars included,
 * which is the bleed the theme goes out of its way to prevent. The album
 * reaches the glass the same way it reaches everything else — by the screen
 * opting into [DynamicColorScope], where the scheme's own primary becomes the
 * album's. That keeps it to the places where following the music is the point:
 * the player, the world radio globe, and Trypt Mania ([AlbumTintScope], the
 * song picked on its wheel).
 */
@Composable
fun glassTint(explicitArgb: Int): Color {
    if (explicitArgb != 0) return Color(explicitArgb)
    // Inside a pane, the accent its text was moved to is not the glass's
    // colour: a chip on a sheet is tinted as the sheet is.
    return tf.monochrome.android.ui.components.LocalGlassAccent.current ?: MaterialTheme.colorScheme.primary
}
