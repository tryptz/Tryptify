package androidx.media3.exoplayer.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.Util
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Shows every buffer to someone else on its way past. */
class TeeAudioProcessor(private val audioBufferSink: AudioBufferSink) : BaseAudioProcessor() {
    interface AudioBufferSink {
        fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int)

        /** Read only, and only good during the call. */
        fun handleBuffer(buffer: ByteBuffer)
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = inputAudioFormat

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        // A view loses the byte order, in Java as here.
        audioBufferSink.handleBuffer(inputBuffer.asReadOnlyBuffer().order(inputBuffer.order()))
        replaceOutputBuffer(remaining).put(inputBuffer).flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) = flushSinkIfActive()
    override fun onQueueEndOfStream() = flushSinkIfActive()
    override fun onReset() = flushSinkIfActive()

    private fun flushSinkIfActive() {
        if (isActive()) {
            audioBufferSink.flush(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, inputAudioFormat.encoding)
        }
    }
}

/** Anything linear to float. */
internal class ToFloatPcmAudioProcessor : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (!Util.isEncodingLinearPcm(inputAudioFormat.encoding)) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return if (inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT)
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val limit = inputBuffer.limit()
        val depth = Util.getByteDepth(inputAudioFormat.encoding)
        val out = replaceOutputBuffer(inputBuffer.remaining() / depth * 4)
        var i = inputBuffer.position()
        while (i + depth <= limit) {
            val whole: Int = when (inputAudioFormat.encoding) {
                C.ENCODING_PCM_8BIT -> ((inputBuffer.get(i).toInt() and 0xFF) - 128) shl 24
                C.ENCODING_PCM_16BIT -> inputBuffer.getShort(i).toInt() shl 16
                C.ENCODING_PCM_24BIT -> (byteAt(inputBuffer, i + 2) shl 24) or (byteAt(inputBuffer, i + 1) shl 16) or
                    (byteAt(inputBuffer, i) shl 8)
                C.ENCODING_PCM_32BIT -> inputBuffer.getInt(i)
                C.ENCODING_PCM_DOUBLE -> {
                    out.putFloat(inputBuffer.getDouble(i).toFloat())
                    i += depth
                    continue
                }
                else -> throw IllegalStateException()
            }
            out.putFloat((FACTOR * whole).toFloat())
            i += depth
        }
        inputBuffer.position(limit)
        out.flip()
    }

    private fun byteAt(buffer: ByteBuffer, index: Int): Int = buffer.get(index).toInt() and 0xFF

    private companion object {
        const val FACTOR = 1.0 / 0x7FFFFFFF
    }
}

/** Reorders or drops channels as the player's configuration asks. */
internal class ChannelMappingAudioProcessor : BaseAudioProcessor() {
    private var pendingOutputChannels: IntArray? = null
    private var outputChannels: IntArray? = null

    fun setChannelMap(outputChannels: IntArray?) {
        pendingOutputChannels = outputChannels
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val map = pendingOutputChannels ?: return AudioProcessor.AudioFormat.NOT_SET
        if (!Util.isEncodingLinearPcm(inputAudioFormat.encoding) || map.any { it >= inputAudioFormat.channelCount }) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        val same = map.size == inputAudioFormat.channelCount && map.indices.all { map[it] == it }
        return if (same) AudioProcessor.AudioFormat.NOT_SET
        else AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, map.size, inputAudioFormat.encoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val map = checkNotNull(outputChannels)
        val limit = inputBuffer.limit()
        val sample = Util.getByteDepth(inputAudioFormat.encoding)
        val out = replaceOutputBuffer(inputBuffer.remaining() / inputAudioFormat.bytesPerFrame * outputAudioFormat.bytesPerFrame)
        var frame = inputBuffer.position()
        while (frame + inputAudioFormat.bytesPerFrame <= limit) {
            for (channel in map) for (b in 0 until sample) {
                out.put(if (channel < 0) 0 else inputBuffer.get(frame + channel * sample + b))
            }
            frame += inputAudioFormat.bytesPerFrame
        }
        inputBuffer.position(limit)
        out.flip()
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        outputChannels = pendingOutputChannels
    }

