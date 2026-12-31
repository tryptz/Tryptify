package androidx.media3.common.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Timeline
import androidx.media3.common.util.Util
import java.nio.ByteBuffer
import java.nio.ByteOrder

interface AudioProcessor {

    class AudioFormat(val sampleRate: Int, val channelCount: Int, val encoding: Int) {
        constructor(format: Format) : this(format.sampleRate, format.channelCount, format.pcmEncoding)

        val bytesPerFrame: Int =
            if (Util.isEncodingLinearPcm(encoding)) Util.getPcmFrameSize(encoding, channelCount) else Format.NO_VALUE

        override fun toString(): String = "AudioFormat[sampleRate=$sampleRate, channelCount=$channelCount, encoding=$encoding]"

        override fun equals(other: Any?): Boolean =
            this === other || other is AudioFormat && sampleRate == other.sampleRate &&
                channelCount == other.channelCount && encoding == other.encoding

        override fun hashCode(): Int = ((31 + sampleRate) * 31 + channelCount) * 31 + encoding

        companion object {
            val NOT_SET: AudioFormat = AudioFormat(Format.NO_VALUE, Format.NO_VALUE, Format.NO_VALUE)
        }
    }

    class UnhandledAudioFormatException(message: String, val inputAudioFormat: AudioFormat) :
        Exception("$message $inputAudioFormat") {
        constructor(inputAudioFormat: AudioFormat) : this("Unhandled input format:", inputAudioFormat)
    }

    /** Where in the stream the sound after a flush starts. */
    class StreamMetadata private constructor(builder: Builder) {
        val positionOffsetUs: Long = builder.positionOffsetUs
        val timeline: Timeline = builder.timeline
        val periodUid: Any? = builder.periodUid

        constructor(positionOffsetUs: Long) : this(Builder().setPositionOffsetUs(positionOffsetUs))

        fun buildUpon(): Builder = Builder(this)

        class Builder() {
            internal var positionOffsetUs = 0L
            internal var timeline: Timeline = Timeline.EMPTY
            internal var periodUid: Any? = null

            internal constructor(from: StreamMetadata) : this() {
                positionOffsetUs = from.positionOffsetUs
                timeline = from.timeline
                periodUid = from.periodUid
            }

            fun setPositionOffsetUs(positionOffsetUs: Long): Builder = apply { this.positionOffsetUs = positionOffsetUs }
            fun setTimeline(timeline: Timeline): Builder = apply { this.timeline = timeline }
            fun setPeriodUid(periodUid: Any?): Builder = apply { this.periodUid = periodUid }
            fun build(): StreamMetadata = StreamMetadata(this)
        }

        companion object {
            val DEFAULT: StreamMetadata = Builder().build()
        }
    }

    fun getDurationAfterProcessorApplied(durationUs: Long): Long = durationUs

    /** Takes effect at the next flush. Throws [UnhandledAudioFormatException]. */
    fun configure(inputAudioFormat: AudioFormat): AudioFormat

    fun isActive(): Boolean
    fun queueInput(inputBuffer: ByteBuffer)
    fun queueEndOfStream()
    fun getOutput(): ByteBuffer
    fun isEnded(): Boolean

    fun flush() {
        throw IllegalStateException("AudioProcessor must implement at least one #flush() overload.")
    }

    fun flush(streamMetadata: StreamMetadata) = flush()

    fun reset()

    // getOutput() as a property is an extension (tf.tryptify.jvm): a processor
    // of the app's has a field called output.
    val isActive: Boolean get() = isActive()
    val isEnded: Boolean get() = isEnded()

    companion object {
        /** Empty and direct. Compared by identity. */
        val EMPTY_BUFFER: ByteBuffer = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder())
    }
}

/** The processors of a sink, and what they do to its clock. */
interface AudioProcessorChain {
    fun getAudioProcessors(): Array<AudioProcessor>
    fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters
    fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean

    /** Media time heard in [playoutDuration] at the speed now set. */
    fun getMediaDuration(playoutDuration: Long): Long

    fun getSkippedOutputFrameCount(): Long
}

abstract class BaseAudioProcessor : AudioProcessor {
    protected var inputAudioFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET
    protected var outputAudioFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var pendingInputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var pendingOutputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var buffer = AudioProcessor.EMPTY_BUFFER
    private var outputBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputEnded = false

    final override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        pendingInputAudioFormat = inputAudioFormat
        pendingOutputAudioFormat = onConfigure(inputAudioFormat)
        return if (isActive()) pendingOutputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun isActive(): Boolean = pendingOutputAudioFormat !== AudioProcessor.AudioFormat.NOT_SET

    final override fun queueEndOfStream() {
        inputEnded = true
        onQueueEndOfStream()
    }

    override fun getOutput(): ByteBuffer {
        val out = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return out
    }

    override fun isEnded(): Boolean = inputEnded && outputBuffer === AudioProcessor.EMPTY_BUFFER

    final override fun flush() = flush(AudioProcessor.StreamMetadata.DEFAULT)

