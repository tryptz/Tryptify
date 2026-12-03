package tf.tryptify.desktop.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A WAV file: PCM at 8, 16, 24 or 32 bits and float at 32 or 64, plain or
 * in the extensible header a file wider than stereo or deeper than 16 bits
 * has.
 */
class WavSource(file: File) : AudioSource {
    private val raf = RandomAccessFile(file, "r")
    override val sampleRate: Int
    override val channels: Int
    override val frames: Long

    private val float: Boolean
    private val bytesPerSample: Int
    private val frameBytes: Int
    private val dataStart: Long
    private var frame = 0L
    private var buffer = ByteArray(0)

    init {
        try {
            val riff = ByteArray(12)
            raf.readFully(riff)
            var format = 0
            var rate = 0
            var width = 0
            var bits = 0
            var start = -1L
            var length = 0L
            // The chunks, in the order the file has them, until the sound.
            while (start < 0 && raf.filePointer + 8 <= raf.length()) {
                val head = ByteArray(8)
                raf.readFully(head)
                val id = String(head, 0, 4, Charsets.ISO_8859_1)
                val size = ByteBuffer.wrap(head, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val body = raf.filePointer
                when (id) {
                    "fmt " -> {
                        if (size < 16) throw UnplayableFile("WAV: a format chunk of $size bytes")
                        val fmt = ByteArray(minOf(size, 40L).toInt())
                        raf.readFully(fmt)
                        val b = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        format = b.getShort(0).toInt() and 0xFFFF
                        width = b.getShort(2).toInt() and 0xFFFF
                        rate = b.getInt(4)
                        bits = b.getShort(14).toInt() and 0xFFFF
                        // Extensible: the real format is the first two bytes of the sub-format.
                        if (format == 0xFFFE && fmt.size >= 26) format = b.getShort(24).toInt() and 0xFFFF
                    }
                    "data" -> {
                        start = body
                        // A file still being written, or cut short, says more than it holds.
                        length = minOf(size, raf.length() - body)
                    }
                }
                // Chunks are padded to an even length.
                if (start < 0) raf.seek(body + size + (size and 1L))
            }
            if (start < 0 || rate <= 0 || width <= 0) throw UnplayableFile("WAV: no sound in it")
            float = when (format) {
                1 -> false
                3 -> true
                else -> throw UnplayableFile("WAV: format $format is not PCM")
            }
            if (float && bits != 32 && bits != 64 || !float && bits !in intArrayOf(8, 16, 24, 32)) {
                throw UnplayableFile("WAV: $bits bits")
            }
            sampleRate = rate
            channels = width
            bytesPerSample = bits / 8
            frameBytes = bytesPerSample * width
            dataStart = start
            frames = length / frameBytes
            raf.seek(dataStart)
        } catch (e: Exception) {
            raf.close()
            throw e as? UnplayableFile ?: UnplayableFile("WAV: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    override fun read(out: FloatArray, frames: Int): Int {
        val want = minOf(frames.toLong(), this.frames - frame, (out.size / channels).toLong()).toInt()
        if (want <= 0) return 0
        val bytes = want * frameBytes
        if (buffer.size < bytes) buffer = ByteArray(bytes)
        raf.readFully(buffer, 0, bytes)
        val b = ByteBuffer.wrap(buffer, 0, bytes).order(ByteOrder.LITTLE_ENDIAN)
        val n = want * channels
        when {
            float && bytesPerSample == 4 -> for (i in 0 until n) out[i] = b.getFloat(i * 4)
            float -> for (i in 0 until n) out[i] = b.getDouble(i * 8).toFloat()
            bytesPerSample == 1 -> for (i in 0 until n) out[i] = ((buffer[i].toInt() and 0xFF) - 128) / 128f
            bytesPerSample == 2 -> for (i in 0 until n) out[i] = b.getShort(i * 2) / 32768f
            bytesPerSample == 3 -> for (i in 0 until n) {
                val o = i * 3
                val v = (buffer[o].toInt() and 0xFF) or ((buffer[o + 1].toInt() and 0xFF) shl 8) or (buffer[o + 2].toInt() shl 16)
                out[i] = v / 8388608f
            }
            else -> for (i in 0 until n) out[i] = b.getInt(i * 4) / 2147483648f
        }
        frame += want
        return want
    }

    override fun seek(frame: Long): Long {
        this.frame = frame.coerceIn(0L, frames)
        raf.seek(dataStart + this.frame * frameBytes)
        return this.frame
    }

    override fun close() = raf.close()
}
