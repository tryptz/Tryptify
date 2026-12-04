package tf.monochrome.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import tf.tryptify.desktop.shell.appIcon
import tf.tryptify.desktop.strings.str

// The mini player's words and glyphs on Windows: the phone's own strings
// (StringTable) and its ic_glass_* drawables (AppIcons), read where they
// are. The bar itself (MiniPlayer.kt) is the phone's, shared.

@Composable
internal fun miniPlayLabel(playing: Boolean): String = str(if (playing) "action_pause" else "action_play")

@Composable
internal fun miniNextLabel(): String = str("action_skip_next")

@Composable
internal fun miniPlayGlyph(playing: Boolean): Painter =
    rememberVectorPainter(appIcon(if (playing) "ic_glass_pause" else "ic_glass_play"))

@Composable
internal fun miniNextGlyph(): Painter = rememberVectorPainter(appIcon("ic_glass_skip_next"))
