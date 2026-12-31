package android.media

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import tf.tryptify.android.AppContext
import tf.tryptify.jvm.FilePaths
import tf.tryptify.jvm.Jni
import tf.tryptify.jvm.UnsatisfiedLinkError
import tf.tryptify.media.decode.SongReader

/**
 * A file's names, length and cover. The names and the cover come from the
 * app's own tag reader (TagLib, app/src/main/cpp/tags); the length from it, or
 * from the reader that plays the file.
 */
class MediaMetadataRetriever {
    private class Tags(
        val lengthMs: Int,
        val bitrateKbps: Int,
        val sampleRate: Int,
        val bits: Int,
        val container: String,
        val codec: String,
        val fields: Map<String, String>,
        val picture: ByteArray?,
    )

    private var tags: Tags? = null
    private var uri: Uri? = null
    private var context: Context? = null

    // From the reader, when the tags do not say. Asked for once.
    private var asked = false
    private var readUs = 0L
    private var readMime: String? = null
    private var readRate = 0
    private var readBits = 0
    private var readBitrate = 0

    fun setDataSource(path: String) {
        val file = File(path.removePrefix("file://"))
        require(file.isFile) { "$path does not exist" }
        open(AppContext.current, Uri.fromFile(file), file.path)
    }

    fun setDataSource(context: Context, uri: Uri) {
        when (uri.scheme) {
            null, "file" -> setDataSource(uri.path ?: throw IllegalArgumentException())
            else -> open(context, uri, pathOf(context, uri))
        }
    }

    private fun open(context: Context, uri: Uri, path: String?) {
        this.context = context
        this.uri = uri
        asked = false
        tags = path?.let(::readTags)
        if (tags == null) {
            read()
            if (readMime == null) throw IllegalArgumentException("setDataSource failed: status = 0x80000000")
        }
    }

    /** The file behind a link, when there is one TagLib can open. */
    private fun pathOf(context: Context, uri: Uri): String? = try {
        context.contentResolver.openFileDescriptor(uri, "r")?.use { opened ->
            // The descriptor's own path; iOS keeps it as the file system knows it.
            tf.tryptify.media.decode.pathOfDescriptor(opened.fd)
        }
    } catch (_: Exception) {
        null
    }

    private fun readTags(path: String): Tags? {
        val blob = try {
            Jni.callByteArrayOrNull("Java_tf_monochrome_android_data_local_tags_NativeTags_nativeRead", arrayOf<Any?>(FilePaths.real(path).encodeToByteArray(), true))
        } catch (_: UnsatisfiedLinkError) {
            null
        } ?: return null
        return try {
            parse(blob)
        } catch (_: RuntimeException) {
            null
        }
    }

    fun extractMetadata(keyCode: Int): String? {
        val t = tags
        fun field(vararg names: String) = names.firstNotNullOfOrNull { t?.fields?.get(it) }
        return when (keyCode) {
            METADATA_KEY_TITLE -> field("TITLE")
            METADATA_KEY_ARTIST -> field("ARTIST")
            METADATA_KEY_ALBUM -> field("ALBUM")
            METADATA_KEY_ALBUMARTIST -> field("ALBUMARTIST")
            METADATA_KEY_GENRE -> field("GENRE")
            METADATA_KEY_COMPOSER -> field("COMPOSER")
            METADATA_KEY_AUTHOR -> field("AUTHOR", "LYRICIST")
            METADATA_KEY_DATE, METADATA_KEY_YEAR -> field("DATE", "YEAR", "ORIGINALDATE")
            METADATA_KEY_CD_TRACK_NUMBER -> field("TRACKNUMBER")
            METADATA_KEY_DISC_NUMBER -> field("DISCNUMBER")
            METADATA_KEY_DURATION -> (t?.lengthMs?.takeIf { it > 0 }?.toLong() ?: read { readUs / 1000 }.takeIf { it > 0 })?.toString()
            METADATA_KEY_NUM_TRACKS -> "1"
            METADATA_KEY_HAS_AUDIO -> "yes"
            METADATA_KEY_MIMETYPE -> t?.let(::mimeOf) ?: read { readMime }
            METADATA_KEY_BITRATE -> (t?.bitrateKbps?.takeIf { it > 0 }?.times(1000) ?: read { readBitrate }.takeIf { it > 0 })?.toString()
            METADATA_KEY_SAMPLERATE -> (t?.sampleRate?.takeIf { it > 0 } ?: read { readRate }.takeIf { it > 0 })?.toString()
            METADATA_KEY_BITS_PER_SAMPLE -> (t?.bits?.takeIf { it > 0 } ?: read { readBits }.takeIf { it > 0 })?.toString()
            else -> null
        }
    }

