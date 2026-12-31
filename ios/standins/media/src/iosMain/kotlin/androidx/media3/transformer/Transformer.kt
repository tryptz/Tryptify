package androidx.media3.transformer

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.Clock
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.DefaultAllocator
import java.nio.ByteBuffer
import java.nio.ByteOrder
import tf.tryptify.media.PcmSource
import tf.tryptify.media.player.AudioFileEncoder
import tf.tryptify.media.player.PlayPeriod
import tf.tryptify.media.player.PlaybackThread
import kotlin.concurrent.Volatile

class AudioEncoderSettings private constructor(val profile: Int, val bitrate: Int) {
    class Builder {
        private var profile = Format.NO_VALUE
        private var bitrate = Format.NO_VALUE
        fun setProfile(profile: Int): Builder = apply { this.profile = profile }
        fun setBitrate(bitrate: Int): Builder = apply { this.bitrate = bitrate }
        fun build(): AudioEncoderSettings = AudioEncoderSettings(profile, bitrate)
    }

    companion object {
        val DEFAULT: AudioEncoderSettings = Builder().build()
    }
}

/** How the file is encoded. iOS's own encoder does the work, so all that counts is the bitrate. */
interface Codec {
    interface EncoderFactory {
        val audioEncoderSettings: AudioEncoderSettings
    }

    interface DecoderFactory
}

class DefaultEncoderFactory private constructor(override val audioEncoderSettings: AudioEncoderSettings) : Codec.EncoderFactory {
    class Builder(context: Context) {
        private var settings = AudioEncoderSettings.DEFAULT
        fun setRequestedAudioEncoderSettings(settings: AudioEncoderSettings): Builder = apply { this.settings = settings }
        fun setEnableFallback(enable: Boolean): Builder = this
        fun build(): DefaultEncoderFactory = DefaultEncoderFactory(settings)
    }
}

class DefaultDecoderFactory private constructor() : Codec.DecoderFactory {
    class Builder(context: Context) {
        fun setEnableDecoderFallback(enable: Boolean): Builder = this
        fun build(): DefaultDecoderFactory = DefaultDecoderFactory()
    }
}

interface AssetLoader {
    interface Factory {
        val mediaSourceFactory: MediaSource.Factory
    }
}

class DefaultAssetLoaderFactory(
    context: Context,
    decoderFactory: Codec.DecoderFactory,
    clock: Clock,
    override val mediaSourceFactory: MediaSource.Factory,
    bitmapLoader: BitmapLoader,
) : AssetLoader.Factory

interface Muxer {
    interface Factory
}

class InAppMp4Muxer private constructor() : Muxer {
    class Factory : Muxer.Factory
}

interface Effect

class Effects(val audioProcessors: List<AudioProcessor>, val videoEffects: List<Effect>) {
    companion object {
        val EMPTY: Effects = Effects(emptyList(), emptyList())
    }
}

class EditedMediaItem private constructor(val mediaItem: MediaItem, val removeVideo: Boolean, val effects: Effects) {
    class Builder(private val mediaItem: MediaItem) {
        private var removeVideo = false
        private var effects = Effects.EMPTY
        fun setRemoveVideo(removeVideo: Boolean): Builder = apply { this.removeVideo = removeVideo }
        fun setEffects(effects: Effects): Builder = apply { this.effects = effects }
        fun build(): EditedMediaItem = EditedMediaItem(mediaItem, removeVideo, effects)
    }
}

class Composition internal constructor(val item: EditedMediaItem)

class ExportResult internal constructor(val durationMs: Long, val fileSizeBytes: Long, val averageAudioBitrate: Int)

class ExportException internal constructor(message: String, cause: Throwable?, val errorCode: Int) : Exception(message, cause) {
    val errorCodeName: String
        get() = when (errorCode) {
            ERROR_CODE_IO_UNSPECIFIED -> "ERROR_CODE_IO_UNSPECIFIED"
            ERROR_CODE_DECODING_FAILED -> "ERROR_CODE_DECODING_FAILED"
            ERROR_CODE_ENCODER_INIT_FAILED -> "ERROR_CODE_ENCODER_INIT_FAILED"
            ERROR_CODE_AUDIO_PROCESSING_FAILED -> "ERROR_CODE_AUDIO_PROCESSING_FAILED"
            else -> "ERROR_CODE_UNSPECIFIED"
        }