    final override fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        inputAudioFormat = pendingInputAudioFormat
        outputAudioFormat = pendingOutputAudioFormat
        onFlush(streamMetadata)
    }

    final override fun reset() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        buffer = AudioProcessor.EMPTY_BUFFER
        pendingInputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        pendingOutputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        inputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        outputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        onReset()
    }

    protected fun replaceOutputBuffer(size: Int): ByteBuffer {
        if (buffer.capacity() < size) {
            buffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
        } else {
            buffer.clear()
        }
        outputBuffer = buffer
        return buffer
    }

    protected fun hasPendingOutput(): Boolean = outputBuffer.hasRemaining()

    protected open fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        AudioProcessor.AudioFormat.NOT_SET

    protected open fun onQueueEndOfStream() {}
    protected open fun onFlush() {}
    protected open fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) = onFlush()
    protected open fun onReset() {}
}

/** Runs a row of processors one after the other. */
class AudioProcessingPipeline(private val audioProcessors: List<AudioProcessor>) {
    private val active = ArrayList<AudioProcessor>()
    private var outputBuffers = arrayOfNulls<ByteBuffer>(0)
    private var pendingOutputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var inputEnded = false

    var outputAudioFormat: AudioProcessor.AudioFormat = AudioProcessor.AudioFormat.NOT_SET
        private set

    fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat == AudioProcessor.AudioFormat.NOT_SET) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        var format = inputAudioFormat
        for (processor in audioProcessors) {
            val next = processor.configure(format)
            if (processor.isActive()) {
                check(next != AudioProcessor.AudioFormat.NOT_SET)
                format = next
            }
        }
        pendingOutputAudioFormat = format
        return format
    }

    fun flush() = flush(AudioProcessor.StreamMetadata.DEFAULT)

    fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        active.clear()
        outputAudioFormat = pendingOutputAudioFormat
        inputEnded = false
        var metadata = streamMetadata
        for (processor in audioProcessors) {
            processor.flush(metadata)
            if (!processor.isActive()) continue
            val moved = processor.getDurationAfterProcessorApplied(metadata.positionOffsetUs)
            if (moved != metadata.positionOffsetUs) metadata = metadata.buildUpon().setPositionOffsetUs(moved).build()
            active.add(processor)
        }
        outputBuffers = arrayOfNulls(active.size)
        for (i in active.indices) outputBuffers[i] = active[i].getOutput()
    }

    fun isOperational(): Boolean = active.isNotEmpty()

    fun queueInput(inputBuffer: ByteBuffer) {
        if (!isOperational() || inputEnded) return
        processData(inputBuffer)
    }

    fun getOutput(): ByteBuffer {
        if (!isOperational()) return AudioProcessor.EMPTY_BUFFER
        val last = outputBuffers.size - 1
        val out = outputBuffers[last]!!
        if (out.hasRemaining()) return out
        processData(AudioProcessor.EMPTY_BUFFER)
        return outputBuffers[last]!!
    }

    fun queueEndOfStream() {
        if (!isOperational() || inputEnded) return
        inputEnded = true
        active[0].queueEndOfStream()
    }

    fun isEnded(): Boolean {
        val last = outputBuffers.size - 1
        return inputEnded && active[last].isEnded() && !outputBuffers[last]!!.hasRemaining()
    }

    fun reset() {
        for (processor in audioProcessors) {
            processor.flush(AudioProcessor.StreamMetadata.DEFAULT)
            processor.reset()
        }
        active.clear()
        outputBuffers = arrayOfNulls(0)
        outputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        pendingOutputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        inputEnded = false
    }

    /** The same pipeline when it is the same processors, not merely equal ones. */
    override fun equals(other: Any?): Boolean =
        this === other || other is AudioProcessingPipeline && audioProcessors.size == other.audioProcessors.size &&
            audioProcessors.indices.all { audioProcessors[it] === other.audioProcessors[it] }

    override fun hashCode(): Int = audioProcessors.hashCode()

    private fun processData(inputBuffer: ByteBuffer) {
        val last = outputBuffers.size - 1
        var progressMade = true
        while (progressMade) {
            progressMade = false
            for (index in 0..last) {
                if (outputBuffers[index]!!.hasRemaining()) continue
                val processor = active[index]
                if (processor.isEnded()) {
                    // Not while the next one's last sound is still to be taken: its buffer is used again for the tail.
                    if (index < last && !outputBuffers[index + 1]!!.hasRemaining()) active[index + 1].queueEndOfStream()
                    continue
                }
                val input = when {
                    index > 0 -> outputBuffers[index - 1]!!
                    inputBuffer.hasRemaining() -> inputBuffer
                    else -> AudioProcessor.EMPTY_BUFFER
                }
                val before = input.remaining()
                processor.queueInput(input)
                val out = processor.getOutput()
                outputBuffers[index] = out
                progressMade = progressMade || before - input.remaining() > 0 || out.hasRemaining()
            }
        }
    }
}
