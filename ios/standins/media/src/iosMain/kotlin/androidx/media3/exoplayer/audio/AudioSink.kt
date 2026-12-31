package androidx.media3.exoplayer.audio

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Timeline
import androidx.media3.common.util.Clock
import androidx.media3.exoplayer.source.MediaSource
import com.google.common.primitives.ImmutableIntArray
import java.nio.ByteBuffer

/** Where the player's sound goes. The contract is Media3's; offload and tunnelling do not exist here. */
interface AudioSink {

    interface Listener {
        fun onPositionDiscontinuity() {}

        /** The sound began to come out: [playoutStartSystemTimeMs] is when, on the wall clock. */
        fun onPositionAdvancing(playoutStartSystemTimeMs: Long) {}
        fun onUnderrun(bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {}
        fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) {}
        fun onOffloadBufferEmptying() {}
        fun onOffloadBufferFull() {}
        fun onAudioSinkError(audioSinkError: Exception) {}
        fun onAudioCapabilitiesChanged() {}
        fun onAudioTrackInitialized(audioTrackConfig: AudioTrackConfig) {}
        fun onAudioTrackReleased(audioTrackConfig: AudioTrackConfig) {}
        fun onSilenceSkipped() {}
        fun onAudioSessionIdChanged(audioSessionId: Int) {}
    }

    class AudioSinkConfig private constructor(builder: Builder) {
        val format: Format = builder.format
        val preferredBufferSizeOverride: Int = builder.preferredBufferSizeOverride
        val outputChannelMapping: ImmutableIntArray? = builder.outputChannelMapping
        val timeline: Timeline = builder.timeline
        val mediaPeriodId: MediaSource.MediaPeriodId? = builder.mediaPeriodId

        fun buildUpon(): Builder = Builder(format)
            .setPreferredBufferSizeOverride(preferredBufferSizeOverride)
            .setOutputChannelMapping(outputChannelMapping)
            .setTimeline(timeline)
            .setMediaPeriodId(mediaPeriodId)

        override fun equals(other: Any?): Boolean =
            this === other || other is AudioSinkConfig && format == other.format &&
                preferredBufferSizeOverride == other.preferredBufferSizeOverride &&
                outputChannelMapping == other.outputChannelMapping && timeline == other.timeline &&
                mediaPeriodId == other.mediaPeriodId

        override fun hashCode(): Int = 31 * format.hashCode() + preferredBufferSizeOverride

        class Builder(internal val format: Format) {
            internal var preferredBufferSizeOverride = 0
            internal var outputChannelMapping: ImmutableIntArray? = null
            internal var timeline: Timeline = Timeline.EMPTY
            internal var mediaPeriodId: MediaSource.MediaPeriodId? = null

            fun setPreferredBufferSizeOverride(size: Int): Builder = apply { preferredBufferSizeOverride = size }
            fun setOutputChannelMapping(mapping: ImmutableIntArray?): Builder = apply { outputChannelMapping = mapping }
            fun setTimeline(timeline: Timeline): Builder = apply { this.timeline = timeline }
            fun setMediaPeriodId(id: MediaSource.MediaPeriodId?): Builder = apply { mediaPeriodId = id }
            fun build(): AudioSinkConfig = AudioSinkConfig(this)
        }
    }

    class AudioTrackConfig(
        val encoding: Int,
        val sampleRate: Int,
        val channelConfig: Int,
        val tunneling: Boolean,
        val offload: Boolean,
        val bufferSize: Int,
    )

    class ConfigurationException private constructor(message: String?, cause: Throwable?, val format: Format) :
        Exception(message ?: cause?.toString(), cause) {
        constructor(cause: Throwable, format: Format) : this(null, cause, format)
        constructor(message: String, format: Format) : this(message, null, format)
    }

    class InitializationException(
        message: String,
        val audioTrackState: Int,
        val format: Format,
        val isRecoverable: Boolean,
        cause: Throwable?,
    ) : Exception(message, cause)

    class WriteException(val errorCode: Int, val format: Format, val isRecoverable: Boolean) :
        Exception("AudioTrack write failed: $errorCode")

    class UnexpectedDiscontinuityException(val actualPresentationTimeUs: Long, val expectedPresentationTimeUs: Long) :
        Exception(
            "Unexpected audio track timestamp discontinuity: expected $expectedPresentationTimeUs, got $actualPresentationTimeUs",
        )

    fun setListener(listener: Listener)
    fun setClock(clock: Clock) {}
    fun supportsFormat(format: Format): Boolean
    fun getFormatSupport(format: Format): Int