    val embeddedPicture: ByteArray? get() = tags?.picture

    fun release() {
        tags = null
        uri = null
        context = null
    }

    fun close() = release()

    private fun <T> read(what: () -> T): T {
        read()
        return what()
    }

    private fun read() {
        if (asked) return
        asked = true
        try {
            val reader = SongReader.open(context ?: return, uri ?: return)
            try {
                val track = reader.probe().firstOrNull() ?: return
                readMime = track.mimeType
                readUs = maxOf(0L, track.durationUs)
                readRate = track.sampleRate
                readBits = track.bits
                readBitrate = track.bitrate
            } finally {
                reader.close()
            }
        } catch (_: Exception) {
            // Not sound, or not whole: nothing is known of it.
        }
    }

    /** Android names the container here, not the codec in it. */
    private fun mimeOf(t: Tags): String? = when (t.container) {
        "MPEG" -> if (t.codec == "AAC") "audio/aac-adts" else "audio/mpeg"
        "FLAC" -> "audio/flac"
        "MP4" -> "audio/mp4"
        "OGG_VORBIS", "OGG_OPUS", "OGG_FLAC", "OGG_SPEEX" -> "application/ogg"
        "WAV" -> "audio/x-wav"
        "AIFF" -> "audio/aiff"
        "MATROSKA" -> "audio/x-matroska"
        else -> null
    }

    /** The block of bytes tag_reader.h describes. */
    private fun parse(blob: ByteArray): Tags? {
        val b = ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        fun text(): String {
            val bytes = ByteArray(b.getInt().also { require(it in 0..b.remaining()) })
            b.get(bytes)
            // Marked: each letter is a byte of some old code page. Latin-1 is as near as can be told here.
            return bytes.decodeToString().removePrefix("\uE000")
        }
        if (b.getInt() != 0x31475454) return null
        val length = b.getInt()
        val bitrate = b.getInt()
        val rate = b.getInt()
        b.getInt()
        val bits = b.getInt()
        b.getInt()
        val container = text()
        val codec = text()
        val fields = LinkedHashMap<String, String>()
        repeat(b.getInt()) {
            val name = text()
            val value = text().trim()
            if (value.isNotEmpty() && name !in fields) fields[name] = value
        }
        text()
        val size = b.getInt()
        require(size in 0..b.remaining())
        val picture = if (size == 0) null else ByteArray(size).also { b.get(it) }
        return Tags(length, bitrate, rate, bits, container, codec, fields, picture)
    }

    companion object {
        const val METADATA_KEY_CD_TRACK_NUMBER: Int = 0
        const val METADATA_KEY_ALBUM: Int = 1
        const val METADATA_KEY_ARTIST: Int = 2
        const val METADATA_KEY_AUTHOR: Int = 3
        const val METADATA_KEY_COMPOSER: Int = 4
        const val METADATA_KEY_DATE: Int = 5
        const val METADATA_KEY_GENRE: Int = 6
        const val METADATA_KEY_TITLE: Int = 7
        const val METADATA_KEY_YEAR: Int = 8
        const val METADATA_KEY_DURATION: Int = 9
        const val METADATA_KEY_NUM_TRACKS: Int = 10
        const val METADATA_KEY_WRITER: Int = 11
        const val METADATA_KEY_MIMETYPE: Int = 12
        const val METADATA_KEY_ALBUMARTIST: Int = 13
        const val METADATA_KEY_DISC_NUMBER: Int = 14
        const val METADATA_KEY_COMPILATION: Int = 15
        const val METADATA_KEY_HAS_AUDIO: Int = 16
        const val METADATA_KEY_HAS_VIDEO: Int = 17
        const val METADATA_KEY_BITRATE: Int = 20
        const val METADATA_KEY_SAMPLERATE: Int = 38
        const val METADATA_KEY_BITS_PER_SAMPLE: Int = 39
    }
}

/** iOS keeps no index of a phone's songs to tell of new files: each is "indexed" as soon as it is told of. */
class MediaScannerConnection private constructor() {
    fun interface OnScanCompletedListener {
        fun onScanCompleted(path: String?, uri: Uri?)
    }

    companion object {
        fun scanFile(
            @Suppress("UNUSED_PARAMETER") context: Context,
            paths: Array<String>,
            @Suppress("UNUSED_PARAMETER") mimeTypes: Array<String>?,
            callback: OnScanCompletedListener?,
        ) {
            // Uri null: Android's own word for a file it has no entry for.
            for (path in paths) callback?.onScanCompleted(path, null)
        }
    }
}
