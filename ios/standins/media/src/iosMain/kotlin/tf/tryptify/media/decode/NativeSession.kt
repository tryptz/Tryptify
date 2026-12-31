package tf.tryptify.media.decode

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import java.nio.ByteBuffer
import tf.tryptify.jvm.Jni

/** A track as the C++ reader describes it (describe() in ios/native/audio/decode_jni.cpp). */
internal class NativeTrack(numbers: LongArray) {
    val codec: Int = numbers[0].toInt()
    val sampleRate: Int = numbers[1].toInt()
    val channels: Int = numbers[2].toInt()
    val bits: Int = numbers[3].toInt()
    val float: Boolean = numbers[4] != 0L
    val bitrate: Int = numbers[5].toInt()
    val joc: Boolean = numbers[6] != 0L
    /** -1 when the file does not say. */
    val durationUs: Long = numbers[7]

    val mimeType: String
        get() = when (codec) {
            PCM -> MimeTypes.AUDIO_RAW
            FLAC -> MimeTypes.AUDIO_FLAC
            MP3 -> MimeTypes.AUDIO_MPEG
            AAC -> MimeTypes.AUDIO_AAC
            ALAC -> MimeTypes.AUDIO_ALAC
            VORBIS -> MimeTypes.AUDIO_VORBIS
            OPUS -> MimeTypes.AUDIO_OPUS
            AC3 -> MimeTypes.AUDIO_AC3
            EAC3 -> if (joc) MimeTypes.AUDIO_E_AC3_JOC else MimeTypes.AUDIO_E_AC3
            else -> MimeTypes.AUDIO_UNKNOWN
        }

    /** The file's own depth, or Format.NO_VALUE for a lossy codec. */
    val pcmEncoding: Int
        get() = when {
            codec != PCM && codec != FLAC && codec != ALAC -> Format.NO_VALUE
            float -> C.ENCODING_PCM_FLOAT
            bits <= 0 -> Format.NO_VALUE
            bits <= 8 -> C.ENCODING_PCM_8BIT
            bits <= 16 -> C.ENCODING_PCM_16BIT
            bits <= 24 -> C.ENCODING_PCM_24BIT
            else -> C.ENCODING_PCM_32BIT
        }

    companion object {
        const val PCM = 1
        const val FLAC = 2
        const val MP3 = 3
        const val AAC = 4
        const val ALAC = 5
        const val VORBIS = 6
        const val OPUS = 7
        const val AC3 = 8
        const val EAC3 = 9
    }
}

/** What comes out of a [NativeSession]. */
internal class NativeFormat(numbers: LongArray, val codecs: String, val decoder: String) {
    val track = NativeTrack(numbers)
    val sampleRate: Int = numbers[9].toInt()
    val channels: Int = numbers[10].toInt()
    val float: Boolean = numbers[11] != 0L
    val seekable: Boolean = numbers[12] != 0L
    val durationUs: Long = numbers[13]
    val frameBytes: Int get() = channels * if (float) 4 else 2
}

/**
 * The C++ reader of one song (ios/native/audio/session.h): bytes go in at one
 * end, on the loader's thread, and sound comes out at the other, on the
 * player's. It opens nothing itself; [plan] says what it lacks.
 */
internal class NativeSession(local: Boolean, segmented: Boolean) {
    private val handle = Jni.callLong("Java_tf_tryptify_media_decode_NativeSession_nativeCreate", arrayOf<Any?>(local, segmented))
    private val time = LongArray(1)

    // ---- the loader's
    fun source(length: Long, seekable: Boolean, icyInterval: Int) =
        Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeSource", arrayOf<Any?>(handle, length, seekable, icyInterval))
    fun feed(data: ByteArray, size: Int) =
        Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeFeed", arrayOf<Any?>(handle, data, size))
    fun endOfInput() = Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeEndOfInput", arrayOf<Any?>(handle))
    fun plan(targetBytes: Long, maxUs: Long): Long =
        Jni.callLong("Java_tf_tryptify_media_decode_NativeSession_nativePlan", arrayOf<Any?>(handle, targetBytes, maxUs))
    fun segments(targetUs: Long, baseUs: Long, absolute: Boolean) =
        Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeSegments", arrayOf<Any?>(handle, targetUs, baseUs, absolute))
    fun rejoin() = Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeRejoin", arrayOf<Any?>(handle))

