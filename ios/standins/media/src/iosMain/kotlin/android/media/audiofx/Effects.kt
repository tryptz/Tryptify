/*
 * Android's own effects, on its mixer or on another app's sound. iOS has no
 * such door (docs/ios-port.md): making one fails as it does on an Android
 * device without them, which the app takes for "not available".
 */
package android.media.audiofx

private fun none(what: String): Nothing = throw UnsupportedOperationException("$what: iOS lets no app work on the phone's sound")

abstract class AudioEffect internal constructor() {
    open val enabled: Boolean get() = false
    fun setEnabled(@Suppress("UNUSED_PARAMETER") enabled: Boolean): Int = ERROR
    fun release() {}

    companion object {
        const val SUCCESS: Int = 0
        const val ERROR: Int = -1
    }
}

class Equalizer(@Suppress("UNUSED_PARAMETER") priority: Int, @Suppress("UNUSED_PARAMETER") audioSession: Int) : AudioEffect() {
    init { none("Equalizer") }

    override var enabled: Boolean = false
    val numberOfBands: Short get() = 0
    val bandLevelRange: ShortArray get() = shortArrayOf(0, 0)
    val numberOfPresets: Short get() = 0
    fun getCenterFreq(@Suppress("UNUSED_PARAMETER") band: Short): Int = 0
    fun getBand(@Suppress("UNUSED_PARAMETER") frequency: Int): Short = -1
    fun getBandLevel(@Suppress("UNUSED_PARAMETER") band: Short): Short = 0
    fun setBandLevel(@Suppress("UNUSED_PARAMETER") band: Short, @Suppress("UNUSED_PARAMETER") level: Short) {}
}

class DynamicsProcessing(
    @Suppress("UNUSED_PARAMETER") priority: Int,
    @Suppress("UNUSED_PARAMETER") audioSession: Int,
    @Suppress("UNUSED_PARAMETER") cfg: Config?,
) : AudioEffect() {
    init { none("DynamicsProcessing") }

    fun getPreEqByChannelIndex(@Suppress("UNUSED_PARAMETER") channelIndex: Int): Eq = none("DynamicsProcessing")
    fun setPreEqByChannelIndex(@Suppress("UNUSED_PARAMETER") channelIndex: Int, @Suppress("UNUSED_PARAMETER") preEq: Eq) {}
    fun getLimiterByChannelIndex(@Suppress("UNUSED_PARAMETER") channelIndex: Int): Limiter = none("DynamicsProcessing")
    fun setLimiterByChannelIndex(@Suppress("UNUSED_PARAMETER") channelIndex: Int, @Suppress("UNUSED_PARAMETER") limiter: Limiter) {}

    class EqBand(var isEnabled: Boolean, var cutoffFrequency: Float, var gain: Float)

    class Eq(@Suppress("UNUSED_PARAMETER") inUse: Boolean, var isEnabled: Boolean, val bandCount: Int) {
        private val bands = Array(bandCount) { EqBand(true, 0f, 0f) }
        fun getBand(band: Int): EqBand = bands[band]
        fun setBand(band: Int, bandEq: EqBand) { bands[band] = bandEq }
    }

    class Limiter(
        @Suppress("UNUSED_PARAMETER") inUse: Boolean,
        var isEnabled: Boolean,
        var linkGroup: Int,
        var attackTime: Float,
        var releaseTime: Float,
        var ratio: Float,
        var threshold: Float,
        var postGain: Float,
    )

    class Config private constructor() {
        class Builder(
            @Suppress("UNUSED_PARAMETER") variant: Int,
            @Suppress("UNUSED_PARAMETER") channelCount: Int,
            @Suppress("UNUSED_PARAMETER") preEqInUse: Boolean,
            @Suppress("UNUSED_PARAMETER") preEqBandCount: Int,
            @Suppress("UNUSED_PARAMETER") mbcInUse: Boolean,
            @Suppress("UNUSED_PARAMETER") mbcBandCount: Int,
            @Suppress("UNUSED_PARAMETER") postEqInUse: Boolean,
            @Suppress("UNUSED_PARAMETER") postEqBandCount: Int,
            @Suppress("UNUSED_PARAMETER") limiterInUse: Boolean,
        ) {
            fun build(): Config = Config()
        }
    }

    companion object {
        const val VARIANT_FAVOR_FREQUENCY_RESOLUTION: Int = 0
        const val VARIANT_FAVOR_TIME_RESOLUTION: Int = 1
    }
}
