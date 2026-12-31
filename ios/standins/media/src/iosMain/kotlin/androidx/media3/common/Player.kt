package androidx.media3.common

import android.os.Looper

/**
 * Media3's player interface, for sound. Java's getX() and Kotlin's x are both
 * here, since the app overrides the first and reads the second. Surfaces, cues
 * and ads have nothing to stand for in a music player and are left out.
 */
interface Player {

    class Events(private val flags: FlagSet) {
        fun contains(event: Int): Boolean = flags.contains(event)
        fun containsAny(vararg events: Int): Boolean = flags.containsAny(*events)
        fun size(): Int = flags.size()
        fun get(index: Int): Int = flags.get(index)
        override fun hashCode(): Int = flags.hashCode()
        override fun equals(other: Any?): Boolean = other is Events && other.flags == flags
    }

    class PositionInfo(
        val windowUid: Any?,
        val mediaItemIndex: Int,
        val mediaItem: MediaItem?,
        val periodUid: Any?,
        val periodIndex: Int,
        val positionMs: Long,
        val contentPositionMs: Long,
        val adGroupIndex: Int,
        val adIndexInAdGroup: Int,
    ) {
        val windowIndex: Int get() = mediaItemIndex

        override fun equals(other: Any?): Boolean =
            this === other || other is PositionInfo && mediaItemIndex == other.mediaItemIndex &&
                periodIndex == other.periodIndex && positionMs == other.positionMs &&
                contentPositionMs == other.contentPositionMs && adGroupIndex == other.adGroupIndex &&
                adIndexInAdGroup == other.adIndexInAdGroup && mediaItem == other.mediaItem &&
                windowUid == other.windowUid && periodUid == other.periodUid

        override fun hashCode(): Int = (mediaItemIndex * 31 + positionMs.hashCode()) * 31 + windowUid.hashCode()

        override fun toString(): String = "mediaItem=$mediaItemIndex, period=$periodIndex, pos=$positionMs"
    }

    class Commands private constructor(private val flags: FlagSet) {
        class Builder() {
            private val flagsBuilder = FlagSet.Builder()

            internal constructor(commands: Commands) : this() {
                flagsBuilder.addAll(commands.flags)
            }

            fun add(command: Int): Builder = apply { flagsBuilder.add(command) }
            fun addIf(command: Int, condition: Boolean): Builder = apply { flagsBuilder.addIf(command, condition) }
            fun addAll(vararg commands: Int): Builder = apply { flagsBuilder.addAll(*commands) }
            fun addAll(commands: Commands): Builder = apply { flagsBuilder.addAll(commands.flags) }
            fun addAllReadOnlyCommands(): Builder = addAll(*READ_COMMANDS)
            fun addAllCommands(): Builder = addAll(*READ_COMMANDS).addAll(*WRITE_COMMANDS)
            fun remove(command: Int): Builder = apply { flagsBuilder.remove(command) }
            fun removeIf(command: Int, condition: Boolean): Builder = apply { if (condition) flagsBuilder.remove(command) }
            fun removeAll(vararg commands: Int): Builder = apply { commands.forEach { flagsBuilder.remove(it) } }
            fun build(): Commands = Commands(flagsBuilder.build())
        }

        fun buildUpon(): Builder = Builder(this)
        fun contains(command: Int): Boolean = flags.contains(command)
        fun containsAny(vararg commands: Int): Boolean = flags.containsAny(*commands)
        fun size(): Int = flags.size()
        fun get(index: Int): Int = flags.get(index)
        override fun hashCode(): Int = flags.hashCode()
        override fun equals(other: Any?): Boolean = other is Commands && other.flags == flags

        companion object {
            private val READ_COMMANDS = intArrayOf(
                COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_TIMELINE, COMMAND_GET_METADATA, COMMAND_GET_AUDIO_ATTRIBUTES,
                COMMAND_GET_VOLUME, COMMAND_GET_DEVICE_VOLUME, COMMAND_GET_TEXT, COMMAND_GET_TRACKS,
            )
            private val WRITE_COMMANDS = intArrayOf(
                COMMAND_PLAY_PAUSE, COMMAND_PREPARE, COMMAND_STOP, COMMAND_SEEK_TO_DEFAULT_POSITION,
                COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, COMMAND_SEEK_TO_PREVIOUS,
                COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_MEDIA_ITEM, COMMAND_SEEK_BACK,
                COMMAND_SEEK_FORWARD, COMMAND_SET_SPEED_AND_PITCH, COMMAND_SET_SHUFFLE_MODE, COMMAND_SET_REPEAT_MODE,
                COMMAND_SET_PLAYLIST_METADATA, COMMAND_SET_MEDIA_ITEM, COMMAND_CHANGE_MEDIA_ITEMS, COMMAND_SET_VOLUME,
                COMMAND_SET_DEVICE_VOLUME, COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS, COMMAND_ADJUST_DEVICE_VOLUME,
                COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS, COMMAND_SET_AUDIO_ATTRIBUTES, COMMAND_SET_VIDEO_SURFACE,
                COMMAND_SET_TRACK_SELECTION_PARAMETERS, COMMAND_RELEASE,
            )
            val EMPTY: Commands = Builder().build()
        }
    }

