package tf.monochrome.android.audio.scratch

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The record under the scratch: the last [SECONDS] of what was heard, as
 * stereo, for [ScratchVoice] to play at the speed of a finger.
 *
 * A pass-through stage beside the spectrum analyzer in all three of the
 * player's chains (PlaybackService): after the EQ, so it is the sound as
 * heard, and before the speed stages, so a frame of it is a frame of the
 * song's time. Wider streams give their first two channels with the centre
 * in both; a rate over [MAX_RATE] is kept at an integer fraction of itself.
 *
 * It records only while [recording] (the 3D spectrogram on the cover), so
 * the 3 MB ring exists only then.
 *
 * Where in the song a frame is: the sink tells it the time of each buffer it
 * takes in ([noteInput]) and the time being heard ([noteHeard]), both in its
 * own media time. The first frames processed under a new buffer's time are
 * anchored to that time; [heardFrame] counts back from the newest anchor. A
 * buffer still waiting in a stage before this one makes the anchor late by
 * at most that buffer, tens of milliseconds, which no scratch can hear.
 */
@OptIn(UnstableApi::class)
@Singleton
class ScratchTape @Inject constructor() : AudioProcessor {

    /** Whether frames are kept. Off, the ring is let go and nothing is copied. */
    @Volatile var recording: Boolean = false
        set(value) {
            field = value
            if (!value) {
                ring = null
                written = 0L
            }
        }

    @Volatile private var ring: FloatArray? = null
    /** Frames kept since the last flush; the newest is written - 1. */
    @Volatile var written: Long = 0L
        private set
    /** Bumped at every flush: a reader holding an older one stops. */
    @Volatile var generation: Int = 0
        private set
    /** The rate frames are kept at. */
    @Volatile var rate: Int = 0
        private set

    private var pendingFormat = AudioFormat.NOT_SET
    private var inputFormat = AudioFormat.NOT_SET
    private var decimate = 1
    private var phase = 0
    private var buffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputEnded = false

    private val lock = Any()
    @Volatile private var inputPtsUs = C.TIME_UNSET
    private var anchoredPtsUs = C.TIME_UNSET
    private var anchorFrame = 0L
    private var anchorUs = C.TIME_UNSET
    @Volatile private var heardUs = C.TIME_UNSET

    /** The sink is taking in a buffer that starts at [ptsUs], in its media time. */
    fun noteInput(ptsUs: Long) {
        inputPtsUs = ptsUs
    }

    /** The sink is being heard at [positionUs], in the same media time. */
    fun noteHeard(positionUs: Long) {
        heardUs = positionUs
    }

    /**
     * The frame being heard now, between the oldest kept and the newest, or
     * null with nothing kept or nothing yet anchored.
     */
    fun heardFrame(): Double? {
        val r = rate
        val n = written
        if (r <= 0 || n <= 0L || ring == null) return null
        val heard = heardUs
        val (frame, at) = synchronized(lock) { anchorFrame to anchorUs }
        if (heard == C.TIME_UNSET || at == C.TIME_UNSET) return null
        val f = frame + (heard - at) * r / 1_000_000.0
        return f.coerceIn(oldest().toDouble(), (n - 1).toDouble())
    }

    /** The oldest frame still kept. */
    fun oldest(): Long = (written - capacityFrames() + GUARD_FRAMES).coerceAtLeast(0L)

    /** Frames the ring holds. */
    fun capacityFrames(): Long = (ring?.size ?: 0) / 2L

    /**
     * Left and right at [frame] (between kept frames: cubic between the four
     * around it) into [out], or false when the tape moved on under the
     * reader ([gen] is not the current one) or holds nothing there.
     */
    fun read(frame: Double, gen: Int, out: FloatArray): Boolean {
        val r = ring ?: return false
        if (gen != generation) return false
        val cap = r.size / 2
        val i = kotlin.math.floor(frame).toLong()
        if (i - 1 < oldest() || i + 2 > written - 1) return false
        val t = (frame - i).toFloat()
        for (ch in 0..1) {
            val y0 = r[((((i - 1) % cap).toInt()) * 2) + ch]
            val y1 = r[((((i) % cap).toInt()) * 2) + ch]
            val y2 = r[((((i + 1) % cap).toInt()) * 2) + ch]
            val y3 = r[((((i + 2) % cap).toInt()) * 2) + ch]
            out[ch] = hermite(y0, y1, y2, y3, t)
        }
        return true
    }

