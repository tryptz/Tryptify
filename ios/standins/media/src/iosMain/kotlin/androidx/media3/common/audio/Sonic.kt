package androidx.media3.common.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.Util
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Speed and pitch by overlapping pitch periods (Bill Cox's Sonic), as Media3
 * has it. Samples are held as floats for both kinds of input: a 16-bit value
 * is exact in one, and where Media3's 16-bit arithmetic cuts towards zero or
 * overflows so does this, so the two give the same sound.
 */
internal class Sonic(
    private val inputSampleRateHz: Int,
    private val channelCount: Int,
    private val speed: Float,
    private val pitch: Float,
    outputSampleRateHz: Int,
    private val floats: Boolean,
) {
    private val rate = inputSampleRateHz.toFloat() / outputSampleRateHz
    private val minPeriod = inputSampleRateHz / MAXIMUM_PITCH
    private val maxPeriod = inputSampleRateHz / MINIMUM_PITCH
    private val maxRequiredFrameCount = 2 * maxPeriod
    private val bytesPerSample = if (floats) 4 else 2

    private val downSampleBuffer = FloatArray(maxRequiredFrameCount)
    private var inputBuffer = FloatArray(maxRequiredFrameCount * channelCount)
    private var outputBuffer = FloatArray(maxRequiredFrameCount * channelCount)
    private var pitchBuffer = FloatArray(maxRequiredFrameCount * channelCount)

    private var inputFrameCount = 0
    private var outputFrameCount = 0
    private var pitchFrameCount = 0
    private var oldRatePosition = 0
    private var newRatePosition = 0
    private var remainingInputToCopyFrameCount = 0
    private var prevPeriod = 0
    private var prevMinDiff = 0.0
    private var minDiff = 0.0
    private var maxDiff = 0.0
    private var accumulatedSpeedAdjustmentError = 0.0

    fun pendingInputBytes(): Int = inputFrameCount * channelCount * bytesPerSample
    fun outputSize(): Int = outputFrameCount * channelCount * bytesPerSample

    fun queueInput(buffer: ByteBuffer) {
        val samples = buffer.remaining() / bytesPerSample
        val frames = samples / channelCount
        inputBuffer = grown(inputBuffer, inputFrameCount, frames)
        var at = inputFrameCount * channelCount
        if (floats) {
            buffer.asFloatBuffer().get(inputBuffer, at, frames * channelCount)
            buffer.position(buffer.position() + frames * channelCount * 4)
        } else {
            val shorts = ShortArray(frames * channelCount)
            buffer.asShortBuffer().get(shorts, 0, shorts.size)
            for (s in shorts) inputBuffer[at++] = s.toFloat()
            buffer.position(buffer.position() + shorts.size * 2)
        }
        inputFrameCount += frames
        processStreamInput()
    }

    fun getOutput(buffer: ByteBuffer) {
        val frames = min(buffer.remaining() / (channelCount * bytesPerSample), outputFrameCount)
        val samples = frames * channelCount
        if (floats) {
            buffer.asFloatBuffer().put(outputBuffer, 0, samples)
        } else {
            val shorts = ShortArray(samples) { outputBuffer[it].toInt().toShort() }
            buffer.asShortBuffer().put(shorts, 0, samples)
        }
        buffer.position(buffer.position() + samples * bytesPerSample)
        outputFrameCount -= frames
        outputBuffer.copyInto(outputBuffer, 0, samples, samples + outputFrameCount * channelCount)
    }

    fun queueEndOfStream() {
        val remaining = inputFrameCount
        val s = (speed / pitch).toDouble()
        val r = (rate * pitch).toDouble()
        val adjusted = remaining - remainingInputToCopyFrameCount
        val expected = outputFrameCount +
            ((adjusted / s + remainingInputToCopyFrameCount + accumulatedSpeedAdjustmentError + pitchFrameCount) / r + 0.5).toInt()
        accumulatedSpeedAdjustmentError = 0.0
        inputBuffer = grown(inputBuffer, inputFrameCount, remaining + 2 * maxRequiredFrameCount)
        inputBuffer.fill(0f, remaining * channelCount, (remaining + 2 * maxRequiredFrameCount) * channelCount)
        inputFrameCount += 2 * maxRequiredFrameCount
        processStreamInput()
        if (outputFrameCount > expected) outputFrameCount = max(expected, 0)
        inputFrameCount = 0
        remainingInputToCopyFrameCount = 0
        pitchFrameCount = 0
    }

    fun flush() {
        inputFrameCount = 0
        outputFrameCount = 0
        pitchFrameCount = 0
        oldRatePosition = 0
        newRatePosition = 0
        remainingInputToCopyFrameCount = 0
        prevPeriod = 0
        accumulatedSpeedAdjustmentError = 0.0
        prevMinDiff = 0.0
        minDiff = 0.0
        maxDiff = 0.0
    }

    private fun grown(buffer: FloatArray, frames: Int, more: Int): FloatArray {
        val capacity = buffer.size / channelCount
        return if (frames + more <= capacity) buffer else buffer.copyOf((3 * capacity / 2 + more) * channelCount)
    }

    private fun copyToOutput(positionFrames: Int, frames: Int) {
        outputBuffer = grown(outputBuffer, outputFrameCount, frames)
        inputBuffer.copyInto(
            outputBuffer, outputFrameCount * channelCount, positionFrames * channelCount, (positionFrames + frames) * channelCount,
        )
        outputFrameCount += frames
    }

    private fun downSampleInput(positionFrames: Int, skip: Int) {
        val samplesPerValue = channelCount * skip
        val start = positionFrames * channelCount
        for (i in 0 until maxRequiredFrameCount / skip) {
            var value = 0.0
            for (j in 0 until samplesPerValue) value += inputBuffer[start + i * samplesPerValue + j]
            value /= samplesPerValue
            downSampleBuffer[i] = if (floats) value.toFloat() else value.toInt().toFloat()
        }
    }

    /**
     * The search for 16-bit samples, in whole numbers. At 44.1 kHz and above
     * the products pass 32 bits, and which period is chosen hangs on that.
     */
    private fun findShortPitchPeriodInRange(samples: FloatArray, positionFrames: Int, minP: Int, maxP: Int): Int {
        var bestPeriod = 0
        var worstPeriod = 255
        var least = 1
        var most = 0
        val start = positionFrames * channelCount
        for (period in minP..maxP) {
            var diff = 0
            for (i in 0 until period) diff += abs(samples[start + i].toInt() - samples[start + period + i].toInt())
            if (diff * bestPeriod < least * period) {
                least = diff
                bestPeriod = period
            }
            if (diff * worstPeriod > most * period) {
                most = diff
                worstPeriod = period
            }
        }
        minDiff = (least / bestPeriod).toDouble()
        maxDiff = (most / worstPeriod).toDouble()
        return bestPeriod
    }

    private fun findPitchPeriodInRange(samples: FloatArray, positionFrames: Int, minP: Int, maxP: Int): Int {
        if (!floats) return findShortPitchPeriodInRange(samples, positionFrames, minP, maxP)
        var bestPeriod = 0
        var worstPeriod = 255
        var least = 1.0
        var most = 0.0
        val start = positionFrames * channelCount
        for (period in minP..maxP) {
            var diff = 0.0
            for (i in 0 until period) diff += abs(samples[start + i] - samples[start + period + i])
            if (diff * bestPeriod < least * period) {
                least = diff
                bestPeriod = period
            }
            if (diff * worstPeriod > most * period) {
                most = diff
                worstPeriod = period
            }
        }
        minDiff = least / bestPeriod
        maxDiff = most / worstPeriod
        return bestPeriod
    }

    private fun isPreviousPeriodBetter(): Boolean {
        if (minDiff == 0.0 || prevPeriod == 0) return false
        if (maxDiff > minDiff * 3) return false
        return minDiff * 2 > prevMinDiff * 3
    }

    private fun findPitchPeriod(positionFrames: Int): Int {
        val skip = if (inputSampleRateHz > AMDF_FREQUENCY) inputSampleRateHz / AMDF_FREQUENCY else 1
        var period: Int
        if (channelCount == 1 && skip == 1) {
            period = findPitchPeriodInRange(inputBuffer, positionFrames, minPeriod, maxPeriod)
        } else {
            downSampleInput(positionFrames, skip)
            period = findInDownsampled(minPeriod / skip, maxPeriod / skip)
            if (skip != 1) {
                period *= skip
                val low = max(period - skip * 4, minPeriod)
                val high = min(period + skip * 4, maxPeriod)
                if (channelCount == 1) {
                    period = findPitchPeriodInRange(inputBuffer, positionFrames, low, high)
                } else {
                    downSampleInput(positionFrames, 1)
                    period = findInDownsampled(low, high)
                }
            }
        }
        val chosen = if (isPreviousPeriodBetter()) prevPeriod else period
        prevMinDiff = minDiff
        prevPeriod = period
        return chosen
    }

    private fun findInDownsampled(low: Int, high: Int): Int = findPitchPeriodInRange(downSampleBuffer, 0, low, high)

    private fun overlapAdd(frames: Int, outPosition: Int, rampDownPosition: Int, rampUpPosition: Int) {
        for (c in 0 until channelCount) {
            var o = outPosition * channelCount + c
            var u = rampUpPosition * channelCount + c
            var d = rampDownPosition * channelCount + c
            for (t in 0 until frames) {
                outputBuffer[o] = if (floats) {
                    (inputBuffer[d] * (frames - t) + inputBuffer[u] * t) / frames
                } else {
                    ((inputBuffer[d].toInt() * (frames - t) + inputBuffer[u].toInt() * t) / frames).toFloat()
                }
                o += channelCount
                d += channelCount
                u += channelCount
            }
        }
    }

    /** As Java's Math.round: halves go up. */
    private fun rounded(value: Double): Int = floor(value + 0.5).toInt()

    private fun skipPitchPeriod(position: Int, speed: Double, period: Int): Int {
        val newFrames: Int
        if (speed >= 2.0) {
            val expected = period / (speed - 1.0) + accumulatedSpeedAdjustmentError
            newFrames = rounded(expected)
            accumulatedSpeedAdjustmentError = expected - newFrames
        } else {
            newFrames = period
            val expected = period * (2.0 - speed) / (speed - 1.0) + accumulatedSpeedAdjustmentError
            remainingInputToCopyFrameCount = rounded(expected)
            accumulatedSpeedAdjustmentError = expected - remainingInputToCopyFrameCount
        }
        outputBuffer = grown(outputBuffer, outputFrameCount, newFrames)
        overlapAdd(newFrames, outputFrameCount, position, position + period)
        outputFrameCount += newFrames
        return newFrames
    }

    private fun insertPitchPeriod(position: Int, speed: Double, period: Int): Int {
        val newFrames: Int
        if (speed < 0.5) {
            val expected = period * speed / (1.0 - speed) + accumulatedSpeedAdjustmentError
            newFrames = rounded(expected)
            accumulatedSpeedAdjustmentError = expected - newFrames
        } else {
            newFrames = period
            val expected = period * (2.0 * speed - 1.0) / (1.0 - speed) + accumulatedSpeedAdjustmentError
            remainingInputToCopyFrameCount = rounded(expected)
            accumulatedSpeedAdjustmentError = expected - remainingInputToCopyFrameCount
        }
        outputBuffer = grown(outputBuffer, outputFrameCount, period + newFrames)
        inputBuffer.copyInto(
            outputBuffer, outputFrameCount * channelCount, position * channelCount, (position + period) * channelCount,
        )
        overlapAdd(newFrames, outputFrameCount + period, position + period, position)
        outputFrameCount += period + newFrames
        return newFrames
    }

    private fun changeSpeed(speed: Double) {
        if (inputFrameCount < maxRequiredFrameCount) return
        val frames = inputFrameCount
        var position = 0
        do {
            if (remainingInputToCopyFrameCount > 0) {
                val copied = min(maxRequiredFrameCount, remainingInputToCopyFrameCount)
                copyToOutput(position, copied)
                remainingInputToCopyFrameCount -= copied
                position += copied
            } else {
                val period = findPitchPeriod(position)
                position += if (speed > 1.0) period + skipPitchPeriod(position, speed, period) else insertPitchPeriod(position, speed, period)
            }
        } while (position + maxRequiredFrameCount <= frames)
        val left = inputFrameCount - position
        inputBuffer.copyInto(inputBuffer, 0, position * channelCount, (position + left) * channelCount)
        inputFrameCount = left
    }

    private fun adjustRate(rate: Float, originalOutputFrameCount: Int) {
        if (outputFrameCount == originalOutputFrameCount) return
        var newSampleRate = (inputSampleRateHz / rate).toLong()
        var oldSampleRate = inputSampleRateHz.toLong()
        while (newSampleRate != 0L && oldSampleRate != 0L && newSampleRate % 2 == 0L && oldSampleRate % 2 == 0L) {
            newSampleRate /= 2
            oldSampleRate /= 2
        }
        val moved = outputFrameCount - originalOutputFrameCount
        pitchBuffer = grown(pitchBuffer, pitchFrameCount, moved)
        outputBuffer.copyInto(
            pitchBuffer, pitchFrameCount * channelCount, originalOutputFrameCount * channelCount, outputFrameCount * channelCount,
        )
        outputFrameCount = originalOutputFrameCount
        pitchFrameCount += moved

        for (position in 0 until pitchFrameCount - 1) {
            while ((oldRatePosition + 1) * newSampleRate > newRatePosition * oldSampleRate) {
                outputBuffer = grown(outputBuffer, outputFrameCount, 1)
                interpolateFrame(position, oldSampleRate, newSampleRate)
                newRatePosition++
                outputFrameCount++
            }
            oldRatePosition++
            if (oldRatePosition.toLong() == oldSampleRate) {
                oldRatePosition = 0
                check(newRatePosition.toLong() == newSampleRate)
                newRatePosition = 0
            }
        }
        val used = pitchFrameCount - 1
        if (used > 0) {
            pitchBuffer.copyInto(pitchBuffer, 0, used * channelCount, pitchFrameCount * channelCount)
            pitchFrameCount -= used
        }
    }

    private fun interpolateFrame(position: Int, oldSampleRate: Long, newSampleRate: Long) {
        val at = newRatePosition * oldSampleRate
        val left = oldRatePosition * newSampleRate
        val right = (oldRatePosition + 1) * newSampleRate
        val ratio = right - at
        val width = right - left
        for (c in 0 until channelCount) {
            val a = pitchBuffer[position * channelCount + c]
            val b = pitchBuffer[(position + 1) * channelCount + c]
            outputBuffer[outputFrameCount * channelCount + c] = if (floats) {
                (ratio * a + (width - ratio) * b) / width
            } else {
                ((ratio * a.toLong() + (width - ratio) * b.toLong()) / width).toFloat()
            }
        }
    }

    private fun processStreamInput() {
        val originalOutputFrameCount = outputFrameCount
        val s = (speed / pitch).toDouble()
        val r = rate * pitch
        if (s > MINIMUM_SPEEDUP_RATE || s < MINIMUM_SLOWDOWN_RATE) {
            changeSpeed(s)
        } else {
            copyToOutput(0, inputFrameCount)
            inputFrameCount = 0
        }
        if (r != 1f) adjustRate(r, originalOutputFrameCount)
    }

    private companion object {
        const val MINIMUM_PITCH = 65
        const val MAXIMUM_PITCH = 400
        const val AMDF_FREQUENCY = 4000
        const val MINIMUM_SPEEDUP_RATE = 1.00001f
        const val MINIMUM_SLOWDOWN_RATE = 0.99999f
    }
}

/** Speed, pitch and sample rate, for 16-bit and float. */
class SonicAudioProcessor() : AudioProcessor {
    private var pendingOutputSampleRate = SAMPLE_RATE_NO_CHANGE
    private var speed = 1f
    private var pitch = 1f
    private var pendingInputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var pendingOutputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var inputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var outputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
    private var pendingSonicRecreation = false
    private var sonic: Sonic? = null
    private var buffer = AudioProcessor.EMPTY_BUFFER
    private var outputBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputBytes = 0L
    private var outputBytes = 0L
    private var inputEnded = false

    fun setSpeed(speed: Float) {
        require(speed > 0f)
        if (this.speed != speed) {
            this.speed = speed
            pendingSonicRecreation = true
        }
    }

    fun setPitch(pitch: Float) {
        require(pitch > 0f)
        if (this.pitch != pitch) {
            this.pitch = pitch
            pendingSonicRecreation = true
        }
    }

    fun setOutputSampleRateHz(sampleRateHz: Int) {
        require(sampleRateHz == SAMPLE_RATE_NO_CHANGE || sampleRateHz > 0)
        pendingOutputSampleRate = sampleRateHz
    }

    fun getMediaDuration(playoutDuration: Long): Long {
        if (outputBytes < MIN_BYTES_FOR_DURATION_SCALING_CALCULATION) return (speed.toDouble() * playoutDuration).toLong()
        val processed = getProcessedInputBytes()
        return if (outputAudioFormat.sampleRate == inputAudioFormat.sampleRate) {
            Util.scaleLargeTimestamp(playoutDuration, processed, outputBytes)
        } else {
            Util.scaleLargeTimestamp(
                playoutDuration, processed * outputAudioFormat.sampleRate, outputBytes * inputAudioFormat.sampleRate,
            )
        }
    }

    fun getPlayoutDuration(mediaDuration: Long): Long {
        val processed = if (outputBytes >= MIN_BYTES_FOR_DURATION_SCALING_CALCULATION) getProcessedInputBytes() else 0L
        if (processed <= 0) return (mediaDuration / speed.toDouble()).toLong()
        return if (outputAudioFormat.sampleRate == inputAudioFormat.sampleRate) {
            Util.scaleLargeTimestamp(mediaDuration, outputBytes, processed)
        } else {
            Util.scaleLargeTimestamp(
                mediaDuration, outputBytes * inputAudioFormat.sampleRate, processed * outputAudioFormat.sampleRate,
            )
        }
    }

    fun getProcessedInputBytes(): Long = inputBytes - (sonic?.pendingInputBytes() ?: 0)

    override fun getDurationAfterProcessorApplied(durationUs: Long): Long = getPlayoutDuration(durationUs)

    override fun configure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        val rate = if (pendingOutputSampleRate == SAMPLE_RATE_NO_CHANGE) inputAudioFormat.sampleRate else pendingOutputSampleRate
        pendingInputAudioFormat = inputAudioFormat
        pendingOutputAudioFormat = AudioProcessor.AudioFormat(rate, inputAudioFormat.channelCount, inputAudioFormat.encoding)
        pendingSonicRecreation = true
        return pendingOutputAudioFormat
    }

    override fun isActive(): Boolean = pendingOutputAudioFormat.sampleRate != Format.NO_VALUE &&
        !(abs(speed - 1f) < CLOSE_THRESHOLD && abs(pitch - 1f) < CLOSE_THRESHOLD &&
            pendingOutputAudioFormat.sampleRate == pendingInputAudioFormat.sampleRate)

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        inputBytes += inputBuffer.remaining()
        checkNotNull(sonic).queueInput(inputBuffer)
    }

    override fun queueEndOfStream() {
        sonic?.queueEndOfStream()
        inputEnded = true
    }

    override fun getOutput(): ByteBuffer {
        sonic?.let { s ->
            val size = s.outputSize()
            if (size > 0) {
                if (buffer.capacity() < size) {
                    buffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
                } else {
                    buffer.clear()
                }
                s.getOutput(buffer)
                buffer.flip()
                outputBytes += size
                outputBuffer = buffer
            }
        }
        val out = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return out
    }

    override fun isEnded(): Boolean = inputEnded && (sonic == null || sonic!!.outputSize() == 0)

    override fun flush() = flush(AudioProcessor.StreamMetadata.DEFAULT)

    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        if (isActive()) {
            inputAudioFormat = pendingInputAudioFormat
            outputAudioFormat = pendingOutputAudioFormat
            if (pendingSonicRecreation) {
                sonic = Sonic(
                    inputAudioFormat.sampleRate, inputAudioFormat.channelCount, speed, pitch, outputAudioFormat.sampleRate,
                    inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT,
                )
                pendingSonicRecreation = false
            } else {
                sonic?.flush()
            }
        }
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputBytes = 0
        outputBytes = 0
        inputEnded = false
    }

    override fun reset() {
        speed = 1f
        pitch = 1f
        pendingInputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        pendingOutputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        inputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        outputAudioFormat = AudioProcessor.AudioFormat.NOT_SET
        buffer = AudioProcessor.EMPTY_BUFFER
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        pendingOutputSampleRate = SAMPLE_RATE_NO_CHANGE
        pendingSonicRecreation = false
        sonic = null
        inputBytes = 0
        outputBytes = 0
        inputEnded = false
    }

    companion object {
        const val SAMPLE_RATE_NO_CHANGE: Int = -1
        private const val CLOSE_THRESHOLD = 0.0001f
        private const val MIN_BYTES_FOR_DURATION_SCALING_CALCULATION = 1024
    }
}
