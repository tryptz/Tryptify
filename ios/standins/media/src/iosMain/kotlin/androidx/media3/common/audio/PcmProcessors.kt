package androidx.media3.common.audio

import androidx.media3.common.C
import androidx.media3.common.util.Util
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/** Anything linear to 16 bit. */
class ToInt16PcmAudioProcessor : BaseAudioProcessor() {
    public override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (!Util.isEncodingLinearPcm(inputAudioFormat.encoding)) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        return if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_16BIT)
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val position = inputBuffer.position()
        val limit = inputBuffer.limit()
        val depth = Util.getByteDepth(inputAudioFormat.encoding)
        val out = replaceOutputBuffer((limit - position) / depth * 2)
        var i = position
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_8BIT -> while (i < limit) {
                out.put(0)
                out.put(((inputBuffer.get(i).toInt() and 0xFF) - 128).toByte())
                i++
            }
            C.ENCODING_PCM_24BIT -> while (i + 2 < limit) {
                out.put(inputBuffer.get(i + 1))
                out.put(inputBuffer.get(i + 2))
                i += 3
            }
            C.ENCODING_PCM_32BIT -> while (i + 3 < limit) {
                out.put(inputBuffer.get(i + 2))
                out.put(inputBuffer.get(i + 3))
                i += 4
            }
            C.ENCODING_PCM_16BIT_BIG_ENDIAN, C.ENCODING_PCM_24BIT_BIG_ENDIAN, C.ENCODING_PCM_32BIT_BIG_ENDIAN ->
                while (i + depth <= limit) {
                    out.put(inputBuffer.get(i + 1))
                    out.put(inputBuffer.get(i))
                    i += depth
                }
            C.ENCODING_PCM_FLOAT -> while (i + 3 < limit) {
                out.putShort((inputBuffer.getFloat(i).coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort())
                i += 4
            }
            C.ENCODING_PCM_DOUBLE -> while (i + 7 < limit) {
                out.putShort((inputBuffer.getDouble(i).coerceIn(-1.0, 1.0) * Short.MAX_VALUE).toInt().toShort())
                i += 8
            }
            else -> throw IllegalStateException()
        }
        inputBuffer.position(limit)
        out.flip()
    }
}

class ChannelMixingMatrix(val inputChannelCount: Int, val outputChannelCount: Int, private val coefficients: FloatArray) {
    val isZero: Boolean
    val isDiagonal: Boolean
    val isIdentity: Boolean
    val isSquare: Boolean get() = inputChannelCount == outputChannelCount

    init {
        require(inputChannelCount > 0) { "Input channel count must be positive." }
        require(outputChannelCount > 0) { "Output channel count must be positive." }
        require(coefficients.size == inputChannelCount * outputChannelCount) { "Coefficient array length is invalid." }
        coefficients.forEachIndexed { i, c -> require(c >= 0f) { "Coefficient at index $i is negative." } }
        var ones = true
        var offDiagonalZero = true
        for (row in 0 until inputChannelCount) for (col in 0 until outputChannelCount) {
            val c = getMixingCoefficient(row, col)
            if (row == col) { if (c != 1f) ones = false } else if (c != 0f) offDiagonalZero = false
        }
        isZero = coefficients.all { it == 0f }
        isDiagonal = inputChannelCount == outputChannelCount && offDiagonalZero
        isIdentity = isDiagonal && ones
    }

    fun getMixingCoefficient(inputChannel: Int, outputChannel: Int): Float =
        coefficients[inputChannel * outputChannelCount + outputChannel]

    fun scaleBy(scale: Float): ChannelMixingMatrix =
        ChannelMixingMatrix(inputChannelCount, outputChannelCount, FloatArray(coefficients.size) { scale * coefficients[it] })

    companion object {
        fun createForConstantGain(inputChannelCount: Int, outputChannelCount: Int): ChannelMixingMatrix =
            ChannelMixingMatrix(
                inputChannelCount,
                outputChannelCount,
                when {
                    inputChannelCount == outputChannelCount ->
                        FloatArray(inputChannelCount * inputChannelCount) { if (it % (inputChannelCount + 1) == 0) 1f else 0f }
                    inputChannelCount == 1 && outputChannelCount == 2 -> floatArrayOf(1f, 1f)
                    inputChannelCount == 2 && outputChannelCount == 1 -> floatArrayOf(0.5f, 0.5f)
                    else -> throw UnsupportedOperationException(
                        "Default channel mixing coefficients for $inputChannelCount->$outputChannelCount are not yet implemented.",
                    )
                },
            )
    }
}

class ChannelMixingAudioProcessor : BaseAudioProcessor() {
    private val matrices = HashMap<Int, ChannelMixingMatrix>()

    fun putChannelMixingMatrix(matrix: ChannelMixingMatrix) {
        matrices[matrix.inputChannelCount] = matrix
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        val matrix = matrices[inputAudioFormat.channelCount] ?: throw AudioProcessor.UnhandledAudioFormatException(
            "No mixing matrix set for input channel count=${inputAudioFormat.channelCount}. Please call" +
                " putChannelMixingMatrix() with the appropriate matrix.",
            inputAudioFormat,
        )
        if (matrix.isIdentity) return AudioProcessor.AudioFormat.NOT_SET
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, matrix.outputChannelCount, encoding)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val matrix = matrices.getValue(inputAudioFormat.channelCount)
        val frames = inputBuffer.remaining() / inputAudioFormat.bytesPerFrame
        val out = replaceOutputBuffer(frames * outputAudioFormat.bytesPerFrame)
        val shorts = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT
        val inputs = matrix.inputChannelCount
        val frame = FloatArray(inputs)
        repeat(frames) {
            for (c in 0 until inputs) frame[c] = if (shorts) inputBuffer.getShort().toFloat() else inputBuffer.getFloat()
            for (o in 0 until matrix.outputChannelCount) {
                var sum = 0f
                for (c in 0 until inputs) sum += frame[c] * matrix.getMixingCoefficient(c, o)
                if (shorts) {
                    out.putShort(max(Short.MIN_VALUE.toFloat(), min(sum, Short.MAX_VALUE.toFloat())).toInt().toShort())
                } else {
                    out.putFloat(max(-1f, min(sum, 1f)))
                }
            }
        }
        out.flip()
    }
}
