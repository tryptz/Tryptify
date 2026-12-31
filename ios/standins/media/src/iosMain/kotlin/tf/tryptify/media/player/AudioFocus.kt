package tf.tryptify.media.player

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import tf.tryptify.jvm.*

/**
 * Media3's AudioFocusManager: asks for the sound when the player starts, and
 * tells it to wait, go on or stop when someone else takes it. On an iPhone
 * the someone else is a call, an alarm, another app, or another player of
 * this app. Main thread.
 */
internal class AudioFocus(
    context: Context,
    private val setVolumeMultiplier: (Float) -> Unit,
    private val execute: (command: Int) -> Unit,
) {
    private val manager: AudioManager? = context.getSystemService(AudioManager::class.java)
    private var attributes: AudioAttributes? = null
    private var request: AudioFocusRequest? = null
    private var state = NO_FOCUS

    /** Null: the player plays without asking. */
    fun setAttributes(attributes: AudioAttributes?) {
        if (this.attributes == attributes) return
        if (request != null && attributes != this.attributes) abandon()
        this.attributes = attributes
    }

    /** What the player may do, after making sure of the sound if it wants to play. */
    fun update(playWhenReady: Boolean, playbackState: Int): Int {
        if (attributes == null || playbackState == Player.STATE_IDLE) {
            abandon()
            set(NOT_NEEDED)
            return PLAY
        }
        if (playWhenReady) {
            return if (request()) PLAY else DO_NOT_PLAY
        }
        return when (state) {
            NO_FOCUS -> DO_NOT_PLAY
            LOSS_TRANSIENT -> WAIT
            else -> PLAY
        }
    }

    fun release() = abandon()

    private fun request(): Boolean {
        if (state == HAVE_FOCUS) return true
        val manager = manager ?: return true
        val asked = request ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes!!.getPlatformAudioAttributes())
            .setWillPauseWhenDucked(attributes!!.contentType == C.AUDIO_CONTENT_TYPE_SPEECH)
            .setOnAudioFocusChangeListener { change -> tf.tryptify.android.onMain { changed(change) } }
            .build()
            .also { request = it }
        val granted = manager.requestAudioFocus(asked) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        set(if (granted) HAVE_FOCUS else NO_FOCUS)
        return granted
    }

    private fun abandon() {
        if (state == NO_FOCUS || state == NOT_NEEDED) return
        request?.let { manager?.abandonAudioFocusRequest(it) }
        request = null
        set(NO_FOCUS)
    }

    private fun changed(change: Int) {
        if (request == null) return
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                set(HAVE_FOCUS)
                execute(PLAY)
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                execute(DO_NOT_PLAY)
                abandon()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                execute(WAIT)
                set(LOSS_TRANSIENT)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ->
                if (attributes?.contentType == C.AUDIO_CONTENT_TYPE_SPEECH) {
                    execute(WAIT)
                    set(LOSS_TRANSIENT)
                } else {
                    set(LOSS_DUCK)
                }
        }
    }

    private fun set(next: Int) {
        if (state == next) return
        state = next
        setVolumeMultiplier(if (next == LOSS_DUCK) DUCKED else 1f)
    }

    companion object {
        const val DO_NOT_PLAY = -1
        const val WAIT = 0
        const val PLAY = 1
        private const val DUCKED = 0.2f
        private const val NO_FOCUS = 0
        private const val NOT_NEEDED = 1
        private const val HAVE_FOCUS = 2
        private const val LOSS_TRANSIENT = 3
        private const val LOSS_DUCK = 4
    }
}
