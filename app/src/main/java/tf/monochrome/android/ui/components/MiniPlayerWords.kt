package tf.monochrome.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import tf.monochrome.android.R

// The mini player's words and glyphs, from the phone's resources. The bar
// itself (MiniPlayer.kt) is shared with the Windows build, whose file of
// this name reads the same strings and drawables from the phone's files.

@Composable
internal fun miniPlayLabel(playing: Boolean): String =
    stringResource(if (playing) R.string.action_pause else R.string.action_play)

@Composable
internal fun miniNextLabel(): String = stringResource(R.string.action_skip_next)

@Composable
internal fun miniPlayGlyph(playing: Boolean): Painter =
    painterResource(if (playing) R.drawable.ic_glass_pause else R.drawable.ic_glass_play)

@Composable
internal fun miniNextGlyph(): Painter = painterResource(R.drawable.ic_glass_skip_next)
