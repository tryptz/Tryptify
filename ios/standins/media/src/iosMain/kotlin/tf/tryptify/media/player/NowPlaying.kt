package tf.tryptify.media.player

import android.graphics.Bitmap
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.Log
import androidx.media3.common.util.Util
import androidx.media3.session.MediaSession
import com.google.common.util.concurrent.MoreExecutors
import java.io.ByteArrayOutputStream
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create
import platform.MediaPlayer.MPChangePlaybackPositionCommandEvent
import platform.MediaPlayer.MPMediaItemArtwork
import platform.MediaPlayer.MPMediaItemPropertyAlbumTitle
import platform.MediaPlayer.MPMediaItemPropertyAlbumTrackNumber
import platform.MediaPlayer.MPMediaItemPropertyArtist
import platform.MediaPlayer.MPMediaItemPropertyArtwork
import platform.MediaPlayer.MPMediaItemPropertyDiscNumber
import platform.MediaPlayer.MPMediaItemPropertyPlaybackDuration
import platform.MediaPlayer.MPMediaItemPropertyTitle
import platform.MediaPlayer.MPNowPlayingInfoCenter
import platform.MediaPlayer.MPNowPlayingInfoMediaTypeAudio
import platform.MediaPlayer.MPNowPlayingInfoPropertyDefaultPlaybackRate
import platform.MediaPlayer.MPNowPlayingInfoPropertyElapsedPlaybackTime
import platform.MediaPlayer.MPNowPlayingInfoPropertyIsLiveStream
import platform.MediaPlayer.MPNowPlayingInfoPropertyMediaType
import platform.MediaPlayer.MPNowPlayingInfoPropertyPlaybackRate
import platform.MediaPlayer.MPNowPlayingPlaybackStatePaused
import platform.MediaPlayer.MPNowPlayingPlaybackStatePlaying
import platform.MediaPlayer.MPNowPlayingPlaybackStateStopped
import platform.MediaPlayer.MPRemoteCommand
import platform.MediaPlayer.MPRemoteCommandCenter
import platform.MediaPlayer.MPRemoteCommandEvent
import platform.MediaPlayer.MPRemoteCommandHandlerStatusCommandFailed
import platform.MediaPlayer.MPRemoteCommandHandlerStatusNoActionableNowPlayingItem
import platform.MediaPlayer.MPRemoteCommandHandlerStatusSuccess
import platform.UIKit.UIImage
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import tf.tryptify.android.onMain

/**
 * The lock screen, Control Centre, the headphones' buttons and a car's screen:
 * iOS shows what the session's player plays and sends back what is pressed.
 * It counts the position on by itself between the changes told here.
 */
internal class NowPlaying(private val session: MediaSession) {
    private val player: Player get() = session.player
    private val commands = ArrayList<Pair<MPRemoteCommand, Any>>()

