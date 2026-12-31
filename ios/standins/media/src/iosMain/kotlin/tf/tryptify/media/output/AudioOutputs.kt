package tf.tryptify.media.output

import androidx.media3.common.C
import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.Volatile
import tf.tryptify.jvm.Jni
import tf.tryptify.media.AudioOutput
import tf.tryptify.media.AudioOutputFactory
import tf.tryptify.media.player.AudioSession

object AudioOutputs : AudioOutputFactory {
    override fun create(): AudioOutput = SongOutput()

    /**
     * iOS stops an app in the background soon after its sound does. For [ms]
     * from now the output runs on in silence, so that a song on its way can
     * still come; 0 when nothing is waited for any more.
     */
    fun keepAwake(ms: Int) {
        if (ms > 0 && !AudioSession.activate()) return
        NativeOutput.keepAwake(ms)
    }

    /**
     * Hears what the song's output has taken, on the playback thread: the
     * self-test's ear, nobody's otherwise. The sound is [frames] interleaved
     * frames, [offset] bytes into the buffer.
     */
    fun interface Tap {
        fun heard(data: ByteBuffer, offset: Int, frames: Int, channels: Int, sampleRate: Int, float: Boolean)
    }

    @Volatile var tap: Tap? = null
}

/**
 * One sound of the C++ output (ios/native/audio/audio_output.mm): a ring that
 * this fills and the audio thread empties. All of them are mixed there, onto
 * the phone's one output.
 */
internal class NativeOutput private constructor(private val handle: Long, private val channels: Int) {
    @Volatile private var released = false

    /** Frames taken of the [frames] that lie [offset] bytes into [data]. */
    fun write(data: ByteBuffer, offset: Int, frames: Int, float: Boolean): Int =
        Jni.callInt("Java_tf_tryptify_media_output_NativeOutput_nativeWrite", arrayOf<Any?>(handle, data, offset, frames, float))
    fun write(data: FloatArray, offset: Int, frames: Int): Int {
        check(offset >= 0 && offset + frames * channels <= data.size)
        return Jni.callInt("Java_tf_tryptify_media_output_NativeOutput_nativeWriteFloats", arrayOf<Any?>(handle, data, offset, frames))
    }
    fun write(data: ShortArray, offset: Int, frames: Int): Int {
        check(offset >= 0 && offset + frames * channels <= data.size)
        return Jni.callInt("Java_tf_tryptify_media_output_NativeOutput_nativeWriteShorts", arrayOf<Any?>(handle, data, offset, frames))
    }

    /** False when iOS gives no output now (a call is on, say). */
    fun play(): Boolean = Jni.callBoolean("Java_tf_tryptify_media_output_NativeOutput_nativePlay", arrayOf<Any?>(handle))
    fun pause() = Jni.callUnit("Java_tf_tryptify_media_output_NativeOutput_nativePause", arrayOf<Any?>(handle))
    fun flush() = Jni.callUnit("Java_tf_tryptify_media_output_NativeOutput_nativeFlush", arrayOf<Any?>(handle))
    fun drain() = Jni.callUnit("Java_tf_tryptify_media_output_NativeOutput_nativeDrain", arrayOf<Any?>(handle))
    fun volume(volume: Float) = Jni.callUnit("Java_tf_tryptify_media_output_NativeOutput_nativeVolume", arrayOf<Any?>(handle, volume))
    fun rate(rate: Int) = Jni.callUnit("Java_tf_tryptify_media_output_NativeOutput_nativeRate", arrayOf<Any?>(handle, rate))
    fun played(): Long = Jni.callLong("Java_tf_tryptify_media_output_NativeOutput_nativePlayed", arrayOf<Any?>(handle))
    fun pending(): Long = Jni.callLong("Java_tf_tryptify_media_output_NativeOutput_nativePending", arrayOf<Any?>(handle))
    fun latencyUs(): Long = Jni.callLong("Java_tf_tryptify_media_output_NativeOutput_nativeLatencyUs", arrayOf<Any?>(handle))
    fun underruns(): Int = Jni.callInt("Java_tf_tryptify_media_output_NativeOutput_nativeUnderruns", arrayOf<Any?>(handle))

    /** Not to be used after, nor from another thread meanwhile. */
    fun release() {
        if (released) return
        released = true
        Jni.callUnit("Java_tf_tryptify_media_output_NativeOutput_nativeRelease", arrayOf<Any?>(handle))
    }

    companion object {
        /**
         * [follows]: the song's own, whose rate the hardware is asked to take.
         * [quick]: one played by hand, that must be heard at once. Null when
         * there is no room for another.
         */
        fun open(rate: Int, channels: Int, bufferFrames: Int, follows: Boolean, quick: Boolean): NativeOutput? {
            val handle = Jni.callLong("Java_tf_tryptify_media_output_NativeOutput_nativeOpen", arrayOf<Any?>(rate, channels, bufferFrames, follows, quick))
            return if (handle == 0L) null else NativeOutput(handle, channels)
        }

        fun hardwareRate(): Int = Jni.callInt("Java_tf_tryptify_media_output_NativeOutput_nativeHardwareRate", arrayOf<Any?>())
        fun keepAwake(ms: Int) = Jni.callUnit("Java_tf_tryptify_media_output_NativeOutput_nativeKeepAwake", arrayOf<Any?>(ms))
        fun watchVolume(callback: Long) = Jni.callUnit("Java_tf_tryptify_media_output_NativeOutput_nativeWatchVolume", arrayOf<Any?>(callback))
    }
}

private class SongOutput : AudioOutput {
    private val guard = ReentrantLock()
    @Volatile private var native: NativeOutput? = null
    private var frameBytes = 0
    private var float = false
    private var rate = 0

    override fun open(sampleRate: Int, channelCount: Int, encoding: Int, bufferFrames: Int) {
        require(encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT) { "encoding $encoding" }
        release()
        float = encoding == C.ENCODING_PCM_FLOAT
        rate = sampleRate
        frameBytes = channelCount * if (float) 4 else 2
        val made = NativeOutput.open(sampleRate, channelCount, bufferFrames, follows = true, quick = false)
            ?: throw IllegalStateException("No output for $sampleRate Hz, $channelCount channels")
        made.volume(volume)
        native = made
    }

    private fun opened() = checkNotNull(native) { "not open" }

    override fun write(buffer: ByteBuffer): Boolean {
        val frames = buffer.remaining() / frameBytes
        if (frames > 0) {
            val taken = opened().write(buffer, buffer.position(), frames, float)
            if (taken > 0) AudioOutputs.tap?.heard(buffer, buffer.position(), taken, frameBytes / if (float) 4 else 2, rate, float)
            buffer.position(buffer.position() + taken * frameBytes)
        }
        // Less than a frame is no sound; nobody writes that on purpose.
        return buffer.remaining() < frameBytes
    }

    override fun play() {
        AudioSession.activate()
        opened().play()
    }

    override fun pause() = opened().pause()
    override fun flush() = opened().flush()
    override fun drain() = opened().drain()
    override val playedFrames: Long get() = native?.played() ?: 0
    override val pendingFrames: Long get() = native?.pending() ?: 0
    override val latencyUs: Long get() = native?.latencyUs() ?: 0
    override val underruns: Int get() = native?.underruns() ?: 0

    @Volatile override var volume: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            // From any thread, so not while it is being let go.
            guard.held { native?.volume(field) }
        }

    override fun release() {
        guard.held { native.also { native = null } }?.release()
    }
}
