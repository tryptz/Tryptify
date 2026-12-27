// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.glyph.engine

import kotlin.math.abs
import kotlin.math.exp

/**
 * The song position, interpolated between audio-clock readings.
 *
 * The rule this exists to enforce: **the audio clock is authoritative and the
 * frame clock only fills the gaps**. A media player reports its position in
 * coarse steps — tens of milliseconds, and not on every frame — so drawing
 * straight from it makes the arrows stutter. The obvious fix, advancing the
 * position by the frame delta, is the bug this class prevents: frame deltas
 * accumulate error, and after two minutes the notes and the music disagree by
 * enough to be unplayable.
 *
 * So: [sync] takes a real reading and is the only thing that can set the
 * position outright. [positionAt] extrapolates from the last reading using the
 * monotonic system clock, never by accumulating. [syncSmooth] follows the
 * readings after that, and **never moves the position in a step a player can
 * see**: what it is off by, averaged over the readings' own jitter, is made up
 * by running up to [MAX_CATCH_UP] faster or slower. Small disagreements used to
 * be ignored until one passed 12 ms and then taken at once, so the field jumped
 * by a frame or two, forward and back, as often as the readings were uneven.
 * Only [RESYNC_THRESHOLD_SECONDS] or more is a seek or a stall, and snaps.
 *
 * Not a composable, not a coroutine, no Android types: this is the mode's
 * definition of "now" and it is unit-tested as such.
 */
class GlyphClock {

    private var anchorSongSeconds = 0.0
    private var anchorRealtimeNanos = 0L
    private var running = false

    /** How far the readings have been ahead of this clock lately, their jitter averaged out. */
    private var behindSeconds = 0.0

    /** Held until the sound is heard to move on from [waitFromSeconds]. */
    private var waiting = false
    private var waitFromSeconds = 0.0

    /** Playback rate. 1.0 is normal; the clock must know, or it drifts by the ratio. */
    var speed: Float = 1f
        private set

    /** The last position handed in by the audio layer. */
    var lastSyncedSeconds: Float = 0f
        private set

    val isRunning: Boolean get() = running

    /** Told to play, and nothing heard yet: the position stands still. */
    val isWaiting: Boolean get() = running && waiting

    /**
     * Take an authoritative reading.
     *
     * @param songSeconds where the audio actually is.
     * @param realtimeNanos a monotonic timestamp for that reading —
     *   `System.nanoTime()`. Passed in rather than read here so tests can drive
     *   the clock without sleeping.
     */
    fun sync(songSeconds: Float, realtimeNanos: Long) {
        anchorSongSeconds = songSeconds.toDouble()
        anchorRealtimeNanos = realtimeNanos
        lastSyncedSeconds = songSeconds
        behindSeconds = 0.0
    }

    /**
     * A reading to follow, not to obey: see the class. Called every few
     * milliseconds while the song plays.
     */
    fun syncSmooth(songSeconds: Float, realtimeNanos: Long) {
        if (!running) {
            sync(songSeconds, realtimeNanos)
            return
        }
        val reading = songSeconds.toDouble()
        lastSyncedSeconds = songSeconds
        if (waiting) {
            // The player counts a few milliseconds on by the wall clock before
            // its output has made a sound, then goes back to where it was.
            if (reading > anchorSongSeconds || reading < waitFromSeconds) anchorSongSeconds = reading
            anchorRealtimeNanos = realtimeNanos
            if (reading < waitFromSeconds) waitFromSeconds = reading
            if (reading - waitFromSeconds >= HEARD_SECONDS) waiting = false
            return
        }
        val extrapolated = at(realtimeNanos)
        val off = reading - extrapolated
        if (abs(off) >= RESYNC_THRESHOLD_SECONDS) {
            anchorSongSeconds = reading
            anchorRealtimeNanos = realtimeNanos
            behindSeconds = 0.0
            // The sound stands still, or went back: on from there once it moves,
            // rather than running ahead of it and snapping back again.
            if (off < 0.0) wait(reading)
            return
        }
        val seconds = (realtimeNanos - anchorRealtimeNanos).coerceIn(0L, MAX_STEP_NANOS) / NANOS_PER_SECOND
        behindSeconds += (off - behindSeconds) * (1.0 - exp(-seconds / JITTER_SECONDS))
        val step = (behindSeconds / CATCH_UP_SECONDS).coerceIn(-MAX_CATCH_UP, MAX_CATCH_UP) * seconds
        behindSeconds -= step
        // Re-anchored at every reading, so the next extrapolation starts from
        // now rather than from an old one.
        anchorSongSeconds = extrapolated + step
        anchorRealtimeNanos = realtimeNanos
    }

