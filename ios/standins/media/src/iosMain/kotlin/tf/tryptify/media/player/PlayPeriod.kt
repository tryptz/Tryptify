package tf.tryptify.media.player

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SampleStream
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.trackselection.FixedTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import java.nio.ByteBuffer
import tf.tryptify.media.PcmFormat
import tf.tryptify.media.PcmSource
import kotlin.concurrent.Volatile
import kotlin.native.concurrent.ObsoleteWorkersApi
import kotlin.native.concurrent.Worker

/**
 * One playing of one song: opened and seeked on a loading thread, read on the
 * playback thread. Its times are the clipped song's, from 0; everything here
 * but [open]'s and [seek]'s work belongs to the playback thread.
 */
@OptIn(ObsoleteWorkersApi::class)
internal class PlayPeriod(
    val uid: Any,
    val sequence: Long,
    private val source: MediaSource,
    clipping: MediaItem.ClippingConfiguration,
    val startUs: Long,
    private val allocator: Allocator,
    /** Runs on the playback thread, unless the period is let go first. */
    private val post: (() -> Unit) -> Unit,
    private val onReady: (PlayPeriod) -> Unit,
    private val onFailed: (PlayPeriod) -> Unit,
    private val onTags: (PlayPeriod, String?, String?, String?) -> Unit,
) {
    enum class State { OPENING, READY, SEEKING, FAILED }

    val id = MediaSource.MediaPeriodId(uid, sequence)
    var state = State.OPENING
        private set
    var error: Throwable? = null
        private set
    var next: PlayPeriod? = null

    /** What to add to a time of this song to have the player's own running time. */
    var offsetUs = 0L

    /** All its sound has been read. */
    var readEnded = false
        private set
    var openedInMs = 0L
        private set
    var hasOpened = false
        private set

    private val clipStartUs = clipping.startPositionUs
    private val clipEndUs = clipping.endPositionUs
    private val loader = Worker.start(name = "TryptifyLoader")
    private var outer: MediaPeriod? = null
    private var pcm: PcmMediaPeriod? = null
    @Volatile private var released = false

    private var anchorUs = startUs
    private var framesRead = 0L
    private var rate = 1
    private var pendingSeekUs = C.TIME_UNSET

    val format: PcmFormat get() = pcm!!.source.format
    val streamFormat get() = pcm!!.streamFormat

    /** The time of the next frame read() gives. */
    val readUs: Long get() = anchorUs + if (framesRead == 0L) 0 else framesRead * 1_000_000L / rate

    val durationUs: Long
        get() {
            if (!hasOpened) return C.TIME_UNSET
            val whole = format.durationUs
            val end = when {
                clipEndUs == C.TIME_END_OF_SOURCE -> whole
                whole == C.TIME_UNSET -> clipEndUs
                else -> minOf(clipEndUs, whole)
            }
            return if (end == C.TIME_UNSET) C.TIME_UNSET else maxOf(0, end - clipStartUs)
        }

    val fullyBuffered: Boolean
        get() = readEnded || hasOpened && pcm!!.source.bufferedPositionUs.let {
            it == C.TIME_END_OF_SOURCE || clipEndUs != C.TIME_END_OF_SOURCE && it != C.TIME_UNSET && it >= clipEndUs
        }

    /** How far it is loaded, in its own time. */
    val bufferedUs: Long
        get() {
            if (!hasOpened) return startUs
            if (fullyBuffered) return durationUs.let { if (it == C.TIME_UNSET) readUs else it }
            val at = pcm!!.source.bufferedPositionUs
            return if (at == C.TIME_UNSET) readUs else maxOf(readUs, at - clipStartUs)
        }

    fun open() {
        val began = nowMs()
        try {
            outer = source.createPeriod(id, allocator, clipStartUs + startUs)
            pcm = checkNotNull(id.played) { "Not a source this player can play: ${source::class.simpleName}" }
        } catch (e: Throwable) {
            post { fail(e) }
            return
        }
        val period = outer!!
        val inner = pcm!!
        inner.onTags = { title, artist, station -> post { onTags(this, title, artist, station) } }
        load {
            period.prepare(
                object : MediaPeriod.Callback {
                    override fun onPrepared(mediaPeriod: MediaPeriod) {}
                    override fun onContinueLoadingRequested(source: MediaPeriod) {}
                },
                clipStartUs + startUs,
            )
            period.maybeThrowPrepareError()
            val groups = period.getTrackGroups()
            val streams = arrayOfNulls<SampleStream>(1)
            val selections = arrayOf<ExoTrackSelection?>(FixedTrackSelection(groups.get(0), 0))
            val at = period.selectTracks(selections, BooleanArray(1), streams, BooleanArray(1), clipStartUs + startUs)
            inner.attach(streams[0])
            post {
                hasOpened = true
                openedInMs = nowMs() - began
                arrived(at)
            }
        }
    }

    /** Goes elsewhere in the song. Nothing can be read until [onReady] says so again. */
    fun seek(positionUs: Long) {
        readEnded = false
        framesRead = 0
        anchorUs = positionUs
        when (state) {
            State.OPENING, State.SEEKING -> pendingSeekUs = positionUs
            State.FAILED -> Unit
            State.READY -> startSeek(positionUs)
        }
    }

    private fun startSeek(positionUs: Long) {
        state = State.SEEKING
        load {
            val at = outer!!.seekToUs(clipStartUs + positionUs)
            post { arrived(at) }
        }
    }

    private fun arrived(sourceUs: Long) {
        if (released) return
        val again = pendingSeekUs
        if (again != C.TIME_UNSET) {
            pendingSeekUs = C.TIME_UNSET
            startSeek(again)
            return
        }
        anchorUs = sourceUs - clipStartUs
        framesRead = 0
        rate = format.sampleRate
        state = State.READY
        onReady(this)
    }

    /** The sound from where it now is, at most what fits. The frames put in [into], or PcmSource's own markers. */
    fun read(into: ByteBuffer, frameSize: Int): Int {
        var limitFrames = into.remaining() / frameSize
        if (clipEndUs != C.TIME_END_OF_SOURCE) {
            val leftUs = clipEndUs - clipStartUs - readUs
            val left = if (leftUs <= 0) 0L else (leftUs * rate + 999_999) / 1_000_000
            if (left <= 0) {
                readEnded = true
                return PcmSource.READ_END
            }
            if (left < limitFrames) limitFrames = left.toInt()
        }
        into.limit(into.position() + limitFrames * frameSize)
        val frames = pcm!!.source.read(into)
        when {
            frames > 0 -> framesRead += frames
            frames == PcmSource.READ_END -> readEnded = true
            frames == PcmSource.READ_FORMAT_CHANGED -> {
                // The rate counts the frames, so a new one starts the count again from here.
                anchorUs = readUs
                framesRead = 0
                rate = format.sampleRate
            }
        }
        return frames
    }

    fun release() {
        if (released) return
        released = true
        val made = outer
        pcm?.cancel()
        loader.executeAfter(0) {
            if (made != null) runCatching { source.releasePeriod(made) }
        }
        loader.requestTermination(true)
    }

    private fun load(work: () -> Unit) {
        loader.executeAfter(0) {
            if (released) return@executeAfter
            try {
                work()
            } catch (e: Throwable) {
                post { fail(e) }
            }
        }
    }

    private fun fail(e: Throwable) {
        if (released) return
        state = State.FAILED
        error = e
        onFailed(this)
    }

    private fun nowMs(): Long = android.os.SystemClock.elapsedRealtime()
}
