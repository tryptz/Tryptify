package androidx.media3.common.util

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import kotlin.math.roundToLong

/** Marks what Media3 does not promise to keep. Checked by the Android build; here it only has to exist. */
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.CONSTRUCTOR, AnnotationTarget.PROPERTY,
    AnnotationTarget.FIELD, AnnotationTarget.ANNOTATION_CLASS, AnnotationTarget.TYPEALIAS,
    AnnotationTarget.PROPERTY_GETTER, AnnotationTarget.PROPERTY_SETTER, AnnotationTarget.LOCAL_VARIABLE,
    AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FILE,
)
annotation class UnstableApi

object Util {
    val EMPTY_BYTE_ARRAY: ByteArray = ByteArray(0)

    fun usToMs(timeUs: Long): Long = C.usToMs(timeUs)
    fun msToUs(timeMs: Long): Long = C.msToUs(timeMs)

    fun isEncodingLinearPcm(encoding: Int): Boolean =
        encoding == C.ENCODING_PCM_8BIT || encoding == C.ENCODING_PCM_16BIT ||
            encoding == C.ENCODING_PCM_16BIT_BIG_ENDIAN || isEncodingHighResolutionPcm(encoding)

    fun isEncodingHighResolutionPcm(encoding: Int): Boolean = when (encoding) {
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN, C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN,
        C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_FLOAT_BIG_ENDIAN, C.ENCODING_PCM_DOUBLE, C.ENCODING_PCM_DOUBLE_BIG_ENDIAN,
        -> true
        else -> false
    }

    fun getByteDepth(pcmEncoding: Int): Int = when (pcmEncoding) {
        C.ENCODING_PCM_8BIT -> 1
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 2
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_FLOAT_BIG_ENDIAN -> 4
        C.ENCODING_PCM_DOUBLE, C.ENCODING_PCM_DOUBLE_BIG_ENDIAN -> 8
        else -> throw IllegalArgumentException()
    }

    fun getPcmFrameSize(pcmEncoding: Int, channelCount: Int): Int = getByteDepth(pcmEncoding) * channelCount

    fun getPcmEncoding(bitDepth: Int): Int = when (bitDepth) {
        8 -> C.ENCODING_PCM_8BIT
        16 -> C.ENCODING_PCM_16BIT
        24 -> C.ENCODING_PCM_24BIT
        32 -> C.ENCODING_PCM_32BIT
        else -> C.ENCODING_INVALID
    }

    fun getAudioTrackChannelConfig(format: Format): Int =
        if (format.channelMask != Format.NO_VALUE) format.channelMask else getAudioTrackChannelConfig(format.channelCount)

    /** android.media.AudioFormat's CHANNEL_OUT masks, by number. 0 is CHANNEL_INVALID. */
    fun getAudioTrackChannelConfig(channelCount: Int): Int = when (channelCount) {
        1 -> 0x4
        2 -> 0xC
        3 -> 0xC or 0x10
        4 -> 0xCC
        5 -> 0xCC or 0x10
        6 -> 0xFC
        7 -> 0xFC or 0x400
        8 -> 0x18FC
        10 -> 0xFC or 0xB4000
        12 -> 0x18FC or 0xB4000
        13 -> 0x4 or 0x10 or 0x8 or 0x800 or 0x1000 or 0x4000 or 0x8000 or 0x10000 or 0x20000 or 0x80000 or
            0x400000 or 0x800000 or 0x1000000
        14 -> 0x18FC or 0xB4000 or 0x4000000 or 0x8000000
        16 -> 0x18FC or 0xB4000 or 0x4000000 or 0x8000000 or 0x100000 or 0x200000
        24 -> 0x18FC or 0xB4000 or 0x100 or 0x200 or 0x400 or 0x2000 or 0x8000 or 0x40000 or 0x100000 or 0x200000 or
            0x400000 or 0x1000000 or 0x800000 or 0x2000000
        else -> 0
    }

    fun getMediaDurationForPlayoutDuration(playoutDuration: Long, speed: Float): Long =
        if (speed == 1f) playoutDuration else (playoutDuration.toDouble() * speed).roundToLong()

    fun getPlayoutDurationForMediaDuration(mediaDuration: Long, speed: Float): Long =
        if (speed == 1f) mediaDuration else (mediaDuration.toDouble() / speed).roundToLong()

    fun sampleCountToDurationUs(sampleCount: Long, sampleRate: Int): Long =
        scaleLargeTimestamp(sampleCount, C.MICROS_PER_SECOND, sampleRate.toLong())

    /** Rounded up, as Media3 does. */
    fun durationUsToSampleCount(durationUs: Long, sampleRate: Int): Long {
        val product = durationUs * sampleRate
        val whole = product / C.MICROS_PER_SECOND
        return if (product > 0 && product % C.MICROS_PER_SECOND != 0L) whole + 1 else whole
    }

