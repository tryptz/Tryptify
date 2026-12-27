// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.glyph.engine

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import tf.monochrome.android.glyph.training.GlyphLoopSegment

/**
 * The mode's own audio transport.
 *
 * A separate ExoPlayer rather than the app's playback service, deliberately.
 * Gameplay needs to seek to a loop point on demand, change rate without
 * touching the listener's saved speed, and stop dead on pause — all of which
 * would be visible in the now-playing queue, the notification, scrobbles and
 * Discord presence if it went through the shared player. A practice loop is not
 * listening, and the rest of the app should not think it is.
 *
 * The transport owns *time*, and [GlyphClock] is how anything else asks about
 * it: [pump] takes a real position from the player and hands it to the clock,
 * which interpolates between pumps. Nothing else may write the clock.
 *
 * Where the sound goes is the [renderers]' audio sink's business: the app
 * hands in one that plays through the exclusive USB DAC when one is claimed
 * (`UsbGameAudio`), and Android's output otherwise. The position read here
 * is the sink's either way, so the clock follows what is heard.
 */
class GlyphAudioTransport(
    context: Context,
    renderers: RenderersFactory = DefaultRenderersFactory(context),
) {

    // Its loop runs every 10 ms, as the main player's does. Media3 1.11 lets it
    // sleep for up to half the output's buffer by default, and a player asleep
    // guesses its position from the wall clock and corrects itself on waking:
    // the arrows follow that position (docs/agents/playback.md).
    private val player: ExoPlayer = ExoPlayer.Builder(context, renderers)
        .experimentalSetDynamicSchedulingEnabled(false)
        .build().apply {
        // No repeat: looping is done by seeking, because ExoPlayer's own repeat
        // restarts the item rather than a segment inside it.
        repeatMode = Player.REPEAT_MODE_OFF
        playWhenReady = false
    }

    val clock = GlyphClock()

    /** The practice segment, or null to play straight through. */
    var loop: GlyphLoopSegment? = null

    /** Pitch follows speed by default, matching the sampler's linked mode. */
    var pitchFollowsSpeed: Boolean = true
        private set

    var isPrepared: Boolean = false
        private set

    val durationSeconds: Float
        get() = player.duration.takeIf { it > 0 }?.let { it / 1000f } ?: 0f

    val isPlaying: Boolean get() = player.isPlaying

    /** The song has played to its end. */
    val hasEnded: Boolean get() = player.playbackState == Player.STATE_ENDED

    /** The song's volume, 0 to 1: the run's fade out. Back to 1 on every [prepare] and [play]. */
    var volume: Float
        get() = player.volume
        set(value) {
            player.volume = value.coerceIn(0f, 1f)
        }

    /** Told when the song starts or stops sounding, on the main thread: for whoever routes the volume keys. */
    var onPlayingChanged: ((Boolean) -> Unit)? = null

    /** Told which song was just prepared: for the chain's per-song stages (ReplayGain). */
    var onPrepared: ((Uri) -> Unit)? = null

    /** Told the pitch ratio the speed makes (the speed when pitch follows it, 1 otherwise): for AutoEQ's pre-warp. */
    var onPitchRatio: ((Float) -> Unit)? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onPlayingChanged?.invoke(isPlaying)
            }
        })
    }

    fun prepare(uri: Uri) {
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
        player.volume = 1f
        isPrepared = true
        clock.reset()
        onPrepared?.invoke(uri)
    }

    fun play() {
        player.volume = 1f
        player.playWhenReady = true
        val now = System.nanoTime()
        clock.sync(player.currentPosition / 1000f, now)
        clock.startWithSound(now)
    }

    fun pause() {
        player.playWhenReady = false
        clock.pause(System.nanoTime())
    }

    /**
     * Pause, and have the player let go of the song: its decoder and the
     * seconds it buffered ahead. For leaving a run for the menus, where a
     * paused player held them for as long as the song list was open; every
     * run prepares its song again anyway ([prepare]).
     */
    fun stop() {
        pause()
        player.stop()
        isPrepared = false
    }

    fun seekTo(seconds: Float) {
        val target = seconds.coerceAtLeast(0f)
        player.seekTo((target * 1000f).toLong())
        clock.seekTo(target, System.nanoTime())
    }

    /**
     * Set the practice rate.
     *
     * [pitchFollowsSpeed] is the sampler's linked/unlinked distinction, kept
     * here rather than reinvented: linked is a plain rate change and sounds
     * like a tape slowing down; unlinked holds the pitch and is what a player
     * practising a riff at 0.7× actually wants, so the notes stay where their
     * ears expect them.
     */
    fun setSpeed(speed: Float, linkPitch: Boolean = pitchFollowsSpeed) {
        val safe = speed.coerceIn(GlyphClock.MIN_SPEED, GlyphClock.MAX_SPEED)
        pitchFollowsSpeed = linkPitch
        player.playbackParameters = PlaybackParameters(safe, if (linkPitch) safe else 1f)
        onPitchRatio?.invoke(if (linkPitch) safe else 1f)
        // The clock has to be told, or it keeps extrapolating at the old rate
        // and the notes drift away from the music within seconds.
        clock.setSpeed(safe, System.nanoTime())
    }

    /**
     * True when the last [pump] crossed the loop's end.
     *
     * Read by the caller so it can restart the engine for the new pass. A wrap
     * that only moved the audio would leave the notes marked resolved from the
     * previous pass and the second iteration would have nothing to hit.
     */
    var didWrap: Boolean = false
        private set

    /**
     * Take a real position reading and wrap the loop if one is set.
     *
     * Called from the gameplay tick. The wrap happens here, on an authoritative
     * reading, rather than in the renderer: a loop point crossed by an
     * extrapolated position would seek on a guess.
     *
     * @return the song position to play at, after any wrap.
     */
    fun pump(): Float {
        val now = System.nanoTime()
        val actual = player.currentPosition / 1000f
        didWrap = false

        val segment = loop
        if (segment != null && actual >= segment.endSeconds) {
            didWrap = true
            // Seek rather than let the position run on: the audio has to move
            // too, and the clock follows the audio.
            seekTo(segment.startSeconds)
            return segment.startSeconds
        }

        clock.syncSmooth(actual, now)
        return clock.positionAt(now)
    }

    /** The interpolated position, for a frame that is not pumping. */
    fun positionNow(): Float = clock.positionAt(System.nanoTime())

    /** The song position at [realtimeNanos] on the System.nanoTime timebase. */
    fun positionAt(realtimeNanos: Long): Float = clock.positionAt(realtimeNanos)

    fun release() {
        player.release()
        isPrepared = false
    }
}
