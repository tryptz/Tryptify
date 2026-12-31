package androidx.media3.common

import kotlin.math.max
import kotlin.math.min

/** What of [Player] follows from the rest of it. */
abstract class BasePlayer : Player {
    protected val window: Timeline.Window = Timeline.Window()

    /** The one seek all the others come to. */
    abstract fun seekTo(mediaItemIndex: Int, positionMs: Long, seekCommand: Int, isRepeatingCurrentItem: Boolean)

    override fun setMediaItem(mediaItem: MediaItem) = setMediaItems(listOf(mediaItem))
    override fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long) = setMediaItems(listOf(mediaItem), 0, startPositionMs)
    override fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean) = setMediaItems(listOf(mediaItem), resetPosition)
    override fun setMediaItems(mediaItems: List<MediaItem>) = setMediaItems(mediaItems, true)
    override fun addMediaItem(index: Int, mediaItem: MediaItem) = addMediaItems(index, listOf(mediaItem))
    override fun addMediaItem(mediaItem: MediaItem) = addMediaItems(listOf(mediaItem))
    override fun addMediaItems(mediaItems: List<MediaItem>) = addMediaItems(Int.MAX_VALUE, mediaItems)
    override fun moveMediaItem(currentIndex: Int, newIndex: Int) {
        if (currentIndex != newIndex) moveMediaItems(currentIndex, currentIndex + 1, newIndex)
    }

    override fun replaceMediaItem(index: Int, mediaItem: MediaItem) = replaceMediaItems(index, index + 1, listOf(mediaItem))
    override fun removeMediaItem(index: Int) = removeMediaItems(index, index + 1)
    override fun clearMediaItems() = removeMediaItems(0, Int.MAX_VALUE)
    override fun isCommandAvailable(command: Int): Boolean = getAvailableCommands().contains(command)
    override fun canAdvertiseSession(): Boolean = true
    override fun play() = setPlayWhenReady(true)
    override fun pause() = setPlayWhenReady(false)
    override fun isPlaying(): Boolean = getPlaybackState() == Player.STATE_READY && getPlayWhenReady() &&
        getPlaybackSuppressionReason() == Player.PLAYBACK_SUPPRESSION_REASON_NONE

    override fun seekToDefaultPosition() =
        seekTo(getCurrentMediaItemIndex(), C.TIME_UNSET, Player.COMMAND_SEEK_TO_DEFAULT_POSITION, false)

    override fun seekToDefaultPosition(mediaItemIndex: Int) =
        seekTo(mediaItemIndex, C.TIME_UNSET, Player.COMMAND_SEEK_TO_MEDIA_ITEM, false)

    override fun seekTo(positionMs: Long) =
        seekTo(getCurrentMediaItemIndex(), positionMs, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, false)

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) =
        seekTo(mediaItemIndex, positionMs, Player.COMMAND_SEEK_TO_MEDIA_ITEM, false)

    override fun seekBack() = seekToOffset(-getSeekBackIncrement(), Player.COMMAND_SEEK_BACK)
    override fun seekForward() = seekToOffset(getSeekForwardIncrement(), Player.COMMAND_SEEK_FORWARD)
    override fun hasPreviousMediaItem(): Boolean = getPreviousMediaItemIndex() != C.INDEX_UNSET
    override fun hasNextMediaItem(): Boolean = getNextMediaItemIndex() != C.INDEX_UNSET
    override fun seekToPreviousMediaItem() = seekToItem(getPreviousMediaItemIndex(), Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
    override fun seekToNextMediaItem() = seekToItem(getNextMediaItemIndex(), Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)

    override fun seekToPrevious() {
        if (getCurrentTimeline().isEmpty()) {
            ignoreSeek(Player.COMMAND_SEEK_TO_PREVIOUS)
            return
        }
        val hasPrevious = hasPreviousMediaItem()
        if (isCurrentMediaItemLive() && !isCurrentMediaItemSeekable()) {
            if (hasPrevious) seekToItem(getPreviousMediaItemIndex(), Player.COMMAND_SEEK_TO_PREVIOUS)
            else ignoreSeek(Player.COMMAND_SEEK_TO_PREVIOUS)
        } else if (hasPrevious && getCurrentPosition() <= getMaxSeekToPreviousPosition()) {
            seekToItem(getPreviousMediaItemIndex(), Player.COMMAND_SEEK_TO_PREVIOUS)
        } else {
            seekTo(getCurrentMediaItemIndex(), 0, Player.COMMAND_SEEK_TO_PREVIOUS, false)
        }
    }

    override fun seekToNext() {
        when {
            getCurrentTimeline().isEmpty() -> ignoreSeek(Player.COMMAND_SEEK_TO_NEXT)
            hasNextMediaItem() -> seekToItem(getNextMediaItemIndex(), Player.COMMAND_SEEK_TO_NEXT)
            isCurrentMediaItemLive() && isCurrentMediaItemDynamic() ->
                seekTo(getCurrentMediaItemIndex(), C.TIME_UNSET, Player.COMMAND_SEEK_TO_NEXT, false)
            else -> ignoreSeek(Player.COMMAND_SEEK_TO_NEXT)
        }
    }

    override fun setPlaybackSpeed(speed: Float) = setPlaybackParameters(getPlaybackParameters().withSpeed(speed))

    override fun getNextMediaItemIndex(): Int {
        val timeline = getCurrentTimeline()
        return if (timeline.isEmpty()) C.INDEX_UNSET
        else timeline.getNextWindowIndex(getCurrentMediaItemIndex(), repeatForNavigation(), getShuffleModeEnabled())
    }

    override fun getPreviousMediaItemIndex(): Int {
        val timeline = getCurrentTimeline()
        return if (timeline.isEmpty()) C.INDEX_UNSET
        else timeline.getPreviousWindowIndex(getCurrentMediaItemIndex(), repeatForNavigation(), getShuffleModeEnabled())
    }

    override fun getCurrentMediaItem(): MediaItem? = currentWindow()?.mediaItem
    override fun getMediaItemCount(): Int = getCurrentTimeline().getWindowCount()
    override fun getMediaItemAt(index: Int): MediaItem = getCurrentTimeline().getWindow(index, window).mediaItem
    override fun getBufferedPercentage(): Int {
        val position = getBufferedPosition()
        val duration = getDuration()
        return if (position == C.TIME_UNSET || duration == C.TIME_UNSET) 0 else percentOf(position, duration)
    }

    override fun isCurrentMediaItemDynamic(): Boolean = currentWindow()?.isDynamic == true
    override fun isCurrentMediaItemLive(): Boolean = currentWindow()?.isLive() == true
    override fun isCurrentMediaItemSeekable(): Boolean = currentWindow()?.isSeekable == true
    override fun getCurrentLiveOffset(): Long = C.TIME_UNSET
    override fun getContentDuration(): Long = currentWindow()?.durationMs ?: C.TIME_UNSET

    protected fun currentWindow(): Timeline.Window? {
        val timeline = getCurrentTimeline()
        return if (timeline.isEmpty()) null else timeline.getWindow(getCurrentMediaItemIndex(), window)
    }

    // "Next" by hand leaves a repeated song; only its own end repeats it.
    private fun repeatForNavigation(): Int =
        if (getRepeatMode() == Player.REPEAT_MODE_ONE) Player.REPEAT_MODE_OFF else getRepeatMode()

    private fun ignoreSeek(command: Int) = seekTo(C.INDEX_UNSET, C.TIME_UNSET, command, false)

    private fun seekToItem(index: Int, command: Int) = when (index) {
        C.INDEX_UNSET -> ignoreSeek(command)
        getCurrentMediaItemIndex() -> seekTo(index, C.TIME_UNSET, command, true)
        else -> seekTo(index, C.TIME_UNSET, command, false)
    }

    private fun seekToOffset(offsetMs: Long, command: Int) {
        var position = getCurrentPosition() + offsetMs
        val duration = getDuration()
        if (duration != C.TIME_UNSET) position = min(position, duration)
        seekTo(getCurrentMediaItemIndex(), max(position, 0), command, false)
    }
}
