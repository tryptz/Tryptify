package tf.monochrome.android.audio.scratch

import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Player
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A hand on the record: the 3D spectrogram on the cover held and moved.
 *
 * [grab] stops the song where it is heard and puts the record there on the
 * tape ([ScratchTape]); [scrubTo] moves it, and the sound follows at the
 * finger's speed ([ScratchVoice]); [release] lets go, and the song plays on
 * from where the record was left (a seek there, then play if it was
 * playing). Holding still is silence; held paused, a release leaves it
 * paused, as a record does with the motor off.
 *
 * In exclusive USB mode nothing but the player reaches the DAC, so there the
 * record moves without a sound and the song still plays on from where it
 * was left.
 *
 * Main thread only, as the player is. PlaybackService [attach]es its player.
 */
@Singleton
class ScratchController @Inject constructor(private val tape: ScratchTape) : ScratchDeck {
    private var player: Player? = null
    private var usbExclusive: () -> Boolean = { false }

    private var voice: ScratchVoice? = null
    private var grabbedAt = 0.0
    private var targetFrame = 0.0
    private var positionMs = 0L
    private var wasPlaying = false
    private var gen = 0

    /** Whether a hand is on the record. */
    var scratching = false
        private set

    /**
     * How far ahead of what was heard the landscape (and the tape) ran when
     * the record was grabbed, in seconds: the output's buffer.
     */
    override var leadSeconds = 0f
        private set

    fun attach(player: Player, usbExclusive: () -> Boolean) {
        this.player = player
        this.usbExclusive = usbExclusive
    }

    fun detach(player: Player) {
        if (this.player === player) {
            if (scratching) release()
            this.player = null
        }
    }

    /** Keeps the tape while the 3D spectrogram is on the cover, and lets it go after. */
    override fun setRecording(on: Boolean) {
        if (!on && scratching) release()
        tape.recording = on
    }

    /** A hand on the record. False when there is nothing to scratch yet. */
    override fun grab(): Boolean {
        if (scratching) return true
        val p = player ?: return false
        if (!tape.recording) return false
        val heard = tape.heardFrame() ?: return false
        val rate = tape.rate.takeIf { it > 0 } ?: return false
        // Playing, or about to (buffering): let go, it plays on.
        wasPlaying = p.playWhenReady
        positionMs = p.currentPosition
        gen = tape.generation
        grabbedAt = heard
        targetFrame = heard
        leadSeconds = ((tape.written - 1 - heard) / rate).toFloat().coerceAtLeast(0f)
        if (wasPlaying) p.pause()
        voice = if (usbExclusive()) null else ScratchVoice(tape).takeIf { it.start(heard) }
        scratching = true
        Log.d(TAG, "grabbed at ${positionMs} ms, ${(leadSeconds * 1000).toInt()} ms of tape ahead, ${if (voice != null) "with" else "without"} sound")
        return true
    }

    /**
     * The record moved [seconds] from where it was grabbed: forward is
     * positive. Held to what the tape keeps.
     */
    override fun scrubTo(seconds: Float) {
        if (!scratching) return
        val rate = tape.rate.takeIf { it > 0 } ?: return
        targetFrame = (grabbedAt + seconds.toDouble() * rate)
            .coerceIn(tape.oldest().toDouble(), (tape.written - 1).toDouble())
        voice?.target = targetFrame
    }

    /** Where the record is, as heard, in seconds from where it was grabbed. */
    override fun offsetSeconds(): Float {
        if (!scratching) return 0f
        val rate = tape.rate.takeIf { it > 0 } ?: return 0f
        val at = voice?.position ?: targetFrame
        return ((at - grabbedAt) / rate).toFloat()
    }

    /** Lets go. Returns how far the record moved, in seconds. */
    override fun release(): Float {
        if (!scratching) return 0f
        val moved = offsetSeconds()
        val ended = voice?.stop()
        voice = null
        scratching = false
        val p = player ?: return moved
        val rate = tape.rate
        val at = if (ended != null && rate > 0 && tape.generation == gen) ((ended - grabbedAt) / rate).toFloat() else moved
        val duration = p.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        val to = (positionMs + (at * 1000f).toLong()).coerceIn(0L, (duration - 1).coerceAtLeast(0L))
        p.seekTo(to)
        if (wasPlaying) p.play()
        Log.d(TAG, "let go ${(at * 1000).toInt()} ms from where it was grabbed")
        return at
    }

    private companion object {
        const val TAG = "Scratch"
    }
}
