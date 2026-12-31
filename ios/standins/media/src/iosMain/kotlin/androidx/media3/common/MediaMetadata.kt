package androidx.media3.common

import android.net.Uri
import android.os.Bundle

/** What a song calls itself. Two are equal as in Media3: extras count only by being there. */
class MediaMetadata private constructor(builder: Builder) {

    val title: CharSequence? = builder.title
    val artist: CharSequence? = builder.artist
    val albumTitle: CharSequence? = builder.albumTitle
    val albumArtist: CharSequence? = builder.albumArtist
    val displayTitle: CharSequence? = builder.displayTitle
    val subtitle: CharSequence? = builder.subtitle
    val description: CharSequence? = builder.description
    val durationMs: Long? = builder.durationMs
    val userRating: Rating? = builder.userRating
    val overallRating: Rating? = builder.overallRating
    val artworkData: ByteArray? = builder.artworkData
    val artworkDataType: Int? = builder.artworkDataType
    val artworkUri: Uri? = builder.artworkUri
    val trackNumber: Int? = builder.trackNumber
    val totalTrackCount: Int? = builder.totalTrackCount
    val folderType: Int? = builder.folderType
    val isBrowsable: Boolean? = builder.isBrowsable
    val isPlayable: Boolean? = builder.isPlayable
    val recordingYear: Int? = builder.recordingYear
    val recordingMonth: Int? = builder.recordingMonth
    val recordingDay: Int? = builder.recordingDay
    val releaseYear: Int? = builder.releaseYear
    val releaseMonth: Int? = builder.releaseMonth
    val releaseDay: Int? = builder.releaseDay
    val writer: CharSequence? = builder.writer
    val composer: CharSequence? = builder.composer
    val conductor: CharSequence? = builder.conductor
    val discNumber: Int? = builder.discNumber
    val totalDiscCount: Int? = builder.totalDiscCount
    val genre: CharSequence? = builder.genre
    val compilation: CharSequence? = builder.compilation
    val station: CharSequence? = builder.station
    val mediaType: Int? = builder.mediaType
    val extras: Bundle? = builder.extras

    fun buildUpon(): Builder = Builder(this)

    override fun equals(other: Any?): Boolean =
        this === other || other is MediaMetadata &&
            title == other.title &&
            artist == other.artist &&
            albumTitle == other.albumTitle &&
            albumArtist == other.albumArtist &&
            displayTitle == other.displayTitle &&
            subtitle == other.subtitle &&
            description == other.description &&
            durationMs == other.durationMs &&
            userRating == other.userRating &&
            overallRating == other.overallRating &&
            artworkData.contentEquals(other.artworkData) &&
            artworkDataType == other.artworkDataType &&
            artworkUri == other.artworkUri &&
            trackNumber == other.trackNumber &&
            totalTrackCount == other.totalTrackCount &&
            folderType == other.folderType &&
            isBrowsable == other.isBrowsable &&
            isPlayable == other.isPlayable &&
            recordingYear == other.recordingYear &&
            recordingMonth == other.recordingMonth &&
            recordingDay == other.recordingDay &&
            releaseYear == other.releaseYear &&
            releaseMonth == other.releaseMonth &&
            releaseDay == other.releaseDay &&
            writer == other.writer &&
            composer == other.composer &&
            conductor == other.conductor &&
            discNumber == other.discNumber &&
            totalDiscCount == other.totalDiscCount &&
            genre == other.genre &&
            compilation == other.compilation &&
            station == other.station &&
            mediaType == other.mediaType &&
            (extras == null) == (other.extras == null)

    override fun hashCode(): Int {
        var h = title.hashCode()
        for (v in arrayOf(artist, albumTitle, albumArtist, displayTitle, artworkUri, trackNumber, station, mediaType)) {
            h = 31 * h + v.hashCode()
        }
        return 31 * h + artworkData.contentHashCode()
    }

    class Builder() {
        internal var title: CharSequence? = null
        internal var artist: CharSequence? = null
        internal var albumTitle: CharSequence? = null
        internal var albumArtist: CharSequence? = null
        internal var displayTitle: CharSequence? = null
        internal var subtitle: CharSequence? = null
        internal var description: CharSequence? = null
        internal var durationMs: Long? = null
        internal var userRating: Rating? = null
        internal var overallRating: Rating? = null
        internal var artworkData: ByteArray? = null
        internal var artworkDataType: Int? = null
        internal var artworkUri: Uri? = null
        internal var trackNumber: Int? = null
        internal var totalTrackCount: Int? = null
        internal var folderType: Int? = null
        internal var isBrowsable: Boolean? = null
        internal var isPlayable: Boolean? = null
        internal var recordingYear: Int? = null
        internal var recordingMonth: Int? = null
        internal var recordingDay: Int? = null
        internal var releaseYear: Int? = null
        internal var releaseMonth: Int? = null
        internal var releaseDay: Int? = null
        internal var writer: CharSequence? = null
        internal var composer: CharSequence? = null
        internal var conductor: CharSequence? = null
        internal var discNumber: Int? = null
        internal var totalDiscCount: Int? = null
        internal var genre: CharSequence? = null
        internal var compilation: CharSequence? = null
        internal var station: CharSequence? = null
        internal var mediaType: Int? = null
        internal var extras: Bundle? = null

