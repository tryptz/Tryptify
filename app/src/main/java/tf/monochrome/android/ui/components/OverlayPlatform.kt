package tf.monochrome.android.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import tf.monochrome.android.R

// What the glass overlay (GlassOverlay.kt, shared with the Windows build)
// asks of the phone: Android's Back, and one spoken label. The Windows
// build has a file of this name that answers with Escape and its own
// string table.

/** Back closes the pane on top while [enabled]. */
@Composable
internal fun OverlayBackHandler(enabled: Boolean, onBack: () -> Unit) = BackHandler(enabled = enabled, onBack = onBack)

@Composable
internal fun dismissLabel(): String = stringResource(R.string.action_dismiss)
