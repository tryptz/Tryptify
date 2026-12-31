package androidx.media3.exoplayer

import android.content.Context
import android.media.MediaFormat
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.exoplayer.source.MediaSource

class FormatHolder {
    var format: Format? = null

    fun clear() {
        format = null
    }
}

class LoadingInfo(val playbackPositionUs: Long, val playbackSpeed: Float, val lastRebufferRealtimeMs: Long)

/** Every seek here is exact, which is Media3's default too. */
class SeekParameters(val toleranceBeforeUs: Long, val toleranceAfterUs: Long) {
    override fun equals(other: Any?): Boolean =
        other is SeekParameters && toleranceBeforeUs == other.toleranceBeforeUs && toleranceAfterUs == other.toleranceAfterUs

    override fun hashCode(): Int = 31 * toleranceBeforeUs.toInt() + toleranceAfterUs.toInt()

    companion object {
        val EXACT: SeekParameters = SeekParameters(0, 0)
        val CLOSEST_SYNC: SeekParameters = SeekParameters(Long.MAX_VALUE, Long.MAX_VALUE)
        val PREVIOUS_SYNC: SeekParameters = SeekParameters(Long.MAX_VALUE, 0)
        val NEXT_SYNC: SeekParameters = SeekParameters(0, Long.MAX_VALUE)
        val DEFAULT: SeekParameters = EXACT
    }
}

class DecoderCounters {
    var decoderInitCount: Int = 0
    var decoderReleaseCount: Int = 0
    var queuedInputBufferCount: Int = 0
    var renderedOutputBufferCount: Int = 0
}

class DecoderReuseEvaluation(
    val decoderName: String,
    val oldFormat: Format,
    val newFormat: Format,
    val result: Int,
    val discardReasons: Int,
)

/** What stopped the player. */
class ExoPlaybackException internal constructor(
    message: String?,
    cause: Throwable?,
    errorCode: Int,
    val type: Int,
    val rendererFormat: Format? = null,
    val mediaPeriodId: MediaSource.MediaPeriodId? = null,
    val isRecoverable: Boolean = false,
) : PlaybackException(message, cause, errorCode) {

    fun getSourceException(): Exception {
        check(type == TYPE_SOURCE)
        return cause as Exception
    }

    override fun errorInfoEquals(other: PlaybackException?): Boolean =
        super.errorInfoEquals(other) && other is ExoPlaybackException && type == other.type

    companion object {
        const val TYPE_SOURCE: Int = 0
        const val TYPE_RENDERER: Int = 1
        const val TYPE_UNEXPECTED: Int = 2
        const val TYPE_REMOTE: Int = 3

        fun createForSource(cause: Exception, errorCode: Int, id: MediaSource.MediaPeriodId? = null): ExoPlaybackException =
            ExoPlaybackException("Source error", cause, errorCode, TYPE_SOURCE, mediaPeriodId = id)

        fun createForRenderer(cause: Throwable, format: Format?, errorCode: Int, id: MediaSource.MediaPeriodId? = null): ExoPlaybackException =
            ExoPlaybackException("Audio renderer error, format=$format", cause, errorCode, TYPE_RENDERER, format, id)

        fun createForUnexpected(cause: RuntimeException, errorCode: Int = ERROR_CODE_UNSPECIFIED): ExoPlaybackException =
            ExoPlaybackException("Unexpected runtime error", cause, errorCode, TYPE_UNEXPECTED)
    }
}

/** How much to hold ahead, and how much is enough to start. */
interface LoadControl {
    val maxBufferUs: Long
    val targetBufferBytes: Int

    fun shouldStartPlayback(bufferedDurationUs: Long, playbackSpeed: Float, rebuffering: Boolean): Boolean
}

class DefaultLoadControl private constructor(
    val minBufferUs: Long,
    override val maxBufferUs: Long,
    val bufferForPlaybackUs: Long,
    val bufferForPlaybackAfterRebufferUs: Long,
    override val targetBufferBytes: Int,
    private val prioritizeTimeOverSizeThresholds: Boolean,
) : LoadControl {
    constructor() : this(
        DEFAULT_MIN_BUFFER_MS * 1000L, DEFAULT_MAX_BUFFER_MS * 1000L, DEFAULT_BUFFER_FOR_PLAYBACK_MS * 1000L,
        DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS * 1000L, DEFAULT_AUDIO_BUFFER_SIZE, false,
    )

    override fun shouldStartPlayback(bufferedDurationUs: Long, playbackSpeed: Float, rebuffering: Boolean): Boolean {
        val heard = androidx.media3.common.util.Util.getPlayoutDurationForMediaDuration(bufferedDurationUs, playbackSpeed)
        val enough = if (rebuffering) bufferForPlaybackAfterRebufferUs else bufferForPlaybackUs
        return enough <= 0 || heard >= enough
    }

    class Builder {
        private var minBufferMs = DEFAULT_MIN_BUFFER_MS
        private var maxBufferMs = DEFAULT_MAX_BUFFER_MS
        private var bufferForPlaybackMs = DEFAULT_BUFFER_FOR_PLAYBACK_MS
        private var bufferForPlaybackAfterRebufferMs = DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
        private var targetBufferBytes = C.LENGTH_UNSET
        private var prioritizeTime = false

        fun setBufferDurationsMs(
            minBufferMs: Int,
            maxBufferMs: Int,
            bufferForPlaybackMs: Int,
            bufferForPlaybackAfterRebufferMs: Int,
        ): Builder = apply {
            require(bufferForPlaybackMs >= 0 && bufferForPlaybackAfterRebufferMs >= 0)
            require(minBufferMs >= bufferForPlaybackMs && minBufferMs >= bufferForPlaybackAfterRebufferMs)
            require(maxBufferMs >= minBufferMs)
            this.minBufferMs = minBufferMs
            this.maxBufferMs = maxBufferMs
            this.bufferForPlaybackMs = bufferForPlaybackMs
            this.bufferForPlaybackAfterRebufferMs = bufferForPlaybackAfterRebufferMs
        }

        fun setTargetBufferBytes(targetBufferBytes: Int): Builder = apply { this.targetBufferBytes = targetBufferBytes }
        fun setPrioritizeTimeOverSizeThresholds(prioritize: Boolean): Builder = apply { prioritizeTime = prioritize }
        fun setBackBuffer(backBufferDurationMs: Int, retainBackBufferFromKeyframe: Boolean): Builder = this

        fun build(): DefaultLoadControl = DefaultLoadControl(
            minBufferMs * 1000L, maxBufferMs * 1000L, bufferForPlaybackMs * 1000L, bufferForPlaybackAfterRebufferMs * 1000L,
            if (targetBufferBytes == C.LENGTH_UNSET) DEFAULT_AUDIO_BUFFER_SIZE else targetBufferBytes, prioritizeTime,
        )
    }

    companion object {
        const val DEFAULT_MIN_BUFFER_MS: Int = 50_000
        const val DEFAULT_MAX_BUFFER_MS: Int = 50_000
        const val DEFAULT_BUFFER_FOR_PLAYBACK_MS: Int = 1_000
        const val DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS: Int = 2_000
        const val DEFAULT_TARGET_BUFFER_BYTES: Int = C.LENGTH_UNSET
        const val DEFAULT_AUDIO_BUFFER_SIZE: Int = 200 * C.DEFAULT_BUFFER_SEGMENT_SIZE
    }
}
