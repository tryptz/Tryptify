package tf.tryptify.desktop.audio

import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.SourceDataLine
import kotlin.random.Random

/**
 * Where the sound goes: stereo floats in, at the song's own rate.
 *
 * [SystemOutput] is Windows' shared mixer through Java Sound. It is the
 * plain way out, not the last one: a USB DAC is to be driven through ASIO
 * and WASAPI exclusive, natively, and those are an [AudioOutput] too
 * (docs/windows-port.md).
 */
interface AudioOutput : AutoCloseable {
    /** Whether anything is heard: false for a machine with no sound device. */
    val audible: Boolean

    /** Opens for stereo at [sampleRate]. False when the device will not take it. */
    fun open(sampleRate: Int): Boolean

    /** Takes [frames] stereo frames from [stereo], waiting while the device is full. */
    fun write(stereo: FloatArray, frames: Int)

    /** Frames that have gone out to the listener since [open]. */
    val played: Long

    /** Frames taken by [write] since [open]: [played] follows it by what the device still holds. */
    val written: Long

    fun pause()
    fun resume()

    /** Throws away what was written and not yet heard (a seek, a new song). */
    fun flush()

    /** Waits until everything written has been heard. */
    fun drain()

    override fun close()
}

/** Makes the output for a song: the system's, or a silent one that keeps time where there is none. */
fun interface OutputFactory {
    fun open(sampleRate: Int): AudioOutput

    companion object {
        val System = OutputFactory { rate ->
            val line = SystemOutput()
            if (line.open(rate)) line else SilentOutput().also { it.open(rate) }
        }
    }
}

/** Windows' shared mixer (or any machine's), through Java Sound. */
class SystemOutput : AudioOutput {
    private var line: SourceDataLine? = null
    private var bytes = ByteArray(0)
    private var sampleBytes = 2
    private var total = 0L
    private val dither = Random(0x7279)

    override val audible: Boolean get() = true

    override fun open(sampleRate: Int): Boolean {
        close()
        // 24 bits where the device takes them, else 16 with dither.
        for (bits in intArrayOf(24, 16)) {
            val width = bits / 8
            val format = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, sampleRate.toFloat(), bits, 2, width * 2, sampleRate.toFloat(), false)
            val opened = runCatching {
                val info = DataLine.Info(SourceDataLine::class.java, format)
                if (!AudioSystem.isLineSupported(info)) return@runCatching null
                val l = AudioSystem.getLine(info) as SourceDataLine
                // About a tenth of a second: short enough that pause and seek answer at once.
                l.open(format, (sampleRate / 10) * width * 2)
                l.start()
                l
            }.getOrNull() ?: continue
            line = opened
            sampleBytes = width
            total = 0L
            return true
        }
        return false
    }

    override fun write(stereo: FloatArray, frames: Int) {
        val line = line ?: return
        val n = frames * 2
        val size = n * sampleBytes
        if (bytes.size < size) bytes = ByteArray(size)
        if (sampleBytes == 3) {
            for (i in 0 until n) {
                val v = (stereo[i].coerceIn(-1f, 1f) * 8388607f).toInt()
                bytes[i * 3] = v.toByte()
                bytes[i * 3 + 1] = (v shr 8).toByte()
                bytes[i * 3 + 2] = (v shr 16).toByte()
            }
        } else {
            for (i in 0 until n) {
                // Triangular dither, one step wide: what 16 bits cannot hold becomes hiss, not distortion.
                val noise = dither.nextFloat() - dither.nextFloat()
                val v = Math.round(stereo[i].coerceIn(-1f, 1f) * 32767f + noise).coerceIn(-32768, 32767)
                bytes[i * 2] = v.toByte()
                bytes[i * 2 + 1] = (v shr 8).toByte()
            }
        }
        var off = 0
        while (off < size) {
            val took = line.write(bytes, off, size - off)
            if (took <= 0) break
            off += took
        }
        total += off / (sampleBytes * 2)
    }

    override val played: Long get() = line?.longFramePosition ?: 0L
    override val written: Long get() = total

    override fun pause() {
        line?.stop()
    }

    override fun resume() {
        line?.start()
    }

    override fun flush() {
        val line = line ?: return
        // What was flushed never plays, so it is not owed to [played] either.
        line.stop()
        line.flush()
        total = line.longFramePosition
        line.start()
    }

    override fun drain() {
        line?.drain()
    }

    override fun close() {
        line?.let { runCatching { it.stop(); it.flush(); it.close() } }
        line = null
    }
}

/**
 * No device: the song still runs at its own pace, heard by nobody, so the
 * window (the place in the song, the spectrogram) behaves as it would.
 */
class SilentOutput(private val now: () -> Long = System::nanoTime) : AudioOutput {
    private var rate = 48_000
    private var total = 0L
    /** Frames heard up to [since], and the clock then; null while paused. */
    private var heard = 0L
    private var since: Long? = null

    override val audible: Boolean get() = false

    val paused: Boolean @Synchronized get() = since == null

    override fun open(sampleRate: Int): Boolean {
        rate = sampleRate
        total = 0L
        heard = 0L
        since = now()
        return true
    }

    override val played: Long
        @Synchronized get() {
            val from = since ?: return heard
            return minOf(total, heard + (now() - from) * rate / 1_000_000_000L)
        }

    override val written: Long @Synchronized get() = total

    override fun write(stereo: FloatArray, frames: Int) {
        synchronized(this) { total += frames }
        // Full at a tenth of a second, like the real one.
        while (true) {
            val ahead = synchronized(this) { if (since == null) 0L else total - played }
            val over = ahead - rate / 10
            if (over <= 0) return
            Thread.sleep((over * 1000L / rate).coerceIn(1L, 50L))
        }
    }

    @Synchronized
    override fun pause() {
        heard = played
        since = null
    }

    @Synchronized
    override fun resume() {
        if (since == null) since = now()
    }

    @Synchronized
    override fun flush() {
        heard = played
        total = heard
        if (since != null) since = now()
    }

    override fun drain() {
        while (true) {
            val left = synchronized(this) { if (since == null) 0L else total - played }
            if (left <= 0) return
            Thread.sleep((left * 1000L / rate).coerceIn(1L, 50L))
        }
    }

    override fun close() = Unit
}
