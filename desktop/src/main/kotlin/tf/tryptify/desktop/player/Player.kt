package tf.tryptify.desktop.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** The song in the player bar. */
data class NowPlaying(
    val title: String,
    val artist: String,
    val durationMillis: Long,
)

/**
 * What the shell needs of a player: enough to draw the bar and to act on the
 * keyboard. The audio engine behind it (decoding, WASAPI, ASIO for a USB
 * DAC) is not written yet (docs/windows-port.md, "What is next"); until it
 * is, [IdlePlayer] is the player and the bar says nothing is playing.
 */
interface PlayerController {
    val nowPlaying: NowPlaying?
    val playing: Boolean
    val positionMillis: Long

    /** 0..1. */
    val volume: Float
    val muted: Boolean

    fun playPause()
    fun next()
    fun previous()
    fun seekBy(millis: Long)

    /** [fraction] of the song's length, 0..1. */
    fun seekTo(fraction: Float)
    fun changeVolume(volume: Float)
    fun toggleMute()

    companion object {
        const val SEEK_STEP_MILLIS = 5_000L
        const val VOLUME_STEP = 0.05f
    }
}

/**
 * No engine: nothing to play. The volume and mute are still real state, so
 * the bar's right side and its shortcuts behave, and the engine takes the
 * value over when it arrives.
 */
class IdlePlayer(initialVolume: Float = 1f, private val onVolumeChanged: (Float) -> Unit = {}) : PlayerController {
    override val nowPlaying: NowPlaying? get() = null
    override val playing: Boolean get() = false
    override val positionMillis: Long get() = 0L

    override var volume: Float by mutableStateOf(initialVolume.coerceIn(0f, 1f))
        private set
    override var muted: Boolean by mutableStateOf(false)
        private set

    override fun playPause() = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun seekBy(millis: Long) = Unit
    override fun seekTo(fraction: Float) = Unit

    override fun changeVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        if (v == this.volume) return
        this.volume = v
        if (v > 0f) muted = false
        onVolumeChanged(v)
    }

    override fun toggleMute() {
        muted = !muted
    }
}
