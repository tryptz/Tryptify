package tf.monochrome.android.visualizer

import android.view.Display
import java.util.concurrent.locks.LockSupport

/**
 * Holds a visualizer with vsync off to the frames its screen can show.
 *
 * With vsync off nothing blocks the GL thread, and it drew as fast as the GPU
 * went: 298 frames a second for 54 on screen (the owner's phone, 2026-12-23),
 * the rest heat. A TextureView's surface does the same with it on, so the ambient
 * overlay is always held here. "Off" still means a frame never waits in a queue for the
 * display; it only no longer means drawing frames that are thrown away. With
 * vsync on, EGL does the waiting and this does nothing.
 */
internal class VisualizerPacer {
    private var nextDue = 0L

    /**
     * How long to wait at [now] before drawing at [hz]. Each frame books the
     * next an interval on, so a slightly late one does not lower the rate; a
     * stall or a frame longer than that starts afresh instead of catching up.
     */
    fun waitNanos(now: Long, hz: Float): Long {
        if (hz <= 0f) {
            nextDue = 0L
            return 0L
        }
        val interval = (SECOND / hz).toLong()
        if (nextDue == 0L || now - nextDue > interval) {
            nextDue = now + interval
            return 0L
        }
        val wait = (nextDue - now).coerceIn(0L, interval)
        nextDue += interval
        return wait
    }

    private var hz = 0f
    private var hzReadAt = 0L

    /** On the GL thread, before a frame and outside the engine's lock. */
    fun beforeFrame(screen: Display?, vsync: Boolean) {
        val now = System.nanoTime()
        // The panel changes its rate as it goes, but not every frame.
        if (hzReadAt == 0L || now - hzReadAt > HZ_EVERY) {
            hz = screen?.refreshRate ?: 0f
            hzReadAt = now
        }
        val until = now + waitNanos(now, if (vsync) 0f else hz)
        while (true) {
            val left = until - System.nanoTime()
            if (left <= 0L) return
            LockSupport.parkNanos(left)
            if (Thread.currentThread().isInterrupted) return
        }
    }

    private companion object {
        const val SECOND = 1_000_000_000.0
        const val HZ_EVERY = 250_000_000L
    }
}