    interface Listener {
        fun onEvents(player: Player, events: Events) {}
        fun onTimelineChanged(timeline: Timeline, reason: Int) {}
        fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {}
        fun onTracksChanged(tracks: Tracks) {}
        fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {}
        fun onPlaylistMetadataChanged(mediaMetadata: MediaMetadata) {}
        fun onIsLoadingChanged(isLoading: Boolean) {}
        fun onAvailableCommandsChanged(availableCommands: Commands) {}
        fun onTrackSelectionParametersChanged(parameters: TrackSelectionParameters) {}
        fun onPlaybackStateChanged(playbackState: Int) {}
        fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {}
        fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {}
        fun onIsPlayingChanged(isPlaying: Boolean) {}
        fun onRepeatModeChanged(repeatMode: Int) {}
        fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {}
        fun onPlayerError(error: PlaybackException) {}
        fun onPlayerErrorChanged(error: PlaybackException?) {}
        fun onPositionDiscontinuity(oldPosition: PositionInfo, newPosition: PositionInfo, reason: Int) {}
        fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {}
        fun onSeekBackIncrementChanged(seekBackIncrementMs: Long) {}
        fun onSeekForwardIncrementChanged(seekForwardIncrementMs: Long) {}
        fun onMaxSeekToPreviousPositionChanged(maxSeekToPreviousPositionMs: Long) {}
        fun onAudioSessionIdChanged(audioSessionId: Int) {}
        fun onAudioAttributesChanged(audioAttributes: AudioAttributes) {}
        fun onVolumeChanged(volume: Float) {}
        fun onSkipSilenceEnabledChanged(skipSilenceEnabled: Boolean) {}
        fun onDeviceInfoChanged(deviceInfo: DeviceInfo) {}
        fun onDeviceVolumeChanged(volume: Int, muted: Boolean) {}
        fun onMetadata(metadata: Metadata) {}
    }

    fun getApplicationLooper(): Looper
    fun addListener(listener: Listener)
    fun removeListener(listener: Listener)

