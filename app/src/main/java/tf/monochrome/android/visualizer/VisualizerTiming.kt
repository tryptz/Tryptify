package tf.monochrome.android.visualizer

import tf.monochrome.android.performance.FrameRateLimit

/**
 * Advance by a full interval even when the panel wakes us early or late.
 * The lead shifts the phase once. Subtracting it from every interval would
 * let a 165 Hz panel run flat out at a limit of 120.
 */
internal class VisualizerTiming {
    private var cap = 0
    private var scheduled = 0L
    private var previous = 0L
    private var started = 0L
    private var intervals = 0
    private var running = false

    fun reset() {
        running = false
        intervals = 0
    }

    fun waitNanos(now: Long, limit: Int, vsync: Boolean): Long {
        if (!running || limit <= 0 || cap != limit) return 0L
        val lead = if (vsync) minOf(1_000_000L, SECOND / limit / 8) else 0L
        return frameWaitNanos(now, scheduled, limit, lead)
    }

    /** Count completed intervals on a monotonic clock. Zero means no sample yet. */
    fun drawn(now: Long, limit: Int): Int {
        if (!running || cap != limit || now <= previous || now - previous >= SECOND) {
            running = true
            cap = limit
            scheduled = now
            started = now
            previous = now
            intervals = 0
            return 0
        }
        if (limit > 0) {
            val interval = SECOND / limit
            val due = scheduled + interval
            // Discard debt after a stall instead of pushing out catch-up frames.
            scheduled = if (now - due >= interval) now else due
        }
        previous = now
        intervals++
        val elapsed = now - started
        if (elapsed < SECOND) return 0
        val measured = ((intervals * SECOND + elapsed / 2) / elapsed).toInt()
        started = now
        intervals = 0
        return measured
    }

    private companion object {
        const val SECOND = 1_000_000_000L
    }
}

internal fun shouldDropFrame(frameTimeNanos: Long, scheduledNanos: Long, cap: Int, slackNanos: Long = 0L): Boolean =
    frameWaitNanos(frameTimeNanos, scheduledNanos, cap, slackNanos) > 0L

/**
 * How long until a frame may be drawn at [cap] frames per second, given the
 * last was at [scheduledNanos]: zero when one is due now, so a thread that
 * waits this long first is never told by [shouldDropFrame] to drop. A cap of
 * zero or less means no wait.
 */
internal fun frameWaitNanos(frameTimeNanos: Long, scheduledNanos: Long, cap: Int, slackNanos: Long = 0L): Long =
    if (cap <= 0) 0L
    else (scheduledNanos + 1_000_000_000L / cap - slackNanos - frameTimeNanos).coerceAtLeast(0L)

/**
 * The visualizer's frames-a-second cap: Target FPS ([targetFps]) with vsync
 * off, the app-wide frame rate limit ([limit], Settings › System ›
 * Performance) either way, the lower of the two when both apply. 0: none.
 */
internal fun effectiveFrameCap(targetFps: Int, vsync: Boolean, limit: Int): Int {
    val own = if (vsync) 0 else targetFps.coerceAtLeast(0)
    val app = limit.coerceAtLeast(0)
    return when {
        own == 0 -> app
        app == 0 -> own
        else -> minOf(own, app)
    }
}

/**
 * The rate a visualizer surface asks the display for while it draws: the
 * panel's fastest, [panelMax], or the app's frame rate limit when that is
 * lower. Still one float on the surface, never a mode.
 */
internal fun wantedFrameRate(panelMax: Float, limit: Int = FrameRateLimit.fps): Float =
    if (limit > 0) minOf(panelMax, limit.toFloat()) else panelMax

/**
 * A TextureView consumes its latest image on a UI frame. Keep only the most
 * recent display tick while the GL worker is busy. Access under the worker lock.
 */
internal class DisplayPulses {
    private var newest = NONE
    private var consumed = NONE

    fun offer(time: Long) {
        if (time > newest) newest = time
    }

    fun take(): Long {
        if (consumed == newest) return NONE
        consumed = newest
        return newest
    }

    fun clear() {
        newest = NONE
        consumed = NONE
    }

    companion object {
        const val NONE = Long.MIN_VALUE
    }
}