    /** Media time being heard, or [CURRENT_POSITION_NOT_SET]. */
    fun getCurrentPositionUs(sourceEnded: Boolean): Long

    /** Throws [ConfigurationException]. */
    fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        configure(
            AudioSinkConfig.Builder(inputFormat)
                .setPreferredBufferSizeOverride(specifiedBufferSize)
                .setOutputChannelMapping(outputChannels?.let { ImmutableIntArray.copyOf(it) })
                .build(),
        )
    }

    fun configure(audioSinkConfig: AudioSinkConfig) {
        @Suppress("DEPRECATION")
        configure(audioSinkConfig.format, audioSinkConfig.preferredBufferSizeOverride, audioSinkConfig.outputChannelMapping?.toArray())
    }

    fun play()
    fun handleDiscontinuity()

    /** True when all of [buffer] was taken; otherwise the same buffer comes again. */
    fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean

    fun playToEndOfStream()
    fun isEnded(): Boolean
    fun hasPendingData(): Boolean
    fun setPlaybackParameters(playbackParameters: PlaybackParameters)
    fun getPlaybackParameters(): PlaybackParameters
    fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean)
    fun getSkipSilenceEnabled(): Boolean
    fun setAudioAttributes(audioAttributes: AudioAttributes)
    fun getAudioAttributes(): AudioAttributes?
    fun setAudioSessionId(audioSessionId: Int)
    fun setPreferredDevice(audioDeviceInfo: android.media.AudioDeviceInfo?) {}
    fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {}
    fun getAudioTrackBufferSizeUs(): Long = C.TIME_UNSET
    fun setVolume(volume: Float)
    fun pause()
    fun flush()
    fun reset()
    fun release() {}

    companion object {
        const val SINK_FORMAT_UNSUPPORTED: Int = 0
        const val SINK_FORMAT_SUPPORTED_WITH_TRANSCODING: Int = 1
        const val SINK_FORMAT_SUPPORTED_DIRECTLY: Int = 2
        const val CURRENT_POSITION_NOT_SET: Long = Long.MIN_VALUE
        const val OFFLOAD_MODE_DISABLED: Int = 0
    }
}

open class ForwardingAudioSink(private val sink: AudioSink) : AudioSink {
    override fun setListener(listener: AudioSink.Listener) = sink.setListener(listener)
    override fun setClock(clock: Clock) = sink.setClock(clock)
    override fun supportsFormat(format: Format): Boolean = sink.supportsFormat(format)
    override fun getFormatSupport(format: Format): Int = sink.getFormatSupport(format)
    override fun getCurrentPositionUs(sourceEnded: Boolean): Long = sink.getCurrentPositionUs(sourceEnded)
    final override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) =
        super.configure(inputFormat, specifiedBufferSize, outputChannels)

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) = sink.configure(audioSinkConfig)
    override fun play() = sink.play()
    override fun handleDiscontinuity() = sink.handleDiscontinuity()
    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean =
        sink.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)

    override fun playToEndOfStream() = sink.playToEndOfStream()
    override fun isEnded(): Boolean = sink.isEnded()
    override fun hasPendingData(): Boolean = sink.hasPendingData()
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) = sink.setPlaybackParameters(playbackParameters)
    override fun getPlaybackParameters(): PlaybackParameters = sink.getPlaybackParameters()
    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) = sink.setSkipSilenceEnabled(skipSilenceEnabled)
    override fun getSkipSilenceEnabled(): Boolean = sink.getSkipSilenceEnabled()
    override fun setAudioAttributes(audioAttributes: AudioAttributes) = sink.setAudioAttributes(audioAttributes)
    override fun getAudioAttributes(): AudioAttributes? = sink.getAudioAttributes()
    override fun setAudioSessionId(audioSessionId: Int) = sink.setAudioSessionId(audioSessionId)
    override fun setPreferredDevice(audioDeviceInfo: android.media.AudioDeviceInfo?) = sink.setPreferredDevice(audioDeviceInfo)
    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) = sink.setOutputStreamOffsetUs(outputStreamOffsetUs)
    override fun getAudioTrackBufferSizeUs(): Long = sink.getAudioTrackBufferSizeUs()
    override fun setVolume(volume: Float) = sink.setVolume(volume)
    override fun pause() = sink.pause()
    override fun flush() = sink.flush()
    override fun reset() = sink.reset()
    override fun release() = sink.release()
}
