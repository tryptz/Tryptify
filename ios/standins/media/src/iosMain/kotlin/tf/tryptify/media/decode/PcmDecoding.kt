package tf.tryptify.media.decode

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import tf.tryptify.media.PcmDecodeException

/**
 * A song read on the caller's own thread, for whoever wants all of its sound
 * (a waveform, a clip, a transcript) or only to know what it is.
 */
class SongReader private constructor(private val source: DataSource, private val uri: Uri, local: Boolean) {
    internal val session = NativeSession(local, false)
    private val buffer = ByteArray(Loader.CHUNK)
    private var length = -1L
    private var isOpen = false
    private var closed = false

    private fun openAt(position: Long) {
        shut()
        isOpen = true
        val left = source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
        if (position == 0L) length = if (left == C.LENGTH_UNSET.toLong()) -1 else left
        session.source(length, length >= 0, 0)
    }

    private fun shut() {
        if (!isOpen) return
        isOpen = false
        FileLoader.closeQuietly(source)
    }

    /** Brings what the session lacks. */
    private fun bring() {
        val plan = session.plan(AHEAD, 0)
        if (plan == NativeSession.WAIT) return
        if (plan >= 0) openAt(plan)
        val n = source.read(buffer, 0, buffer.size)
        if (n == C.RESULT_END_OF_INPUT) session.endOfInput() else session.feed(buffer, n)
    }

    /** Asks [step] until it no longer lacks bytes. */
    private inline fun run(step: () -> Int): Int {
        var idle = 0
        while (true) {
            val result = step()
            if (result == NativeSession.FAILED) throw failure()
            if (result != NativeSession.STARVED) return result
            if (idle++ > MOST_TURNS) throw IOException("The song makes no sense")
            bring()
        }
    }

    private fun failure(): Exception =
        if (session.unsupported()) PcmDecodeException(session.error(), unsupported = true)
        else ParserException.createForMalformedContainer(session.error(), null)

    /** Reads as far as knowing the tracks, whether or not they can be decoded. */
    internal fun probe(): List<NativeTrack> {
        run { session.probe() }
        return session.tracks()
    }

    /** Reads as far as the first sound. */
    internal fun prepare(): NativeFormat {
        run { session.prepare() }
        return session.format()
    }

    /**
     * Fills [into] from its position with whole frames and moves it on. The
     * frames, or -1 at the end. -2: the sound is of another shape from here on.
     */
    internal fun read(into: ByteBuffer, frameBytes: Int): Int {
        while (true) {
            val room = into.remaining() - into.remaining() % frameBytes
            if (room == 0) return 0
            when (val result = run { session.read(into, into.position(), room) }) {
                NativeSession.TAGS -> session.tags()
                NativeSession.ENCODED -> session.encoded { _, _ -> }
                NativeSession.END, NativeSession.FORMAT_CHANGED -> return result
                else -> {
                    into.position(into.position() + result * frameBytes)
                    return result
                }
            }
        }
    }

    /** The next undecoded packet and its time, or null at the end. */
    internal fun packet(): Pair<ByteArray, Long>? {
        var out: Pair<ByteArray, Long>? = null
        run {
            out = session.packet()
            if (out != null) 1 else session.packetResult
        }
        return out
    }

    fun close() {
        if (closed) return
        closed = true
        shut()
        session.destroy()
    }

    companion object {
        private const val AHEAD = 4L * 1024 * 1024
        private const val MOST_TURNS = 1_000_000

        /** Throws the DataSource's IOException when [uri] is not there. */
        fun open(context: Context, uri: Uri): SongReader {
            val scheme = uri.scheme?.lowercase()
            val reader = SongReader(DefaultDataSource.Factory(context).createDataSource(), uri, scheme != "http" && scheme != "https")
            try {
                reader.openAt(0)
            } catch (e: Exception) {
                reader.close()
                throw e
            }
            return reader
        }
    }
}

/** Whole songs decoded in the background, as android.media's decoders do for the phone. */
object PcmDecoding {
    fun interface Sink {
        /** [samples]: interleaved, good until this returns. False stops the decoding. */
        fun onBlock(samples: FloatArray, frames: Int): Boolean
    }

    class Shape(val sampleRate: Int, val channels: Int, /** 0 when not known. */ val durationUs: Long)

    /** Decodes [uri] from its start, [onShape] first. The frames given. */
    fun decode(context: Context, uri: Uri, maxFrames: Long = Long.MAX_VALUE, onShape: (Shape) -> Unit = {}, sink: Sink): Long {
        val reader = SongReader.open(context, uri)
        try {
            var format = reader.prepare()
            onShape(Shape(format.sampleRate, format.channels, maxOf(0L, format.durationUs)))
            val bytes = ByteBuffer.allocateDirect(BLOCK * MOST_CHANNELS * 4).order(ByteOrder.nativeOrder())
            var samples = FloatArray(0)
            var done = 0L
            while (done < maxFrames) {
                bytes.clear()
                bytes.limit(minOf(BLOCK.toLong(), maxFrames - done).toInt() * format.frameBytes)
                val frames = reader.read(bytes, format.frameBytes)
                if (frames == NativeSession.END) break
                if (frames == NativeSession.FORMAT_CHANGED) {
                    // The shape told holds for all of it: what comes after is another song's.
                    val next = reader.session.format()
                    if (next.sampleRate != format.sampleRate || next.channels != format.channels) break
                    format = next
                    continue
                }
                bytes.flip()
                val count = frames * format.channels
                if (samples.size < count) samples = FloatArray(count)
                if (format.float) bytes.asFloatBuffer().get(samples, 0, count)
                else for (i in 0 until count) samples[i] = bytes.getShort(i * 2) / 32768f
                done += frames
                if (!sink.onBlock(samples, frames)) break
            }
            return done
        } finally {
            reader.close()
        }
    }

    /** A short sound, whole. [mostSeconds] of it at most. */
    class Clip(val samples: FloatArray, val sampleRate: Int, val channels: Int) {
        val frames: Int get() = samples.size / channels
    }

    fun clip(context: Context, uri: Uri, mostSeconds: Int): Clip {
        var shape: Shape? = null
        val blocks = ArrayList<FloatArray>()
        decode(context, uri, onShape = { shape = it }) { samples, frames ->
            blocks += samples.copyOf(frames * shape!!.channels)
            blocks.sumOf { it.size.toLong() } < mostSeconds.toLong() * shape!!.sampleRate * shape!!.channels
        }
        val made = shape ?: throw IOException("no sound")
        val all = FloatArray(blocks.sumOf { it.size })
        var at = 0
        for (block in blocks) {
            block.copyInto(all, at)
            at += block.size
        }
        return Clip(all, made.sampleRate, made.channels)
    }

    private const val BLOCK = 4096
    private const val MOST_CHANNELS = 32
}
