package androidx.media3.exoplayer.dash

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/** A song behind a DASH manifest, which the decoding side reads. */
class DashMediaSource private constructor(item: MediaItem, dataSourceFactory: DataSource.Factory) :
    ProgressiveMediaSource(item, dataSourceFactory, null, MimeTypes.APPLICATION_MPD) {

    class Factory(private val dataSourceFactory: DataSource.Factory) : MediaSource.Factory {
        override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): Factory = this
        override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): Factory = this
        override fun getSupportedTypes(): IntArray = intArrayOf(C.CONTENT_TYPE_DASH)
        override fun createMediaSource(mediaItem: MediaItem): DashMediaSource {
            checkNotNull(mediaItem.localConfiguration)
            return DashMediaSource(mediaItem, dataSourceFactory)
        }
    }
}
