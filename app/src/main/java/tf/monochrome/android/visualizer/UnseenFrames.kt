package tf.monochrome.android.visualizer

/**
 * Whether the ambient visualizer's last frame has reached the screen, so that
 * the next is not drawn over one nobody has seen.
 *
 * A TextureView's surface keeps the newest frame and drops the one before it.
 * With the GPU busy (lyrics and their light rays over MilkDrop) the owner's
 * phone drew 110 a second and showed 34 (2026-12-29), and the 76 thrown away
 * were part of what kept it busy.
 *
 * Never waits past [LONGEST]: a window that says nothing must not freeze the
 * picture. MilkDrop follows the music by the clock, not by its frames, so one
 * drawn later is drawn for where the song is then.
 *
 * Not thread safe: the overlay's render thread and the main thread use it
 * under the thread's lock.
 */
internal class UnseenFrames {
    private var startedAt = 0L
    private var submittedAt = 0L
    private var waiting = false

    /** The last frame that was seen: from the start of its drawing to the screen taking it. */
    private var ages = 0L
    private var seen = 0
    private var oldest = 0L

    /** How long, at [now], the next frame should still be held; 0 to draw it. */
    fun holdNanos(now: Long): Long =
        if (!waiting) 0L else (submittedAt + LONGEST - now).coerceIn(0L, LONGEST)

    /** A frame begun at [started] was handed over at [now]. */
    fun submitted(started: Long, now: Long) {
        startedAt = started
        submittedAt = now
        waiting = true
    }

    /** The screen took the newest frame at [now]. */
    fun shown(now: Long) {
        if (!waiting) return
        waiting = false
        val age = now - startedAt
        ages += age
        seen++
        oldest = maxOf(oldest, age)
    }

    /** "8 ms, at most 21 ms" since the last call, for the log; starts the count again. */
    fun age(): String {
        val text = if (seen == 0) "none" else "${ages / seen / 1_000_000}ms, at most ${oldest / 1_000_000}ms"
        ages = 0L
        seen = 0
        oldest = 0L
        return text
    }

    companion object {
        const val LONGEST = 50_000_000L
    }
}