        internal constructor(m: MediaMetadata) : this() {
            title = m.title
            artist = m.artist
            albumTitle = m.albumTitle
            albumArtist = m.albumArtist
            displayTitle = m.displayTitle
            subtitle = m.subtitle
            description = m.description
            durationMs = m.durationMs
            userRating = m.userRating
            overallRating = m.overallRating
            artworkData = m.artworkData
            artworkDataType = m.artworkDataType
            artworkUri = m.artworkUri
            trackNumber = m.trackNumber
            totalTrackCount = m.totalTrackCount
            folderType = m.folderType
            isBrowsable = m.isBrowsable
            isPlayable = m.isPlayable
            recordingYear = m.recordingYear
            recordingMonth = m.recordingMonth
            recordingDay = m.recordingDay
            releaseYear = m.releaseYear
            releaseMonth = m.releaseMonth
            releaseDay = m.releaseDay
            writer = m.writer
            composer = m.composer
            conductor = m.conductor
            discNumber = m.discNumber
            totalDiscCount = m.totalDiscCount
            genre = m.genre
            compilation = m.compilation
            station = m.station
            mediaType = m.mediaType
            extras = m.extras
        }

        fun setTitle(title: CharSequence?): Builder = apply { this.title = title }
        fun setArtist(artist: CharSequence?): Builder = apply { this.artist = artist }
        fun setAlbumTitle(albumTitle: CharSequence?): Builder = apply { this.albumTitle = albumTitle }
        fun setAlbumArtist(albumArtist: CharSequence?): Builder = apply { this.albumArtist = albumArtist }
        fun setDisplayTitle(displayTitle: CharSequence?): Builder = apply { this.displayTitle = displayTitle }
        fun setSubtitle(subtitle: CharSequence?): Builder = apply { this.subtitle = subtitle }
        fun setDescription(description: CharSequence?): Builder = apply { this.description = description }
        fun setDurationMs(durationMs: Long?): Builder = apply { this.durationMs = durationMs }
        fun setUserRating(userRating: Rating?): Builder = apply { this.userRating = userRating }
        fun setOverallRating(overallRating: Rating?): Builder = apply { this.overallRating = overallRating }
        fun setArtworkUri(artworkUri: Uri?): Builder = apply { this.artworkUri = artworkUri }
        fun setTrackNumber(trackNumber: Int?): Builder = apply { this.trackNumber = trackNumber }
        fun setTotalTrackCount(totalTrackCount: Int?): Builder = apply { this.totalTrackCount = totalTrackCount }
        fun setFolderType(folderType: Int?): Builder = apply { this.folderType = folderType }
        fun setIsBrowsable(isBrowsable: Boolean?): Builder = apply { this.isBrowsable = isBrowsable }
        fun setIsPlayable(isPlayable: Boolean?): Builder = apply { this.isPlayable = isPlayable }
        fun setRecordingYear(recordingYear: Int?): Builder = apply { this.recordingYear = recordingYear }
        fun setRecordingMonth(recordingMonth: Int?): Builder = apply { this.recordingMonth = recordingMonth }
        fun setRecordingDay(recordingDay: Int?): Builder = apply { this.recordingDay = recordingDay }
        fun setReleaseYear(releaseYear: Int?): Builder = apply { this.releaseYear = releaseYear }
        fun setReleaseMonth(releaseMonth: Int?): Builder = apply { this.releaseMonth = releaseMonth }
        fun setReleaseDay(releaseDay: Int?): Builder = apply { this.releaseDay = releaseDay }
        fun setWriter(writer: CharSequence?): Builder = apply { this.writer = writer }
        fun setComposer(composer: CharSequence?): Builder = apply { this.composer = composer }
        fun setConductor(conductor: CharSequence?): Builder = apply { this.conductor = conductor }
        fun setDiscNumber(discNumber: Int?): Builder = apply { this.discNumber = discNumber }
        fun setTotalDiscCount(totalDiscCount: Int?): Builder = apply { this.totalDiscCount = totalDiscCount }
        fun setGenre(genre: CharSequence?): Builder = apply { this.genre = genre }
        fun setCompilation(compilation: CharSequence?): Builder = apply { this.compilation = compilation }
        fun setStation(station: CharSequence?): Builder = apply { this.station = station }
        fun setMediaType(mediaType: Int?): Builder = apply { this.mediaType = mediaType }

