package tf.tryptify.media.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.datasource.DataSource
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.extractor.ExtractorsFactory
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import tf.tryptify.media.PcmFormat
import tf.tryptify.media.PcmRequest
import tf.tryptify.media.PcmSource
import kotlin.concurrent.Volatile

/**
 * An open song as Media3's sources see one. The player takes decoded sound
 * straight from [source]; the sample stream here carries the undecoded pieces
 * of an E-AC-3 song to whoever wrapped it (the app's Atmos tap), at the moment
 * they go to the decoder.
 */
internal class PcmMediaPeriod(
    private val uri: String,
    private val mimeType: String?,
    private val dataSourceFactory: DataSource.Factory?,
    private val extractorsFactory: ExtractorsFactory?,
    private val allocator: Allocator,
) : MediaPeriod, PcmSource.Listener {

    val source: PcmSource = Parts.pcmSource()

    @Volatile private var cancelled = false
    private var groups = TrackGroupArray.EMPTY
    private var failure: Exception? = null

    /** Told of names found in the stream. Set before [prepare]. */
    var onTags: ((title: String?, artist: String?, station: String?) -> Unit)? = null

    /** How the source says itself what it is, for the analytics and the taps. */
    val streamFormat: Format get() = formatOf(source.format)

    private val stream = EncodedStream()
    private var tapped: SampleStream? = null
    private var early: ArrayList<Pair<ByteArray, Long>>? = ArrayList()
    private val holder = FormatHolder()
    private val packet = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_DIRECT)

    /** Opens it, and tries again as Media3 does when the network is what failed. Blocks. */
    override fun prepare(callback: MediaPeriod.Callback, positionUs: Long) {
        source.listener = this
        val policy = DefaultLoadErrorHandlingPolicy()
        val request = PcmRequest(
            uri = uri,
            dataSourceFactory = dataSourceFactory,
            extractorsFactory = extractorsFactory,
            mimeType = mimeType,
            targetBufferBytes = allocator.targetBufferBytes,
            maxBufferUs = allocator.maxBufferUs,
        )
        var errors = 0
        while (true) {
            try {
                if (cancelled) throw InterruptedIOException("cancelled")
                source.open(request)
                break
            } catch (e: Exception) {
                errors++
                val delayMs = policy.getRetryDelayMsFor(e, errors)
                if (cancelled || delayMs == C.TIME_UNSET || errors > policy.getMinimumLoadableRetryCount(C.DATA_TYPE_MEDIA)) {
                    failure = e
                    return
                }
                rest(delayMs)
            }
        }
        groups = TrackGroupArray(TrackGroup(streamFormat))
        callback.onPrepared(this)
    }

    private fun rest(delayMs: Long) {
        val until = SystemClock.elapsedRealtime() + delayMs
        while (!cancelled && SystemClock.elapsedRealtime() < until) SystemClock.sleep(50)
    }

    override fun maybeThrowPrepareError() {
        failure?.let { throw it }
    }

    override fun getTrackGroups(): TrackGroupArray = groups

    override fun selectTracks(
        selections: Array<out ExoTrackSelection?>,
        mayRetainStreamFlags: BooleanArray,
        streams: Array<SampleStream?>,
        streamResetFlags: BooleanArray,
        positionUs: Long,
    ): Long {
        for (i in streams.indices) {
            if (selections[i] == null) {
                streams[i] = null
            } else if (streams[i] == null || !mayRetainStreamFlags[i]) {
                streams[i] = stream
                streamResetFlags[i] = true
            }
        }
        return if (positionUs > 0) source.seekTo(positionUs) else 0
    }

    /** [outer] is the stream after the wrappers had their say. It only gets samples when they put something round it. */
    fun attach(outer: SampleStream?) {
        tapped = outer?.takeIf { it !== stream }
        val waiting = early
        early = null
        if (tapped != null) waiting?.forEach { (bytes, timeUs) -> deliver(ByteBuffer.wrap(bytes), timeUs) }
    }

    override fun seekToUs(positionUs: Long): Long = source.seekTo(positionUs)
    override fun getAdjustedSeekPositionUs(positionUs: Long, seekParameters: SeekParameters): Long = positionUs
    override fun discardBuffer(positionUs: Long, toKeyframe: Boolean) {}
    override fun readDiscontinuity(): Long = C.TIME_UNSET
    override fun getBufferedPositionUs(): Long = source.bufferedPositionUs
    override fun getNextLoadPositionUs(): Long = source.bufferedPositionUs

    /** The source loads ahead by itself. */
    override fun continueLoading(loadingInfo: LoadingInfo): Boolean = false
    override fun isLoading(): Boolean = source.bufferedPositionUs != C.TIME_END_OF_SOURCE
    override fun reevaluateBuffer(positionUs: Long) {}

    fun cancel() {
        cancelled = true
        source.cancel()
    }

    fun release() {
        cancelled = true
        source.listener = null
        source.close()
    }

    override fun onTags(title: String?, artist: String?, station: String?) {
        onTags?.invoke(title, artist, station)
    }

    override fun onEncodedSample(data: ByteBuffer, timeUs: Long) {
        val waiting = early
        if (waiting != null) {
            // Decoded while opening, before anyone could ask for it.
            if (waiting.size < MAX_EARLY) {
                val bytes = ByteArray(data.remaining())
                data.duplicate().get(bytes)
                waiting += bytes to timeUs
            }
            return
        }
        if (tapped != null) deliver(data, timeUs)
    }

    private fun deliver(data: ByteBuffer, timeUs: Long) {
        val outer = tapped ?: return
        stream.pending = data
        stream.pendingTimeUs = timeUs
        packet.clear()
        outer.readData(holder, packet, 0)
        stream.pending = null
    }

    private class EncodedStream : SampleStream {
        var pending: ByteBuffer? = null
        var pendingTimeUs = 0L

        override fun isReady(): Boolean = pending != null
        override fun maybeThrowError() {}
        override fun skipData(positionUs: Long): Int = 0

        override fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int {
            val data = pending ?: return C.RESULT_NOTHING_READ
            buffer.timeUs = pendingTimeUs
            buffer.addFlag(C.BUFFER_FLAG_KEY_FRAME)
            if (readFlags and SampleStream.FLAG_OMIT_SAMPLE_DATA == 0) {
                buffer.ensureSpaceForWrite(data.remaining())
                buffer.data!!.put(data.duplicate())
            }
            if (readFlags and SampleStream.FLAG_PEEK == 0) pending = null
            return C.RESULT_BUFFER_READ
        }
    }

    companion object {
        private const val MAX_EARLY = 256

        fun formatOf(pcm: PcmFormat): Format = Format.Builder()
            .setId("1")
            .setSampleMimeType(pcm.sampleMimeType ?: MimeTypes.AUDIO_UNKNOWN)
            .setCodecs(pcm.codecs)
            .setAverageBitrate(pcm.bitrate)
            .setSampleRate(pcm.sampleRate)
            .setChannelCount(pcm.channelCount)
            .setPcmEncoding(pcm.sourcePcmEncoding)
            .build()
    }
}
