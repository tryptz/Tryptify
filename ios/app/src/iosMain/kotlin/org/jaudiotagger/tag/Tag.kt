package org.jaudiotagger.tag

// jaudiotagger, a Java library, for iPhone: what the app calls of it. Tags
// are read with the app's own reader (NativeTags, over TagLib); FLAC and MP4
// tags are written here, since those are the two a download is given.

open class KeyNotFoundException(message: String? = null) : RuntimeException(message)
open class FieldDataInvalidException(message: String? = null) : Exception(message)

/** [names]: what the field is called by TagLib's property map, the first the usual one. */
enum class FieldKey(internal vararg val names: String) {
    ACOUSTID_FINGERPRINT("ACOUSTID_FINGERPRINT"),
    ACOUSTID_ID("ACOUSTID_ID"),
    ALBUM("ALBUM"),
    ALBUM_ARTIST("ALBUMARTIST"),
    ALBUM_ARTIST_SORT("ALBUMARTISTSORT"),
    ALBUM_SORT("ALBUMSORT"),
    AMAZON_ID("ASIN"),
    ARRANGER("ARRANGER"),
    ARTIST("ARTIST"),
    ARTISTS("ARTISTS"),
    ARTIST_SORT("ARTISTSORT"),
    BARCODE("BARCODE"),
    BPM("BPM"),
    CATALOG_NO("CATALOGNUMBER"),
    COMMENT("COMMENT", "DESCRIPTION"),
    COMPOSER("COMPOSER"),
    COMPOSER_SORT("COMPOSERSORT"),
    CONDUCTOR("CONDUCTOR"),
    COPYRIGHT("COPYRIGHT"),
    COVER_ART,
    DISC_NO("DISCNUMBER"),
    DISC_SUBTITLE("DISCSUBTITLE"),
    DISC_TOTAL("DISCTOTAL", "TOTALDISCS"),
    ENCODER("ENCODING", "ENCODEDBY", "ENCODER"),
    ENGINEER("ENGINEER"),
    GENRE("GENRE"),
    GROUPING("GROUPING", "CONTENTGROUP"),
    ISRC("ISRC"),
    IS_COMPILATION("COMPILATION"),
    KEY("INITIALKEY", "KEY"),
    LANGUAGE("LANGUAGE"),
    LYRICIST("LYRICIST"),
    LYRICS("LYRICS"),
    MEDIA("MEDIA"),
    MIXER("MIXER"),
    MOOD("MOOD"),
    MUSICBRAINZ_ARTISTID("MUSICBRAINZ_ARTISTID"),
    MUSICBRAINZ_DISC_ID("MUSICBRAINZ_DISCID"),
    MUSICBRAINZ_RELEASEARTISTID("MUSICBRAINZ_ALBUMARTISTID"),
    MUSICBRAINZ_RELEASEID("MUSICBRAINZ_ALBUMID"),
    MUSICBRAINZ_RELEASE_COUNTRY("RELEASECOUNTRY"),
    MUSICBRAINZ_RELEASE_GROUP_ID("MUSICBRAINZ_RELEASEGROUPID"),
    MUSICBRAINZ_RELEASE_STATUS("RELEASESTATUS"),
    MUSICBRAINZ_RELEASE_TYPE("RELEASETYPE"),
    MUSICBRAINZ_TRACK_ID("MUSICBRAINZ_TRACKID"),
    MUSICBRAINZ_WORK_ID("MUSICBRAINZ_WORKID"),
    ORIGINAL_YEAR("ORIGINALDATE", "ORIGINALYEAR"),
    PRODUCER("PRODUCER"),
    RATING("RATING"),
    RECORD_LABEL("LABEL", "ORGANIZATION"),
    REMIXER("REMIXER"),
    SCRIPT("SCRIPT"),
    SUBTITLE("SUBTITLE"),
    TITLE("TITLE"),
    TITLE_SORT("TITLESORT"),
    TRACK("TRACKNUMBER"),
    TRACK_TOTAL("TRACKTOTAL", "TOTALTRACKS"),
    URL_OFFICIAL_ARTIST_SITE("ARTISTWEBPAGE"),
    WORK("WORK"),
    YEAR("DATE", "YEAR"),
}

interface TagField {
    val id: String
    val isBinary: Boolean
}

interface TagTextField : TagField {
    val content: String
    override val isBinary: Boolean get() = false
}

internal class NamedText(override val id: String, override val content: String) : TagTextField

class Artwork internal constructor(val binaryData: ByteArray)

/** The fields of one file, by the names TagLib gives them. */
abstract class Tag internal constructor(read: List<Pair<String, String>>, internal val cover: ByteArray?, private val hasCover: Boolean) {
    internal val texts = read.mapTo(ArrayList()) { it.first.uppercase() to it.second }

    fun getAll(genericKey: FieldKey): List<String> {
        val name = genericKey.names.firstOrNull { n -> texts.any { it.first == n } }
        val values = if (name == null) emptyList() else texts.filter { it.first == name }.map { it.second }
        // "3/12" is a number and a total, whatever holds it.
        return when (genericKey) {
            FieldKey.TRACK, FieldKey.DISC_NO -> values.map { it.substringBefore('/').trim() }
            FieldKey.TRACK_TOTAL -> values.ifEmpty { total("TRACKNUMBER") }
            FieldKey.DISC_TOTAL -> values.ifEmpty { total("DISCNUMBER") }
            else -> values
        }
    }

    private fun total(name: String) = texts.filter { it.first == name && '/' in it.second }.map { it.second.substringAfter('/').trim() }

    /** Empty, not null, when the file has none: as jaudiotagger. */
    fun getFirst(genericKey: FieldKey): String = getAll(genericKey).firstOrNull() ?: ""
    fun getFirst(id: String): String = texts.firstOrNull { it.first == id.uppercase() }?.second ?: ""
    fun hasField(genericKey: FieldKey): Boolean = if (genericKey == FieldKey.COVER_ART) hasCover else getAll(genericKey).isNotEmpty()
    val isEmpty: Boolean get() = texts.isEmpty() && !hasCover

    val fields: Iterator<TagField> get() = texts.map { NamedText(it.first, it.second) }.iterator()
    val firstArtwork: Artwork? get() = cover?.let(::Artwork)
    val artworkList: List<Artwork> get() = listOfNotNull(cover?.let(::Artwork))

    /** Every value of the field is replaced by this one. */
    open fun setField(genericKey: FieldKey, value: String): Unit =
        throw UnsupportedOperationException("tags of this kind of file are only read")

    protected fun keep(name: String, value: String) {
        val at = texts.indexOfFirst { it.first == name }
        texts.removeAll { it.first == name }
        texts.add(if (at < 0) texts.size else at.coerceAtMost(texts.size), name to value)
    }
}

/** A file whose tags are read and not written. */
internal class ReadTag(read: List<Pair<String, String>>, cover: ByteArray?, hasCover: Boolean) : Tag(read, cover, hasCover)
