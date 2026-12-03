package tf.tryptify.desktop.audio

import java.io.File

/**
 * A file's sound, decoded: interleaved floats in -1..1, at the file's own
 * rate and width.
 *
 * This is the Windows build's first engine and a plain one: it decodes on
 * the JVM, which is enough to play a file and to show its sound
 * (docs/windows-port.md, "Playing a file"). The phone's chain (its DSP, the
 * mixer, a USB DAC through ASIO) comes after it and takes this interface
 * over: whatever decodes then is an [AudioSource] too.
 */
interface AudioSource : AutoCloseable {
    val sampleRate: Int
    val channels: Int

    /** Frames in the whole file, or -1 where the format does not say. */
    val frames: Long

    /** Reads up to [frames] frames into [out], interleaved. Returns how many; 0 at the end. */
    fun read(out: FloatArray, frames: Int): Int

    /** Moves to [frame], or as near as the format allows. Returns the frame the next read starts at. */
    fun seek(frame: Long): Long

    override fun close()
}

/** A file this build cannot decode, or one that is not what its name says. */
class UnplayableFile(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Which files this build decodes, and with what. */
object AudioSources {
    /** By the file's ending, lower case and without the dot. */
    val extensions: Set<String> = setOf("wav", "wave", "flac", "mp3")

    fun plays(file: File): Boolean = file.extension.lowercase() in extensions

    /**
     * Opens [file] by what it holds, not by its name: a FLAC named .wav is
     * read as FLAC, as the phone's tag reader does it.
     */
    @Throws(UnplayableFile::class)
    fun open(file: File): AudioSource {
        if (!file.isFile) throw UnplayableFile("no such file")
        val head = ByteArray(12)
        val read = try {
            file.inputStream().use { it.readNBytes(head, 0, head.size) }
        } catch (e: java.io.IOException) {
            throw UnplayableFile("cannot be read", e)
        }
        fun at(offset: Int, text: String): Boolean =
            read >= offset + text.length && text.indices.all { head[offset + it] == text[it].code.toByte() }
        return try {
            when {
                at(0, "RIFF") && at(8, "WAVE") -> WavSource(file)
                at(0, "fLaC") -> FlacSource(file)
                // An ID3v2 tag in front of either: FLAC files tagged by old tools have one too.
                at(0, "ID3") -> if (flacAfterId3(file)) FlacSource(file) else Mp3Source(file)
                read >= 2 && head[0] == 0xFF.toByte() && (head[1].toInt() and 0xE0) == 0xE0 -> Mp3Source(file)
                file.extension.equals("mp3", ignoreCase = true) -> Mp3Source(file)
                else -> throw UnplayableFile("not a WAV, FLAC or MP3 file")
            }
        } catch (e: UnplayableFile) {
            throw e
        } catch (e: Exception) {
            throw UnplayableFile(e.message ?: e.javaClass.simpleName, e)
        }
    }

    /** Whether the bytes after an ID3v2 tag are a FLAC stream's first. */
    private fun flacAfterId3(file: File): Boolean = runCatching {
        java.io.RandomAccessFile(file, "r").use { raf ->
            val h = ByteArray(10)
            raf.readFully(h)
            // The tag's length: four bytes of seven bits each.
            val size = ((h[6].toInt() and 0x7F) shl 21) or ((h[7].toInt() and 0x7F) shl 14) or
                ((h[8].toInt() and 0x7F) shl 7) or (h[9].toInt() and 0x7F)
            raf.seek(10L + size)
            val m = ByteArray(4)
            raf.readFully(m)
            m.contentEquals(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
        }
    }.getOrDefault(false)
}
