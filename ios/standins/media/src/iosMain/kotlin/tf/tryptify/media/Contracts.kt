/*
 * Where the player (androidx.media3, tf.tryptify.media.player) and what is
 * under it (tf.tryptify.media.decode, tf.tryptify.media.output) meet.
 *
 * The player owns a playback thread. It pulls PCM from a PcmSource, runs it
 * through the app's processors and writes it to an AudioOutput. The two
 * objects the player looks for, made by the decoding side:
 *
 *   tf.tryptify.media.decode.PcmSources : PcmSourceFactory
 *   tf.tryptify.media.output.AudioOutputs : AudioOutputFactory
 *
 * Also agreed, so that neither side guesses:
 *
 *   - Audio focus is android.media.AudioManager's (the decoding side): a stack
 *     inside the app, as on the phone, plus AVAudioSession's interruptions,
 *     which reach the holder as AUDIOFOCUS_LOSS_TRANSIENT, then GAIN (or LOSS
 *     when iOS says not to resume), on the main thread. The player asks for it
 *     with AudioFocusRequest like any other caller. AudioManager activates the
 *     session (category playback) when focus is granted.
 *   - The category itself is set in one place, tf.tryptify.media.player.AudioSession
 *     (the player side): AudioSession.activate() before an output starts, by
 *     whoever starts one. Calling it again costs nothing.
 *   - Becoming noisy (the headphones went) is the player side's.
 *   - MediaCodec, MediaExtractor, AudioTrack, AudioDeviceInfo and the rest of
 *     android.media, androidx.media3.datasource and .extractor: decoding side.
 *     The rest of androidx.media3, .decoder and .transformer included, and
 *     NextLib's factories: player side.
 */
package tf.tryptify.media

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.datasource.DataSource
import androidx.media3.extractor.ExtractorsFactory
import java.nio.ByteBuffer

/** What is asked for: one song, or one radio stream. */
class PcmRequest(
    /** http(s), file, content, data, asset, or a scheme of the app's own (its DataSource opens those). */
    val uri: String,
    /** Extra request headers. Those the app sets through its DataSource are not here. */
    val headers: Map<String, String> = emptyMap(),
    /** The app's way to the bytes. Null: the plain one. */
    val dataSourceFactory: DataSource.Factory? = null,
    /** The app's extractors, for a source that reads containers itself. */
    val extractorsFactory: ExtractorsFactory? = null,
    /** MediaItem.localConfiguration.mimeType, or MimeTypes.APPLICATION_MPD for a DASH manifest. */
    val mimeType: String? = null,
    /** Bytes of undecoded sound to hold ahead (the app's DefaultLoadControl). */
    val targetBufferBytes: Int = 16 * 1024 * 1024,
    /** Sound to hold ahead at most, in media time. */
    val maxBufferUs: Long = 50_000_000L,
)

/** What a PcmSource plays, once open. */
class PcmFormat(
    val sampleRate: Int,
    val channelCount: Int,
    /** What read() writes: C.ENCODING_PCM_16BIT, _24BIT, _32BIT or _FLOAT, little endian, interleaved, Android's channel order. */
    val encoding: Int,
    /** C.TIME_UNSET when not known (radio). */
    val durationUs: Long = C.TIME_UNSET,
    /** The codec before decoding, such as MimeTypes.AUDIO_FLAC. Drives the stream chip and the Atmos tap. */
    val sampleMimeType: String? = null,
    /** RFC 6381 codecs string when known ("ec-3", "mp4a.40.2"). */
    val codecs: String? = null,
    /** The file's own depth as a C.ENCODING_PCM_* value (lossless and PCM), or Format.NO_VALUE. */
    val sourcePcmEncoding: Int = Format.NO_VALUE,
    /** Bits a second, or Format.NO_VALUE. */
    val bitrate: Int = Format.NO_VALUE,
    /** What decodes it, as shown under the hood ("ffmpegLib", "AudioToolbox flac"). */
    val decoderName: String = "",
    val isLive: Boolean = false,
    val isSeekable: Boolean = true,
)

