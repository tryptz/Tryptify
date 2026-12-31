package android.media

import android.content.Context
import android.net.Uri
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import tf.tryptify.android.AppContext
import tf.tryptify.media.decode.NativeFormat
import tf.tryptify.media.decode.NativeSession
import tf.tryptify.media.decode.NativeTrack
import tf.tryptify.media.decode.SongReader

/** What is in a song's file, and its sound undecoded. Only the tracks of sound are told of. */
class MediaExtractor {
    /** The file and the track of it a MediaFormat speaks of. */
    internal class Address(val context: Context, val uri: Uri, val track: Int)

    private var reader: SongReader? = null
    private var context: Context? = null
    private var uri: Uri? = null
    private var tracks: List<NativeTrack> = emptyList()
    private var selected = -1

    private var packet: ByteArray? = null
    private var packetTime = -1L
    private var ended = false

    val trackCount: Int get() = tracks.size

    fun setDataSource(path: String) =
        setDataSource(AppContext.current, if (path.startsWith("/")) Uri.fromFile(java.io.File(path)) else Uri.parse(path), null)

    /** Throws IOException for a file that is not there or that nothing here can make out. */
    fun setDataSource(context: Context, uri: Uri, @Suppress("UNUSED_PARAMETER") headers: Map<String, String>?) {
        release()
        val made = SongReader.open(context, uri)
        reader = made
        this.context = context
        this.uri = uri
        tracks = try {
            made.probe()
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Failed to instantiate extractor.", e)
        }
    }

    fun getTrackFormat(index: Int): MediaFormat {
        require(index in tracks.indices)
        val t = tracks[index]
        return MediaFormat.createAudioFormat(t.mimeType, t.sampleRate, t.channels).apply {
            if (t.durationUs > 0) setLong(MediaFormat.KEY_DURATION, t.durationUs)
            if (t.bitrate > 0) setInteger(MediaFormat.KEY_BIT_RATE, t.bitrate)
            if (t.mimeType == MediaFormat.MIMETYPE_AUDIO_RAW) setInteger(MediaFormat.KEY_PCM_ENCODING, t.pcmEncoding)
            address = Address(context!!, uri!!, index)
        }
    }

    fun selectTrack(index: Int) {
        require(index in tracks.indices)
        selected = index
        packet = null
        ended = false
    }

    fun unselectTrack(index: Int) { if (selected == index) selected = -1 }

    private fun current(): ByteArray? {
        if (selected < 0 || ended) return null
        packet?.let { return it }
        val from = reader ?: return null
        val next = try { from.packet() } catch (_: Exception) { null }
        if (next == null) {
            ended = true
            packetTime = -1
            return null
        }
        packetTime = next.second
        packet = next.first
        return next.first
    }

    /** The sample's size, or -1 when there are no more. */
    fun readSampleData(byteBuf: ByteBuffer, offset: Int): Int {
        val bytes = current() ?: return -1
        require(offset + bytes.size <= byteBuf.capacity()) { "a sample of ${bytes.size} bytes and no room for it" }
        byteBuf.clear()
        byteBuf.position(offset)
        byteBuf.put(bytes)
        byteBuf.position(offset)
        byteBuf.limit(offset + bytes.size)
        return bytes.size
    }

    val sampleTime: Long get() = if (current() == null) -1 else packetTime
    val sampleSize: Long get() = current()?.size?.toLong() ?: -1
    val sampleTrackIndex: Int get() = if (current() == null) -1 else selected
    val sampleFlags: Int get() = if (current() == null) -1 else 1

    fun advance(): Boolean {
        packet = null
        return current() != null
    }

    fun release() {
        reader?.close()
        reader = null
        tracks = emptyList()
        packet = null
        selected = -1
    }
}

/**
 * A decoder of the track a [MediaExtractor] gave the format of, asked as
 * Android's is. The sound comes from the app's own reader of the same file
 * (which takes the encoder's padding off, as Android's extractor and decoder
 * do between them), so what is queued says only when to begin and to end.
 */
class MediaCodec private constructor(val name: String, private val mime: String) {
    class BufferInfo {
        var offset: Int = 0
        var size: Int = 0
        var presentationTimeUs: Long = 0
        var flags: Int = 0
        fun set(newOffset: Int, newSize: Int, newTimeUs: Long, newFlags: Int) {
            offset = newOffset
            size = newSize
            presentationTimeUs = newTimeUs
            flags = newFlags
        }
    }

    class CodecException(message: String) : IllegalStateException(message)

    private var reader: SongReader? = null
    private var format: NativeFormat? = null
    private var started = false
    private var fed = 0
    private var held = false
    private var ended = false
    private var position = 0L
    private val input: ByteBuffer by lazy { ByteBuffer.allocateDirect(INPUT_BYTES) }
    private var output: ByteBuffer? = null

