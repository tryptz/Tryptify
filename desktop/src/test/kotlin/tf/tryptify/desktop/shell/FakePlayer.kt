package tf.tryptify.desktop.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import tf.tryptify.desktop.player.NowPlaying
import tf.tryptify.desktop.player.PlayerController
import java.util.Locale

/** A player that plays nothing and remembers what it was asked. */
internal class FakePlayer(
    song: NowPlaying? = NowPlaying("To the Moon and Back", "Savage Garden", 341_000),
    position: Long = 127_000,
) : PlayerController {
    override var nowPlaying: NowPlaying? by mutableStateOf(song)
    override var playing: Boolean by mutableStateOf(song != null)
    override var positionMillis: Long by mutableStateOf(position)
    override var volume: Float by mutableStateOf(0.5f)
    override var muted: Boolean by mutableStateOf(false)

    val calls = ArrayList<String>()

    override fun playPause() {
        calls += "playPause"
        playing = !playing
    }

    override fun next() {
        calls += "next"
    }

    override fun previous() {
        calls += "previous"
    }

    override fun seekBy(millis: Long) {
        calls += "seekBy($millis)"
        positionMillis = (positionMillis + millis).coerceIn(0, nowPlaying?.durationMillis ?: 0)
    }

    override fun seekTo(fraction: Float) {
        calls += "seekTo(%.2f)".format(Locale.ROOT, fraction)
        positionMillis = ((nowPlaying?.durationMillis ?: 0) * fraction).toLong()
    }

    override fun changeVolume(volume: Float) {
        this.volume = volume.coerceIn(0f, 1f)
        if (this.volume > 0f) muted = false
    }

    override fun toggleMute() {
        calls += "toggleMute"
        muted = !muted
    }
}