    // ---- the player's
    fun wantEncoded(on: Boolean) = Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeWantEncoded", arrayOf<Any?>(handle, on))
    fun prepare(): Int = Jni.callInt("Java_tf_tryptify_media_decode_NativeSession_nativePrepare", arrayOf<Any?>(handle))
    fun read(into: ByteBuffer, offset: Int, size: Int): Int =
        Jni.callInt("Java_tf_tryptify_media_decode_NativeSession_nativeRead", arrayOf<Any?>(handle, into, offset, size))
    fun seek(us: Long): Long = Jni.callLong("Java_tf_tryptify_media_decode_NativeSession_nativeSeek", arrayOf<Any?>(handle, us))
    fun jumps(): Boolean = Jni.callBoolean("Java_tf_tryptify_media_decode_NativeSession_nativeJumps", arrayOf<Any?>(handle))
    fun bufferedUs(): Long = Jni.callLong("Java_tf_tryptify_media_decode_NativeSession_nativeBufferedUs", arrayOf<Any?>(handle))

    fun format(): NativeFormat {
        val numbers = LongArray(14)
        Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeFormat", arrayOf<Any?>(handle, numbers))
        return NativeFormat(
            numbers,
            text(Jni.callByteArray("Java_tf_tryptify_media_decode_NativeSession_nativeCodecs", arrayOf<Any?>(handle))),
            text(Jni.callByteArray("Java_tf_tryptify_media_decode_NativeSession_nativeDecoder", arrayOf<Any?>(handle))),
        )
    }

    fun error(): String = text(Jni.callByteArray("Java_tf_tryptify_media_decode_NativeSession_nativeError", arrayOf<Any?>(handle)))
    fun unsupported(): Boolean = Jni.callBoolean("Java_tf_tryptify_media_decode_NativeSession_nativeUnsupported", arrayOf<Any?>(handle))

    /** Title, artist and station; empty where the stream says nothing. */
    fun tags(): List<String> {
        val all = Jni.callByteArray("Java_tf_tryptify_media_decode_NativeSession_nativeTags", arrayOf<Any?>(handle))
        val out = ArrayList<String>(3)
        var start = 0
        for (i in all.indices) if (all[i] == 0.toByte()) {
            out += text(all.copyOfRange(start, i))
            start = i + 1
        }
        while (out.size < 3) out += ""
        return out
    }

    /** The oldest undecoded unit not taken yet, and its time. */
    inline fun <T> encoded(use: (ByteArray, Long) -> T): T {
        val unit = Jni.callByteArray("Java_tf_tryptify_media_decode_NativeSession_nativeEncoded", arrayOf<Any?>(handle, time))
        return use(unit, time[0])
    }

    // ---- MediaExtractor's
    fun probe(): Int = Jni.callInt("Java_tf_tryptify_media_decode_NativeSession_nativeProbe", arrayOf<Any?>(handle))
    fun tracks(): List<NativeTrack> {
        val count = Jni.callInt("Java_tf_tryptify_media_decode_NativeSession_nativeTrackCount", arrayOf<Any?>(handle))
        return List(count) { i ->
            val numbers = LongArray(9)
            Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeTrack", arrayOf<Any?>(handle, i, numbers))
            NativeTrack(numbers)
        }
    }

    /** The next packet as the file has it, with its time; null when there is none now, and [packetResult] why. */
    fun packet(): Pair<ByteArray, Long>? =
        Jni.callByteArrayOrNull("Java_tf_tryptify_media_decode_NativeSession_nativePacket", arrayOf<Any?>(handle, time))?.let { it to time[0] }
    val packetResult: Int get() = time[0].toInt()

    /** Nobody may use it any more, nor be in a call of it. */
    fun destroy() = Jni.callUnit("Java_tf_tryptify_media_decode_NativeSession_nativeDestroy", arrayOf<Any?>(handle))

    companion object {
        // Session::Result
        const val STARVED = 0
        const val END = -1
        const val FORMAT_CHANGED = -2
        const val TAGS = -3
        const val ENCODED = -4
        const val FAILED = -5

        // Session::Plan
        const val WAIT = -1L
        const val READ_ON = -2L

        /** Session::kUnknown */
        const val NOT_KNOWN = Long.MIN_VALUE + 1

        /** Names in radio streams are UTF-8 or, from old servers, Latin-1. */
        internal fun text(bytes: ByteArray): String =
            try {
                bytes.decodeToString(throwOnInvalidSequence = true)
            } catch (_: CharacterCodingException) {
                bytes.map { (it.toInt() and 0xFF).toChar() }.toCharArray().concatToString()
            }
    }
}
