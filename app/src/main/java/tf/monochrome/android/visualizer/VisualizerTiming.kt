package tf.monochrome.android.visualizer

/** Measures completed intervals for preset motion, without scheduling frames. */
internal class VisualizerTiming {
    private var previous = 0L
    private var started = 0L
    private var intervals = 0
    private var running = false

    fun reset() {
        running = false
        intervals = 0
    }

    /** Count completed intervals on a monotonic clock. Zero means no sample yet. */
    fun drawn(now: Long): Int {
        if (!running || now <= previous || now - previous >= SECOND) {
            running = true
            started = now
            previous = now
            intervals = 0
            return 0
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

internal fun shouldWaitForPlayback(running: Boolean, playing: Boolean, requested: Boolean): Boolean =
    running && !playing && !requested