        fun setExtras(extras: Bundle?): Builder = apply { this.extras = extras }

        fun setArtworkData(artworkData: ByteArray?): Builder = setArtworkData(artworkData, null)

        fun setArtworkData(artworkData: ByteArray?, artworkDataType: Int?): Builder = apply {
            this.artworkData = artworkData
            this.artworkDataType = artworkDataType
        }

        fun maybeSetArtworkData(artworkData: ByteArray, artworkDataType: Int): Builder = apply {
            if (this.artworkData == null || artworkDataType == PICTURE_TYPE_FRONT_COVER ||
                this.artworkDataType != PICTURE_TYPE_FRONT_COVER
            ) {
                setArtworkData(artworkData.copyOf(), artworkDataType)
            }
        }

        /** Everything [metadata] says, over what is here. */
        fun populate(metadata: MediaMetadata?): Builder = apply {
            val m = metadata ?: return@apply
            m.title?.let { title = it }
            m.artist?.let { artist = it }
            m.albumTitle?.let { albumTitle = it }
            m.albumArtist?.let { albumArtist = it }
            m.displayTitle?.let { displayTitle = it }
            m.subtitle?.let { subtitle = it }
            m.description?.let { description = it }
            m.durationMs?.let { durationMs = it }
            m.userRating?.let { userRating = it }
            m.overallRating?.let { overallRating = it }
            m.trackNumber?.let { trackNumber = it }
            m.totalTrackCount?.let { totalTrackCount = it }
            m.folderType?.let { folderType = it }
            m.isBrowsable?.let { isBrowsable = it }
            m.isPlayable?.let { isPlayable = it }
            m.recordingYear?.let { recordingYear = it }
            m.recordingMonth?.let { recordingMonth = it }
            m.recordingDay?.let { recordingDay = it }
            m.releaseYear?.let { releaseYear = it }
            m.releaseMonth?.let { releaseMonth = it }
            m.releaseDay?.let { releaseDay = it }
            m.writer?.let { writer = it }
            m.composer?.let { composer = it }
            m.conductor?.let { conductor = it }
            m.discNumber?.let { discNumber = it }
            m.totalDiscCount?.let { totalDiscCount = it }
            m.genre?.let { genre = it }
            m.compilation?.let { compilation = it }
            m.station?.let { station = it }
            m.mediaType?.let { mediaType = it }
            if (m.artworkUri != null || m.artworkData != null) {
                artworkUri = m.artworkUri
                setArtworkData(m.artworkData, m.artworkDataType)
            }
            m.extras?.let { extras = it }
        }

        fun populateFromMetadata(metadata: Metadata): Builder = apply {
            for (i in 0 until metadata.length()) metadata.get(i).populateMediaMetadata(this)
        }

        fun populateFromMetadata(metadataList: List<Metadata>): Builder = apply { metadataList.forEach(::populateFromMetadata) }

        fun build(): MediaMetadata = MediaMetadata(this)
    }

