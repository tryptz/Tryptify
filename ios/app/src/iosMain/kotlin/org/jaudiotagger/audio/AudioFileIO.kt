package org.jaudiotagger.audio

import tf.tryptify.jvm.*
import java.io.File
import java.io.FileNotFoundException
import org.jaudiotagger.tag.ReadTag
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.mp4.Mp4Tag
import tf.monochrome.android.data.local.tags.NativeTagData
import tf.monochrome.android.data.local.tags.NativeTags
import tf.tryptify.tags.FlacFile
import tf.tryptify.tags.Mp4File

open class CannotReadException(message: String? = null) : Exception(message)
open class CannotWriteException(message: String? = null) : Exception(message)

/** The stream's facts, as TagLib read them. */
class AudioHeader internal constructor(private val read: NativeTagData) {
    val format: String
        get() = when (read.container) {
            "FLAC" -> "FLAC ${read.bitsPerSample} bits"
            "WAV" -> "WAV PCM ${read.bitsPerSample} bits"
            "MPEG" -> "MPEG-1 Layer 3"
            else -> read.codec.ifBlank { read.container }
        }
    val sampleRateAsNumber: Int get() = read.sampleRate
    val bitsPerSample: Int get() = read.bitsPerSample
    val bitRateAsNumber: Long get() = read.bitrateKbps.toLong()
    val channels: String get() = if (read.channels > 0) read.channels.toString() else ""
    val trackLength: Int get() = read.lengthMs / 1000
    val preciseTrackLength: Double get() = read.lengthMs / 1000.0
    val isLossless: Boolean get() = read.bitsPerSample > 0 && read.container != "MPEG"
}

class AudioFile internal constructor(private val file: File, val audioHeader: AudioHeader?, val tag: Tag?) {
    val tagOrCreateAndSetDefault: Tag? get() = tag

    /** Writes the tag into the file, which is as it was if this throws. */
    fun commit() = when (val held = tag) {
        is FlacTag -> FlacFile.write(file, held)
        is Mp4Tag -> Mp4File.write(file, held.items)
        else -> throw CannotWriteException("tags of ${file.name} are only read")
    }
}

object AudioFileIO {
    fun read(file: File): AudioFile = readAs(file, file.extension)

    fun readAs(file: File, ext: String): AudioFile {
        if (!file.isFile) throw FileNotFoundException("Unable to find: ${file.path}")
        val read = NativeTags.read(file.absolutePath, wantPicture = true, guard = null, languages = emptyList(), detector = null)
        val header = read?.let(::AudioHeader)
        return when (ext.lowercase()) {
            // These two may be written, so they are opened by what writes them as well.
            "flac" -> AudioFile(file, header, FlacFile.read(file, read?.picture))
            "m4a", "m4b", "mp4", "m4p" -> AudioFile(file, header, Mp4Tag(read?.fields.orEmpty(), read?.picture, Mp4File.read(file)))
            else -> {
                read ?: throw CannotReadException("No Reader associated with this extension: $ext")
                AudioFile(file, header, ReadTag(read.fields, read.picture, read.hasPicture))
            }
        }
    }
}