    private var artwork: MPMediaItemArtwork? = null
    private var artworkOf: Any? = null

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (events.containsAny(*SHOWN)) update()
        }
    }

    fun start() {
        val center = MPRemoteCommandCenter.sharedCommandCenter()
        on(center.playCommand) {
            session.playRequested()
            MPRemoteCommandHandlerStatusSuccess
        }
        on(center.pauseCommand) {
            Util.handlePauseButtonAction(player)
            MPRemoteCommandHandlerStatusSuccess
        }
        on(center.togglePlayPauseCommand) {
            if (Util.shouldShowPlayButton(player)) session.playRequested() else Util.handlePauseButtonAction(player)
            MPRemoteCommandHandlerStatusSuccess
        }
        on(center.stopCommand) {
            player.stop()
            MPRemoteCommandHandlerStatusSuccess
        }
        on(center.nextTrackCommand) { pressed(Player.COMMAND_SEEK_TO_NEXT) { player.seekToNext() } }
        on(center.previousTrackCommand) { pressed(Player.COMMAND_SEEK_TO_PREVIOUS) { player.seekToPrevious() } }
        on(center.changePlaybackPositionCommand) { event ->
            val to = (event as? MPChangePlaybackPositionCommandEvent)?.positionTime
            if (to == null) MPRemoteCommandHandlerStatusCommandFailed
            else pressed(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) { player.seekTo((to * 1000).toLong()) }
        }
        // iOS shows 15-second skips in the place of next and previous when these are on.
        for (unused in listOf(center.skipForwardCommand, center.skipBackwardCommand, center.changePlaybackRateCommand,
            center.seekForwardCommand, center.seekBackwardCommand, center.likeCommand, center.dislikeCommand, center.bookmarkCommand,
            center.ratingCommand)
        ) {
            unused.enabled = false
        }
        player.addListener(listener)
        update()
    }

    fun stop() {
        player.removeListener(listener)
        commands.forEach { (command, target) -> command.removeTarget(target) }
        commands.clear()
        val center = MPNowPlayingInfoCenter.defaultCenter()
        center.nowPlayingInfo = null
        center.playbackState = MPNowPlayingPlaybackStateStopped
    }

    private fun on(command: MPRemoteCommand, handle: (MPRemoteCommandEvent?) -> Long) {
        command.enabled = true
        commands += command to command.addTargetWithHandler { event ->
            runCatching { handle(event) }.getOrElse {
                Log.e(TAG, "a remote command failed", it)
                MPRemoteCommandHandlerStatusCommandFailed
            }
        }
    }

    private fun pressed(command: Int, act: () -> Unit): Long {
        if (!player.isCommandAvailable(command)) return MPRemoteCommandHandlerStatusNoActionableNowPlayingItem
        act()
        return MPRemoteCommandHandlerStatusSuccess
    }

    private fun update() {
        val commandCenter = MPRemoteCommandCenter.sharedCommandCenter()
        commandCenter.nextTrackCommand.enabled = player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT)
        commandCenter.previousTrackCommand.enabled = player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS)
        commandCenter.changePlaybackPositionCommand.enabled = player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)

        val center = MPNowPlayingInfoCenter.defaultCenter()
        if (player.getCurrentMediaItem() == null) {
            center.nowPlayingInfo = null
            center.playbackState = MPNowPlayingPlaybackStateStopped
            return
        }
        val metadata = player.getMediaMetadata()
        findArtwork(metadata)

        val playing = player.isPlaying()
        val speed = player.getPlaybackParameters().speed.toDouble()
        val shown = HashMap<Any?, Any?>()
        shown[MPMediaItemPropertyTitle] = (metadata.title ?: metadata.displayTitle)?.toString() ?: ""
        (metadata.artist ?: metadata.albumArtist ?: metadata.station)?.let { shown[MPMediaItemPropertyArtist] = it.toString() }
        metadata.albumTitle?.let { shown[MPMediaItemPropertyAlbumTitle] = it.toString() }
        metadata.trackNumber?.let { shown[MPMediaItemPropertyAlbumTrackNumber] = it }
        metadata.discNumber?.let { shown[MPMediaItemPropertyDiscNumber] = it }
        val duration = player.getDuration()
        if (duration != C.TIME_UNSET && duration > 0) shown[MPMediaItemPropertyPlaybackDuration] = duration / 1000.0
        shown[MPNowPlayingInfoPropertyIsLiveStream] = player.isCurrentMediaItemLive()
        shown[MPNowPlayingInfoPropertyElapsedPlaybackTime] = maxOf(0L, player.getCurrentPosition()) / 1000.0
        shown[MPNowPlayingInfoPropertyPlaybackRate] = if (playing) speed else 0.0
        shown[MPNowPlayingInfoPropertyDefaultPlaybackRate] = speed
        shown[MPNowPlayingInfoPropertyMediaType] = MPNowPlayingInfoMediaTypeAudio.toLong()
        artwork?.let { shown[MPMediaItemPropertyArtwork] = it }
        center.nowPlayingInfo = shown
        center.playbackState = if (playing) MPNowPlayingPlaybackStatePlaying else MPNowPlayingPlaybackStatePaused
    }

    private fun findArtwork(metadata: MediaMetadata) {
        val of: Any? = metadata.artworkUri ?: metadata.artworkData?.contentHashCode()
        if (of == artworkOf) return
        artworkOf = of
        artwork = null
        val future = session.bitmapLoader.loadBitmapFromMetadata(metadata) ?: return
        future.addListener(
            {
                val bitmap = runCatching { future.get() }.getOrNull()
                // Turning it into iOS's picture is too slow for the main thread.
                if (bitmap != null) dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
                    val image = runCatching { imageOf(bitmap) }.onFailure { Log.w(TAG, "no picture for the lock screen: ${it.message}") }.getOrNull()
                    if (image != null) onMain {
                        // Another song may have come while it was loading.
                        if (artworkOf == of && !session.isReleased) {
                            artwork = MPMediaItemArtwork(boundsSize = image.size, requestHandler = { image })
                            update()
                        }
                    }
                }
            },
            MoreExecutors.directExecutor(),
        )
    }

    private fun imageOf(bitmap: Bitmap): UIImage? {
        val out = ByteArrayOutputStream()
        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) return null
        val bytes = out.toByteArray()
        if (bytes.isEmpty()) return null
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        return UIImage.imageWithData(data)
    }

    private companion object {
        const val TAG = "NowPlaying"
        val SHOWN = intArrayOf(
            Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
            Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
            Player.EVENT_TIMELINE_CHANGED, Player.EVENT_AVAILABLE_COMMANDS_CHANGED,
        )
    }
}
