package tf.tryptify.desktop.audio

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

/** A file in the queue, as the window names it. */
data class Track(
    val file: File,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationMillis: Long = 0L,
) {
    companion object {
        /** Before its tags are read, and for a file with none: its name. */
        fun named(file: File): Track = Track(file, file.nameWithoutExtension)
    }
}

/** What a file's tags say, and its cover. */
object TrackTags {
    init {
        // jaudiotagger narrates every file it opens.
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
    }

    /** [file] with its tags, or by its name where it has none or they cannot be read. */
    fun read(file: File): Track = runCatching {
        val audio = AudioFileIO.read(file)
        val tag = audio.tag
        fun field(key: FieldKey): String = runCatching { tag?.getFirst(key).orEmpty().trim() }.getOrDefault("")
        Track(
            file = file,
            title = field(FieldKey.TITLE).ifEmpty { file.nameWithoutExtension },
            artist = field(FieldKey.ARTIST).ifEmpty { field(FieldKey.ALBUM_ARTIST) },
            album = field(FieldKey.ALBUM),
            durationMillis = runCatching { (audio.audioHeader.preciseTrackLength * 1000.0).toLong() }.getOrDefault(0L),
        )
    }.getOrElse { Track.named(file) }

    /** The picture in [file]'s tags, as the file holds it (JPEG or PNG), or null. */
    fun cover(file: File): ByteArray? = runCatching {
        AudioFileIO.read(file).tag?.firstArtwork?.binaryData?.takeIf { it.isNotEmpty() }
    }.getOrNull()
}

/** The music under what was opened or dropped: files as they are, folders walked, in name order. */
object OpenedFiles {
    fun expand(picked: List<File>, most: Int = MOST): List<File> {
        val out = ArrayList<File>()
        fun take(file: File, depth: Int) {
            if (out.size >= most) return
            if (file.isDirectory) {
                if (depth > DEPTH) return
                val inside = file.listFiles() ?: return
                // Folders first by name, as Explorer lists them, then files: "2 - b" before "10 - a".
                for (child in inside.sortedWith(compareBy<File> { !it.isDirectory }.thenComparator { a, b -> natural(a.name, b.name) })) take(child, depth + 1)
            } else if (AudioSources.plays(file)) {
                out += file
            }
        }
        for (file in picked) take(file, 0)
        return out
    }

    /** Names in the order a person reads them: digits as numbers, letters without case. */
    fun natural(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val x = a[i]
            val y = b[j]
            if (x.isDigit() && y.isDigit()) {
                var ie = i
                while (ie < a.length && a[ie].isDigit()) ie++
                var je = j
                while (je < b.length && b[je].isDigit()) je++
                val na = a.substring(i, ie).trimStart('0')
                val nb = b.substring(j, je).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ie
                j = je
            } else {
                val c = x.lowercaseChar().compareTo(y.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    const val MOST = 5_000
    private const val DEPTH = 12
}
