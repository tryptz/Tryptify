package tf.tryptify.media.player

import androidx.media3.common.C
import androidx.media3.common.Metadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlaybackException
import kotlin.concurrent.Volatile

/**
 * All there is to know of the playback at one moment. A change makes a new
 * one; only the positions move on in place, written by the playback thread
 * and read by the application's.
 */
internal class PlaybackInfo(
    val timeline: PlaylistTimeline,
    /** The song playing, or null for an empty playlist. */
    val uid: Any?,
    /** Which playing of it: the same song repeated has another. */
    val sequence: Long,
    positionUs: Long,
    bufferedUs: Long = positionUs,
    totalBufferedUs: Long = 0,
    /** Where the last jump landed. */
    val jumpedToUs: Long = 0,
    val playbackState: Int = Player.STATE_IDLE,
    val error: ExoPlaybackException? = null,
    val isLoading: Boolean = false,
    val tracks: Tracks = Tracks.EMPTY,
    val streamMetadata: List<Metadata> = emptyList(),
    val playWhenReady: Boolean = false,
    val playWhenReadyReason: Int = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
    val suppression: Int = Player.PLAYBACK_SUPPRESSION_REASON_NONE,
    val parameters: PlaybackParameters = PlaybackParameters.DEFAULT,
) {
    @Volatile var positionUs: Long = positionUs
    @Volatile var bufferedUs: Long = bufferedUs
    @Volatile var totalBufferedUs: Long = totalBufferedUs

    val shouldPlay: Boolean get() = playWhenReady && suppression == Player.PLAYBACK_SUPPRESSION_REASON_NONE
    val isPlaying: Boolean get() = playbackState == Player.STATE_READY && shouldPlay
    val index: Int get() = timeline.indexOf(uid).let { if (it < 0) C.INDEX_UNSET else it }

    fun copy(
        timeline: PlaylistTimeline = this.timeline,
        uid: Any? = this.uid,
        sequence: Long = this.sequence,
        positionUs: Long = this.positionUs,
        bufferedUs: Long = this.bufferedUs,
        totalBufferedUs: Long = this.totalBufferedUs,
        jumpedToUs: Long = this.jumpedToUs,
        playbackState: Int = this.playbackState,
        error: ExoPlaybackException? = this.error,
        isLoading: Boolean = this.isLoading,
        tracks: Tracks = this.tracks,
        streamMetadata: List<Metadata> = this.streamMetadata,
        playWhenReady: Boolean = this.playWhenReady,
        playWhenReadyReason: Int = this.playWhenReadyReason,
        suppression: Int = this.suppression,
        parameters: PlaybackParameters = this.parameters,
    ) = PlaybackInfo(
        timeline, uid, sequence, positionUs, bufferedUs, totalBufferedUs, jumpedToUs, playbackState, error, isLoading, tracks,
        streamMetadata, playWhenReady, playWhenReadyReason, suppression, parameters,
    )

    /** Another place, with nothing known to be loaded there. */
    fun at(uid: Any?, sequence: Long, positionUs: Long): PlaybackInfo = copy(
        uid = uid, sequence = sequence, positionUs = positionUs, bufferedUs = positionUs, totalBufferedUs = 0, jumpedToUs = positionUs,
        tracks = if (uid === this.uid && sequence == this.sequence) tracks else Tracks.EMPTY,
        streamMetadata = if (uid === this.uid && sequence == this.sequence) streamMetadata else emptyList(),
    )

    companion object {
        val EMPTY = PlaybackInfo(PlaylistTimeline.NONE, null, 0, 0)
    }
}

/** A run of news from the playback thread. */
internal class InfoUpdate(
    val info: PlaybackInfo,
    /** How many of the application's requests it answers. */
    val acks: Int,
    /** A Player.DISCONTINUITY_REASON_*, or -1 for none. */
    val discontinuity: Int,
)
