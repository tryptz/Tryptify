package android.media

import android.os.Parcelable

/** How sound lies in memory. The numbers are Android's own. */
class AudioFormat private constructor(
    val encoding: Int,
    val sampleRate: Int,
    val channelMask: Int,
    val channelIndexMask: Int,
) : Parcelable {
    val channelCount: Int
        get() = when {
            channelIndexMask != 0 -> channelIndexMask.countOneBits()
            channelMask != 0 && channelMask != CHANNEL_INVALID -> channelMask.countOneBits()
            else -> 0
        }
    val frameSizeInBytes: Int get() = channelCount * getBytesPerSample(encoding)

    override fun equals(other: Any?): Boolean = other is AudioFormat && encoding == other.encoding && sampleRate == other.sampleRate &&
        channelMask == other.channelMask && channelIndexMask == other.channelIndexMask
    override fun hashCode(): Int = ((encoding * 31 + sampleRate) * 31 + channelMask) * 31 + channelIndexMask
    override fun toString(): String = "AudioFormat: mEncoding=$encoding mSampleRate=$sampleRate mChannelMask=$channelMask mChannelIndexMask=$channelIndexMask"

    class Builder() {
        private var encoding = ENCODING_INVALID
        private var sampleRate = 0
        private var channelMask = CHANNEL_INVALID
        private var channelIndexMask = 0

        constructor(af: AudioFormat) : this() {
            encoding = af.encoding
            sampleRate = af.sampleRate
            channelMask = af.channelMask
            channelIndexMask = af.channelIndexMask
        }

        fun setEncoding(encoding: Int): Builder = apply { this.encoding = encoding }
        fun setSampleRate(sampleRate: Int): Builder = apply {
            require(sampleRate == SAMPLE_RATE_UNSPECIFIED || sampleRate in 4000..1_536_000) { "Invalid sample rate $sampleRate" }
            this.sampleRate = sampleRate
        }
        fun setChannelMask(channelMask: Int): Builder = apply {
            require(channelMask != 0) { "Invalid zero channel mask" }
            require(channelIndexMask == 0 || channelMask.countOneBits() == channelIndexMask.countOneBits()) { "Mismatched channel count for mask" }
            this.channelMask = channelMask
        }
        fun setChannelIndexMask(channelIndexMask: Int): Builder = apply {
            require(channelIndexMask != 0) { "Invalid zero channel index mask" }
            this.channelIndexMask = channelIndexMask
        }
        fun build(): AudioFormat = AudioFormat(encoding, sampleRate, channelMask, channelIndexMask)
    }

    companion object {
        const val ENCODING_INVALID: Int = 0
        const val ENCODING_DEFAULT: Int = 1
        const val ENCODING_PCM_16BIT: Int = 2
        const val ENCODING_PCM_8BIT: Int = 3
        const val ENCODING_PCM_FLOAT: Int = 4
        const val ENCODING_AC3: Int = 5
        const val ENCODING_E_AC3: Int = 6
        const val ENCODING_E_AC3_JOC: Int = 18
        const val ENCODING_PCM_24BIT_PACKED: Int = 21
        const val ENCODING_PCM_32BIT: Int = 22
        const val SAMPLE_RATE_UNSPECIFIED: Int = 0

        const val CHANNEL_INVALID: Int = 0
        const val CHANNEL_OUT_DEFAULT: Int = 1
        const val CHANNEL_OUT_FRONT_LEFT: Int = 0x4
        const val CHANNEL_OUT_FRONT_RIGHT: Int = 0x8
        const val CHANNEL_OUT_FRONT_CENTER: Int = 0x10
        const val CHANNEL_OUT_LOW_FREQUENCY: Int = 0x20
        const val CHANNEL_OUT_BACK_LEFT: Int = 0x40
        const val CHANNEL_OUT_BACK_RIGHT: Int = 0x80
        const val CHANNEL_OUT_FRONT_LEFT_OF_CENTER: Int = 0x100
        const val CHANNEL_OUT_FRONT_RIGHT_OF_CENTER: Int = 0x200
        const val CHANNEL_OUT_BACK_CENTER: Int = 0x400
        const val CHANNEL_OUT_SIDE_LEFT: Int = 0x800
        const val CHANNEL_OUT_SIDE_RIGHT: Int = 0x1000
        const val CHANNEL_OUT_TOP_CENTER: Int = 0x2000
        const val CHANNEL_OUT_TOP_FRONT_LEFT: Int = 0x4000
        const val CHANNEL_OUT_TOP_FRONT_CENTER: Int = 0x8000
        const val CHANNEL_OUT_TOP_FRONT_RIGHT: Int = 0x10000
        const val CHANNEL_OUT_TOP_BACK_LEFT: Int = 0x20000
        const val CHANNEL_OUT_TOP_BACK_CENTER: Int = 0x40000
        const val CHANNEL_OUT_TOP_BACK_RIGHT: Int = 0x80000
        const val CHANNEL_OUT_TOP_SIDE_LEFT: Int = 0x100000
        const val CHANNEL_OUT_TOP_SIDE_RIGHT: Int = 0x200000
        const val CHANNEL_OUT_BOTTOM_FRONT_LEFT: Int = 0x400000
        const val CHANNEL_OUT_BOTTOM_FRONT_CENTER: Int = 0x800000
        const val CHANNEL_OUT_BOTTOM_FRONT_RIGHT: Int = 0x1000000
        const val CHANNEL_OUT_LOW_FREQUENCY_2: Int = 0x2000000
        const val CHANNEL_OUT_FRONT_WIDE_LEFT: Int = 0x4000000
        const val CHANNEL_OUT_FRONT_WIDE_RIGHT: Int = 0x8000000
        const val CHANNEL_OUT_MONO: Int = CHANNEL_OUT_FRONT_LEFT
        const val CHANNEL_OUT_STEREO: Int = CHANNEL_OUT_FRONT_LEFT or CHANNEL_OUT_FRONT_RIGHT
        const val CHANNEL_OUT_QUAD: Int = CHANNEL_OUT_STEREO or CHANNEL_OUT_BACK_LEFT or CHANNEL_OUT_BACK_RIGHT
        const val CHANNEL_OUT_SURROUND: Int = CHANNEL_OUT_STEREO or CHANNEL_OUT_FRONT_CENTER or CHANNEL_OUT_BACK_CENTER
        const val CHANNEL_OUT_5POINT1: Int = CHANNEL_OUT_QUAD or CHANNEL_OUT_FRONT_CENTER or CHANNEL_OUT_LOW_FREQUENCY
        const val CHANNEL_OUT_6POINT1: Int = CHANNEL_OUT_5POINT1 or CHANNEL_OUT_BACK_CENTER
        const val CHANNEL_OUT_7POINT1_SURROUND: Int = CHANNEL_OUT_5POINT1 or CHANNEL_OUT_SIDE_LEFT or CHANNEL_OUT_SIDE_RIGHT
        const val CHANNEL_OUT_5POINT1POINT2: Int = CHANNEL_OUT_5POINT1 or CHANNEL_OUT_TOP_SIDE_LEFT or CHANNEL_OUT_TOP_SIDE_RIGHT
        const val CHANNEL_OUT_5POINT1POINT4: Int = CHANNEL_OUT_5POINT1 or CHANNEL_OUT_TOP_FRONT_LEFT or CHANNEL_OUT_TOP_FRONT_RIGHT or
            CHANNEL_OUT_TOP_BACK_LEFT or CHANNEL_OUT_TOP_BACK_RIGHT
        const val CHANNEL_OUT_7POINT1POINT2: Int = CHANNEL_OUT_7POINT1_SURROUND or CHANNEL_OUT_TOP_SIDE_LEFT or CHANNEL_OUT_TOP_SIDE_RIGHT
        const val CHANNEL_OUT_7POINT1POINT4: Int = CHANNEL_OUT_7POINT1_SURROUND or CHANNEL_OUT_TOP_FRONT_LEFT or CHANNEL_OUT_TOP_FRONT_RIGHT or
            CHANNEL_OUT_TOP_BACK_LEFT or CHANNEL_OUT_TOP_BACK_RIGHT
        const val CHANNEL_OUT_9POINT1POINT4: Int = CHANNEL_OUT_7POINT1POINT4 or CHANNEL_OUT_FRONT_WIDE_LEFT or CHANNEL_OUT_FRONT_WIDE_RIGHT
        const val CHANNEL_OUT_9POINT1POINT6: Int = CHANNEL_OUT_9POINT1POINT4 or CHANNEL_OUT_TOP_SIDE_LEFT or CHANNEL_OUT_TOP_SIDE_RIGHT
        const val CHANNEL_IN_MONO: Int = 0x10
        const val CHANNEL_IN_STEREO: Int = 0xC

        fun getBytesPerSample(audioFormat: Int): Int = when (audioFormat) {
            ENCODING_PCM_8BIT -> 1
            ENCODING_PCM_16BIT, ENCODING_DEFAULT -> 2
            ENCODING_PCM_24BIT_PACKED -> 3
            ENCODING_PCM_FLOAT, ENCODING_PCM_32BIT -> 4
            else -> throw IllegalArgumentException("Bad audio format $audioFormat")
        }
    }
}
