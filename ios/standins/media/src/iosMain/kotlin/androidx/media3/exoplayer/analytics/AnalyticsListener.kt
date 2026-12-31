package androidx.media3.exoplayer.analytics

import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.source.MediaSource

/** What happens inside the player, told on the application's thread. */
interface AnalyticsListener {
    class EventTime(
        val realtimeMs: Long,
        val timeline: Timeline,
        val windowIndex: Int,
        val mediaPeriodId: MediaSource.MediaPeriodId?,
        val eventPlaybackPositionMs: Long,
        val currentPlaybackPositionMs: Long,
        val totalBufferedDurationMs: Long,
    )

    fun onPlaybackStateChanged(eventTime: EventTime, state: Int) {}
    fun onPlayWhenReadyChanged(eventTime: EventTime, playWhenReady: Boolean, reason: Int) {}
    fun onIsPlayingChanged(eventTime: EventTime, isPlaying: Boolean) {}
    fun onTimelineChanged(eventTime: EventTime, reason: Int) {}
    fun onMediaItemTransition(eventTime: EventTime, mediaItem: MediaItem?, reason: Int) {}
    fun onPositionDiscontinuity(
        eventTime: EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
    ) {}
    fun onPlaybackParametersChanged(eventTime: EventTime, playbackParameters: PlaybackParameters) {}
    fun onPlayerError(eventTime: EventTime, error: PlaybackException) {}
    fun onVolumeChanged(eventTime: EventTime, volume: Float) {}

    fun onAudioEnabled(eventTime: EventTime, decoderCounters: DecoderCounters) {}
    fun onAudioDecoderInitialized(
        eventTime: EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {}
    fun onAudioInputFormatChanged(eventTime: EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {}

    /** Sound began to come out, at [playoutStartSystemTimeMs] on the wall clock. */
    fun onAudioPositionAdvancing(eventTime: EventTime, playoutStartSystemTimeMs: Long) {}
    fun onAudioUnderrun(eventTime: EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) {}
    fun onAudioDecoderReleased(eventTime: EventTime, decoderName: String) {}
    fun onAudioDisabled(eventTime: EventTime, decoderCounters: DecoderCounters) {}
    fun onAudioSinkError(eventTime: EventTime, audioSinkError: Exception) {}
    fun onAudioCodecError(eventTime: EventTime, audioCodecError: Exception) {}
    fun onPlayerReleased(eventTime: EventTime) {}
}
