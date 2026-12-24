package tf.monochrome.android.performance

import android.view.Window
import androidx.compose.runtime.MonotonicFrameClock
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Controls Compose animations and Trypt Mania through [CappedFrameClock].
 * MilkDrop is not held to it: it draws on its own GL thread, and while it is on
 * screen the window lets its frames through ([visualizerDraws]).
 *
 * With a limit set it also asks the display for the slowest refresh rate that
 * holds it ([applyTo]), since an LTPO panel kept at 120 Hz by the system's own
 * votes (Compose's among them) still had the window drawing at 120: the rate
 * alone, never a mode id, and none at all at Max, where the window holds no
 * vote (see MainActivity).
 */
object FrameRateLimit {
    /** 0: no limit, every refresh. */
    const val MAX = 0

    /** The chips under Max, in frames a second. */
    val CHOICES = listOf(30, 45, 60, 90, 120)

    /**
     * The limit in force, written from the setting on the main thread and
     * read by the frame clock.
     */
    @Volatile
    var fps: Int = MAX

    // Visualizer views drawing now, and whether their frames go through the
    // window. Main thread only; each takes itself out when it stops.
    private val visualizers = mutableMapOf<Any, Boolean>()

    private val _visualizerOnScreen = MutableStateFlow(false)

    /** While true the window asks the display for nothing ([applyTo]): a 60 Hz panel shows 60 frames of anything. */
    val visualizerOnScreen: StateFlow<Boolean> = _visualizerOnScreen.asStateFlow()

    /**
     * The limit [FrameLimitedLayout] holds redraws to: none while a
     * visualizer's frames come through the window. The app's own animations
     * keep to [fps] through [CappedFrameClock] all the same.
     */
    @Volatile
    var liftedForVisualizer = false
        private set

    /** Says that [view], a visualizer, started or stopped drawing. Any number of times. */
    fun visualizerDraws(view: Any, drawing: Boolean, inWindow: Boolean) {
        if (drawing) visualizers[view] = inWindow else visualizers.remove(view)
        _visualizerOnScreen.value = visualizers.isNotEmpty()
        liftedForVisualizer = visualizers.containsValue(true)
    }

    /** Frames [CappedFrameClock] let through, for the FPS counter to read and reset. */
    val composedFrames = AtomicInteger()

    /**
     * Asks the display, through [window], for the refresh rate [fps] needs
     * ([refreshRateFor]), or for nothing at Max. The preferred rate only: the
     * system keeps the resolution, and a touch or another window may still
     * raise it.
     */
    fun applyTo(window: Window, fps: Int) {
        // Max wants nothing whatever the panel offers, so the display's modes
        // are not asked for; this runs on each recomposition of the root.
        val wanted = if (fps <= 0) {
            0f
        } else {
            val display = window.decorView.display ?: return
            val current = display.mode
            val rates = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .map { it.refreshRate }
            refreshRateFor(fps, rates)
        }
        val attributes = window.attributes
        if (attributes.preferredRefreshRate == wanted) return
        attributes.preferredRefreshRate = wanted
        window.attributes = attributes
    }

    /**
     * The slowest of the display's [rates] that is at least [fps], so the
     * panel refreshes no faster than the limit needs; the fastest when none
     * is; 0, no preference, at Max.
     */
    internal fun refreshRateFor(fps: Int, rates: List<Float>): Float {
        if (fps <= 0 || rates.isEmpty()) return 0f
        return rates.filter { it >= fps - 0.5f }.minOrNull() ?: rates.max()
    }
}

/**
 * Which display frames to keep at a limit. Each kept frame books the next one
 * an interval on, so a limit the display does not divide (90 on 120 Hz) still
 * averages out to it; a frame that comes a little early, within [SLACK_NANOS],
 * is kept rather than left for a whole vsync more. Main thread only.
 */
internal class FramePacer {
    private var nextDue = 0L

    /** Whether the frame at [frameNanos] is drawn at [fps] (0 or less: every one). */
    fun due(frameNanos: Long, fps: Int): Boolean {
        if (fps <= 0) {
            nextDue = 0L
            return true
        }
        val interval = 1_000_000_000L / fps
        if (nextDue != 0L && frameNanos < nextDue - SLACK_NANOS) return false
        // A stall (the screen was off, nothing asked for frames) starts afresh
        // rather than drawing a burst to catch up.
        nextDue = if (nextDue == 0L || frameNanos - nextDue > interval) frameNanos + interval else nextDue + interval
        return true
    }

    companion object {
        /** Under a quarter of a 120 Hz vsync: a frame's own jitter, never a whole one. */
        const val SLACK_NANOS = 2_000_000L
    }
}

/**
 * The display's frame clock with [FrameRateLimit] applied: a frame not due
 * runs nothing, so no recomposition, no animation step and no `withFrameNanos`
 * loop moves on it, and with nothing changed nothing is redrawn. Every
 * animation measures its own time between frames, so a slower clock moves
 * things by more each frame and at the same speed.
 *
 * A frame that is due runs inside the display's own frame callback, as it did
 * before, so what it changes is drawn on that same frame.
 */
internal class CappedFrameClock(private val display: MonotonicFrameClock) : MonotonicFrameClock {
    private val pacer = FramePacer()

    override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
        var ran = false
        var result: R? = null
        // One callback for the whole wait: a frame not due leaves `ran` false
        // and the same callback is handed to the display's next frame, rather
        // than a new one (and its state) for every display frame the limit skips.
        val onDisplayFrame: (Long) -> Unit = { now ->
            if (pacer.due(now, FrameRateLimit.fps)) {
                FrameRateLimit.composedFrames.incrementAndGet()
                ran = true
                result = onFrame(now)
            }
        }
        while (true) {
            display.withFrameNanos(onDisplayFrame)
            @Suppress("UNCHECKED_CAST")
            if (ran) return result as R
        }
    }
}
