package android.media

import android.os.Handler

class AudioFocusRequest private constructor(
    val focusGain: Int,
    val audioAttributes: AudioAttributes,
    internal val listener: AudioManager.OnAudioFocusChangeListener?,
    internal val handler: Handler?,
    private val pauseWhenDucked: Boolean,
    private val delayed: Boolean,
) {
    fun willPauseWhenDucked(): Boolean = pauseWhenDucked
    fun acceptsDelayedFocusGain(): Boolean = delayed

    class Builder(private var focusGain: Int) {
        private var attributes: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        private var listener: AudioManager.OnAudioFocusChangeListener? = null
        private var handler: Handler? = null
        private var pauseWhenDucked = false
        private var delayed = false

        init {
            require(focusGain in AudioManager.AUDIOFOCUS_GAIN..AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE) { "Illegal audio focus gain type $focusGain" }
        }

        fun setFocusGain(focusGain: Int): Builder = apply { this.focusGain = focusGain }
        fun setAudioAttributes(attributes: AudioAttributes): Builder = apply { this.attributes = attributes }
        fun setOnAudioFocusChangeListener(listener: AudioManager.OnAudioFocusChangeListener): Builder = apply { this.listener = listener }
        fun setOnAudioFocusChangeListener(listener: AudioManager.OnAudioFocusChangeListener, handler: Handler): Builder =
            apply { this.listener = listener; this.handler = handler }
        fun setWillPauseWhenDucked(pauseOnDuck: Boolean): Builder = apply { pauseWhenDucked = pauseOnDuck }
        fun setAcceptsDelayedFocusGain(acceptsDelayedFocusGain: Boolean): Builder = apply { delayed = acceptsDelayedFocusGain }
        fun build(): AudioFocusRequest = AudioFocusRequest(focusGain, attributes, listener, handler, pauseWhenDucked, delayed)
    }
}