    /** What comes out: always float, whatever the source's depth. */
    val outputFormat: MediaFormat
        get() {
            val f = checkNotNull(format) { "not configured" }
            return MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_RAW, f.sampleRate, f.channels).apply {
                setInteger(MediaFormat.KEY_PCM_ENCODING, if (f.float) AudioFormat.ENCODING_PCM_FLOAT else AudioFormat.ENCODING_PCM_16BIT)
            }
        }

    /** [surface] and [crypto] are for pictures and locked files, which nothing here has. */
    fun configure(format: MediaFormat, surface: Any?, crypto: Any?, flags: Int) {
        require(surface == null && crypto == null)
        if (flags and CONFIGURE_FLAG_ENCODE != 0) throw CodecException("no encoder for $mime")
        val address = format.address ?: throw IllegalArgumentException("a format that is not a MediaExtractor's")
        val made = SongReader.open(address.context, address.uri)
        reader = made
        this.format = try {
            made.prepare()
        } catch (e: Exception) {
            throw CodecException("$name cannot decode this: ${e.message}")
        }
        output = ByteBuffer.allocateDirect(OUTPUT_FRAMES * this.format!!.frameBytes).order(ByteOrder.nativeOrder())
    }

    fun start() {
        checkNotNull(format) { "start() before configure()" }
        started = true
    }

    fun dequeueInputBuffer(@Suppress("UNUSED_PARAMETER") timeoutUs: Long): Int {
        check(started)
        return if (ended) INFO_TRY_AGAIN_LATER else 0
    }

    fun getInputBuffer(index: Int): ByteBuffer? = input.takeIf { index == 0 }?.also { it.clear() }

    fun queueInputBuffer(index: Int, @Suppress("UNUSED_PARAMETER") offset: Int, size: Int, @Suppress("UNUSED_PARAMETER") presentationTimeUs: Long, flags: Int) {
        check(started && index == 0)
        if (size > 0 || flags and BUFFER_FLAG_END_OF_STREAM != 0) fed++
    }

    fun dequeueOutputBuffer(info: BufferInfo, @Suppress("UNUSED_PARAMETER") timeoutUs: Long): Int {
        check(started && !held)
        if (fed == 0 || ended) return INFO_TRY_AGAIN_LATER
        val from = checkNotNull(reader)
        val f = format!!
        val out = output!!
        out.clear()
        val frames = try {
            from.read(out, f.frameBytes)
        } catch (e: Exception) {
            throw CodecException("$name stopped: ${e.message}")
        }
        if (frames == NativeSession.FORMAT_CHANGED) {
            format = from.session.format()
            output = ByteBuffer.allocateDirect(OUTPUT_FRAMES * format!!.frameBytes).order(ByteOrder.nativeOrder())
            return INFO_OUTPUT_FORMAT_CHANGED
        }
        ended = frames < 0
        val count = maxOf(0, frames)
        info.set(0, count * f.frameBytes, position * 1_000_000 / f.sampleRate, if (ended) BUFFER_FLAG_END_OF_STREAM else 0)
        position += count
        held = true
        return 0
    }

    fun getOutputBuffer(index: Int): ByteBuffer? = output.takeIf { index == 0 && held }?.also { it.clear() }

    fun releaseOutputBuffer(index: Int, @Suppress("UNUSED_PARAMETER") render: Boolean) {
        check(index == 0 && held)
        held = false
    }

    fun stop() { started = false }

    fun release() {
        started = false
        reader?.close()
        reader = null
    }

    companion object {
        const val BUFFER_FLAG_KEY_FRAME: Int = 1
        const val BUFFER_FLAG_CODEC_CONFIG: Int = 2
        const val BUFFER_FLAG_END_OF_STREAM: Int = 4
        const val CONFIGURE_FLAG_ENCODE: Int = 1
        const val INFO_TRY_AGAIN_LATER: Int = -1
        const val INFO_OUTPUT_FORMAT_CHANGED: Int = -2
        const val INFO_OUTPUT_BUFFERS_CHANGED: Int = -3
        private const val OUTPUT_FRAMES = 4096

        /** A packet is never larger: raw sound comes 4096 frames at a time. */
        private const val INPUT_BYTES = 4 * 1024 * 1024

        fun createDecoderByType(type: String): MediaCodec {
            require(type.startsWith("audio/")) { "no decoder for $type" }
            return MediaCodec("tryptify.${type.substringAfter('/')}.decoder", type)
        }
    }
}

/** The system's codecs, of which an app here is given none by name. */
class MediaCodecList(@Suppress("UNUSED_PARAMETER") kind: Int) {
    val codecInfos: Array<MediaCodecInfo> get() = emptyArray()

    companion object {
        const val REGULAR_CODECS: Int = 0
        const val ALL_CODECS: Int = 1
    }
}

class MediaCodecInfo internal constructor(val name: String, val isEncoder: Boolean, val supportedTypes: Array<String>)
