package tf.tryptify.desktop.audio

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import tf.monochrome.android.data.api.LrcFormat
import tf.monochrome.android.data.api.TtmlLyricsParser
import tf.monochrome.android.domain.model.LyricLine
import tf.monochrome.android.domain.model.Lyrics
import java.io.File

/**
 * A file's words, from the file itself: there is no catalogue on Windows
 * yet to ask, so they are the ones that came with the music.
 *
 * In this order: a `.lrc` of the file's name beside it (what the phone's
 * downloads write, and every tagger), a `.ttml` there (word-timed), then the
 * lyrics in its tags, which are an LRC's text as often as plain lines. The
 * parsers are the phone's own.
 */
object TrackLyrics {
    /** Longer than any song's words: a tag or a file past this is not lyrics. */
    private const val MOST_CHARS = 512 * 1024

    fun read(file: File): Lyrics? {
        beside(file, "lrc")?.let { text -> ofText(text)?.let { return it } }
        beside(file, "ttml")?.let { text -> runCatching { TtmlLyricsParser.parse(text) }.getOrNull()?.takeIf { it.lines.isNotEmpty() }?.let { return it } }
        val tagged = runCatching {
            AudioFileIO.read(file).tag?.getFirst(FieldKey.LYRICS)
        }.getOrNull()
        return tagged?.takeIf { it.isNotBlank() && it.length <= MOST_CHARS }?.let(::ofText)
    }

    /** [text] as lyrics: timed where it is an LRC, else its lines as they are. */
    fun ofText(text: String): Lyrics? {
        val clean = text.removePrefix("﻿")
        runCatching { LrcFormat.parse(clean) }.getOrNull()?.takeIf { it.lines.isNotEmpty() }?.let { return it }
        val lines = clean.lines().map { it.trim() }.dropWhile { it.isEmpty() }.dropLastWhile { it.isEmpty() }
        if (lines.none { it.isNotEmpty() }) return null
        return Lyrics(lines = lines.map { LyricLine(timeMs = 0L, text = it) }, isSynced = false)
    }

    /** The text of the file with [file]'s name and this [extension] beside it, whatever its case. */
    private fun beside(file: File, extension: String): String? {
        val folder = file.parentFile ?: return null
        val name = file.nameWithoutExtension
        val found = sequenceOf(File(folder, "$name.$extension"), File(folder, "$name.${extension.uppercase()}"))
            .firstOrNull { it.isFile }
            // Windows does not care about case and finds it above; a folder from elsewhere may.
            ?: folder.listFiles { f -> f.isFile && f.nameWithoutExtension == name && f.extension.equals(extension, ignoreCase = true) }?.firstOrNull()
            ?: return null
        if (found.length() > MOST_CHARS * 4L) return null
        return runCatching { decode(found.readBytes()) }.getOrNull()
    }

    /** UTF-8 where it is, with or without its mark; UTF-16 by its mark; else Windows' own Latin, as old LRC files are. */
    private fun decode(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        val decoder = Charsets.UTF_8.newDecoder()
        return runCatching { decoder.decode(java.nio.ByteBuffer.wrap(bytes)).toString() }
            .getOrElse { String(bytes, charset("windows-1252")) }
    }
}
