package tf.monochrome.android.ui.player

import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalView

// What the live lens (LiveGlassLens.kt, which the Windows build compiles
// too) asks of the platform. This is the phone's answer; the Windows build
// has a file of the same name with its own.

/**
 * Whether the lens must be drawn again this frame whatever its geometry.
 * Never here: the page's capture is drawn into the lens as a render node,
 * which repaints itself.
 */
@Suppress("NOTHING_TO_INLINE")
internal inline fun lensRedrawsThisFrame(): Boolean = false

/** A lens was laid out. Nothing to do here: the view says before every draw. */
@Suppress("NOTHING_TO_INLINE")
internal inline fun lensPlaced() = Unit

/** Calls [check] before each frame of this view is drawn. */
@Composable
internal fun BeforeEachDraw(key: Any?, check: () -> Unit) {
    val view = LocalView.current
    val latest = rememberUpdatedState(check)
    DisposableEffect(view, key) {
        val listener = ViewTreeObserver.OnPreDrawListener {
            latest.value()
            true
        }
        view.viewTreeObserver.addOnPreDrawListener(listener)
        onDispose { view.viewTreeObserver.removeOnPreDrawListener(listener) }
    }
}

/** The window this lens is in, asked when it draws. */
@Composable
internal fun rememberLensWindow(): () -> Any? {
    val view = LocalView.current
    return remember(view) { { view.windowId } }
}

/** Whether a haze source with [areaWindow] is in the lens's window. */
internal fun inLensWindow(areaWindow: Any?, lensWindow: Any?): Boolean =
    areaWindow == null || areaWindow == lensWindow