    companion object {
        const val ERROR_CODE_UNSPECIFIED: Int = 1000
        const val ERROR_CODE_IO_UNSPECIFIED: Int = 2000
        const val ERROR_CODE_DECODING_FAILED: Int = 3002
        const val ERROR_CODE_ENCODER_INIT_FAILED: Int = 4001
        const val ERROR_CODE_AUDIO_PROCESSING_FAILED: Int = 6001
    }
}

class ProgressHolder {
    var progress: Int = 0
}

/** Makes a smaller copy of a song: read, run through the effects, encoded by iOS into an .mp4. */
class Transformer private constructor(builder: Builder) {
    interface Listener {
        fun onCompleted(composition: Composition, exportResult: ExportResult) {}
        fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {}
    }

    class Builder(internal val context: Context) {
        internal var looper: Looper = Looper.myLooper() ?: Looper.getMainLooper()
        internal var audioMimeType: String = MimeTypes.AUDIO_AAC
        internal var encoders: Codec.EncoderFactory? = null
        internal var assets: AssetLoader.Factory? = null
        internal val listeners = ArrayList<Listener>()

        fun setLooper(looper: Looper): Builder = apply { this.looper = looper }
        fun setAudioMimeType(audioMimeType: String): Builder = apply { this.audioMimeType = audioMimeType }
        fun setEncoderFactory(encoderFactory: Codec.EncoderFactory): Builder = apply { encoders = encoderFactory }
        fun setMuxerFactory(muxerFactory: Muxer.Factory): Builder = this
        fun setAssetLoaderFactory(assetLoaderFactory: AssetLoader.Factory): Builder = apply { assets = assetLoaderFactory }
        fun addListener(listener: Listener): Builder = apply { listeners += listener }
        fun build(): Transformer = Transformer(this)
    }

    private val handler = Handler(builder.looper)
    private val mimeType = builder.audioMimeType
    private val bitrate = builder.encoders?.audioEncoderSettings?.bitrate ?: Format.NO_VALUE
    private val sources = builder.assets?.mediaSourceFactory
        ?: androidx.media3.exoplayer.source.DefaultMediaSourceFactory(builder.context)
    private val listeners = builder.listeners.toList()
    private var job: Job? = null

    fun start(editedMediaItem: EditedMediaItem, path: String) {
        check(job == null) { "There is already an export in progress." }
        job = Job(Composition(editedMediaItem), path).also { it.start() }
    }

    fun start(mediaItem: MediaItem, path: String) = start(EditedMediaItem.Builder(mediaItem).build(), path)

    fun getProgress(progressHolder: ProgressHolder): Int {
        val now = job ?: return PROGRESS_STATE_NOT_STARTED
        if (now.percent < 0) return PROGRESS_STATE_WAITING_FOR_AVAILABILITY
        progressHolder.progress = now.percent
        return PROGRESS_STATE_AVAILABLE
    }

    fun cancel() {
        job?.cancel()
        job = null
    }

