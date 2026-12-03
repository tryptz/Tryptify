package tf.monochrome.android.ui.player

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
