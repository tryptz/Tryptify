package tf.monochrome.android.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

// What the live lens (LiveGlassLens.kt) asks of the platform. The phone's
// answers are in its file of this name.
//
// The difference that matters: on the phone the page's capture is a render
// node inside the lens's own, and repaints itself there. Here a layer drawn
// into another is a recorded picture, so a lens goes on showing the page as
// it was when the lens last drew. The lens has to be told when the page was
// drawn again, and that is what a page says with [lensSource].

/**
 * Counts what a lens would show differently: the page drawn again, a lens
 * laid out somewhere new.
 *
 * A lens draws again in the frame after each, and not otherwise. While the
 * page keeps changing (a list scrolling) that is every frame, each one
 * after the page in the same frame, so the glass does not trail what moves
 * under it; when the page stops, so do the lenses, and a window nobody is
 * touching draws nothing. Drawing every frame for ever was the first
 * version: it kept the GPU at work behind a player that may sit open all
 * day, and no test that waits for the window to settle ever finished.
 */
internal object LensActivity {
    private val changes = MutableStateFlow(0L)

    val count: Long get() = changes.value

    fun changed() {
        changes.value++
    }

    /** Returns at once if anything has changed since [seen] was read. */
    suspend fun awaitChangeAfter(seen: Long) {
        changes.first { it != seen }
    }
}

/**
 * Marks the page a lens shows: put it on the box that is the haze source,
 * after `hazeSource`. Its draw runs each time the page is drawn again,
 * which is each time anything in it changed.
 *
 * The box needs a layer of its own (`graphicsLayer()` before `hazeSource`):
 * without one the page is drawn again whenever anything else in the window
 * is, the lenses included, and they would keep each other drawing for ever.
 * `GlassIdleTest` holds that a still window stops.
 */
fun Modifier.lensSource(): Modifier = drawWithContent {
    drawContent()
    LensActivity.changed()
}

/** A lens is only asked ([BeforeEachDraw]) when something changed, so: yes. */
internal fun lensRedrawsThisFrame(): Boolean = true

/** A lens was laid out: it may be over another part of the page now. */
internal fun lensPlaced() = LensActivity.changed()

/** Calls [check] before the frame after each change, and not at all while nothing changes. */
@Composable
internal fun BeforeEachDraw(key: Any?, check: () -> Unit) {
    val latest = rememberUpdatedState(check)
    LaunchedEffect(key) {
        // Nothing seen yet: the first frame is one.
        var seen = -1L
        while (true) {
            LensActivity.awaitChangeAfter(seen)
            seen = LensActivity.count
            withFrameNanos { latest.value() }
        }
    }
}

/** The window this lens is in. One window's sources are all a lens here is given. */
@Composable
internal fun rememberLensWindow(): () -> Any? = { null }

internal fun inLensWindow(@Suppress("UNUSED_PARAMETER") areaWindow: Any?, @Suppress("UNUSED_PARAMETER") lensWindow: Any?): Boolean = true
