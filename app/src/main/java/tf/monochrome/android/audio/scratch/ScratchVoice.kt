package tf.monochrome.android.audio.scratch

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** What a scratch is played from: frames between [oldest] and [newest], read between them. */
interface ScratchSource {
    val oldest: Long
    val newest: Long
    /** Left and right at [frame] into [out]; false when there is nothing there. */
    fun read(frame: Double, out: FloatArray): Boolean
}

/**
 * The record under the finger, as sound: a place on the tape that follows
 * where the finger has put it, the speed it moves at being the speed the
 * sound plays at, backwards too. Free of Android, so it is held to numbers
 * (`ScratchFollowerTest`).
 *
 * The place follows the finger's with a [FOLLOW_S] lag, so a touch screen's
 * steps (one place a frame) become a glide, and the speed is smoothed over
 * [SPEED_S] on top. Holding still is silence, as a stopped record is: the
 * level follows the speed up to full at [FULL_SPEED] of normal, and a 20 Hz
 * high-pass keeps a held sample from standing as an offset.
 *
 * [step] is tape frames per output frame at normal speed (the tape's rate
 * over the output's).
 */
class ScratchFollower(private val step: Double, private val outputRate: Int) {
    var position = 0.0
        private set
    /** Tape frames per output frame; 1 is the record at its own speed (times [step]). */
    var speed = 0.0
        private set
    private var level = 0f
    private val follow = 1.0 / (FOLLOW_S * outputRate)
    private val speedA = 1.0 - exp(-1.0 / (SPEED_S * outputRate))
    private val levelA = (1.0 - exp(-1.0 / (LEVEL_S * outputRate))).toFloat()
    private val dcR = (1.0 - 2.0 * PI * 20.0 / outputRate).toFloat()
    private val x1 = FloatArray(2)
    private val y1 = FloatArray(2)
    private val frame = FloatArray(2)

    fun start(at: Double) {
        position = at
        speed = 0.0
        level = 0f
        x1.fill(0f); y1.fill(0f)
    }

    /**
     * [frames] output frames into [out] (interleaved stereo), the place
     * following [target] on [source]. [fadeOut]: the level runs down to
     * nothing over these frames, for the end of a scratch.
     */
    fun render(target: Double, frames: Int, source: ScratchSource, out: FloatArray, fadeOut: Boolean = false) {
        val lo = source.oldest + 2.0
        val hi = source.newest - 3.0
        val goal = target.coerceIn(lo, max(lo, hi))
        for (i in 0 until frames) {
            // Speed toward the place the finger has put it, then smoothed.
            val wanted = ((goal - position) * follow).coerceIn(-MAX_SPEED * step, MAX_SPEED * step)
            speed += (wanted - speed) * speedA
            position += speed
            if (position < lo || position > hi) {
                position = position.coerceIn(lo, max(lo, hi))
                speed = 0.0
            }
            val moving = (abs(speed) / (FULL_SPEED * step)).toFloat().coerceAtMost(1f)
            level += (moving - level) * levelA
            var g = level
            if (fadeOut) g *= 1f - (i + 1f) / frames
            if (!source.read(position, frame)) frame.fill(0f)
            for (ch in 0..1) {
                val x = frame[ch]
                val y = x - x1[ch] + dcR * y1[ch]
                x1[ch] = x
                y1[ch] = y
                out[i * 2 + ch] = y * g
            }
        }
    }

    companion object {
        const val FOLLOW_S = 0.012
        const val SPEED_S = 0.004
        const val LEVEL_S = 0.003
        /** Full level from this fraction of normal speed. */
        const val FULL_SPEED = 0.15
        /** Faster than this many times normal speed, a flick is held to it. */
        const val MAX_SPEED = 12.0
    }
}

/**
 * Plays [ScratchFollower] out of its own small, low-latency output while the
 * song is held: the player's own output sits behind a quarter to three
 * quarters of a second of buffer, too late for a hand on a record. It goes
 * where Android sends media (the phone's speaker, wired, Bluetooth, which
 * adds its own delay). Exclusive USB mode has no such output to the DAC; the
 * caller does not start one there.
 */
class ScratchVoice(private val tape: ScratchTape) {
    /** The tape frame the finger has put the record at. */
    @Volatile var target = 0.0
    /** The tape frame the record is at, as heard. */
    @Volatile var position = 0.0
        private set
    @Volatile private var running = false
    @Volatile private var stopping = false
    private var thread: Thread? = null

    /** Starts at tape frame [at]; false when the tape or the output is not there. */
    fun start(at: Double): Boolean {
        val tapeRate = tape.rate
        if (tapeRate <= 0) return false
        val gen = tape.generation
        val outRate = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC).takeIf { it > 0 } ?: 48_000
        val track = runCatching {
            val min = AudioTrack.getMinBufferSize(outRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                        .setSampleRate(outRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setBufferSizeInBytes(max(min, BLOCK * 2 * 4 * 2))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.onFailure { Log.w(TAG, "no output for the scratch", it) }.getOrNull() ?: return false
        val follower = ScratchFollower(tapeRate.toDouble() / outRate, outRate)
        follower.start(at)
        target = at
        position = at
        val source = TapeSource(tape, gen)
        running = true
        stopping = false
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val buf = FloatArray(BLOCK * 2)
            try {
                track.play()
                while (running) {
                    val last = stopping
                    follower.render(target, BLOCK, source, buf, fadeOut = last)
                    position = follower.position
                    track.write(buf, 0, buf.size, AudioTrack.WRITE_BLOCKING)
                    if (last) break
                }
            } catch (t: Throwable) {
                Log.w(TAG, "the scratch stopped", t)
            } finally {
                runCatching { track.stop() }
                track.release()
            }
        }, "ScratchVoice").apply { start() }
        Log.d(TAG, "scratch out at $outRate Hz from a tape at $tapeRate Hz, latency ${track.bufferSizeInFrames * 1000 / outRate} ms of buffer")
        return true
    }

    /** Fades out and lets the output go. Returns the tape frame the record stopped at. */
    fun stop(): Double {
        stopping = true
        thread?.join(STOP_WAIT_MS)
        running = false
        thread = null
        return position
    }

    private class TapeSource(private val tape: ScratchTape, private val gen: Int) : ScratchSource {
        override val oldest: Long get() = tape.oldest()
        override val newest: Long get() = tape.written - 1
        override fun read(frame: Double, out: FloatArray): Boolean = tape.read(frame, gen, out)
    }

    companion object {
        private const val TAG = "Scratch"
        /** Frames written at a time: about 2.7 ms at 48 kHz. */
        const val BLOCK = 128
        private const val STOP_WAIT_MS = 120L
    }
}
