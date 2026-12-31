package android.media

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.Volatile
import tf.tryptify.jvm.Thread
import tf.tryptify.media.output.NativeOutput
import tf.tryptify.media.output.held
import tf.tryptify.media.player.AudioSession

/** A sound of the app's own beside the song: clicks, clips and the scratched record. Mixed with the song by the C++ output. */
class AudioTrack private constructor(
    private val format: AudioFormat,
    private val attributes: AudioAttributes,
    private val static: Boolean,
    bufferBytes: Int,
    quick: Boolean,
    val audioSessionId: Int,
) {
    private val channels = maxOf(1, format.channelCount)
    private val frameBytes = format.frameSizeInBytes
    val bufferSizeInFrames: Int = maxOf(1, bufferBytes / frameBytes)

    private val lock = ReentrantLock()
    private var native: NativeOutput? = NativeOutput.open(format.sampleRate, channels, bufferSizeInFrames, follows = false, quick = quick)

    /** What a static track plays, again and again. */
    private val kept = if (static) FloatArray(bufferSizeInFrames * channels) else FloatArray(0)
    private var keptFrames = 0
    private var rate = format.sampleRate

    @Volatile var playState: Int = PLAYSTATE_STOPPED
        private set

    val state: Int
        get() = when {
            native == null -> STATE_UNINITIALIZED
            static && keptFrames == 0 -> STATE_NO_STATIC_DATA
            else -> STATE_INITIALIZED
        }

    fun getAudioFormat(): Int = format.encoding
    fun getFormat(): AudioFormat = format
    fun getAudioAttributes(): AudioAttributes = attributes
    val sampleRate: Int get() = format.sampleRate
    val channelCount: Int get() = channels
    val underrunCount: Int get() = lock.held { native?.underruns() ?: 0 }
    val playbackHeadPosition: Int get() = lock.held { native?.played()?.toInt() ?: 0 }

    /** Frames a second from now on: a static sound played faster is higher. */
    var playbackRate: Int
        get() = rate
        set(value) { setPlaybackRate(value) }

    fun setPlaybackRate(sampleRateInHz: Int): Int {
        if (sampleRateInHz <= 0) return ERROR_BAD_VALUE
        lock.held {
            val out = native ?: return ERROR_INVALID_OPERATION
            if (sampleRateInHz != rate) {
                rate = sampleRateInHz
                out.rate(sampleRateInHz)
            }
        }
        return SUCCESS
    }

    fun setVolume(gain: Float): Int = lock.held {
        val out = native ?: return ERROR_INVALID_OPERATION
        out.volume(gain.coerceIn(0f, 1f))
        SUCCESS
    }

    // ---- writing

    fun write(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int): Int =
        write(audioData, offsetInShorts, sizeInShorts, WRITE_BLOCKING)

    fun write(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int, writeMode: Int): Int {
        if (format.encoding != AudioFormat.ENCODING_PCM_16BIT) return ERROR_INVALID_OPERATION
        if (offsetInShorts < 0 || sizeInShorts < 0 || offsetInShorts + sizeInShorts > audioData.size) return ERROR_BAD_VALUE
        return put(sizeInShorts / channels, writeMode, { i -> audioData[offsetInShorts + i] / 32768f }) { out, done, frames ->
            out.write(audioData, offsetInShorts + done * channels, frames)
        }
    }

    fun write(audioData: FloatArray, offsetInFloats: Int, sizeInFloats: Int, writeMode: Int): Int {
        if (format.encoding != AudioFormat.ENCODING_PCM_FLOAT) return ERROR_INVALID_OPERATION
        if (offsetInFloats < 0 || sizeInFloats < 0 || offsetInFloats + sizeInFloats > audioData.size) return ERROR_BAD_VALUE
        return put(sizeInFloats / channels, writeMode, { i -> audioData[offsetInFloats + i] }) { out, done, frames ->
            out.write(audioData, offsetInFloats + done * channels, frames)
        }
    }

    fun write(audioData: ByteArray, offsetInBytes: Int, sizeInBytes: Int): Int =
        if (offsetInBytes < 0 || sizeInBytes < 0 || offsetInBytes + sizeInBytes > audioData.size) ERROR_BAD_VALUE
        else write(ByteBuffer.wrap(audioData, offsetInBytes, sizeInBytes), sizeInBytes, WRITE_BLOCKING)

    /** Moves the buffer on by what it took, which it also returns, in bytes. */
    fun write(audioData: ByteBuffer, sizeInBytes: Int, writeMode: Int): Int {
        val float = format.encoding == AudioFormat.ENCODING_PCM_FLOAT
        if (!float && format.encoding != AudioFormat.ENCODING_PCM_16BIT) return ERROR_INVALID_OPERATION
        if (sizeInBytes < 0 || sizeInBytes > audioData.remaining()) return ERROR_BAD_VALUE
        val start = audioData.position()
        val view = audioData.duplicate().order(ByteOrder.nativeOrder())
        val samples = put(
            sizeInBytes / frameBytes, writeMode,
            { i -> if (float) view.getFloat(start + i * 4) else view.getShort(start + i * 2) / 32768f },
        ) { out, done, frames -> out.write(audioData, start + done * frameBytes, frames, float) }
        if (samples < 0) return samples
        val bytes = samples / channels * frameBytes
        audioData.position(start + bytes)
        return bytes
    }

    /** The samples taken of [frames]. Blocking, all of them, unless the track is paused, stopped or let go meanwhile. */
    private inline fun put(frames: Int, mode: Int, sample: (Int) -> Float, give: (NativeOutput, Int, Int) -> Int): Int {
        if (static) {
            lock.held {
                if (native == null) return ERROR_INVALID_OPERATION
                val n = minOf(frames, bufferSizeInFrames)
                for (i in 0 until n * channels) kept[i] = sample(i)
                keptFrames = maxOf(keptFrames, n)
                return n * channels
            }
        }
        var done = 0
        while (done < frames) {
            val taken = lock.held { give(native ?: return if (done > 0) done * channels else ERROR_INVALID_OPERATION, done, frames - done) }
            done += taken
            if (done >= frames || mode != WRITE_BLOCKING) break
            // Not playing, nothing will make room.
            if (playState != PLAYSTATE_PLAYING) break
            if (taken == 0) Thread.sleep(1)
        }
        return done * channels
    }

    // ---- playing

    fun play() {
        lock.held {
            val out = checkNotNull(native) { "play() called on uninitialized AudioTrack." }
            check(!static || keptFrames > 0) { "play() called on uninitialized AudioTrack." }
            AudioSession.activate()
            if (static && playState == PLAYSTATE_STOPPED) {
                out.flush()
                out.write(kept, 0, keptFrames)
                out.drain()
            }
            playState = PLAYSTATE_PLAYING
            out.play()
        }
    }

    fun pause() = lock.held {
        val out = checkNotNull(native) { "pause() called on uninitialized AudioTrack." }
        playState = PLAYSTATE_PAUSED
        out.pause()
    }

    /** A static sound ends at once and starts from its beginning next; a stream plays out what it was given. */
    fun stop() = lock.held {
        val out = checkNotNull(native) { "stop() called on uninitialized AudioTrack." }
        playState = PLAYSTATE_STOPPED
        if (static) {
            out.pause()
            out.flush()
        } else {
            out.drain()
        }
    }

    fun flush() = lock.held { if (!static && playState != PLAYSTATE_PLAYING) native?.flush() }

    /** To the start of a static sound that is stopped. */
    fun reloadStaticData(): Int = if (!static || native == null) ERROR_INVALID_OPERATION else SUCCESS

    fun release() {
        lock.held {
            playState = PLAYSTATE_STOPPED
            native.also { native = null }
        }?.release()
    }

    /** iOS sends all of an app's sound one way. */
    fun setPreferredDevice(deviceInfo: AudioDeviceInfo?): Boolean = deviceInfo == null

    class Builder {
        private var attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        private var format: AudioFormat? = null
        private var bufferBytes = 0
        private var mode = MODE_STREAM
        private var performance = PERFORMANCE_MODE_NONE
        private var session = AudioManager.AUDIO_SESSION_ID_GENERATE

        fun setAudioAttributes(attributes: AudioAttributes): Builder = apply { this.attributes = attributes }
        fun setAudioFormat(format: AudioFormat): Builder = apply { this.format = format }
        fun setBufferSizeInBytes(bufferSizeInBytes: Int): Builder = apply {
            require(bufferSizeInBytes > 0) { "Invalid buffer size $bufferSizeInBytes" }
            bufferBytes = bufferSizeInBytes
        }
        fun setTransferMode(mode: Int): Builder = apply { this.mode = mode }
        fun setPerformanceMode(performanceMode: Int): Builder = apply { performance = performanceMode }
        fun setSessionId(sessionId: Int): Builder = apply { session = sessionId }
        fun setOffloadedPlayback(@Suppress("UNUSED_PARAMETER") offload: Boolean): Builder = this

        fun build(): AudioTrack {
            val asked = format ?: AudioFormat.Builder().setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build()
            if (asked.encoding != AudioFormat.ENCODING_PCM_16BIT && asked.encoding != AudioFormat.ENCODING_PCM_FLOAT) {
                throw UnsupportedOperationException("Cannot create AudioTrack: encoding ${asked.encoding}")
            }
            val rated = if (asked.sampleRate > 0) asked
            else AudioFormat.Builder(asked).setSampleRate(getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)).build()
            val bytes = if (bufferBytes > 0) bufferBytes else getMinBufferSize(rated.sampleRate, rated.channelMask, rated.encoding)
            val track = AudioTrack(rated, attributes, mode == MODE_STATIC, bytes, performance == PERFORMANCE_MODE_LOW_LATENCY, session)
            if (track.native == null) throw UnsupportedOperationException("Cannot create AudioTrack")
            return track
        }
    }

    companion object {
        const val PLAYSTATE_STOPPED: Int = 1
        const val PLAYSTATE_PAUSED: Int = 2
        const val PLAYSTATE_PLAYING: Int = 3
        const val MODE_STATIC: Int = 0
        const val MODE_STREAM: Int = 1
        const val STATE_UNINITIALIZED: Int = 0
        const val STATE_INITIALIZED: Int = 1
        const val STATE_NO_STATIC_DATA: Int = 2
        const val SUCCESS: Int = 0
        const val ERROR: Int = -1
        const val ERROR_BAD_VALUE: Int = -2
        const val ERROR_INVALID_OPERATION: Int = -3
        const val ERROR_DEAD_OBJECT: Int = -6
        const val WRITE_BLOCKING: Int = 0
        const val WRITE_NON_BLOCKING: Int = 1
        const val PERFORMANCE_MODE_NONE: Int = 0
        const val PERFORMANCE_MODE_LOW_LATENCY: Int = 1
        const val PERFORMANCE_MODE_POWER_SAVING: Int = 2

        fun getNativeOutputSampleRate(@Suppress("UNUSED_PARAMETER") streamType: Int): Int =
            NativeOutput.hardwareRate().takeIf { it > 0 } ?: 48_000

        /** 20 ms: twice what the output takes at a time when it is asked to be quick. */
        fun getMinBufferSize(sampleRateInHz: Int, channelConfig: Int, audioFormat: Int): Int {
            if (sampleRateInHz !in 4000..1_536_000) return ERROR_BAD_VALUE
            val channels = channelConfig.countOneBits()
            if (channels == 0) return ERROR_BAD_VALUE
            return maxOf(256, sampleRateInHz / 50) * channels * AudioFormat.getBytesPerSample(audioFormat)
        }
    }
}
