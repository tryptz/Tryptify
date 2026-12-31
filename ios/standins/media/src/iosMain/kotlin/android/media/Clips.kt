package android.media

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.locks.ReentrantLock
import tf.tryptify.android.AppContext
import tf.tryptify.media.decode.PcmDecoding
import tf.tryptify.media.output.NativeOutput
import tf.tryptify.media.output.held
import tf.tryptify.media.player.AudioSession

/** One decoded clip on its way out. */
private class ClipVoice(clip: PcmDecoding.Clip) {
    private val native = NativeOutput.open(clip.sampleRate, clip.channels, maxOf(1, clip.frames), follows = false, quick = false)
    val opened: Boolean = native != null

    init {
        native?.write(clip.samples, 0, clip.frames)
        native?.drain()
    }

    fun play(volume: Float, rate: Int): Boolean {
        val out = native ?: return false
        out.volume(volume)
        out.rate(rate)
        AudioSession.activate()
        return out.play()
    }

    fun pause() { native?.pause() }
    fun resume() { native?.play() }
    val done: Boolean get() = (native?.pending() ?: 0L) == 0L
    fun release() { native?.release() }
}

/** Short sounds decoded ahead and played many at a time. */
class SoundPool private constructor(private val maxStreams: Int) {
    fun interface OnLoadCompleteListener {
        fun onLoadComplete(soundPool: SoundPool, sampleId: Int, status: Int)
    }

    private val lock = ReentrantLock()
    private val clips = HashMap<Int, PcmDecoding.Clip>()
    private val playing = LinkedHashMap<Int, ClipVoice>()
    private var lastSound = 0
    private var lastStream = 0
    private var released = false
    private var listener: OnLoadCompleteListener? = null

    fun setOnLoadCompleteListener(listener: OnLoadCompleteListener?) { this.listener = listener }

    fun load(path: String, @Suppress("UNUSED_PARAMETER") priority: Int): Int {
        val id = lock.held { ++lastSound }
        decoder.execute {
            val clip = try {
                PcmDecoding.clip(AppContext.current, Uri.fromFile(java.io.File(path)), MOST_SECONDS)
            } catch (_: Exception) {
                null
            }
            lock.held { if (clip != null && !released) clips[id] = clip }
            listener?.let { told -> Handler(Looper.getMainLooper()).post { told.onLoadComplete(this, id, if (clip != null) 0 else 1) } }
        }
        return id
    }

    fun unload(soundID: Int): Boolean = lock.held { clips.remove(soundID) != null }

    /** The stream's number, 0 when the sound is not there (yet). [loop] is not done here: nobody asks for one. */
    fun play(soundID: Int, leftVolume: Float, rightVolume: Float, @Suppress("UNUSED_PARAMETER") priority: Int, loop: Int, rate: Float): Int {
        require(loop == 0) { "SoundPool on iPhone plays a sound once" }
        val old = ArrayList<ClipVoice>()
        val id = lock.held {
            val clip = clips[soundID] ?: return 0
            playing.entries.removeAll { (_, voice) -> voice.done.also { if (it) old += voice } }
            // Full: the oldest gives way.
            while (playing.size >= maxStreams) playing.remove(playing.keys.first())?.let { old += it }
            val voice = ClipVoice(clip)
            if (!voice.play((leftVolume + rightVolume) / 2, (clip.sampleRate * rate.coerceIn(0.5f, 2f)).toInt())) {
                old += voice
                0
            } else {
                playing[++lastStream] = voice
                lastStream
            }
        }
        old.forEach { it.release() }
        return id
    }

    fun stop(streamID: Int) { lock.held { playing.remove(streamID) }?.release() }
    fun pause(streamID: Int) = lock.held { playing[streamID]?.pause() ?: Unit }
    fun resume(streamID: Int) = lock.held { playing[streamID]?.resume() ?: Unit }

    fun release() {
        lock.held {
            released = true
            clips.clear()
            playing.values.toList().also { playing.clear() }
        }.forEach { it.release() }
    }

    class Builder {
        private var maxStreams = 1
        fun setMaxStreams(maxStreams: Int): Builder = apply {
            require(maxStreams > 0) { "Strictly positive value required for the maximum number of streams" }
            this.maxStreams = maxStreams
        }
        fun setAudioAttributes(@Suppress("UNUSED_PARAMETER") attributes: AudioAttributes): Builder = this
        fun build(): SoundPool = SoundPool(maxStreams)
    }

    private companion object {
        const val MOST_SECONDS = 30
        val decoder: Executor by lazy { Executors.newSingleThreadExecutor() }
    }
}

/** A clip from a file, decoded whole by [prepare]. For songs there is the player. */
class MediaPlayer {
    fun interface OnCompletionListener { fun onCompletion(mp: MediaPlayer) }
    fun interface OnErrorListener { fun onError(mp: MediaPlayer, what: Int, extra: Int): Boolean }
    fun interface OnPreparedListener { fun onPrepared(mp: MediaPlayer) }

    private val handler = Handler(Looper.myLooper() ?: Looper.getMainLooper())
    private var uri: Uri? = null
    private var clip: PcmDecoding.Clip? = null
    private var voice: ClipVoice? = null
    private var completion: OnCompletionListener? = null
    private var volume = 1f
    private var over = false

    var isPlaying: Boolean = false
        private set
    val duration: Int get() = clip?.let { (it.frames * 1000L / it.sampleRate).toInt() } ?: -1

    fun setAudioAttributes(@Suppress("UNUSED_PARAMETER") attributes: AudioAttributes) {}
    fun setDataSource(path: String) { uri = if (path.startsWith("/")) Uri.fromFile(java.io.File(path)) else Uri.parse(path) }
    fun setDataSource(@Suppress("UNUSED_PARAMETER") context: Context, uri: Uri) { this.uri = uri }
    fun setOnCompletionListener(listener: OnCompletionListener?) { completion = listener }

    /** Never told: what can go wrong here goes wrong in [prepare], which throws it. */
    fun setOnErrorListener(@Suppress("UNUSED_PARAMETER") listener: OnErrorListener?) {}
    fun setVolume(leftVolume: Float, rightVolume: Float) { volume = (leftVolume + rightVolume) / 2 }

    fun prepare() {
        check(!over) { "prepare() on a released MediaPlayer" }
        val from = uri ?: throw IllegalStateException("prepare() with no data source")
        clip = try {
            PcmDecoding.clip(AppContext.current, from, MOST_SECONDS)
        } catch (e: IOException) {
            throw e
        } catch (e: Exception) {
            throw IOException("Prepare failed.: ${e.message}", e)
        }
    }

    fun start() {
        val sound = checkNotNull(clip) { "start() before prepare()" }
        val out = voice ?: ClipVoice(sound).also { voice = it }
        check(out.play(volume, sound.sampleRate)) { "no output" }
        isPlaying = true
        watch(out)
    }

    /** Looks for the end about when it is due. */
    private fun watch(out: ClipVoice) {
        handler.postDelayed({
            if (voice === out && isPlaying) {
                if (out.done) {
                    isPlaying = false
                    completion?.onCompletion(this)
                } else {
                    watch(out)
                }
            }
        }, WATCH_MS)
    }

    fun pause() {
        isPlaying = false
        voice?.pause()
    }

    fun stop() {
        check(!over) { "stop() on a released MediaPlayer" }
        isPlaying = false
        voice?.release()
        voice = null
    }

    fun release() {
        over = true
        isPlaying = false
        voice?.release()
        voice = null
        clip = null
        completion = null
    }

    private companion object {
        const val MOST_SECONDS = 120
        const val WATCH_MS = 50L
    }
}
