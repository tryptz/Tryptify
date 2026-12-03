package tf.tryptify.desktop.audio

import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.Header
import javazoom.jl.decoder.SampleBuffer
import java.io.BufferedInputStream
import java.io.File

/**
 * An MP3 file, decoded by JLayer (pure Java).
 *
 * An MP3 does not say how long it is, so the file is walked once, headers
 * only, when it is opened: that is also what a seek does to get to its
 * frame, since a frame's place in the file is known only by passing the
 * ones before it. The few frames before the one asked for are decoded and
 * thrown away, because a frame leans on the ones before it.
 */
class Mp3Source(private val file: File) : AudioSource {
    override val sampleRate: Int
    override val channels: Int
    override val frames: Long

    private val perFrame: Int
    private var stream: Bitstream
    private var decoder = Decoder()
    private var block = ShortArray(0)
    private var blockLen = 0
    private var blockPos = 0
    private var ended = false

    init {
        var opened: Bitstream? = null
        try {
            val scan = open()
            opened = scan
            val first = scan.readFrame() ?: throw UnplayableFile("MP3: no frame in it")
            sampleRate = first.frequency()
            channels = if (first.mode() == Header.SINGLE_CHANNEL) 1 else 2
            perFrame = samplesIn(first)
            var count = 0L
            var header: Header? = first
            while (header != null) {
                count++
                scan.closeFrame()
                header = try {
                    scan.readFrame()
                } catch (e: Exception) {
                    null
                }
            }
            scan.close()
            opened = null
            frames = count * perFrame
            stream = open()
        } catch (e: Exception) {
            runCatching { opened?.close() }
            throw e as? UnplayableFile ?: UnplayableFile("MP3: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    private fun open(): Bitstream = Bitstream(BufferedInputStream(file.inputStream(), 1 shl 16))

    private fun samplesIn(h: Header): Int = when (h.layer()) {
        1 -> 384
        2 -> 1152
        else -> if (h.version() == Header.MPEG1) 1152 else 576
    }

    /** The next frame, decoded into [block], or false at the end. */
    private fun nextBlock(): Boolean {
        if (ended) return false
        try {
            val header = stream.readFrame()
            if (header == null) {
                ended = true
                return false
            }
            val out = decoder.decodeFrame(header, stream) as SampleBuffer
            val n = out.bufferLength
            if (block.size < n) block = ShortArray(n)
            System.arraycopy(out.buffer, 0, block, 0, n)
            // A mono file can still be handed back as two channels by a decoder set that way; this one is not.
            blockLen = n / maxOf(1, out.channelCount) * channels
            blockPos = 0
            stream.closeFrame()
            return true
        } catch (e: Exception) {
            // A cut file ends where it was cut.
            ended = true
            return false
        }
    }

    override fun read(out: FloatArray, frames: Int): Int {
        val want = minOf(frames, out.size / channels) * channels
        var done = 0
        while (done < want) {
            if (blockPos >= blockLen && !nextBlock()) break
            val n = minOf(want - done, blockLen - blockPos)
            for (i in 0 until n) out[done + i] = block[blockPos + i] / 32768f
            blockPos += n
            done += n
        }
        return done / channels
    }

    override fun seek(frame: Long): Long {
        val target = frame.coerceIn(0L, frames)
        runCatching { stream.close() }
        stream = open()
        decoder = Decoder()
        ended = false
        blockLen = 0
        blockPos = 0
        val index = target / perFrame
        val warm = minOf(index, WARM_UP)
        // Past the frames before it, headers only.
        var passed = 0L
        try {
            while (passed < index - warm) {
                stream.readFrame() ?: break
                stream.closeFrame()
                passed++
            }
        } catch (e: Exception) {
            ended = true
            return passed * perFrame
        }
        // The ones it leans on: decoded, not kept.
        while (passed < index) {
            if (!nextBlock()) return passed * perFrame
            passed++
        }
        blockLen = 0
        blockPos = 0
        if (!nextBlock()) return passed * perFrame
        blockPos = ((target - index * perFrame).toInt() * channels).coerceIn(0, blockLen)
        return index * perFrame + blockPos / channels
    }

    override fun close() {
        runCatching { stream.close() }
    }

    private companion object {
        /** Frames decoded before the one asked for: the bit reservoir reaches back a few. */
        const val WARM_UP = 4L
    }
}
