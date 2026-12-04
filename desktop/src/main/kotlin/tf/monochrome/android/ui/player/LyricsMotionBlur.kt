package tf.monochrome.android.ui.player

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

// The blur on the lyric lines while they glide. On the phone its strength is
// worked out natively (cpp/motion, through its file of this name); that
// library is not built for Windows yet, so the lines glide sharp here.

/** The blur's sigma in pixels as the list moves. Always 0 here. */
@Composable
internal fun rememberLyricMotionBlur(listState: LazyListState, level: Int): State<Float> =
    remember { mutableFloatStateOf(0f) }

internal fun lyricMotionBlurSupported(): Boolean = false

internal fun Modifier.lyricMotionBlur(sigma: State<Float>): Modifier = this