    override fun onReset() {
        outputChannels = null
        pendingOutputChannels = null
    }
}

/** Shortens long silences in 16-bit sound, fading into and out of them. Off unless the player asks. */
class SilenceSkippingAudioProcessor(
    private val minimumSilenceDurationUs: Long,
    private val silenceRetentionRatio: Float,
    private val maxSilenceToKeepDurationUs: Long,
    private val minVolumeToKeepPercentageWhenMuting: Int,
    private val silenceThresholdLevel: Short,
) : BaseAudioProcessor() {
    constructor() : this(100_000L, 0.2f, 2_000_000L, 10, 1024)

    private var bytesPerFrame = 0
    private var enabled = false
    private var shortening = false
    private var silenceFramesSinceNoise = 0

    // A ring of the silence heard and not yet decided on.
    private var ring = ByteArray(0)
    private var ringStart = 0
    private var ringSize = 0
    private var straight = ByteArray(0)

    var skippedFrames: Long = 0
        private set

    fun setEnabled(enabled: Boolean) {
        this.enabled = enabled
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return if (inputAudioFormat.sampleRate == Format.NO_VALUE) AudioProcessor.AudioFormat.NOT_SET else inputAudioFormat
    }

    override fun isActive(): Boolean = super.isActive() && enabled

    override fun queueInput(inputBuffer: ByteBuffer) {
        while (inputBuffer.hasRemaining() && !hasPendingOutput()) {
            if (shortening) shortenUntilNoise(inputBuffer) else passNoise(inputBuffer)
        }
    }

    override fun onQueueEndOfStream() {
        if (ringSize > 0) {
            outputShortened(true)
            silenceFramesSinceNoise = 0
        }
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        if (isActive()) {
            bytesPerFrame = inputAudioFormat.channelCount * 2
            val size = aligned(framesOf(minimumSilenceDurationUs) * bytesPerFrame / 2) * 2
            if (ring.size != size) {
                ring = ByteArray(size)
                straight = ByteArray(size)
            }
        }
        shortening = false
        skippedFrames = 0
        silenceFramesSinceNoise = 0
        ringStart = 0
        ringSize = 0
    }

    override fun onReset() {
        enabled = false
        ring = ByteArray(0)
        straight = ByteArray(0)
    }

    private fun passNoise(input: ByteBuffer) {
        val limit = input.limit()
        input.limit(min(limit, input.position() + ring.size))
        val noiseLimit = noiseLimit(input)
        if (noiseLimit == input.position()) {
            shortening = true
        } else {
            input.limit(min(noiseLimit, input.capacity()))
            replaceOutputBuffer(input.remaining()).put(input).flip()
        }
        input.limit(limit)
    }

    private fun shortenUntilNoise(input: ByteBuffer) {
        val limit = input.limit()
        val noiseAt = noisePosition(input)
        val silence = noiseAt - input.position()
        val writeAt: Int
        val room: Int
        if (ringStart + ringSize < ring.size) {
            room = ring.size - (ringSize + ringStart)
            writeAt = ringStart + ringSize
        } else {
            writeAt = ringSize - (ring.size - ringStart)
            room = ringStart - writeAt
        }
        val taken = min(silence, room)
        input.limit(input.position() + taken)
        input.get(ring, writeAt, taken)
        ringSize += taken
        val backToNoise = noiseAt < limit && silence < room
        outputShortened(backToNoise)
        if (backToNoise) {
            shortening = false
            silenceFramesSinceNoise = 0
        }
        input.limit(limit)
    }

    private fun outputShortened(backToNoise: Boolean) {
        if (ringSize != ring.size && !backToNoise) return
        val half = ring.size / 2
        val consumed: Int
        val out: Int
        if (silenceFramesSinceNoise == 0) {
            if (backToNoise) {
                out = ringSize
                consumed = out
                outputSilence(out, KEEP)
            } else {
                out = half
                consumed = out
                outputSilence(out, FADE_OUT)
            }
        } else if (backToNoise) {
            val over = ringSize - half
            consumed = over + half
            out = half + shortened(over)
            outputSilence(out, FADE_IN)
        } else {
            consumed = ringSize - half
            out = shortened(consumed)
            outputSilence(out, MUTE)
        }
        ringSize -= consumed
        ringStart = (ringStart + consumed) % ring.size
        silenceFramesSinceNoise += out / bytesPerFrame
        skippedFrames += (consumed - out) / bytesPerFrame
    }

    private fun shortened(bytes: Int): Int {
        val untilMax = (framesOf(maxSilenceToKeepDurationUs) - silenceFramesSinceNoise) * bytesPerFrame - ring.size / 2
        return aligned(min(bytes * silenceRetentionRatio + .5f, max(0, untilMax).toFloat()).toInt())
    }

    private fun outputSilence(size: Int, change: Int) {
        if (size == 0) return
        // Fading in plays the end of what is held, everything else its start.
        val from = if (change == FADE_IN) (ringStart + ringSize - size) % ring.size else ringStart
        val first = min(size, ring.size - from)
        ring.copyInto(straight, 0, from, from + first)
        ring.copyInto(straight, first, 0, size - first)
        changeVolume(size, change)
        replaceOutputBuffer(size).put(straight, 0, size).flip()
    }

    private fun changeVolume(size: Int, change: Int) {
        if (change == KEEP) return
        val last = size / bytesPerFrame - 1
        val least = minVolumeToKeepPercentageWhenMuting
        for (i in 0 until size step 2) {
            val frame = i / bytesPerFrame
            val percent = when {
                change == FADE_OUT -> if (last == 0) least else (least - 100) * (1000 * frame / last) / 1000 + 100
                change == FADE_IN -> if (last == 0) 100 else least + (100 - least) * (1000 * frame) / last / 1000
                else -> least
            }
            val sample = (sampleOf(straight[i + 1], straight[i]) * percent / 100).coerceIn(-32768, 32767)
            straight[i] = sample.toByte()
            straight[i + 1] = (sample shr 8).toByte()
        }
    }

    private fun aligned(bytes: Int): Int = bytes / bytesPerFrame * bytesPerFrame
    private fun framesOf(durationUs: Long): Int = (durationUs * inputAudioFormat.sampleRate / C.MICROS_PER_SECOND).toInt()

    private fun noisePosition(buffer: ByteBuffer): Int {
        var i = buffer.position() + 1
        while (i < buffer.limit()) {
            if (isNoise(buffer.get(i), buffer.get(i - 1))) return bytesPerFrame * (i / bytesPerFrame)
            i += 2
        }
        return buffer.limit()
    }

    private fun noiseLimit(buffer: ByteBuffer): Int {
        var i = buffer.limit() - 1
        while (i > buffer.position()) {
            if (isNoise(buffer.get(i), buffer.get(i - 1))) return bytesPerFrame * (i / bytesPerFrame) + bytesPerFrame
            i -= 2
        }
        return buffer.position()
    }

    private fun isNoise(high: Byte, low: Byte): Boolean = abs(sampleOf(high, low)) > silenceThresholdLevel
    private fun sampleOf(high: Byte, low: Byte): Int = (low.toInt() and 0xFF) or (high.toInt() shl 8)

    private companion object {
        const val FADE_OUT = 0
        const val MUTE = 1
        const val FADE_IN = 2
        const val KEEP = 3
    }
}

/** Fades the first moments of a stream in, so that it does not start with a click. */
internal object VolumeRamp {
    fun rampUp(buffer: ByteBuffer, encoding: Int, frameSize: Int, startFrame: Int, rampFrames: Int): ByteBuffer {
        val out = ByteBuffer.allocateDirect(buffer.remaining()).order(ByteOrder.nativeOrder())
        val sample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val perFrame = frameSize / sample
        var i = buffer.position()
        var n = 0
        while (i + sample <= buffer.limit()) {
            val gain = min(1f, (startFrame + n / perFrame).toFloat() / rampFrames)
            if (sample == 4) out.putFloat(buffer.getFloat(i) * gain) else out.putShort((buffer.getShort(i) * gain).toInt().toShort())
            i += sample
            n++
        }
        buffer.position(buffer.limit())
        out.flip()
        return out
    }
}
