package tf.monochrome.android.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import tf.monochrome.android.audio.scratch.ScratchController
import kotlin.math.abs

@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface ScratchEntryPoint {
    fun scratchController(): ScratchController
}

/**
 * The cover's 3D spectrogram as a record under a hand (ScratchController):
 * what the gesture and the landscape share. [holding] while a hand is on it;
 * [rewound] counts releases, each leaving [rewindSeconds] of the landscape's
 * newest end to drop, the sound the song is about to play again.
 */
@Stable
internal class ScratchHandle(val controller: ScratchController) {
    var holding by mutableStateOf(false)
        internal set
    var rewound by mutableIntStateOf(0)
        private set
    var rewindSeconds = 0f
        private set

    /** Where the record is, as heard, in seconds from where it was grabbed; forward is positive. */
    fun offsetSeconds(): Float = controller.offsetSeconds()

    fun grab(): Boolean {
        if (!controller.grab()) return false
        holding = true
        return true
    }

    fun release() {
        if (!holding) return
        val moved = controller.release()
        // The landscape runs ahead of what is heard by the output's buffer,
        // as the tape does: what it shows past the place let go of comes again.
        rewindSeconds = (controller.leadSeconds - moved).coerceAtLeast(0f)
        holding = false
        rewound++
    }
}

/**
 * The scratch on the cover, or null where there is no player behind it (a
 * preview). Keeps the tape while it is on screen.
 */
@Composable
internal fun rememberScratchHandle(): ScratchHandle? {
    val context = LocalContext.current
    val handle = remember {
        runCatching {
            EntryPointAccessors.fromApplication(context.applicationContext, ScratchEntryPoint::class.java)
                .scratchController()
        }.getOrNull()?.let { ScratchHandle(it) }
    }
    if (handle != null) {
        DisposableEffect(handle) {
            handle.controller.setRecording(true)
            onDispose {
                handle.release()
                handle.controller.setRecording(false)
            }
        }
    }
    return handle
}

/**
 * A hand on the record. A tap still goes to the cover underneath (its
 * buttons); a pull up or down is left to the player (the sheet and the
 * lyrics). Held still for [HOLD_MS], or moved sideways past the touch slop,
 * it is the record's: the song stops where it is heard, and from then on the
 * record follows the finger, the landscape [secondsAcross] across its width
 * as it scrolls, so the surface under the finger stays under it. Every move
 * is consumed then, so the cover's swipe to skip a song does not see it.
 */
internal fun Modifier.scratchRecord(handle: ScratchHandle?, secondsAcross: () -> Float): Modifier =
    if (handle == null) this else pointerInput(handle) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val slop = viewConfiguration.touchSlop
            val start = down.position
            var grabbed = false
            // Before it is the record's: a tap, a pull up or down, or a hold.
            while (!grabbed) {
                val event = withTimeoutOrNull(HOLD_MS) { awaitPointerEvent() }
                if (event == null) {
                    grabbed = handle.grab()
                    if (!grabbed) return@awaitEachGesture
                    break
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (!change.pressed || change.isConsumed) return@awaitEachGesture
                val dx = change.position.x - start.x
                val dy = change.position.y - start.y
                if (abs(dy) > slop && abs(dy) > abs(dx)) return@awaitEachGesture
                if (abs(dx) > slop) {
                    grabbed = handle.grab()
                    if (!grabbed) return@awaitEachGesture
                    change.consume()
                }
            }
            try {
                val width = size.width.toFloat().coerceAtLeast(1f)
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        change.consume()
                        break
                    }
                    // The surface moves left as the song plays: the finger
                    // moved left is the record moved on.
                    val moved = -(change.position.x - start.x) / width * secondsAcross()
                    handle.controller.scrubTo(moved)
                    event.changes.forEach { it.consume() }
                }
            } finally {
                handle.release()
            }
        }
    }

/** How long a still finger takes to stop the record. */
private const val HOLD_MS = 160L
