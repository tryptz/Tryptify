package tf.monochrome.android.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember

// Where the lyrics' bass pulse comes from. On the phone it is the player's
// spectrum (its file of this name). The Windows player does not hand one
// over yet, so the pulse stands still: the words do not kick with the bass
// here (docs/windows-port.md, "Lyrics").

/** The bass, 0 at rest. Still, here. */
@Composable
internal fun rememberBassPulse(): State<Float> = remember { mutableFloatStateOf(0f) }
