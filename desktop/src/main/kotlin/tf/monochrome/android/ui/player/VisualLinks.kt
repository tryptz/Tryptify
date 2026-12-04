package tf.monochrome.android.ui.player

import tf.monochrome.android.domain.model.LyricsFxSettings
import androidx.compose.runtime.Stable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.domain.model.PlayerGlassSettings

// Music links: knobs of the look that follow the song. On the phone they are
// driven from the player's spectrum (its file of this name). There is no
// audio engine here yet, so nothing is linked and the glass is drawn from
// its settings as they are.

/** Which glass a pane is: the player's own or the panels'. */
val LocalGlassArea = staticCompositionLocalOf { LinkArea.PANELS }

/** [base] as the music is moving it now. Nothing moves it here yet. */
@Composable
fun rememberLinkedGlass(base: PlayerGlassSettings): State<PlayerGlassSettings> = rememberUpdatedState(base)

/**
 * This frame's values of every visual setting that follows the music. The
 * phone's writes them once a frame from the player's spectrum; here nothing
 * is linked, so every setting is the listener's own.
 */
@Stable
class VisualLinkLive {
    /** The settings being moved right now: none. */
    val linkedKeys: Set<String> get() = emptySet()

    /** [base] as the music moves it now: as it is. */
    fun lyrics(base: LyricsFxSettings): LyricsFxSettings = base

    companion object {
        val None = VisualLinkLive()
    }
}

val LocalVisualLinks = staticCompositionLocalOf { VisualLinkLive.None }
