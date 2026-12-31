package androidx.media3.common

import android.net.Uri
import android.os.Bundle

/** One song to play, by where it is and what it calls itself. */
class MediaItem private constructor(
    val mediaId: String,
    val clippingConfiguration: ClippingConfiguration,
    val localConfiguration: LocalConfiguration?,
    val liveConfiguration: LiveConfiguration,
    val mediaMetadata: MediaMetadata,
    val requestMetadata: RequestMetadata,
) {
    class LocalConfiguration internal constructor(
        val uri: Uri,
        val mimeType: String?,
        val customCacheKey: String?,
        val tag: Any?,
        val imageDurationMs: Long,
    ) {
        override fun equals(other: Any?): Boolean =
            this === other || other is LocalConfiguration && uri == other.uri && mimeType == other.mimeType &&
                customCacheKey == other.customCacheKey && tag == other.tag && imageDurationMs == other.imageDurationMs

        override fun hashCode(): Int = 31 * uri.hashCode() + mimeType.hashCode()
    }

    class ClippingConfiguration private constructor(
        val startPositionUs: Long,
        val endPositionUs: Long,
        val relativeToLiveWindow: Boolean,
        val relativeToDefaultPosition: Boolean,
        val startsAtKeyFrame: Boolean,
    ) {
        val startPositionMs: Long get() = C.usToMs(startPositionUs)
        val endPositionMs: Long get() = C.usToMs(endPositionUs)

        fun buildUpon(): Builder = Builder(this)

        override fun equals(other: Any?): Boolean =
            this === other || other is ClippingConfiguration && startPositionUs == other.startPositionUs &&
                endPositionUs == other.endPositionUs && relativeToLiveWindow == other.relativeToLiveWindow &&
                relativeToDefaultPosition == other.relativeToDefaultPosition && startsAtKeyFrame == other.startsAtKeyFrame

        override fun hashCode(): Int = 31 * startPositionUs.hashCode() + endPositionUs.hashCode()

        class Builder() {
            private var startPositionUs = 0L
            private var endPositionUs = C.TIME_END_OF_SOURCE
            private var relativeToLiveWindow = false
            private var relativeToDefaultPosition = false
            private var startsAtKeyFrame = false

            internal constructor(from: ClippingConfiguration) : this() {
                startPositionUs = from.startPositionUs
                endPositionUs = from.endPositionUs
                relativeToLiveWindow = from.relativeToLiveWindow
                relativeToDefaultPosition = from.relativeToDefaultPosition
                startsAtKeyFrame = from.startsAtKeyFrame
            }

            fun setStartPositionMs(startPositionMs: Long): Builder = setStartPositionUs(C.msToUs(startPositionMs))
            fun setStartPositionUs(startPositionUs: Long): Builder = apply {
                require(startPositionUs >= 0)
                this.startPositionUs = startPositionUs
            }

            fun setEndPositionMs(endPositionMs: Long): Builder = setEndPositionUs(C.msToUs(endPositionMs))
            fun setEndPositionUs(endPositionUs: Long): Builder = apply {
                require(endPositionUs == C.TIME_END_OF_SOURCE || endPositionUs >= 0)
                this.endPositionUs = endPositionUs
            }

            fun setRelativeToLiveWindow(relative: Boolean): Builder = apply { relativeToLiveWindow = relative }
            fun setRelativeToDefaultPosition(relative: Boolean): Builder = apply { relativeToDefaultPosition = relative }
            fun setStartsAtKeyFrame(startsAtKeyFrame: Boolean): Builder = apply { this.startsAtKeyFrame = startsAtKeyFrame }
            fun build(): ClippingConfiguration = ClippingConfiguration(
                startPositionUs, endPositionUs, relativeToLiveWindow, relativeToDefaultPosition, startsAtKeyFrame,
            )
        }

        companion object {
            val UNSET: ClippingConfiguration = Builder().build()
        }
    }

    class LiveConfiguration(
        val targetOffsetMs: Long,
        val minOffsetMs: Long,
        val maxOffsetMs: Long,
        val minPlaybackSpeed: Float,
        val maxPlaybackSpeed: Float,
    ) {
        override fun equals(other: Any?): Boolean =
            other is LiveConfiguration && targetOffsetMs == other.targetOffsetMs && minOffsetMs == other.minOffsetMs &&
                maxOffsetMs == other.maxOffsetMs && minPlaybackSpeed == other.minPlaybackSpeed &&
                maxPlaybackSpeed == other.maxPlaybackSpeed

        override fun hashCode(): Int = targetOffsetMs.hashCode()

        companion object {
            val UNSET: LiveConfiguration =
                LiveConfiguration(C.TIME_UNSET, C.TIME_UNSET, C.TIME_UNSET, C.RATE_UNSET, C.RATE_UNSET)
        }
    }

    class RequestMetadata private constructor(val mediaUri: Uri?, val searchQuery: String?, val extras: Bundle?) {
        class Builder {
            private var mediaUri: Uri? = null
            private var searchQuery: String? = null
            private var extras: Bundle? = null

            fun setMediaUri(mediaUri: Uri?): Builder = apply { this.mediaUri = mediaUri }
            fun setSearchQuery(searchQuery: String?): Builder = apply { this.searchQuery = searchQuery }
            fun setExtras(extras: Bundle?): Builder = apply { this.extras = extras }
            fun build(): RequestMetadata = RequestMetadata(mediaUri, searchQuery, extras)
        }

        override fun equals(other: Any?): Boolean =
            other is RequestMetadata && mediaUri == other.mediaUri && searchQuery == other.searchQuery &&
                (extras == null) == (other.extras == null)

        override fun hashCode(): Int = 31 * mediaUri.hashCode() + searchQuery.hashCode()

        companion object {
            val EMPTY: RequestMetadata = Builder().build()
        }
    }

    fun buildUpon(): Builder = Builder(this)

    override fun equals(other: Any?): Boolean =
        this === other || other is MediaItem && mediaId == other.mediaId &&
            clippingConfiguration == other.clippingConfiguration && localConfiguration == other.localConfiguration &&
            liveConfiguration == other.liveConfiguration && mediaMetadata == other.mediaMetadata &&
            requestMetadata == other.requestMetadata

    override fun hashCode(): Int =
        (31 * mediaId.hashCode() + localConfiguration.hashCode()) * 31 + mediaMetadata.hashCode()

    class Builder() {
        private var mediaId: String? = null
        private var uri: Uri? = null
        private var mimeType: String? = null
        private var customCacheKey: String? = null
        private var tag: Any? = null
        private var imageDurationMs = C.TIME_UNSET
        private var clipping = ClippingConfiguration.UNSET
        private var live = LiveConfiguration.UNSET
        private var mediaMetadata: MediaMetadata? = null
        private var requestMetadata = RequestMetadata.EMPTY

        internal constructor(from: MediaItem) : this() {
            mediaId = from.mediaId
            from.localConfiguration?.let {
                uri = it.uri
                mimeType = it.mimeType
                customCacheKey = it.customCacheKey
                tag = it.tag
                imageDurationMs = it.imageDurationMs
            }
            clipping = from.clippingConfiguration
            live = from.liveConfiguration
            mediaMetadata = from.mediaMetadata
            requestMetadata = from.requestMetadata
        }

        fun setMediaId(mediaId: String): Builder = apply { this.mediaId = mediaId }
        fun setUri(uri: String?): Builder = setUri(uri?.let { Uri.parse(it) })
        fun setUri(uri: Uri?): Builder = apply { this.uri = uri }
        fun setMimeType(mimeType: String?): Builder = apply { this.mimeType = mimeType }
        fun setCustomCacheKey(customCacheKey: String?): Builder = apply { this.customCacheKey = customCacheKey }
        fun setTag(tag: Any?): Builder = apply { this.tag = tag }
        fun setImageDurationMs(imageDurationMs: Long): Builder = apply { this.imageDurationMs = imageDurationMs }
        fun setClippingConfiguration(clippingConfiguration: ClippingConfiguration): Builder =
            apply { clipping = clippingConfiguration }

        fun setLiveConfiguration(liveConfiguration: LiveConfiguration): Builder = apply { live = liveConfiguration }
        fun setMediaMetadata(mediaMetadata: MediaMetadata): Builder = apply { this.mediaMetadata = mediaMetadata }
        fun setRequestMetadata(requestMetadata: RequestMetadata): Builder = apply { this.requestMetadata = requestMetadata }

        fun build(): MediaItem = MediaItem(
            mediaId ?: DEFAULT_MEDIA_ID,
            clipping,
            uri?.let { LocalConfiguration(it, mimeType, customCacheKey, tag, imageDurationMs) },
            live,
            mediaMetadata ?: MediaMetadata.EMPTY,
            requestMetadata,
        )
    }

    companion object {
        const val DEFAULT_MEDIA_ID: String = ""
        val EMPTY: MediaItem = Builder().build()

        fun fromUri(uri: String): MediaItem = Builder().setUri(uri).build()
        fun fromUri(uri: Uri): MediaItem = Builder().setUri(uri).build()
    }
}