/**
 * One open song. Everything is called from one thread at a time, except
 * [cancel] and [bufferedPositionUs], which may be asked from any.
 */
interface PcmSource {

    /**
     * Told on the thread that calls open or read. Set before [open].
     */
    interface Listener {
        /** Names found in the stream (ICY StreamTitle, chained Ogg). Null: not said. */
        fun onTags(title: String?, artist: String?, station: String?) {}

        /**
         * One undecoded access unit, as it is handed to the decoder, with its
         * presentation time. Only asked for E-AC-3: the Atmos objects are in
         * it and the decoder drops them. Its data is only good during the call.
         */
        fun onEncodedSample(data: ByteBuffer, timeUs: Long) {}
    }

    var listener: Listener?

    /**
     * Opens and reads as far as the format. Blocks: the player calls it on a
     * loading thread. Throws what the DataSource threw
     * (HttpDataSource.InvalidResponseCodeException and the like, unwrapped),
     * a ParserException for a file it cannot make out, or a
     * [PcmDecodeException]. From here on the source loads ahead by itself.
     */
    fun open(request: PcmRequest): PcmFormat

    /** The format in force; changes with [READ_FORMAT_CHANGED]. Its duration may be learnt late. */
    val format: PcmFormat

    /**
     * Fills [into] from its position and moves it on, in whole frames, native
     * byte order. The frames written, 0 when starved (never blocks for the
     * network), [READ_END] at the end, or [READ_FORMAT_CHANGED] when the next
     * frame has another format. Encoder delay and padding are already gone,
     * so two songs in a row join without a gap.
     */
    fun read(into: ByteBuffer): Int

    /** The time of the next frame read() gives after this. Exact to the frame. */
    fun seekTo(positionUs: Long): Long

    /** How far the sound is loaded, in media time. C.TIME_END_OF_SOURCE when all of it is. */
    val bufferedPositionUs: Long

    /** Ends a blocked open, read or seekTo with an InterruptedIOException. Any thread. */
    fun cancel()

    /** Lets everything go. Not usable again. */
    fun close()

    companion object {
        const val READ_END = -1
        const val READ_FORMAT_CHANGED = -2
    }
}

/** A file that opened but cannot be decoded. [unsupported]: no decoder for it at all. */
class PcmDecodeException(message: String, cause: Throwable? = null, val unsupported: Boolean = false) :
    Exception(message, cause)

interface PcmSourceFactory {
    fun create(): PcmSource
}

/**
 * The phone's output for one player. AudioTrack's manners: write takes what
 * fits, and the sound plays from a ring the C++ render callback reads.
 * Everything is called from the playback thread, but [volume], which may be
 * set from any. Never wait for the main thread in here: the main thread waits
 * for the playback thread while a player is released.
 */
interface AudioOutput {
    /**
     * [encoding] is C.ENCODING_PCM_16BIT or _FLOAT. Opens stopped, for a
     * stream of any width (iOS folds down what the route cannot carry).
     * [bufferFrames] is how much [write] should hold before it refuses.
     * Throws IllegalStateException when iOS gives no output.
     */
    fun open(sampleRate: Int, channelCount: Int, encoding: Int, bufferFrames: Int)

    /** Takes what fits and moves the buffer on. True when nothing is left in it. */
    fun write(buffer: ByteBuffer): Boolean

    fun play()

    /** Stops where it is and keeps what it holds. */
    fun pause()

    /** Throws away what it holds; [playedFrames] starts at 0 again. Legal while playing or paused. */
    fun flush()

    /** No more is coming for now: what is held plays out, and running dry after it is not an underrun. A later write goes on. */
    fun drain()

    /** Frames taken by the hardware since open or flush. */
    val playedFrames: Long

    /** Frames taken by [write] and not yet played. */
    val pendingFrames: Long

    /** From a frame leaving the ring to it being heard (the route's latency). */
    val latencyUs: Long

    /** Times the callback found the ring empty while playing and not drained, since open. */
    val underruns: Int

    /** 0..1, ramped over a few ms so a step does not click. Kept across flush and open. */
    var volume: Float

    fun release()
}

interface AudioOutputFactory {
    fun create(): AudioOutput
}
