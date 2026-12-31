package tf.tryptify.selftest

import java.nio.ByteBuffer
import kotlin.math.abs
import platform.Foundation.NSLock
import tf.tryptify.media.output.AudioOutputs

/** Listens to what the player gives the output: how loud it is, and how high. */
internal object Ear : AudioOutputs.Tap {
    class Heard(val frames: Long, val peak: Float, val hertz: Float, val rate: Int) {
        override fun toString() = "$frames frames at $rate Hz, peak $peak, $hertz Hz"
    }

    private val lock = NSLock()
    private var frames = 0L
    private var peak = 0f
    private var rate = 0

    // Ways up through zero, the first and the last of them, and whether the wave has been well below since.
    private var ups = 0
    private var firstUp = 0L
    private var lastUp = 0L
    private var below = false

    fun reset() {
        lock.lock()
        frames = 0
        peak = 0f
        ups = 0
        below = false
        lock.unlock()
    }

    fun heard(): Heard {
        lock.lock()
        val hertz = if (ups > 1) (ups - 1).toFloat() * rate / (lastUp - firstUp) else 0f
        val heard = Heard(frames, peak, hertz, rate)
        lock.unlock()
        return heard
    }

    override fun heard(data: ByteBuffer, offset: Int, frames: Int, channels: Int, sampleRate: Int, float: Boolean) {
        lock.lock()
        rate = sampleRate
        val step = channels * if (float) 4 else 2
        var at = offset
        for (i in 0 until frames) {
            // By the byte: the buffer may be set to either order, and the sound is always little endian.
            fun byte(n: Int) = data.get(at + n).toInt() and 0xFF
            val low = byte(0) or (byte(1) shl 8)
            val v = if (float) Float.fromBits(low or (byte(2) shl 16) or (byte(3) shl 24)) else low.toShort() / 32768f
            at += step
            if (abs(v) > peak) peak = abs(v)
            if (v < -0.01f) below = true
            if (below && v >= 0f) {
                below = false
                lastUp = this.frames + i
                if (ups++ == 0) firstUp = lastUp
            }
        }
        this.frames += frames
        lock.unlock()
    }
}
