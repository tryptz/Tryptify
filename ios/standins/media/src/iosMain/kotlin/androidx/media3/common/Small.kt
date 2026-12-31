package androidx.media3.common

import kotlin.math.max
import kotlin.math.round

/** How fast, and how high. */
class PlaybackParameters(val speed: Float, val pitch: Float) {
    constructor(speed: Float) : this(speed, 1f)

    init {
        require(speed > 0)
        require(pitch > 0)
    }

    private val scaledUsPerMs: Int = round(speed * 1000f).toInt()

    fun getMediaTimeUsForPlayoutTimeMs(timeMs: Long): Long = timeMs * scaledUsPerMs

    fun withSpeed(speed: Float): PlaybackParameters = PlaybackParameters(speed, pitch)

    override fun equals(other: Any?): Boolean =
        this === other || other is PlaybackParameters && speed == other.speed && pitch == other.pitch

    override fun hashCode(): Int = 31 * (31 * 17 + speed.toRawBits()) + pitch.toRawBits()

    override fun toString(): String = "PlaybackParameters(speed=$speed, pitch=$pitch)"

    companion object {
        val DEFAULT: PlaybackParameters = PlaybackParameters(1f)
    }
}

class DeviceInfo private constructor(
    val playbackType: Int,
    val minVolume: Int,
    val maxVolume: Int,
    val routingControllerId: String?,
) {
    class Builder(private val playbackType: Int) {
        private var minVolume = 0
        private var maxVolume = 0
        private var routingControllerId: String? = null

        fun setMinVolume(minVolume: Int): Builder = apply { this.minVolume = minVolume }
        fun setMaxVolume(maxVolume: Int): Builder = apply { this.maxVolume = maxVolume }
        fun setRoutingControllerId(id: String?): Builder = apply {
            require(playbackType != PLAYBACK_TYPE_LOCAL || id == null)
            routingControllerId = id
        }

        fun build(): DeviceInfo {
            require(minVolume <= maxVolume || maxVolume == 0)
            return DeviceInfo(playbackType, minVolume, maxVolume, routingControllerId)
        }
    }

    override fun equals(other: Any?): Boolean =
        other is DeviceInfo && playbackType == other.playbackType && minVolume == other.minVolume &&
            maxVolume == other.maxVolume && routingControllerId == other.routingControllerId

    override fun hashCode(): Int = ((17 * 31 + playbackType) * 31 + minVolume) * 31 + maxVolume

    companion object {
        const val PLAYBACK_TYPE_LOCAL: Int = 0
        const val PLAYBACK_TYPE_REMOTE: Int = 1
        val UNKNOWN: DeviceInfo = Builder(PLAYBACK_TYPE_LOCAL).build()
    }
}

/** Tags found inside a stream. */
class Metadata(private val entries: List<Entry>, val presentationTimeUs: Long = C.TIME_UNSET) {
    interface Entry {
        fun getWrappedMetadataFormat(): Format? = null
        fun getWrappedMetadataBytes(): ByteArray? = null
        fun populateMediaMetadata(builder: MediaMetadata.Builder) {}
    }

    constructor(vararg entries: Entry) : this(entries.toList())

    fun length(): Int = entries.size
    fun get(index: Int): Entry = entries[index]

    fun copyWithAppendedEntries(vararg more: Entry): Metadata =
        if (more.isEmpty()) this else Metadata(entries + more, presentationTimeUs)

    fun copyWithAppendedEntriesFrom(other: Metadata?): Metadata =
        if (other == null) this else Metadata(entries + other.entries, presentationTimeUs)

    override fun equals(other: Any?): Boolean =
        other is Metadata && other.entries == entries && other.presentationTimeUs == presentationTimeUs

    override fun hashCode(): Int = entries.hashCode()
    override fun toString(): String = "entries=$entries"
}

interface DataReader {
    /** Bytes read, or C.RESULT_END_OF_INPUT. */
    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

open class ParserException protected constructor(
    message: String?,
    cause: Throwable?,
    val contentIsMalformed: Boolean,
    val dataType: Int,
) : java.io.IOException(message, cause) {
    override fun toString(): String = "${super.toString()} {contentIsMalformed=$contentIsMalformed, dataType=$dataType}"

    companion object {
        fun createForMalformedContainer(message: String?, cause: Throwable?): ParserException =
            ParserException(message, cause, true, C.DATA_TYPE_MEDIA)

        fun createForMalformedManifest(message: String?, cause: Throwable?): ParserException =
            ParserException(message, cause, true, C.DATA_TYPE_MANIFEST)

        fun createForUnsupportedContainerFeature(message: String?): ParserException =
            ParserException(message, null, false, C.DATA_TYPE_MEDIA)

        fun createForManifestWithUnsupportedFeature(message: String?, cause: Throwable?): ParserException =
            ParserException(message, cause, false, C.DATA_TYPE_MANIFEST)

        fun createForMalformedDataOfUnknownType(message: String?, cause: Throwable?): ParserException =
            ParserException(message, cause, true, C.DATA_TYPE_UNKNOWN)
    }
}

class TrackGroup(val id: String, vararg formats: Format) {
    constructor(vararg formats: Format) : this("", *formats)