    fun setMediaItems(mediaItems: List<MediaItem>)
    fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean)
    fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long)
    fun setMediaItem(mediaItem: MediaItem)
    fun setMediaItem(mediaItem: MediaItem, startPositionMs: Long)
    fun setMediaItem(mediaItem: MediaItem, resetPosition: Boolean)
    fun addMediaItem(mediaItem: MediaItem)
    fun addMediaItem(index: Int, mediaItem: MediaItem)
    fun addMediaItems(mediaItems: List<MediaItem>)
    fun addMediaItems(index: Int, mediaItems: List<MediaItem>)
    fun moveMediaItem(currentIndex: Int, newIndex: Int)
    fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int)
    fun replaceMediaItem(index: Int, mediaItem: MediaItem)
    fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>)
    fun removeMediaItem(index: Int)
    fun removeMediaItems(fromIndex: Int, toIndex: Int)
    fun clearMediaItems()

    fun isCommandAvailable(command: Int): Boolean
    fun canAdvertiseSession(): Boolean
    fun getAvailableCommands(): Commands
    fun prepare()
    fun getPlaybackState(): Int
    fun getPlaybackSuppressionReason(): Int
    fun isPlaying(): Boolean
    fun getPlayerError(): PlaybackException?
    fun play()
    fun pause()
    fun setPlayWhenReady(playWhenReady: Boolean)
    fun getPlayWhenReady(): Boolean
    fun setRepeatMode(repeatMode: Int)
    fun getRepeatMode(): Int
    fun setShuffleModeEnabled(shuffleModeEnabled: Boolean)
    fun getShuffleModeEnabled(): Boolean
    fun isLoading(): Boolean

    fun seekToDefaultPosition()
    fun seekToDefaultPosition(mediaItemIndex: Int)
    fun seekTo(positionMs: Long)
    fun seekTo(mediaItemIndex: Int, positionMs: Long)
    fun getSeekBackIncrement(): Long
    fun seekBack()
    fun getSeekForwardIncrement(): Long
    fun seekForward()
    fun hasPreviousMediaItem(): Boolean
    fun seekToPreviousMediaItem()
    fun getMaxSeekToPreviousPosition(): Long
    fun seekToPrevious()
    fun hasNextMediaItem(): Boolean
    fun seekToNextMediaItem()
    fun seekToNext()

    fun setPlaybackParameters(playbackParameters: PlaybackParameters)
    fun setPlaybackSpeed(speed: Float)
    fun getPlaybackParameters(): PlaybackParameters
    fun stop()
    fun release()

    fun getCurrentTracks(): Tracks
    fun getTrackSelectionParameters(): TrackSelectionParameters
    fun setTrackSelectionParameters(parameters: TrackSelectionParameters)
    fun getMediaMetadata(): MediaMetadata
    fun getPlaylistMetadata(): MediaMetadata
    fun setPlaylistMetadata(mediaMetadata: MediaMetadata)
    fun getCurrentTimeline(): Timeline
    fun getCurrentPeriodIndex(): Int
    fun getCurrentMediaItemIndex(): Int
    fun getNextMediaItemIndex(): Int
    fun getPreviousMediaItemIndex(): Int
    fun getCurrentMediaItem(): MediaItem?
    fun getMediaItemCount(): Int
    fun getMediaItemAt(index: Int): MediaItem
    fun getDuration(): Long
    fun getCurrentPosition(): Long
    fun getBufferedPosition(): Long
    fun getBufferedPercentage(): Int
    fun getTotalBufferedDuration(): Long
    fun isCurrentMediaItemDynamic(): Boolean
    fun isCurrentMediaItemLive(): Boolean
    fun getCurrentLiveOffset(): Long
    fun isCurrentMediaItemSeekable(): Boolean
    fun isPlayingAd(): Boolean
    fun getContentDuration(): Long
    fun getContentPosition(): Long
    fun getContentBufferedPosition(): Long

    fun getAudioAttributes(): AudioAttributes
    fun getAudioSessionId(): Int = C.AUDIO_SESSION_ID_UNSET
    fun setAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean)
    fun setVolume(volume: Float)
    fun getVolume(): Float
    fun mute()
    fun unmute()

    fun getDeviceInfo(): DeviceInfo
    fun getDeviceVolume(): Int
    fun isDeviceMuted(): Boolean
    fun setDeviceVolume(volume: Int)
    fun setDeviceVolume(volume: Int, flags: Int)
    fun increaseDeviceVolume()
    fun increaseDeviceVolume(flags: Int)
    fun decreaseDeviceVolume()
    fun decreaseDeviceVolume(flags: Int)
    fun setDeviceMuted(muted: Boolean)
    fun setDeviceMuted(muted: Boolean, flags: Int)

    val applicationLooper: Looper get() = getApplicationLooper()
    val availableCommands: Commands get() = getAvailableCommands()
    val playbackState: Int get() = getPlaybackState()
    val playbackSuppressionReason: Int get() = getPlaybackSuppressionReason()
    val isPlaying: Boolean get() = isPlaying()
    val playerError: PlaybackException? get() = getPlayerError()
    var playWhenReady: Boolean
        get() = getPlayWhenReady()
        set(value) = setPlayWhenReady(value)
    var repeatMode: Int
        get() = getRepeatMode()
        set(value) = setRepeatMode(value)
    var shuffleModeEnabled: Boolean
        get() = getShuffleModeEnabled()
        set(value) = setShuffleModeEnabled(value)
    val isLoading: Boolean get() = isLoading()
    val seekBackIncrement: Long get() = getSeekBackIncrement()
    val seekForwardIncrement: Long get() = getSeekForwardIncrement()
    val maxSeekToPreviousPosition: Long get() = getMaxSeekToPreviousPosition()
    var playbackParameters: PlaybackParameters
        get() = getPlaybackParameters()
        set(value) = setPlaybackParameters(value)
    val currentTracks: Tracks get() = getCurrentTracks()
    var trackSelectionParameters: TrackSelectionParameters
        get() = getTrackSelectionParameters()
        set(value) = setTrackSelectionParameters(value)
    val mediaMetadata: MediaMetadata get() = getMediaMetadata()
    var playlistMetadata: MediaMetadata
        get() = getPlaylistMetadata()
        set(value) = setPlaylistMetadata(value)
    val currentTimeline: Timeline get() = getCurrentTimeline()
    val currentPeriodIndex: Int get() = getCurrentPeriodIndex()
    val currentMediaItemIndex: Int get() = getCurrentMediaItemIndex()
    val nextMediaItemIndex: Int get() = getNextMediaItemIndex()
    val previousMediaItemIndex: Int get() = getPreviousMediaItemIndex()
    val currentMediaItem: MediaItem? get() = getCurrentMediaItem()
    val mediaItemCount: Int get() = getMediaItemCount()
    val duration: Long get() = getDuration()
    val currentPosition: Long get() = getCurrentPosition()
    val bufferedPosition: Long get() = getBufferedPosition()
    val bufferedPercentage: Int get() = getBufferedPercentage()
    val totalBufferedDuration: Long get() = getTotalBufferedDuration()
    val isCurrentMediaItemDynamic: Boolean get() = isCurrentMediaItemDynamic()
    val isCurrentMediaItemLive: Boolean get() = isCurrentMediaItemLive()
    val currentLiveOffset: Long get() = getCurrentLiveOffset()
    val isCurrentMediaItemSeekable: Boolean get() = isCurrentMediaItemSeekable()
    val contentDuration: Long get() = getContentDuration()
    val contentPosition: Long get() = getContentPosition()
    val contentBufferedPosition: Long get() = getContentBufferedPosition()
    val audioAttributes: AudioAttributes get() = getAudioAttributes()
    val audioSessionId: Int get() = getAudioSessionId()
    var volume: Float
        get() = getVolume()
        set(value) = setVolume(value)
    val deviceInfo: DeviceInfo get() = getDeviceInfo()
    var deviceVolume: Int
        get() = getDeviceVolume()
        set(value) = setDeviceVolume(value)
    var isDeviceMuted: Boolean
        get() = isDeviceMuted()
        set(value) = setDeviceMuted(value)

    companion object {
        const val STATE_IDLE: Int = 1
        const val STATE_BUFFERING: Int = 2
        const val STATE_READY: Int = 3
        const val STATE_ENDED: Int = 4
        const val PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST: Int = 1
        const val PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS: Int = 2
        const val PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY: Int = 3
        const val PLAY_WHEN_READY_CHANGE_REASON_REMOTE: Int = 4
        const val PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM: Int = 5
        const val PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG: Int = 6
        const val PLAYBACK_SUPPRESSION_REASON_NONE: Int = 0
        const val PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS: Int = 1
        const val PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_ROUTE: Int = 2
        const val PLAYBACK_SUPPRESSION_REASON_UNSUITABLE_AUDIO_OUTPUT: Int = 3
        const val PLAYBACK_SUPPRESSION_REASON_SCRUBBING: Int = 4
        const val REPEAT_MODE_OFF: Int = 0
        const val REPEAT_MODE_ONE: Int = 1
        const val REPEAT_MODE_ALL: Int = 2
        const val DISCONTINUITY_REASON_AUTO_TRANSITION: Int = 0
        const val DISCONTINUITY_REASON_SEEK: Int = 1
        const val DISCONTINUITY_REASON_SEEK_ADJUSTMENT: Int = 2
        const val DISCONTINUITY_REASON_SKIP: Int = 3
        const val DISCONTINUITY_REASON_REMOVE: Int = 4
        const val DISCONTINUITY_REASON_INTERNAL: Int = 5
        const val DISCONTINUITY_REASON_SILENCE_SKIP: Int = 6
        const val TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED: Int = 0
        const val TIMELINE_CHANGE_REASON_SOURCE_UPDATE: Int = 1
        const val MEDIA_ITEM_TRANSITION_REASON_REPEAT: Int = 0
        const val MEDIA_ITEM_TRANSITION_REASON_AUTO: Int = 1
        const val MEDIA_ITEM_TRANSITION_REASON_SEEK: Int = 2
        const val MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED: Int = 3
        const val EVENT_TIMELINE_CHANGED: Int = 0
        const val EVENT_MEDIA_ITEM_TRANSITION: Int = 1
        const val EVENT_TRACKS_CHANGED: Int = 2
        const val EVENT_IS_LOADING_CHANGED: Int = 3
        const val EVENT_PLAYBACK_STATE_CHANGED: Int = 4
        const val EVENT_PLAY_WHEN_READY_CHANGED: Int = 5
        const val EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED: Int = 6
        const val EVENT_IS_PLAYING_CHANGED: Int = 7
        const val EVENT_REPEAT_MODE_CHANGED: Int = 8
        const val EVENT_SHUFFLE_MODE_ENABLED_CHANGED: Int = 9
        const val EVENT_PLAYER_ERROR: Int = 10
        const val EVENT_POSITION_DISCONTINUITY: Int = 11
        const val EVENT_PLAYBACK_PARAMETERS_CHANGED: Int = 12
        const val EVENT_AVAILABLE_COMMANDS_CHANGED: Int = 13
        const val EVENT_MEDIA_METADATA_CHANGED: Int = 14
        const val EVENT_PLAYLIST_METADATA_CHANGED: Int = 15
        const val EVENT_SEEK_BACK_INCREMENT_CHANGED: Int = 16
        const val EVENT_SEEK_FORWARD_INCREMENT_CHANGED: Int = 17
        const val EVENT_MAX_SEEK_TO_PREVIOUS_POSITION_CHANGED: Int = 18
        const val EVENT_TRACK_SELECTION_PARAMETERS_CHANGED: Int = 19
        const val EVENT_AUDIO_ATTRIBUTES_CHANGED: Int = 20
        const val EVENT_AUDIO_SESSION_ID: Int = 21
        const val EVENT_VOLUME_CHANGED: Int = 22
        const val EVENT_SKIP_SILENCE_ENABLED_CHANGED: Int = 23
        const val EVENT_SURFACE_SIZE_CHANGED: Int = 24
        const val EVENT_VIDEO_SIZE_CHANGED: Int = 25
        const val EVENT_RENDERED_FIRST_FRAME: Int = 26
        const val EVENT_CUES: Int = 27
        const val EVENT_METADATA: Int = 28
        const val EVENT_DEVICE_INFO_CHANGED: Int = 29
        const val EVENT_DEVICE_VOLUME_CHANGED: Int = 30
        const val COMMAND_PLAY_PAUSE: Int = 1
        const val COMMAND_PREPARE: Int = 2
        const val COMMAND_STOP: Int = 3
        const val COMMAND_SEEK_TO_DEFAULT_POSITION: Int = 4
        const val COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM: Int = 5
        const val COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM: Int = 6
        const val COMMAND_SEEK_TO_PREVIOUS_WINDOW: Int = COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        const val COMMAND_SEEK_TO_PREVIOUS: Int = 7
        const val COMMAND_SEEK_TO_NEXT_MEDIA_ITEM: Int = 8
        const val COMMAND_SEEK_TO_NEXT: Int = 9
        const val COMMAND_SEEK_TO_MEDIA_ITEM: Int = 10
        const val COMMAND_SEEK_BACK: Int = 11
        const val COMMAND_SEEK_FORWARD: Int = 12
        const val COMMAND_SET_SPEED_AND_PITCH: Int = 13
        const val COMMAND_SET_SHUFFLE_MODE: Int = 14
        const val COMMAND_SET_REPEAT_MODE: Int = 15
        const val COMMAND_GET_CURRENT_MEDIA_ITEM: Int = 16
        const val COMMAND_GET_TIMELINE: Int = 17
        const val COMMAND_GET_MEDIA_ITEMS_METADATA: Int = 18
        const val COMMAND_GET_METADATA: Int = 18
        const val COMMAND_SET_MEDIA_ITEMS_METADATA: Int = 19
        const val COMMAND_SET_PLAYLIST_METADATA: Int = 19
        const val COMMAND_SET_MEDIA_ITEM: Int = 31
        const val COMMAND_CHANGE_MEDIA_ITEMS: Int = 20
        const val COMMAND_GET_AUDIO_ATTRIBUTES: Int = 21
        const val COMMAND_GET_VOLUME: Int = 22
        const val COMMAND_GET_DEVICE_VOLUME: Int = 23
        const val COMMAND_SET_VOLUME: Int = 24
        const val COMMAND_SET_DEVICE_VOLUME: Int = 25
        const val COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS: Int = 33
        const val COMMAND_ADJUST_DEVICE_VOLUME: Int = 26
        const val COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS: Int = 34
        const val COMMAND_SET_AUDIO_ATTRIBUTES: Int = 35
        const val COMMAND_SET_VIDEO_SURFACE: Int = 27
        const val COMMAND_GET_TEXT: Int = 28
        const val COMMAND_SET_TRACK_SELECTION_PARAMETERS: Int = 29
        const val COMMAND_GET_TRACKS: Int = 30
        const val COMMAND_RELEASE: Int = 32
        const val COMMAND_INVALID: Int = -1
    }
}
