package androidx.media3.exoplayer.source

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.ExtractorsFactory
import tf.tryptify.media.player.PcmMediaPeriod

/** A song in one file or stream, whatever its kind: the decoding side finds out. */
open class ProgressiveMediaSource internal constructor(
    private var item: MediaItem,
    private val dataSourceFactory: DataSource.Factory?,
    private val extractorsFactory: ExtractorsFactory?,
    private val mimeType: String?,
) : BaseMediaSource() {

    override fun getMediaItem(): MediaItem = item

    /** New names for the same bytes need no new source. */
    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean {
        val old = item.localConfiguration
        val new = mediaItem.localConfiguration
        return new != null && old != null && new.uri == old.uri && new.customCacheKey == old.customCacheKey &&
            mediaItem.clippingConfiguration == item.clippingConfiguration
    }

    override fun updateMediaItem(mediaItem: MediaItem) {
        item = mediaItem
    }

    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, startPositionUs: Long): MediaPeriod {
        val local = checkNotNull(item.localConfiguration) { "This item has no address to play: ${item.mediaId}" }
        return PcmMediaPeriod(local.uri.toString(), mimeType ?: local.mimeType, dataSourceFactory, extractorsFactory, allocator)
            .also { id.played = it }
    }

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        (mediaPeriod as PcmMediaPeriod).release()
    }

    class Factory(
        private val dataSourceFactory: DataSource.Factory,
        private val extractorsFactory: ExtractorsFactory?,
    ) : MediaSource.Factory {
        constructor(dataSourceFactory: DataSource.Factory) : this(dataSourceFactory, null)

        override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): Factory = this
        override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): Factory = this
        override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun createMediaSource(mediaItem: MediaItem): ProgressiveMediaSource {
            checkNotNull(mediaItem.localConfiguration)
            return ProgressiveMediaSource(mediaItem, dataSourceFactory, extractorsFactory, null)
        }
    }
}

class DefaultMediaSourceFactory(
    private var dataSourceFactory: DataSource.Factory,
    private val extractorsFactory: ExtractorsFactory?,
) : MediaSource.Factory {
    constructor(dataSourceFactory: DataSource.Factory) : this(dataSourceFactory, null)
    constructor(context: Context) : this(DefaultDataSource.Factory(context), null)
    constructor(context: Context, extractorsFactory: ExtractorsFactory) :
        this(DefaultDataSource.Factory(context), extractorsFactory)

    fun setDataSourceFactory(dataSourceFactory: DataSource.Factory): DefaultMediaSourceFactory =
        apply { this.dataSourceFactory = dataSourceFactory }

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): DefaultMediaSourceFactory = this
    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): DefaultMediaSourceFactory = this
    override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_DASH, C.CONTENT_TYPE_HLS, C.CONTENT_TYPE_OTHER)

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val local = checkNotNull(mediaItem.localConfiguration)
        val path = local.uri.path?.lowercase().orEmpty()
        val manifest = when {
            local.mimeType != null -> local.mimeType.takeIf { it == MimeTypes.APPLICATION_MPD || it == MimeTypes.APPLICATION_M3U8 }
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            path.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
            else -> null
        }
        return ProgressiveMediaSource(mediaItem, dataSourceFactory, extractorsFactory, manifest)
    }
}