    // --- AudioProcessor: a pass-through ---

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        pendingFormat = inputAudioFormat
        return inputAudioFormat
    }

    override fun isActive(): Boolean =
        pendingFormat != AudioFormat.NOT_SET || inputFormat != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val float = inputFormat.encoding == C.ENCODING_PCM_FLOAT
        val channels = inputFormat.channelCount
        val bytesPerSample = if (float) 4 else 2
        val frameSize = bytesPerSample * channels
        val frames = if (frameSize > 0) inputBuffer.remaining() / frameSize else 0
        if (frames <= 0) {
            outputBuffer = AudioProcessor.EMPTY_BUFFER
            return
        }
        val start = inputBuffer.position()
        if (recording && channels > 0) keep(inputBuffer, start, frames, channels, frameSize, float)

        val bytes = frames * frameSize
        val out = if (buffer.capacity() < bytes) {
            ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).also { buffer = it }
        } else {
            buffer.clear(); buffer
        }
        val limit = inputBuffer.limit()
        inputBuffer.limit(start + bytes)
        out.put(inputBuffer)
        inputBuffer.limit(limit)
        out.flip()
        outputBuffer = out
    }

    private fun keep(input: ByteBuffer, start: Int, frames: Int, channels: Int, frameSize: Int, float: Boolean) {
        val r = ring ?: FloatArray(ringFloats(inputFormat.sampleRate / decimate)).also { ring = it }
        val cap = r.size / 2
        val pts = inputPtsUs
        if (pts != anchoredPtsUs && pts != C.TIME_UNSET) {
            // The first frames under this buffer's time: frame `written`
            // stands at its start (less the frames this call skips for the
            // fraction kept).
            synchronized(lock) {
                anchorFrame = written
                anchorUs = pts + (if (phase == 0) 0L else (decimate - phase) * 1_000_000L / inputFormat.sampleRate)
            }
            anchoredPtsUs = pts
        }
        var w = written
        for (f in 0 until frames) {
            if (phase != 0) {
                phase = (phase + 1) % decimate
                continue
            }
            phase = (phase + 1) % decimate
            val off = start + f * frameSize
            var l: Float
            var rr: Float
            var c = 0f
            if (float) {
                l = input.getFloat(off)
                rr = if (channels > 1) input.getFloat(off + 4) else l
                if (channels > 2) c = input.getFloat(off + 8)
            } else {
                l = input.getShort(off) / 32768f
                rr = if (channels > 1) input.getShort(off + 2) / 32768f else l
                if (channels > 2) c = input.getShort(off + 4) / 32768f
            }
            if (channels > 2) {
                l += CENTRE * c
                rr += CENTRE * c
            }
            val at = ((w % cap).toInt()) * 2
            r[at] = l
            r[at + 1] = rr
            w++
        }
        written = w
    }

    override fun getOutput(): ByteBuffer {
        val b = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return b
    }

    override fun queueEndOfStream() {
        inputEnded = true
    }

    override fun isEnded(): Boolean = inputEnded && outputBuffer === AudioProcessor.EMPTY_BUFFER

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        if (pendingFormat != AudioFormat.NOT_SET) {
            if (pendingFormat.sampleRate != inputFormat.sampleRate) ring = null
            inputFormat = pendingFormat
            pendingFormat = AudioFormat.NOT_SET
        }
        decimate = decimationFor(inputFormat.sampleRate)
        rate = if (inputFormat.sampleRate > 0) inputFormat.sampleRate / decimate else 0
        // A flush is a seek, a new stream or a new format: what was kept is
        // another place in the song now.
        generation++
        written = 0L
        phase = 0
        synchronized(lock) {
            anchorFrame = 0L
            anchorUs = C.TIME_UNSET
        }
        anchoredPtsUs = C.TIME_UNSET
    }

    override fun reset() {
        flush()
        pendingFormat = AudioFormat.NOT_SET
        inputFormat = AudioFormat.NOT_SET
        buffer = AudioProcessor.EMPTY_BUFFER
        ring = null
        rate = 0
    }

    companion object {
        /** How much is kept: a long pull back on a record, and no more. */
        const val SECONDS = 8
        /** Above this, every second, third or fourth frame is kept. */
        const val MAX_RATE = 48_000
        /** Frames at the oldest end a reader stays clear of, being written over. */
        const val GUARD_FRAMES = 4_096L
        /** The centre's share in each side of a wider stream. */
        const val CENTRE = 0.7071f

        /** The integer fraction of [sampleRate] kept: the smallest that is at most [MAX_RATE]. */
        fun decimationFor(sampleRate: Int): Int =
            if (sampleRate <= MAX_RATE) 1 else (sampleRate + MAX_RATE - 1) / MAX_RATE

        /** The ring's size in floats at a kept [rate]: [SECONDS] of stereo. */
        fun ringFloats(rate: Int): Int = SECONDS * rate.coerceAtLeast(1) * 2

        /** Catmull-Rom between [y1] and [y2] at [t], with their neighbours. */
        fun hermite(y0: Float, y1: Float, y2: Float, y3: Float, t: Float): Float {
            val c1 = 0.5f * (y2 - y0)
            val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
            val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
            return ((c3 * t + c2) * t + c1) * t + y1
        }
    }
}