    /** Run from [realtimeNanos], whatever the audio does. */
    fun start(realtimeNanos: Long) {
        anchorRealtimeNanos = realtimeNanos
        running = true
        waiting = false
    }

    /**
     * Run as soon as the readings show the sound moving. A player told to play
     * is silent for as long as its output takes to start, a tenth of a second
     * on some; a clock already running then was ahead of the music, and pulled
     * back every few milliseconds until it began.
     */
    fun startWithSound(realtimeNanos: Long) {
        anchorRealtimeNanos = realtimeNanos
        running = true
        wait(anchorSongSeconds)
    }

    private fun wait(from: Double) {
        waiting = true
        waitFromSeconds = from
        behindSeconds = 0.0
    }

    /** Freeze at the current position. The anchor keeps it for the resume. */
    fun pause(realtimeNanos: Long) {
        if (running) {
            anchorSongSeconds = at(realtimeNanos)
            anchorRealtimeNanos = realtimeNanos
        }
        running = false
        waiting = false
    }

    fun resume(realtimeNanos: Long) = start(realtimeNanos)

    /**
     * Change the playback rate.
     *
     * The anchor is moved to the current position first: without that, every
     * elapsed nanosecond since the last sync would be re-interpreted at the new
     * rate and the position would jump.
     */
    fun setSpeed(newSpeed: Float, realtimeNanos: Long) {
        val safe = newSpeed.coerceIn(MIN_SPEED, MAX_SPEED)
        if (safe == speed) return
        anchorSongSeconds = at(realtimeNanos)
        anchorRealtimeNanos = realtimeNanos
        speed = safe
    }

    /** Jump outright — a seek, a loop wrap, or a restart — and, playing, wait for the sound to follow. */
    fun seekTo(songSeconds: Float, realtimeNanos: Long) {
        sync(songSeconds, realtimeNanos)
        if (running) wait(anchorSongSeconds)
    }

    /**
     * Where the song is at [realtimeNanos].
     *
     * Extrapolated from the anchor, never accumulated: calling this a thousand
     * times gives the same answer as calling it once.
     */
    fun positionAt(realtimeNanos: Long): Float = at(realtimeNanos).toFloat()

    private fun at(realtimeNanos: Long): Double {
        if (!running || waiting) return anchorSongSeconds
        return anchorSongSeconds + (realtimeNanos - anchorRealtimeNanos) / NANOS_PER_SECOND * speed
    }

    fun reset() {
        anchorSongSeconds = 0.0
        anchorRealtimeNanos = 0L
        lastSyncedSeconds = 0f
        behindSeconds = 0.0
        running = false
        waiting = false
    }

    companion object {
        private const val NANOS_PER_SECOND = 1_000_000_000.0

        /**
         * Off by this much is a seek or a stall, not a reading's jitter. Under
         * it the clock catches up without a jump: a tenth of a second is gone
         * in about one.
         */
        const val RESYNC_THRESHOLD_SECONDS = 0.1f

        /** The song has to move this far before it counts as heard: further than a player guesses ahead. */
        const val HEARD_SECONDS = 0.02

        /** What the readings' jitter is averaged over. */
        private const val JITTER_SECONDS = 0.25

        /** How soon a disagreement is made up, and at most how much faster or slower the field then runs. */
        private const val CATCH_UP_SECONDS = 0.35
        const val MAX_CATCH_UP = 0.1

        /** A tick that came late counts for this long at most. */
        private const val MAX_STEP_NANOS = 50_000_000L

        const val MIN_SPEED = 0.25f
        const val MAX_SPEED = 2.0f
    }
}
