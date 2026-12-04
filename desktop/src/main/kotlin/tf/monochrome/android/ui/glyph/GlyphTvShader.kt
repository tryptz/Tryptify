package tf.monochrome.android.ui.glyph

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

// The CRT effect over the lyrics. On the phone it is Trypt Mania's TV shader
// (its file of this name); Trypt Mania is not on Windows yet, so there is no
// tube here and the lyrics are drawn flat.

/** Whether the CRT effect over the whole app bows it now. There is none here. */
@Composable
fun appTubeCurved(): Boolean = false

/** The lyric surface through the CRT effect, where it is set to the lyrics. Never, here. */
fun Modifier.lyricsTv(): Modifier = this