    companion object {
        val EMPTY: MediaMetadata = Builder().build()

        const val MEDIA_TYPE_MIXED: Int = 0
        const val MEDIA_TYPE_MUSIC: Int = 1
        const val MEDIA_TYPE_AUDIO_BOOK_CHAPTER: Int = 2
        const val MEDIA_TYPE_PODCAST_EPISODE: Int = 3
        const val MEDIA_TYPE_RADIO_STATION: Int = 4
        const val MEDIA_TYPE_NEWS: Int = 5
        const val MEDIA_TYPE_VIDEO: Int = 6
        const val MEDIA_TYPE_TRAILER: Int = 7
        const val MEDIA_TYPE_MOVIE: Int = 8
        const val MEDIA_TYPE_TV_SHOW: Int = 9
        const val MEDIA_TYPE_ALBUM: Int = 10
        const val MEDIA_TYPE_ARTIST: Int = 11
        const val MEDIA_TYPE_GENRE: Int = 12
        const val MEDIA_TYPE_PLAYLIST: Int = 13
        const val MEDIA_TYPE_YEAR: Int = 14
        const val MEDIA_TYPE_AUDIO_BOOK: Int = 15
        const val MEDIA_TYPE_PODCAST: Int = 16
        const val MEDIA_TYPE_TV_CHANNEL: Int = 17
        const val MEDIA_TYPE_TV_SERIES: Int = 18
        const val MEDIA_TYPE_TV_SEASON: Int = 19
        const val MEDIA_TYPE_FOLDER_MIXED: Int = 20
        const val MEDIA_TYPE_FOLDER_ALBUMS: Int = 21
        const val MEDIA_TYPE_FOLDER_ARTISTS: Int = 22
        const val MEDIA_TYPE_FOLDER_GENRES: Int = 23
        const val MEDIA_TYPE_FOLDER_PLAYLISTS: Int = 24
        const val MEDIA_TYPE_FOLDER_YEARS: Int = 25
        const val MEDIA_TYPE_FOLDER_AUDIO_BOOKS: Int = 26
        const val MEDIA_TYPE_FOLDER_PODCASTS: Int = 27
        const val MEDIA_TYPE_FOLDER_TV_CHANNELS: Int = 28
        const val MEDIA_TYPE_FOLDER_TV_SERIES: Int = 29
        const val MEDIA_TYPE_FOLDER_TV_SHOWS: Int = 30
        const val MEDIA_TYPE_FOLDER_RADIO_STATIONS: Int = 31
        const val MEDIA_TYPE_FOLDER_NEWS: Int = 32
        const val MEDIA_TYPE_FOLDER_VIDEOS: Int = 33
        const val MEDIA_TYPE_FOLDER_TRAILERS: Int = 34
        const val MEDIA_TYPE_FOLDER_MOVIES: Int = 35
        const val FOLDER_TYPE_NONE: Int = -1
        const val FOLDER_TYPE_MIXED: Int = 0
        const val FOLDER_TYPE_TITLES: Int = 1
        const val FOLDER_TYPE_ALBUMS: Int = 2
        const val FOLDER_TYPE_ARTISTS: Int = 3
        const val FOLDER_TYPE_GENRES: Int = 4
        const val FOLDER_TYPE_PLAYLISTS: Int = 5
        const val FOLDER_TYPE_YEARS: Int = 6
        const val PICTURE_TYPE_OTHER: Int = 0x00
        const val PICTURE_TYPE_FILE_ICON: Int = 0x01
        const val PICTURE_TYPE_FILE_ICON_OTHER: Int = 0x02
        const val PICTURE_TYPE_FRONT_COVER: Int = 0x03
        const val PICTURE_TYPE_BACK_COVER: Int = 0x04
        const val PICTURE_TYPE_LEAFLET_PAGE: Int = 0x05
        const val PICTURE_TYPE_MEDIA: Int = 0x06
        const val PICTURE_TYPE_LEAD_ARTIST_PERFORMER: Int = 0x07
        const val PICTURE_TYPE_ARTIST_PERFORMER: Int = 0x08
        const val PICTURE_TYPE_CONDUCTOR: Int = 0x09
        const val PICTURE_TYPE_BAND_ORCHESTRA: Int = 0x0A
        const val PICTURE_TYPE_COMPOSER: Int = 0x0B
        const val PICTURE_TYPE_LYRICIST: Int = 0x0C
        const val PICTURE_TYPE_RECORDING_LOCATION: Int = 0x0D
        const val PICTURE_TYPE_DURING_RECORDING: Int = 0x0E
        const val PICTURE_TYPE_DURING_PERFORMANCE: Int = 0x0F
        const val PICTURE_TYPE_MOVIE_VIDEO_SCREEN_CAPTURE: Int = 0x10
        const val PICTURE_TYPE_A_BRIGHT_COLORED_FISH: Int = 0x11
        const val PICTURE_TYPE_ILLUSTRATION: Int = 0x12
        const val PICTURE_TYPE_BAND_ARTIST_LOGO: Int = 0x13
        const val PICTURE_TYPE_PUBLISHER_STUDIO_LOGO: Int = 0x14
    }
}

/** A listener's rating. The app sets none; here so a source's can be carried. */
abstract class Rating {
    abstract val isRated: Boolean

    companion object {
        const val RATING_UNSET: Float = -1f
    }
}

class HeartRating private constructor(override val isRated: Boolean, val isHeart: Boolean) : Rating() {
    constructor() : this(false, false)
    constructor(isHeart: Boolean) : this(true, isHeart)

    override fun equals(other: Any?): Boolean = other is HeartRating && other.isRated == isRated && other.isHeart == isHeart
    override fun hashCode(): Int = (if (isRated) 2 else 0) + (if (isHeart) 1 else 0)
}