    private val formats: Array<out Format> = formats
    val length: Int = formats.size
    val type: Int = formats.firstOrNull()?.let { MimeTypes.getTrackType(it.sampleMimeType) } ?: C.TRACK_TYPE_UNKNOWN

    fun getFormat(index: Int): Format = formats[index]
    fun indexOf(format: Format): Int = formats.indexOfFirst { it === format }.let { if (it < 0) C.INDEX_UNSET else it }
    override fun equals(other: Any?): Boolean = other is TrackGroup && id == other.id && formats.contentEquals(other.formats)
    override fun hashCode(): Int = 31 * id.hashCode() + formats.contentHashCode()
}

class Tracks(val groups: List<Group>) {
    class Group(
        val mediaTrackGroup: TrackGroup,
        val isAdaptiveSupported: Boolean,
        private val trackSupport: IntArray,
        private val trackSelected: BooleanArray,
    ) {
        val length: Int = mediaTrackGroup.length
        val type: Int get() = mediaTrackGroup.type
        val isSelected: Boolean get() = trackSelected.any { it }
        val isSupported: Boolean get() = trackSupport.any { it == C.FORMAT_HANDLED }

        fun getTrackFormat(trackIndex: Int): Format = mediaTrackGroup.getFormat(trackIndex)
        fun getTrackSupport(trackIndex: Int): Int = trackSupport[trackIndex]
        fun isTrackSupported(trackIndex: Int): Boolean = trackSupport[trackIndex] == C.FORMAT_HANDLED
        fun isTrackSelected(trackIndex: Int): Boolean = trackSelected[trackIndex]

        override fun equals(other: Any?): Boolean =
            other is Group && mediaTrackGroup == other.mediaTrackGroup && trackSelected.contentEquals(other.trackSelected) &&
                trackSupport.contentEquals(other.trackSupport)

        override fun hashCode(): Int = 31 * mediaTrackGroup.hashCode() + trackSelected.contentHashCode()
    }

    val isEmpty: Boolean get() = groups.isEmpty()
    fun containsType(trackType: Int): Boolean = groups.any { it.type == trackType }
    fun isTypeSelected(trackType: Int): Boolean = groups.any { it.isSelected && it.type == trackType }
    override fun equals(other: Any?): Boolean = other is Tracks && groups == other.groups
    override fun hashCode(): Int = groups.hashCode()

    companion object {
        val EMPTY: Tracks = Tracks(emptyList())
    }
}

/** Only what decides anything here: which kinds of track are off. */
open class TrackSelectionParameters protected constructor(builder: Builder) {
    val disabledTrackTypes: Set<Int> = builder.disabledTrackTypes.toSet()
    val maxAudioBitrate: Int = builder.maxAudioBitrate
    val maxAudioChannelCount: Int = builder.maxAudioChannelCount

    open fun buildUpon(): Builder = Builder(this)

    override fun equals(other: Any?): Boolean =
        other is TrackSelectionParameters && disabledTrackTypes == other.disabledTrackTypes &&
            maxAudioBitrate == other.maxAudioBitrate && maxAudioChannelCount == other.maxAudioChannelCount

    override fun hashCode(): Int = disabledTrackTypes.hashCode() * 31 + maxAudioBitrate

    open class Builder() {
        internal val disabledTrackTypes = HashSet<Int>()
        internal var maxAudioBitrate = Int.MAX_VALUE
        internal var maxAudioChannelCount = Int.MAX_VALUE

        constructor(context: android.content.Context) : this()

        internal constructor(from: TrackSelectionParameters) : this() {
            disabledTrackTypes += from.disabledTrackTypes
            maxAudioBitrate = from.maxAudioBitrate
            maxAudioChannelCount = from.maxAudioChannelCount
        }

        open fun setTrackTypeDisabled(trackType: Int, disabled: Boolean): Builder = apply {
            if (disabled) disabledTrackTypes += trackType else disabledTrackTypes -= trackType
        }

        open fun setMaxAudioBitrate(maxAudioBitrate: Int): Builder = apply { this.maxAudioBitrate = maxAudioBitrate }
        open fun setMaxAudioChannelCount(count: Int): Builder = apply { maxAudioChannelCount = count }
        open fun build(): TrackSelectionParameters = TrackSelectionParameters(this)
    }

    companion object {
        val DEFAULT: TrackSelectionParameters = Builder().build()
    }
}

/** Which of a song's names a radio stream sends along (ICY). */
class StreamTitle(val title: String?, val artist: String?, val station: String?) : Metadata.Entry {
    override fun populateMediaMetadata(builder: MediaMetadata.Builder) {
        title?.let { builder.setTitle(it) }
        artist?.let { builder.setArtist(it) }
        station?.let { builder.setStation(it) }
    }

    override fun toString(): String = "StreamTitle($title, $artist, $station)"
}

internal fun percentOf(part: Long, whole: Long): Int =
    if (whole == 0L) 100 else max(0L, part * 100 / whole).coerceAtMost(100).toInt()
