package androidx.media3.exoplayer.audio

import android.content.Context
import android.media.AudioTrack
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.ToInt16PcmAudioProcessor
import androidx.media3.common.util.Log
import androidx.media3.common.util.Util
import java.nio.ByteBuffer
import tf.tryptify.media.AudioOutput
import tf.tryptify.media.player.AudioSession
import tf.tryptify.media.player.OutputClock
import tf.tryptify.media.player.Parts
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Media3's sink over the iPhone's output: the same order of configure, drain
 * and flush, and the same clock, since the app's processors and its USB sink
 * are written against them.
 *
 * As in Media3, a high resolution stream with float output on takes no
 * processors and no speed here (the app's own sink in front does both), and
 * everything else is brought to 16 bit and run through the chain.
 */
class DefaultAudioSink private constructor(builder: Builder) : AudioSink {

    /** The phone's way to say how its AudioTrack is made. An iPhone's output is ours, so it is not asked. */
    interface AudioTrackProvider {
        fun getAudioTrack(
            audioTrackConfig: AudioSink.AudioTrackConfig,
            audioAttributes: AudioAttributes,
            audioSessionId: Int,
            context: Context?,
        ): AudioTrack
    }

    interface AudioProcessorChain : androidx.media3.common.audio.AudioProcessorChain

    /** The given processors, then silence skipping and Sonic. */
    open class DefaultAudioProcessorChain(
        audioProcessors: Array<out AudioProcessor>,
        private val silenceSkipping: SilenceSkippingAudioProcessor,
        private val sonic: SonicAudioProcessor,
    ) : AudioProcessorChain {
        constructor(vararg audioProcessors: AudioProcessor) :
            this(audioProcessors, SilenceSkippingAudioProcessor(), SonicAudioProcessor())

        private val all: Array<AudioProcessor> = arrayOf(*audioProcessors, silenceSkipping, sonic)

        override fun getAudioProcessors(): Array<AudioProcessor> = all

        override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
            sonic.setSpeed(playbackParameters.speed)
            sonic.setPitch(playbackParameters.pitch)
            return playbackParameters
        }

        override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
            silenceSkipping.setEnabled(skipSilenceEnabled)
            return skipSilenceEnabled
        }

        override fun getMediaDuration(playoutDuration: Long): Long =
            if (sonic.isActive()) sonic.getMediaDuration(playoutDuration) else playoutDuration

        override fun getSkippedOutputFrameCount(): Long = silenceSkipping.skippedFrames
    }

    class Builder() {
        constructor(context: Context?) : this()

        internal var chain: androidx.media3.common.audio.AudioProcessorChain? = null
        internal var enableFloatOutput = false

        fun setAudioProcessors(audioProcessors: Array<AudioProcessor>): Builder =
            setAudioProcessorChain(DefaultAudioProcessorChain(*audioProcessors))

        fun setAudioProcessorChain(audioProcessorChain: androidx.media3.common.audio.AudioProcessorChain): Builder =
            apply { chain = audioProcessorChain }

        fun setEnableFloatOutput(enableFloatOutput: Boolean): Builder = apply { this.enableFloatOutput = enableFloatOutput }

        /** iOS has no output that changes speed by itself, so the chain always does it. */
        fun setEnableAudioTrackPlaybackParams(enable: Boolean): Builder = this
        fun setEnableAudioOutputPlaybackParameters(enable: Boolean): Builder = this
        fun setAudioTrackProvider(audioTrackProvider: AudioTrackProvider): Builder = this

        fun build(): DefaultAudioSink = DefaultAudioSink(this)
    }

    private class Configuration(
        val inputFormat: Format,
        val inputFrameSize: Int,
        val outputFrameSize: Int,
        val sampleRate: Int,
        val channelCount: Int,
        val encoding: Int,
        val pipeline: AudioProcessingPipeline,
        val timeline: Timeline,
        val periodUid: Any?,
    ) {
        val bufferFrames: Int = (sampleRate.toLong() * BUFFER_DURATION_MS / 1000).toInt()

        fun sameOutput(other: Configuration): Boolean =
            sampleRate == other.sampleRate && channelCount == other.channelCount && encoding == other.encoding

        fun framesToUs(frames: Long): Long = Util.sampleCountToDurationUs(frames, sampleRate)

        fun trackConfig(): AudioSink.AudioTrackConfig = AudioSink.AudioTrackConfig(
            encoding, sampleRate, Util.getAudioTrackChannelConfig(channelCount), false, false, bufferFrames * outputFrameSize,
        )
    }

    /** From this place in the output on, the media runs at these parameters. */
    private class Checkpoint(val parameters: PlaybackParameters, val mediaTimeUs: Long, val outputPositionUs: Long) {
        var driftUs = 0L
    }

    private val chain = builder.chain ?: DefaultAudioProcessorChain()
    private val enableFloatOutput = builder.enableFloatOutput
    private val channelMapping = ChannelMappingAudioProcessor()
    private val toInt16 = ToInt16PcmAudioProcessor()
    private val toFloat = ToFloatPcmAudioProcessor()

    private var listener: AudioSink.Listener? = null
    private var configuration: Configuration? = null
    private var pendingConfiguration: Configuration? = null
    private var pipeline = AudioProcessingPipeline(emptyList())

    private var output: AudioOutput? = null
    private var clock: OutputClock? = null

    /** An output flushed and kept: the next stream of the same shape starts at once. */
    private var spare: AudioOutput? = null
    private var spareConfiguration: Configuration? = null
    private var underrunsSeen = 0

    private var audioAttributes = AudioAttributes.DEFAULT
    private var playbackParameters = PlaybackParameters.DEFAULT
    private var skipSilenceEnabled = false
    private var checkpoint = Checkpoint(PlaybackParameters.DEFAULT, 0, 0)
    private val checkpoints = ArrayDeque<Checkpoint>()
    private var afterDrainParameters: PlaybackParameters? = null

    private var submittedBytes = 0L
    private var writtenBytes = 0L
    private var startMediaTimeNeedsInit = false
    private var startMediaTimeNeedsSync = false
    private var startMediaTimeUs = 0L
    private var outputStreamOffsetUs = 0L
    private var volume = 1f
    private var inputBuffer: ByteBuffer? = null
    private var outputBuffer: ByteBuffer? = null
    private var handledEndOfStream = false
    private var stoppedOutput = false
    private var playing = false
    private var lastFeedMs = 0L
    private var skippedAtLastPosition = 0L
    private var outputFailedSinceMs = 0L

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
    }

    override fun supportsFormat(format: Format): Boolean = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int {
        if (!Util.isEncodingLinearPcm(format.pcmEncoding) || format.channelCount !in 1..MAX_CHANNELS || format.sampleRate <= 0) {
            return AudioSink.SINK_FORMAT_UNSUPPORTED
        }
        val direct = if (usesFloat(format.pcmEncoding)) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT
        return if (format.pcmEncoding == direct) AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        else AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
    }

    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        val format = audioSinkConfig.format
        if (!Util.isEncodingLinearPcm(format.pcmEncoding)) {
            throw AudioSink.ConfigurationException("Only PCM is played: encoding=${format.pcmEncoding}", format)
        }
        val processors = ArrayList<AudioProcessor>()
        processors += channelMapping
        if (usesFloat(format.pcmEncoding)) {
            processors += toFloat
        } else {
            processors += toInt16
            processors += chain.getAudioProcessors()
        }
        val next = AudioProcessingPipeline(processors).let { if (it == pipeline) pipeline else it }
        channelMapping.setChannelMap(audioSinkConfig.outputChannelMapping?.toArray())
        val out = try {
            next.configure(AudioProcessor.AudioFormat(format))
        } catch (e: AudioProcessor.UnhandledAudioFormatException) {
            throw AudioSink.ConfigurationException(e, format)
        }
        if (out.sampleRate <= 0 || out.channelCount !in 1..MAX_CHANNELS ||
            out.encoding != C.ENCODING_PCM_16BIT && out.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioSink.ConfigurationException("Invalid output: $out", format)
        }
        val made = Configuration(
            format,
            Util.getPcmFrameSize(format.pcmEncoding, format.channelCount),
            Util.getPcmFrameSize(out.encoding, out.channelCount),
            out.sampleRate,
            out.channelCount,
            out.encoding,
            next,
            audioSinkConfig.timeline,
            audioSinkConfig.mediaPeriodId?.periodUid,
        )
        if (output != null) pendingConfiguration = made else configuration = made
    }

    override fun play() {
        playing = true
        val out = output ?: return
        AudioSession.activate()
        clock?.start()
        out.play()
    }

    override fun pause() {
        playing = false
        val out = output ?: return
        out.pause()
        clock?.pause()
    }

    override fun handleDiscontinuity() {
        startMediaTimeNeedsSync = true
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        require(inputBuffer == null || buffer === inputBuffer)
        pendingConfiguration?.let { pending ->
            if (!drainToEndOfStream()) return false
            if (!configuration!!.sameOutput(pending)) {
                playPendingData()
                if (hasPendingData()) return false
                flush()
            } else {
                configuration = pending
                pendingConfiguration = null
            }
            applyParametersAndSkipSilence(presentationTimeUs)
        }

        if (output == null && !openOutput()) return false

        if (startMediaTimeNeedsInit) {
            startMediaTimeUs = max(0, presentationTimeUs)
            startMediaTimeNeedsSync = false
            startMediaTimeNeedsInit = false
            applyParametersAndSkipSilence(presentationTimeUs)
            if (playing) play()
        }

        if (inputBuffer == null) {
            if (!buffer.hasRemaining()) return true
            if (afterDrainParameters != null) {
                if (!drainToEndOfStream()) return false
                applyParametersAndSkipSilence(presentationTimeUs)
                afterDrainParameters = null
            }
            val now = configuration!!
            val expected = startMediaTimeUs +
                Util.sampleCountToDurationUs(submittedBytes / now.inputFrameSize, now.inputFormat.sampleRate)
            if (!startMediaTimeNeedsSync && abs(expected - presentationTimeUs) > MAX_TIME_DRIFT_US) {
                listener?.onAudioSinkError(AudioSink.UnexpectedDiscontinuityException(presentationTimeUs, expected))
                startMediaTimeNeedsSync = true
            }
            if (startMediaTimeNeedsSync) {
                if (!drainToEndOfStream()) return false
                val adjustment = presentationTimeUs - expected
                startMediaTimeUs += adjustment
                startMediaTimeNeedsSync = false
                applyParametersAndSkipSilence(presentationTimeUs)
                if (adjustment != 0L) listener?.onPositionDiscontinuity()
            }
            submittedBytes += buffer.remaining()
            inputBuffer = buffer
            handledEndOfStream = false
        }

        processBuffers()
        if (!buffer.hasRemaining()) {
            inputBuffer = null
            return true
        }
        return false
    }

    /** False: iOS gave no output yet and it is worth asking again (a call just ending, say). */
    private fun openOutput(): Boolean {
        val now = configuration ?: throw AudioSink.InitializationException(
            "handleBuffer before configure", 0, Format.Builder().build(), false, null,
        )
        val kept = spare
        val opened = if (kept != null && spareConfiguration?.sameOutput(now) == true) {
            kept
        } else {
            releaseSpare()
            val fresh = Parts.audioOutput()
            try {
                fresh.open(now.sampleRate, now.channelCount, now.encoding, now.bufferFrames)
            } catch (e: Exception) {
                fresh.release()
                val error = AudioSink.InitializationException(
                    "Output failed: ${now.sampleRate} Hz, ${now.channelCount} ch, encoding ${now.encoding}", 0, now.inputFormat, false, e,
                )
                listener?.onAudioSinkError(error)
                val at = SystemClock.elapsedRealtime()
                if (outputFailedSinceMs == 0L) outputFailedSinceMs = at
                if (at - outputFailedSinceMs < OPEN_RETRY_MS) return false
                outputFailedSinceMs = 0
                throw error
            }
            fresh
        }
        outputFailedSinceMs = 0
        spare = null
        spareConfiguration = null
        output = opened
        clock = OutputClock(
            now.sampleRate,
            { opened.playedFrames },
            { opened.latencyUs },
            { SystemClock.elapsedRealtimeNanos() / 1000 },
            { since -> listener?.onPositionAdvancing(wallClockMs() - since / 1000) },
        )
        underrunsSeen = opened.underruns
        opened.volume = volume
        startMediaTimeNeedsInit = true
        listener?.onAudioTrackInitialized(now.trackConfig())
        return true
    }

    private fun processBuffers() {
        drainOutputBuffer()
        if (outputBuffer != null) return
        if (!pipeline.isOperational()) {
            inputBuffer?.let {
                setOutputBuffer(it)
                drainOutputBuffer()
            }
            return
        }
        while (!pipeline.isEnded()) {
            while (true) {
                val made = pipeline.getOutput()
                if (!made.hasRemaining()) break
                setOutputBuffer(made)
                drainOutputBuffer()
                if (outputBuffer != null) return
            }
            val input = inputBuffer
            if (input == null || !input.hasRemaining()) return
            pipeline.queueInput(input)
        }
    }

    private fun drainToEndOfStream(): Boolean {
        if (!pipeline.isOperational()) {
            drainOutputBuffer()
            return outputBuffer == null
        }
        pipeline.queueEndOfStream()
        processBuffers()
        return pipeline.isEnded() && outputBuffer?.hasRemaining() != true
    }

    private fun setOutputBuffer(buffer: ByteBuffer) {
        check(outputBuffer == null)
        if (!buffer.hasRemaining()) return
        val now = configuration!!
        val rampFrames = (now.sampleRate * VOLUME_RAMP_MS / 1000).toInt()
        val written = writtenFrames()
        outputBuffer = if (written >= rampFrames) buffer
        else VolumeRamp.rampUp(buffer, now.encoding, now.outputFrameSize, written.toInt(), rampFrames)
    }

    private fun drainOutputBuffer() {
        val buffer = outputBuffer ?: return
        val out = output ?: return
        val before = buffer.remaining()
        val all = out.write(buffer)
        val taken = before - buffer.remaining()
        if (taken > 0) {
            if (stoppedOutput) {
                stoppedOutput = false
                clock?.streamGoesOn()
            }
            writtenBytes += taken
        }
        val underruns = out.underruns
        if (underruns != underrunsSeen) {
            underrunsSeen = underruns
            val frames = configuration!!.bufferFrames
            listener?.onUnderrun(
                frames * configuration!!.outputFrameSize,
                frames * 1000L / configuration!!.sampleRate,
                SystemClock.elapsedRealtime() - lastFeedMs,
            )
        }
        lastFeedMs = SystemClock.elapsedRealtime()
        if (all) outputBuffer = null
    }

    override fun playToEndOfStream() {
        if (!handledEndOfStream && output != null && drainToEndOfStream()) {
            playPendingData()
            handledEndOfStream = true
        }
    }

    private fun playPendingData() {
        if (stoppedOutput) return
        stoppedOutput = true
        clock?.endOfStream(writtenFrames())
        output?.drain()
    }

    override fun isEnded(): Boolean = output == null || handledEndOfStream && !hasPendingData()

    override fun hasPendingData(): Boolean {
        val now = configuration ?: return false
        val positionUs = clock?.positionUs(writtenFrames()) ?: return false
        return writtenFrames() > Util.durationUsToSampleCount(positionUs, now.sampleRate)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val now = configuration
        val time = clock
        if (output == null || time == null || now == null || startMediaTimeNeedsInit) return AudioSink.CURRENT_POSITION_NOT_SET
        val heard = min(time.positionUs(writtenFrames()), now.framesToUs(writtenFrames()))
        return applySkipping(mediaTimeAt(heard), now)
    }

    private fun mediaTimeAt(positionUs: Long): Long {
        while (checkpoints.isNotEmpty() && positionUs >= checkpoints.first().outputPositionUs) {
            checkpoint = checkpoints.removeFirst()
        }
        val playout = positionUs - checkpoint.outputPositionUs
        val estimated = Util.getMediaDurationForPlayoutDuration(playout, checkpoint.parameters.speed)
        if (checkpoints.isNotEmpty()) return checkpoint.mediaTimeUs + estimated + checkpoint.driftUs
        // The last stretch: the processors know exactly how much media went into what came out.
        val exact = chain.getMediaDuration(playout)
        checkpoint.driftUs = exact - estimated
        return checkpoint.mediaTimeUs + exact
    }

    private fun applySkipping(positionUs: Long, now: Configuration): Long {
        val skipped = chain.getSkippedOutputFrameCount()
        if (skipped > skippedAtLastPosition) {
            skippedAtLastPosition = skipped
            listener?.onSilenceSkipped()
        }
        return positionUs + now.framesToUs(skipped)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        val within = PlaybackParameters(
            playbackParameters.speed.coerceIn(MIN_SPEED, MAX_SPEED),
            playbackParameters.pitch.coerceIn(MIN_SPEED, MAX_SPEED),
        )
        this.playbackParameters = within
        parametersChanged(within)
    }

    override fun getPlaybackParameters(): PlaybackParameters = playbackParameters

    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {
        this.skipSilenceEnabled = skipSilenceEnabled
        parametersChanged(playbackParameters)
    }

    override fun getSkipSilenceEnabled(): Boolean = skipSilenceEnabled

    private fun parametersChanged(parameters: PlaybackParameters) {
        // What was queued at the old speed is played out before the new one starts.
        if (output != null) afterDrainParameters = parameters else checkpoint = Checkpoint(parameters, C.TIME_UNSET, C.TIME_UNSET)
    }

    private fun applyParametersAndSkipSilence(presentationTimeUs: Long) {
        val now = configuration!!
        if (!usesFloat(now.inputFormat.pcmEncoding)) {
            playbackParameters = chain.applyPlaybackParameters(playbackParameters)
            skipSilenceEnabled = chain.applySkipSilenceEnabled(skipSilenceEnabled)
        } else {
            playbackParameters = PlaybackParameters.DEFAULT
            skipSilenceEnabled = false
        }
        checkpoints.addLast(Checkpoint(playbackParameters, max(0, presentationTimeUs), now.framesToUs(writtenFrames())))
        setupProcessors(presentationTimeUs)
        listener?.onSkipSilenceEnabledChanged(skipSilenceEnabled)
    }

    private fun setupProcessors(nextPresentationTimeUs: Long) {
        val now = configuration ?: return
        pipeline = now.pipeline
        val offset = if (nextPresentationTimeUs == C.TIME_UNSET) 0 else nextPresentationTimeUs - outputStreamOffsetUs
        pipeline.flush(
            AudioProcessor.StreamMetadata.Builder()
                .setTimeline(now.timeline)
                .setPeriodUid(now.periodUid)
                .setPositionOffsetUs(offset)
                .build(),
        )
    }

    override fun setAudioAttributes(audioAttributes: AudioAttributes) {
        this.audioAttributes = audioAttributes
    }

    override fun getAudioAttributes(): AudioAttributes = audioAttributes

    override fun setAudioSessionId(audioSessionId: Int) {}

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        this.outputStreamOffsetUs = outputStreamOffsetUs
    }

    override fun getAudioTrackBufferSizeUs(): Long =
        if (output == null) C.TIME_UNSET else configuration!!.let { it.framesToUs(it.bufferFrames.toLong()) }

    override fun setVolume(volume: Float) {
        if (this.volume == volume) return
        this.volume = volume
        output?.volume = volume
    }

    override fun flush() {
        output?.let { out ->
            resetForFlush()
            val now = configuration!!
            out.pause()
            out.flush()
            output = null
            clock = null
            // Kept rather than closed: a seek and a new song then start without iOS building an output again.
            releaseSpare()
            spare = out
            spareConfiguration = now
            pendingConfiguration?.let {
                configuration = it
                pendingConfiguration = null
            }
            listener?.onAudioTrackReleased(now.trackConfig())
        }
        outputFailedSinceMs = 0
        skippedAtLastPosition = 0
    }

    private fun resetForFlush() {
        submittedBytes = 0
        writtenBytes = 0
        checkpoint = Checkpoint(playbackParameters, 0, 0)
        startMediaTimeUs = 0
        afterDrainParameters = null
        checkpoints.clear()
        inputBuffer = null
        outputBuffer = null
        stoppedOutput = false
        handledEndOfStream = false
        setupProcessors(C.TIME_UNSET)
    }

    override fun reset() {
        flush()
        releaseSpare()
        channelMapping.reset()
        toInt16.reset()
        toFloat.reset()
        // The chain's processors are reset through the pipeline, and only when
        // they were in it: they are shared, and may be at work in another sink.
        pipeline.reset()
        playing = false
    }

    override fun release() {
        output?.release()
        output = null
        clock = null
        releaseSpare()
    }

    private fun releaseSpare() {
        spare?.let { runCatching { it.release() }.onFailure { e -> Log.w(TAG, "output not let go: ${e.message}") } }
        spare = null
        spareConfiguration = null
    }

    private fun usesFloat(encoding: Int): Boolean = enableFloatOutput && Util.isEncodingHighResolutionPcm(encoding)
    private fun writtenFrames(): Long = configuration?.let { Util.ceilDivide(writtenBytes, it.outputFrameSize.toLong()) } ?: 0
    private fun wallClockMs(): Long = androidx.media3.common.util.Clock.DEFAULT.currentTimeMillis()

    companion object {
        private const val TAG = "DefaultAudioSink"

        /** Media3's own since 1.11, and what the crossfade's timing was tuned to. */
        private const val BUFFER_DURATION_MS = 500L
        private const val VOLUME_RAMP_MS = 20L
        private const val MAX_TIME_DRIFT_US = 200_000L
        private const val OPEN_RETRY_MS = 200L
        private const val MAX_CHANNELS = 24
        private const val MIN_SPEED = 0.1f
        private const val MAX_SPEED = 8f
        const val DEFAULT_PLAYBACK_SPEED: Float = 1f
    }
}

class DefaultAudioTrackProvider : DefaultAudioSink.AudioTrackProvider {
    override fun getAudioTrack(
        audioTrackConfig: AudioSink.AudioTrackConfig,
        audioAttributes: AudioAttributes,
        audioSessionId: Int,
        context: Context?,
    ): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(audioAttributes.getPlatformAudioAttributes())
        .setAudioFormat(
            android.media.AudioFormat.Builder()
                .setSampleRate(audioTrackConfig.sampleRate)
                .setChannelMask(audioTrackConfig.channelConfig)
                .setEncoding(audioTrackConfig.encoding)
                .build(),
        )
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(audioTrackConfig.bufferSize)
        .setSessionId(audioSessionId)
        .build()
}