    private inner class Job(private val composition: Composition, private val path: String) {
        @Volatile var percent = -1
        @Volatile private var cancelled = false
        private var song: PlayPeriod? = null
        private var encoder: AudioFileEncoder? = null
        private var pipeline: AudioProcessingPipeline? = null
        private var buffer = ByteBuffer.allocateDirect(0)
        private var frameSize = 1
        private var finished = false
        private val thread = PlaybackThread("TryptifyTransformer") { work() }

        fun start() {
            thread.start()
            thread.post {
                val item = composition.item.mediaItem
                val period = PlayPeriod(
                    item, 0, sources.createMediaSource(item), item.clippingConfiguration, 0,
                    DefaultAllocator(4 * 1024 * 1024, 60_000_000L),
                    post = { block -> thread.post(block) }, onReady = {}, onFailed = {}, onTags = { _, _, _, _ -> },
                )
                song = period
                period.open()
            }
        }

        fun cancel() {
            cancelled = true
            thread.post { end(null, false) }
        }

        private fun work(): Long {
            if (finished) return PlaybackThread.NEVER
            try {
                return step()
            } catch (e: Throwable) {
                val code = when (e) {
                    is AudioFileEncoder.EncodeException -> ExportException.ERROR_CODE_ENCODER_INIT_FAILED
                    is AudioProcessor.UnhandledAudioFormatException -> ExportException.ERROR_CODE_AUDIO_PROCESSING_FAILED
                    is tf.tryptify.media.PcmDecodeException -> ExportException.ERROR_CODE_DECODING_FAILED
                    is java.io.IOException -> ExportException.ERROR_CODE_IO_UNSPECIFIED
                    else -> ExportException.ERROR_CODE_UNSPECIFIED
                }
                end(ExportException(e.message ?: "Export failed", e, code), true)
            }
            return PlaybackThread.NEVER
        }

        private fun step(): Long {
            val period = song ?: return WAIT_MS
            when (period.state) {
                PlayPeriod.State.FAILED -> throw period.error ?: IllegalStateException("not opened")
                PlayPeriod.State.READY -> Unit
                else -> return WAIT_MS
            }
            val stages = pipeline ?: prepare(period).also { pipeline = it }
            repeat(STEPS) {
                if (cancelled || finished) return PlaybackThread.NEVER
                buffer.clear()
                when (val frames = period.read(buffer, frameSize)) {
                    0 -> return WAIT_MS
                    PcmSource.READ_END -> {
                        drain(stages, true)
                        encoder?.finish()
                        percent = 100
                        end(null, true)
                        return PlaybackThread.NEVER
                    }
                    PcmSource.READ_FORMAT_CHANGED -> {
                        drain(stages, true)
                        configure(stages, period)
                    }
                    else -> if (frames > 0) {
                        buffer.flip()
                        while (buffer.hasRemaining()) {
                            if (stages.isOperational()) {
                                stages.queueInput(buffer)
                                drain(stages, false)
                            } else {
                                encoder!!.write(buffer)
                            }
                        }
                    }
                }
            }
            val length = period.durationUs
            if (length != C.TIME_UNSET && length > 0) percent = (period.readUs * 100 / length).coerceIn(0, 99).toInt()
            return 0
        }

        private fun prepare(period: PlayPeriod): AudioProcessingPipeline =
            AudioProcessingPipeline(listOf(OnlyIntOrFloat()) + composition.item.effects.audioProcessors).also { configure(it, period) }

        private fun configure(stages: AudioProcessingPipeline, period: PlayPeriod) {
            val format = period.format
            val out = stages.configure(AudioProcessor.AudioFormat(format.sampleRate, format.channelCount, format.encoding))
            stages.flush()
            frameSize = Util.getPcmFrameSize(format.encoding, format.channelCount)
            buffer = ByteBuffer.allocateDirect(FRAMES * frameSize).order(ByteOrder.nativeOrder())
            val made = encoder
            if (made == null) encoder = AudioFileEncoder(path, mimeType, out, bitrate)
            else check(made.input == out) { "The song changes its format midway" }
        }

        private fun drain(stages: AudioProcessingPipeline, toEnd: Boolean) {
            if (!stages.isOperational()) return
            if (toEnd) stages.queueEndOfStream()
            while (!cancelled) {
                val out = stages.getOutput()
                if (out.hasRemaining()) encoder!!.write(out) else if (!toEnd || stages.isEnded()) return
            }
        }

        private fun end(error: ExportException?, tell: Boolean) {
            if (finished) return
            finished = true
            val length = song?.readUs ?: 0
            song?.release()
            runCatching { encoder?.close() }
            pipeline?.reset()
            thread.quit()
            if (!tell || cancelled) return
            val size = runCatching { java.io.File(path).length() }.getOrDefault(0L)
            val result = ExportResult(Util.usToMs(length), size, if (length > 0) (size * 8_000_000 / length).toInt() else Format.NO_VALUE)
            handler.post {
                if (cancelled) return@post
                job = null
                for (l in listeners) if (error == null) l.onCompleted(composition, result) else l.onError(composition, result, error)
            }
        }
    }

    /** 24- and 32-bit files become float, so that every effect takes them. */
    private class OnlyIntOrFloat : androidx.media3.common.audio.BaseAudioProcessor() {
        private val toFloat = androidx.media3.exoplayer.audio.ToFloatPcmAudioProcessor()

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
                return AudioProcessor.AudioFormat.NOT_SET
            }
            return toFloat.configure(inputAudioFormat)
        }

        override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
            if (isActive()) toFloat.flush(streamMetadata)
        }

        override fun queueInput(inputBuffer: ByteBuffer) {
            toFloat.queueInput(inputBuffer)
            val made = toFloat.getOutput()
            if (made.hasRemaining()) replaceOutputBuffer(made.remaining()).put(made).flip()
        }

        override fun onReset() = toFloat.reset()
    }

    companion object {
        const val PROGRESS_STATE_NOT_STARTED: Int = 0
        const val PROGRESS_STATE_WAITING_FOR_AVAILABILITY: Int = 1
        const val PROGRESS_STATE_AVAILABLE: Int = 2
        const val PROGRESS_STATE_UNAVAILABLE: Int = 3
        private const val WAIT_MS = 20L
        private const val FRAMES = 4096
        private const val STEPS = 16
    }
}
