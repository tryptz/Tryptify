package tf.tryptify.desktop.audio

import org.jflac.ChannelData
import org.jflac.FLACDecoder
import org.jflac.frame.Frame
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.io.SequenceInputStream

/**
 * A FLAC file, decoded by jFLAC (pure Java, so it runs the same on every
 * machine the tests do).
 *
 * Seeking is this file's own. A FLAC frame says which sample it starts at,
 * so: look where the frame would be if every frame were the same size, read
 * the first frame found from there, step back while it starts after the
 * place asked for, then decode forward to it. Each look is a decoder of its
 * own over the file from that byte on, with the stream's description put in
 * front of it. jFLAC's decoder was not made to be moved: sent back after it
 * had reached the end, it looked for a frame for ever.
 */
class FlacSource(private val file: File) : AudioSource {
    override val sampleRate: Int
    override val channels: Int
    override val frames: Long

    private val scale: Float
    private val fileLength: Long = file.length()

    /** "fLaC" and the stream's description, marked as the last block: what a decoder needs before any frame. */
    private val header: ByteArray

    /** Where the first frame starts. */
    private val audioStart: Long

    private var input: InputStream
    private var decoder: FLACDecoder
    private var data: Array<ChannelData>? = null
    private var blockLen = 0
    private var blockPos = 0
    private var ended = false

    init {
        var opened: InputStream? = null
        try {
            val first = BufferedInputStream(FileInputStream(file), BUFFER)
            opened = first
            val d = FLACDecoder(first)
            d.readMetadata()
            val info = d.streamInfo ?: throw UnplayableFile("FLAC: no stream info")
            sampleRate = info.sampleRate
            channels = info.channels
            frames = if (info.totalSamples > 0) info.totalSamples else -1L
            if (sampleRate <= 0 || channels <= 0 || info.bitsPerSample !in 4..32) throw UnplayableFile("FLAC: an empty stream info")
            scale = 1f / (1L shl (info.bitsPerSample - 1)).toFloat()
            header = describe()
            audioStart = d.totalBytesRead
            input = first
            decoder = d
        } catch (e: Exception) {
            runCatching { opened?.close() }
            throw e as? UnplayableFile ?: UnplayableFile("FLAC: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    /** The 42 bytes every FLAC stream starts with, read from the file itself, past an ID3 tag if one is in front. */
    private fun describe(): ByteArray = RandomAccessFile(file, "r").use { raf ->
        val magic = ByteArray(10)
        raf.readFully(magic)
        var at = 0L
        if (magic[0] == 'I'.code.toByte() && magic[1] == 'D'.code.toByte() && magic[2] == '3'.code.toByte()) {
            at = 10L + (((magic[6].toInt() and 0x7F) shl 21) or ((magic[7].toInt() and 0x7F) shl 14) or
                ((magic[8].toInt() and 0x7F) shl 7) or (magic[9].toInt() and 0x7F))
        }
        val out = ByteArray(42)
        raf.seek(at)
        raf.readFully(out)
        // The first block's own header: type 0 (the description), and now the last one.
        out[4] = 0x80.toByte()
        out
    }

    /** A decoder that starts looking for a frame at [byte] of the file. */
    private fun openAt(byte: Long) {
        runCatching { input.close() }
        val body = FileInputStream(file)
        var left = byte
        while (left > 0) {
            val skipped = body.skip(left)
            if (skipped <= 0) break
            left -= skipped
        }
        input = SequenceInputStream(ByteArrayInputStream(header), BufferedInputStream(body, BUFFER))
        decoder = FLACDecoder(input)
        decoder.readMetadata()
        data = null
        blockLen = 0
        blockPos = 0
        ended = false
    }

    /** The sample [frame] starts at. jFLAC works it out for a stream that numbers its frames instead. */
    private fun startOf(frame: Frame): Long = frame.header.sampleNumber

    private fun nextBlock(): Frame? {
        if (ended) return null
        val frame = try {
            decoder.readNextFrame()
        } catch (e: Exception) {
            null
        }
        if (frame == null) {
            ended = true
            blockLen = 0
            blockPos = 0
            return null
        }
        data = decoder.channelData
        blockLen = frame.header.blockSize
        blockPos = 0
        return frame
    }

    override fun read(out: FloatArray, frames: Int): Int {
        val want = minOf(frames, out.size / channels)
        var done = 0
        while (done < want) {
            if (blockPos >= blockLen && nextBlock() == null) break
            val data = data ?: break
            val n = minOf(want - done, blockLen - blockPos)
            for (c in 0 until channels) {
                val from = data[c].output
                var o = done * channels + c
                for (i in blockPos until blockPos + n) {
                    out[o] = from[i] * scale
                    o += channels
                }
            }
            blockPos += n
            done += n
        }
        return done
    }

    override fun seek(frame: Long): Long {
        val total = frames
        val target = if (total > 0) frame.coerceIn(0L, total) else maxOf(0L, frame)
        if (total > 0 && target >= total) {
            ended = true
            blockLen = 0
            blockPos = 0
            return total
        }
        val span = (fileLength - audioStart).coerceAtLeast(1L)
        var guess = if (total > 0) audioStart + (span.toDouble() * target / total).toLong() - BACK else audioStart
        var back = BACK
        var start = -1L
        for (attempt in 0 until TRIES) {
            guess = guess.coerceIn(audioStart, fileLength)
            openAt(guess)
            val found = nextBlock()
            val at = found?.let(::startOf) ?: Long.MAX_VALUE
            // A frame at a place that cannot be (a stray sync inside another frame) is not one.
            val sane = found != null && at >= 0 && (total <= 0 || at < total)
            if (sane && at <= target) {
                start = at
                break
            }
            if (guess <= audioStart) break
            guess -= back
            back *= 4
        }
        if (start < 0) {
            // From the first frame, then: slow, and always right.
            openAt(audioStart)
            val first = nextBlock() ?: return target
            start = startOf(first)
        }
        // Forward to the block that holds the place.
        while (start + blockLen <= target) {
            val next = nextBlock() ?: return start + blockLen
            start = startOf(next)
        }
        blockPos = (target - start).toInt().coerceIn(0, blockLen)
        return start + blockPos
    }

    override fun close() {
        runCatching { input.close() }
    }

    private companion object {
        const val BUFFER = 1 shl 16

        /** How far before the estimated place the first look starts: a few frames of any FLAC. */
        const val BACK = 96L * 1024L
        const val TRIES = 8
    }
}