    /** timestamp * multiplier / divisor, rounded down, without running out of a Long on the way. */
    fun scaleLargeTimestamp(timestamp: Long, multiplier: Long, divisor: Long): Long {
        if (timestamp == 0L || multiplier == 0L) return 0
        if (divisor >= multiplier && divisor % multiplier == 0L) return timestamp / (divisor / multiplier)
        if (divisor < multiplier && multiplier % divisor == 0L) return timestamp * (multiplier / divisor)
        val whole = timestamp / divisor
        val rest = timestamp % divisor
        val high = whole * multiplier
        // rest < divisor, so rest * multiplier only overflows for absurd pairs; those go through a double.
        val low = if (rest == 0L || multiplier <= Long.MAX_VALUE / (if (rest < 0) -rest else rest)) {
            rest * multiplier / divisor
        } else {
            (rest.toDouble() * (multiplier.toDouble() / divisor)).toLong()
        }
        return high + low
    }

    fun ceilDivide(numerator: Int, denominator: Int): Int = (numerator + denominator - 1) / denominator
    fun ceilDivide(numerator: Long, denominator: Long): Long = (numerator + denominator - 1) / denominator
    fun constrainValue(value: Int, min: Int, max: Int): Int = maxOf(min, minOf(value, max))
    fun constrainValue(value: Long, min: Long, max: Long): Long = maxOf(min, minOf(value, max))
    fun constrainValue(value: Float, min: Float, max: Float): Float = maxOf(min, minOf(value, max))

    fun splitCodecs(codecs: String?): Array<String> =
        if (codecs.isNullOrEmpty()) emptyArray() else codecs.trim().split(Regex("(\\s*,\\s*)")).toTypedArray()

    fun toHexString(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    fun getUserAgent(context: android.content.Context, applicationName: String): String =
        "$applicationName/1.0 (iOS) AndroidXMedia3/1.11.1"

    fun shouldShowPlayButton(player: Player?): Boolean =
        player == null || !player.getPlayWhenReady() || player.getPlaybackState() == Player.STATE_IDLE ||
            player.getPlaybackState() == Player.STATE_ENDED ||
            player.getPlaybackSuppressionReason() != Player.PLAYBACK_SUPPRESSION_REASON_NONE

    fun handlePlayPauseButtonAction(player: Player?): Boolean =
        if (shouldShowPlayButton(player)) handlePlayButtonAction(player) else handlePauseButtonAction(player)

    fun handlePlayButtonAction(player: Player?): Boolean {
        if (player == null) return false
        val state = player.getPlaybackState()
        if (state == Player.STATE_IDLE && player.isCommandAvailable(Player.COMMAND_PREPARE)) player.prepare()
        if (state == Player.STATE_ENDED && player.isCommandAvailable(Player.COMMAND_SEEK_TO_DEFAULT_POSITION)) {
            player.seekToDefaultPosition()
        }
        if (!player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) return false
        player.play()
        return true
    }

    fun handlePauseButtonAction(player: Player?): Boolean {
        if (player == null || !player.isCommandAvailable(Player.COMMAND_PLAY_PAUSE)) return false
        player.pause()
        return true
    }
}

object Assertions {
    fun checkArgument(expression: Boolean) = require(expression)
    fun checkArgument(expression: Boolean, errorMessage: Any) = require(expression) { errorMessage }
    fun checkState(expression: Boolean) = check(expression)
    fun checkState(expression: Boolean, errorMessage: Any) = check(expression) { errorMessage }
    fun <T : Any> checkNotNull(reference: T?): T = reference ?: throw NullPointerException()
    fun <T : Any> checkStateNotNull(reference: T?): T = reference ?: throw IllegalStateException()
}

object Log {
    fun d(tag: String, message: String) { android.util.Log.d(tag, message) }
    fun d(tag: String, message: String, throwable: Throwable?) { android.util.Log.d(tag, message, throwable) }
    fun i(tag: String, message: String) { android.util.Log.i(tag, message) }
    fun i(tag: String, message: String, throwable: Throwable?) { android.util.Log.i(tag, message, throwable) }
    fun w(tag: String, message: String) { android.util.Log.w(tag, message) }
    fun w(tag: String, message: String, throwable: Throwable?) { android.util.Log.w(tag, message, throwable) }
    fun e(tag: String, message: String) { android.util.Log.e(tag, message) }
    fun e(tag: String, message: String, throwable: Throwable?) { android.util.Log.e(tag, message, throwable) }
}

interface Clock {
    fun currentTimeMillis(): Long
    fun elapsedRealtime(): Long
    fun uptimeMillis(): Long
    fun nanoTime(): Long

    companion object {
        val DEFAULT: Clock = object : Clock {
            override fun currentTimeMillis(): Long = kotlin.time.Clock.System.now().toEpochMilliseconds()
            override fun elapsedRealtime(): Long = android.os.SystemClock.elapsedRealtime()
            override fun uptimeMillis(): Long = android.os.SystemClock.uptimeMillis()
            override fun nanoTime(): Long = android.os.SystemClock.elapsedRealtimeNanos()
        }
    }
}
