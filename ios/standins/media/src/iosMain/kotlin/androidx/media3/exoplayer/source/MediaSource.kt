package androidx.media3.exoplayer.source

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.LoadingInfo
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import tf.tryptify.media.player.PcmMediaPeriod

/** A song before it is played. Media3's own, less what playlists of ads and live windows need. */
interface MediaSource {

    class MediaPeriodId(val periodUid: Any, val windowSequenceNumber: Long) {
        constructor(periodUid: Any) : this(periodUid, C.INDEX_UNSET.toLong())

        val adGroupIndex: Int get() = C.INDEX_UNSET
        val adIndexInAdGroup: Int get() = C.INDEX_UNSET
        val nextAdGroupIndex: Int get() = C.INDEX_UNSET
        fun isAd(): Boolean = false

        /**
         * The period under any the app wraps round it. The player gives this
         * id to be played, the innermost source leaves its period here, and
         * the player takes the decoded sound from that one while the wrappers
         * see the undecoded.
         */
        internal var played: PcmMediaPeriod? = null

        override fun equals(other: Any?): Boolean =
            this === other || other is MediaPeriodId && periodUid == other.periodUid && windowSequenceNumber == other.windowSequenceNumber

        override fun hashCode(): Int = 31 * periodUid.hashCode() + windowSequenceNumber.toInt()
    }

    interface Factory {
        fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): Factory
        fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): Factory
        fun getSupportedTypes(): IntArray
        fun createMediaSource(mediaItem: MediaItem): MediaSource

        val supportedTypes: IntArray get() = getSupportedTypes()
    }

    fun getInitialTimeline(): Timeline? = null
    fun isSingleWindow(): Boolean = true
    fun getMediaItem(): MediaItem
    fun canUpdateMediaItem(mediaItem: MediaItem): Boolean = false
    fun updateMediaItem(mediaItem: MediaItem) {}
    fun createPeriod(id: MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod
    fun releasePeriod(mediaPeriod: MediaPeriod)
}

abstract class BaseMediaSource : MediaSource

abstract class CompositeMediaSource<T> : BaseMediaSource()

/** One source inside another. */
abstract class WrappingMediaSource protected constructor(protected val mediaSource: MediaSource) : CompositeMediaSource<Unit>() {
    override fun getInitialTimeline(): Timeline? = mediaSource.getInitialTimeline()
    override fun isSingleWindow(): Boolean = mediaSource.isSingleWindow()
    override fun getMediaItem(): MediaItem = mediaSource.getMediaItem()
    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean = mediaSource.canUpdateMediaItem(mediaItem)
    override fun updateMediaItem(mediaItem: MediaItem) = mediaSource.updateMediaItem(mediaItem)

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod =
        mediaSource.createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) = mediaSource.releasePeriod(mediaPeriod)
}

interface SequenceableLoader {
    interface Callback<T : SequenceableLoader> {
        fun onContinueLoadingRequested(source: T)
    }

    fun getBufferedPositionUs(): Long
    fun getNextLoadPositionUs(): Long
    fun continueLoading(loadingInfo: LoadingInfo): Boolean
    fun isLoading(): Boolean
    fun reevaluateBuffer(positionUs: Long)

    val bufferedPositionUs: Long get() = getBufferedPositionUs()
    val nextLoadPositionUs: Long get() = getNextLoadPositionUs()
    val isLoading: Boolean get() = isLoading()
}

interface MediaPeriod : SequenceableLoader {
    interface Callback : SequenceableLoader.Callback<MediaPeriod> {
        fun onPrepared(mediaPeriod: MediaPeriod)
    }

    fun prepare(callback: Callback, positionUs: Long)

    /** Throws what stopped the preparation, if anything did. */
    fun maybeThrowPrepareError()
    fun getTrackGroups(): TrackGroupArray
    fun selectTracks(
        selections: Array<out ExoTrackSelection?>,
        mayRetainStreamFlags: BooleanArray,
        streams: Array<SampleStream?>,
        streamResetFlags: BooleanArray,
        positionUs: Long,
    ): Long

    fun discardBuffer(positionUs: Long, toKeyframe: Boolean)
    fun readDiscontinuity(): Long
    fun seekToUs(positionUs: Long): Long
    fun getAdjustedSeekPositionUs(positionUs: Long, seekParameters: SeekParameters): Long

    val trackGroups: TrackGroupArray get() = getTrackGroups()
}

interface SampleStream {
    fun isReady(): Boolean
    fun maybeThrowError()
    fun readData(formatHolder: FormatHolder, buffer: DecoderInputBuffer, readFlags: Int): Int
    fun skipData(positionUs: Long): Int

    companion object {
        const val FLAG_PEEK: Int = 1
        const val FLAG_REQUIRE_FORMAT: Int = 1 shl 1
        const val FLAG_OMIT_SAMPLE_DATA: Int = 1 shl 2
    }
}

class TrackGroupArray(private vararg val trackGroups: TrackGroup) {
    val length: Int = trackGroups.size
    fun get(index: Int): TrackGroup = trackGroups[index]
    fun indexOf(group: TrackGroup): Int = trackGroups.indexOf(group)
    fun isEmpty(): Boolean = length == 0
    override fun equals(other: Any?): Boolean = other is TrackGroupArray && trackGroups.contentEquals(other.trackGroups)
    override fun hashCode(): Int = trackGroups.contentHashCode()

    companion object {
        val EMPTY: TrackGroupArray = TrackGroupArray()
    }
}
