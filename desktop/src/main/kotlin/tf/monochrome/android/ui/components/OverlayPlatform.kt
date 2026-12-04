package tf.monochrome.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import tf.tryptify.desktop.strings.str

// What the glass overlay (GlassOverlay.kt, the phone's, shared) asks of the
// Windows build. The phone's file of this name answers with Android's Back
// and its string resources.

/**
 * What Escape closes first: the pane the overlay is showing. The shell asks
 * it before anything of its own, since a menu or a dialog is always the
 * nearest thing to back out of.
 */
class OverlayBack {
    internal var onBack: (() -> Unit)? by mutableStateOf(null)

    /** Whether a pane is open. */
    val open: Boolean get() = onBack != null

    /** Closes the pane on top. False when there is none. */
    fun back(): Boolean {
        val close = onBack ?: return false
        close()
        return true
    }
}

val LocalOverlayBack = staticCompositionLocalOf<OverlayBack?> { null }

/** Escape closes the pane on top while [enabled]. */
@Composable
internal fun OverlayBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val slot = LocalOverlayBack.current ?: return
    val latest by rememberUpdatedState(onBack)
    DisposableEffect(slot, enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        val mine: () -> Unit = { latest() }
        slot.onBack = mine
        onDispose { if (slot.onBack === mine) slot.onBack = null }
    }
}

@Composable
internal fun dismissLabel(): String = str("action_dismiss")
