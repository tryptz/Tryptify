package androidx.media3.exoplayer

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource

interface ExoPlayer : Player {

    class PreloadConfiguration(val targetPreloadDurationUs: Long) {
        companion object {
            val DEFAULT: PreloadConfiguration = PreloadConfiguration(C.TIME_UNSET)
        }
    }

    override fun getPlayerError(): ExoPlaybackException?
    override val playerError: ExoPlaybackException? get() = getPlayerError()

    fun addAnalyticsListener(listener: AnalyticsListener)
    fun removeAnalyticsListener(listener: AnalyticsListener)

    fun setMediaSource(mediaSource: MediaSource)
    fun setMediaSource(mediaSource: MediaSource, startPositionMs: Long)
    fun setMediaSource(mediaSource: MediaSource, resetPosition: Boolean)
    fun setMediaSources(mediaSources: List<MediaSource>)
    fun setMediaSources(mediaSources: List<MediaSource>, resetPosition: Boolean)
    fun setMediaSources(mediaSources: List<MediaSource>, startMediaItemIndex: Int, startPositionMs: Long)
    fun addMediaSource(mediaSource: MediaSource)
    fun addMediaSource(index: Int, mediaSource: MediaSource)
    fun addMediaSources(mediaSources: List<MediaSource>)
    fun addMediaSources(index: Int, mediaSources: List<MediaSource>)

    /** What is being decoded, as the stream says it. */
    fun getAudioFormat(): Format?
    fun getAudioDecoderCounters(): DecoderCounters?

    fun setHandleAudioBecomingNoisy(handleAudioBecomingNoisy: Boolean)

    /** iOS keeps an app awake while it plays, so there is nothing to hold. */
    fun setWakeMode(wakeMode: Int)

    /** iOS picks the output (Control Centre does); an app cannot. */
    fun setPreferredAudioDevice(audioDeviceInfo: AudioDeviceInfo?)
    fun setSeekParameters(seekParameters: SeekParameters?)
    fun getSeekParameters(): SeekParameters
    fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean)
    fun getSkipSilenceEnabled(): Boolean
    fun setPauseAtEndOfMediaItems(pauseAtEndOfMediaItems: Boolean)
    fun getPauseAtEndOfMediaItems(): Boolean
    fun setPreloadConfiguration(preloadConfiguration: PreloadConfiguration)
    fun getPreloadConfiguration(): PreloadConfiguration
    fun isReleased(): Boolean

    val audioFormat: Format? get() = getAudioFormat()
    var skipSilenceEnabled: Boolean
        get() = getSkipSilenceEnabled()
        set(value) = setSkipSilenceEnabled(value)
    var pauseAtEndOfMediaItems: Boolean
        get() = getPauseAtEndOfMediaItems()
        set(value) = setPauseAtEndOfMediaItems(value)

    class Builder(internal val context: Context, renderersFactory: RenderersFactory?, mediaSourceFactory: MediaSource.Factory?) {
        constructor(context: Context) : this(context, null, null)
        constructor(context: Context, renderersFactory: RenderersFactory) : this(context, renderersFactory, null)
        constructor(context: Context, mediaSourceFactory: MediaSource.Factory) : this(context, null, mediaSourceFactory)

        internal var renderersFactory: RenderersFactory = renderersFactory ?: DefaultRenderersFactory(context)
        internal val mediaSourceFactory: MediaSource.Factory get() = sourceFactory ?: DefaultMediaSourceFactory(context).also { sourceFactory = it }
        private var sourceFactory: MediaSource.Factory? = mediaSourceFactory
        internal var loadControl: LoadControl = DefaultLoadControl()
        internal var looper: Looper = Looper.myLooper() ?: Looper.getMainLooper()
        internal var audioAttributes: AudioAttributes = AudioAttributes.DEFAULT
        internal var handleAudioFocus = false
        internal var handleAudioBecomingNoisy = false
        internal var skipSilenceEnabled = false
        internal var pauseAtEndOfMediaItems = false
        internal var seekParameters = SeekParameters.DEFAULT
        internal var seekBackIncrementMs = C.DEFAULT_SEEK_BACK_INCREMENT_MS
        internal var seekForwardIncrementMs = C.DEFAULT_SEEK_FORWARD_INCREMENT_MS
        internal var maxSeekToPreviousPositionMs = C.DEFAULT_MAX_SEEK_TO_PREVIOUS_POSITION_MS
        internal var name = ""
        private var built = false

        fun setRenderersFactory(renderersFactory: RenderersFactory): Builder = apply { this.renderersFactory = renderersFactory }
        fun setMediaSourceFactory(mediaSourceFactory: MediaSource.Factory): Builder = apply { sourceFactory = mediaSourceFactory }
        fun setLoadControl(loadControl: LoadControl): Builder = apply { this.loadControl = loadControl }
        fun setLooper(looper: Looper): Builder = apply { this.looper = looper }
        fun setAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean): Builder = apply {
            this.audioAttributes = audioAttributes
            this.handleAudioFocus = handleAudioFocus
        }

        fun setWakeMode(wakeMode: Int): Builder = this
        fun setHandleAudioBecomingNoisy(handle: Boolean): Builder = apply { handleAudioBecomingNoisy = handle }
        fun setSkipSilenceEnabled(enabled: Boolean): Builder = apply { skipSilenceEnabled = enabled }
        fun setPauseAtEndOfMediaItems(pause: Boolean): Builder = apply { pauseAtEndOfMediaItems = pause }
        fun setSeekParameters(seekParameters: SeekParameters): Builder = apply { this.seekParameters = seekParameters }
        fun setSeekBackIncrementMs(ms: Long): Builder = apply { seekBackIncrementMs = ms }
        fun setSeekForwardIncrementMs(ms: Long): Builder = apply { seekForwardIncrementMs = ms }
        fun setMaxSeekToPreviousPositionMs(ms: Long): Builder = apply { maxSeekToPreviousPositionMs = ms }
        fun setName(name: String): Builder = apply { this.name = name }

        /** The loop here is always the 10 ms one the app asks for (docs/agents/playback.md). */
        fun experimentalSetDynamicSchedulingEnabled(enabled: Boolean): Builder = this

        fun build(): ExoPlayer {
            check(!built)
            built = true
            return tf.tryptify.media.player.ExoPlayerImpl(this)
        }
    }
}
