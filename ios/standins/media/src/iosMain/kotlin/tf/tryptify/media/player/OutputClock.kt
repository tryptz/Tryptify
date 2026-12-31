package tf.tryptify.media.player

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Where the output is, in time since its last flush, between the callbacks
 * that move it. The hardware takes sound in blocks (10 ms and up, 90 with the
 * screen off), so its count is a staircase; what draws notes and spectra from
 * the position needs the slope under it. Media3's AudioTrackPositionTracker,
 * with the count and the latency iOS gives.
 */
internal class OutputClock(
    private val sampleRate: Int,
    private val headFrames: () -> Long,
    private val latencyUs: () -> Long,
    private val nowUs: () -> Long,
    private val onAdvancing: (sinceUs: Long) -> Unit,
) {
    private var playing = false
    private val offsets = LongArray(MAX_OFFSETS)
    private var offsetCount = 0
    private var nextOffset = 0
    private var smoothedOffsetUs = 0L
    private var lastSampleUs = UNSET
    private var lastPositionUs = UNSET
    private var lastTimeUs = UNSET
    private var advancingFromUs = UNSET

    // After the last frame is written the clock runs on by itself: the head
    // stops at the last frame, but what is in the air still has to be heard.
    private var ending = false
    private var endFrames = 0L
    private var endingFromUs = 0L
    private var endingSinceUs = 0L

    fun start() {
        if (playing) return
        playing = true
        endingSinceUs = nowUs()
        // The sound that follows is heard a latency later: the advance is
        // told once the position has moved past where it stood.
        advancingFromUs = heardUs()
    }

    fun pause() {
        if (!playing) return
        if (ending) endingFromUs = endedPositionUs()
        playing = false
        resetSmoothing()
    }

    fun endOfStream(writtenFrames: Long) {
        if (ending) return
        val at = heardUs()
        ending = true
        endFrames = writtenFrames
        endingFromUs = at
        endingSinceUs = nowUs()
    }

    /** False once more is written after an end that was only a pause between songs. */
    fun streamGoesOn() {
        if (!ending) return
        ending = false
        resetSmoothing()
    }

    fun positionUs(writtenFrames: Long): Long {
        val writtenUs = framesToUs(writtenFrames)
        if (ending) return min(writtenUs, endedPositionUs()).also(::noteAdvance)
        if (playing) sample()
        val now = nowUs()
        var position = if (offsetCount == 0) heardUs() else max(0L, now + smoothedOffsetUs - latencyUs())
        if (position >= writtenUs) {
            resetSmoothing()
            return writtenUs
        }
        if (playing) {
            noteAdvance(position)
            if (lastTimeUs != UNSET) {
                val elapsed = now - lastTimeUs
                val expected = lastPositionUs + elapsed
                if (position != lastPositionUs && abs(expected - position) < MAX_DRIFT_TO_SMOOTH_US) {
                    val allowed = elapsed * MAX_SPEED_CHANGE_PERCENT / 100
                    position = position.coerceIn(expected - allowed, expected + allowed)
                }
            }
            lastTimeUs = now
            lastPositionUs = position
        }
        return position
    }

    private fun noteAdvance(positionUs: Long) {
        val from = advancingFromUs
        if (from == UNSET || positionUs <= from) return
        advancingFromUs = UNSET
        onAdvancing(positionUs - from)
    }

    private fun sample() {
        val now = nowUs()
        if (lastSampleUs != UNSET && now - lastSampleUs < SAMPLE_INTERVAL_US) return
        val head = framesToUs(headFrames())
        if (head == 0L) return
        offsets[nextOffset] = head - now
        nextOffset = (nextOffset + 1) % MAX_OFFSETS
        if (offsetCount < MAX_OFFSETS) offsetCount++
        lastSampleUs = now
        var sum = 0L
        for (i in 0 until offsetCount) sum += offsets[i] / offsetCount
        smoothedOffsetUs = sum
    }

    private fun heardUs(): Long = max(0L, framesToUs(headFrames()) - latencyUs())
    private fun endedPositionUs(): Long = min(framesToUs(endFrames), endingFromUs + if (playing) nowUs() - endingSinceUs else 0)
    private fun framesToUs(frames: Long): Long = frames * 1_000_000L / sampleRate

    private fun resetSmoothing() {
        offsetCount = 0
        nextOffset = 0
        smoothedOffsetUs = 0
        lastSampleUs = UNSET
        lastPositionUs = UNSET
        lastTimeUs = UNSET
    }

    companion object {
        private const val UNSET = Long.MIN_VALUE + 1
        private const val MAX_OFFSETS = 10
        private const val SAMPLE_INTERVAL_US = 30_000L
        private const val MAX_DRIFT_TO_SMOOTH_US = 1_000_000L
        private const val MAX_SPEED_CHANGE_PERCENT = 10L
    }
}
