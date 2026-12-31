package androidx.media3.exoplayer

import android.content.Context
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.DefaultMediaCodecAdapterFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * What the player plays with. Of Media3's renderers only the sound's is left,
 * and of that the part the app builds itself: its sink. The decoding under it
 * is the player's own.
 */
interface RenderersFactory {
    /** Called once a player, on the thread that builds it. */
    fun createAudioSink(): AudioSink
}

open class DefaultRenderersFactory(private val context: Context) : RenderersFactory {
    private var extensionRendererMode = EXTENSION_RENDERER_MODE_OFF
    private var enableFloatOutput = false
    private var enableAudioTrackPlaybackParams = false
    private var mediaCodecSelector: MediaCodecSelector = MediaCodecSelector.DEFAULT
    private val adapterFactory by lazy { DefaultMediaCodecAdapterFactory() }

    fun setExtensionRendererMode(extensionRendererMode: Int): DefaultRenderersFactory =
        apply { this.extensionRendererMode = extensionRendererMode }

    fun setEnableDecoderFallback(enableDecoderFallback: Boolean): DefaultRenderersFactory = this

    fun setMediaCodecSelector(mediaCodecSelector: MediaCodecSelector): DefaultRenderersFactory =
        apply { this.mediaCodecSelector = mediaCodecSelector }

    fun setEnableAudioFloatOutput(enableFloatOutput: Boolean): DefaultRenderersFactory =
        apply { this.enableFloatOutput = enableFloatOutput }

    fun setEnableAudioTrackPlaybackParams(enable: Boolean): DefaultRenderersFactory =
        apply { enableAudioTrackPlaybackParams = enable }

    final override fun createAudioSink(): AudioSink =
        buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
            ?: throw IllegalStateException("The renderers factory made no audio sink")

    protected open fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink? = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        .build()

    protected open fun getCodecAdapterFactory(): MediaCodecAdapter.Factory = adapterFactory

    companion object {
        const val EXTENSION_RENDERER_MODE_OFF: Int = 0
        const val EXTENSION_RENDERER_MODE_ON: Int = 1
        const val EXTENSION_RENDERER_MODE_PREFER: Int = 2
        const val DEFAULT_ALLOWED_VIDEO_JOINING_TIME_MS: Long = 5000
    }
}
