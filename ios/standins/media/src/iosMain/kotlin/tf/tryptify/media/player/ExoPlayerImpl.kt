package tf.tryptify.media.player

import android.media.AudioDeviceInfo
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.BasePlayer
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.Log
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DecoderCounters
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.MediaSource
import tf.tryptify.android.laterOnMain
import kotlin.math.max
import kotlin.math.min

/**
 * The application's half of the player, on the main thread. A request is
 * shown at once (the state it will lead to is worked out here) and sent to the
 * [PlayerEngine]; until the engine has answered every request, what it says
 * meanwhile is out of date and only the last word counts. That is how Media3
 * does it, and the app's screens rely on it.
 */
internal class ExoPlayerImpl(builder: ExoPlayer.Builder) : BasePlayer(), ExoPlayer {
    private val context = builder.context
    private val looper = builder.looper
    private val sourceFactory = builder.mediaSourceFactory
    private val seekBackMs = builder.seekBackIncrementMs
    private val seekForwardMs = builder.seekForwardIncrementMs
    private val maxSeekToPreviousMs = builder.maxSeekToPreviousPositionMs

    private val listeners = ListenerSet<Player.Listener> { listener, flags -> listener.onEvents(this, Player.Events(flags)) }
    private val analytics = ListenerSet<AnalyticsListener>(null)

    private var info = PlaybackInfo.EMPTY

    /** Where an empty playlist would start, if someone asked. */
    private var emptyIndex = C.INDEX_UNSET
    private var emptyPositionMs = 0L
    private var pendingAcks = 0
    private var pendingDiscontinuity = NONE

    private val sources = HashMap<Any, MediaSource>()
    private var streamMetadata = MediaMetadata.EMPTY
    private var metadata = MediaMetadata.EMPTY
    private var listMetadata = MediaMetadata.EMPTY
    private var repeats = Player.REPEAT_MODE_OFF
    private var shuffle = false
    private var trackParameters = TrackSelectionParameters.DEFAULT
    private var level = 1f
    private var levelBeforeMute = 1f
    private var focusVolume = 1f
    private var attributes = builder.audioAttributes
    private var becomingNoisy = false
    private var skipSilence = builder.skipSilenceEnabled
    private var pauseAtEnd = builder.pauseAtEndOfMediaItems
    private var seekParameters = builder.seekParameters
    private var preload = ExoPlayer.PreloadConfiguration.DEFAULT
    private var streamFormat: Format? = null
    private var counters: DecoderCounters? = null
    private var gone = false

    private val engine = PlayerEngine(
        builder.renderersFactory.createAudioSink(), builder.loadControl, "ExoPlayer:Playback${builder.name}", EngineListener(),
    )

    private val focus = AudioFocus(
        context,
        setVolumeMultiplier = {
            focusVolume = it
            engine.setVolume(level * focusVolume)
        },
        execute = { command -> applyPlayWhenReady(info.playWhenReady, command, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) },
    )
    private var handlesFocus = false

    private val system = SystemAudioEvents(
        onHeadphonesGone = {
            if (becomingNoisy && info.playWhenReady) {
                updatePlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
            }
        },
        // With audio focus on, AudioManager brings the interruptions. Without
        // it the sound stops all the same, since iOS takes the output away.
        onInterrupted = { on ->
            if (!handlesFocus) {
                interrupted = on
                applyPlayWhenReady(info.playWhenReady, if (on) AudioFocus.WAIT else AudioFocus.PLAY, info.playWhenReadyReason)
            }
        },
        onOutputLost = { engine.rebuildOutput() },
    )
    private var interrupted = false

    init {
        if (skipSilence) engine.setSkipSilence(true)
        if (pauseAtEnd) engine.setPauseAtEnd(true)
        becomingNoisy = builder.handleAudioBecomingNoisy
        handlesFocus = builder.handleAudioFocus
        focus.setAttributes(attributes.takeIf { handlesFocus })
    }

    private var commands = availableNow()

    // --- Who listens

    override fun getApplicationLooper(): Looper = looper
    override fun addListener(listener: Player.Listener) = listeners.add(listener)
    override fun removeListener(listener: Player.Listener) = listeners.remove(listener)
    override fun addAnalyticsListener(listener: AnalyticsListener) = analytics.add(listener)
    override fun removeAnalyticsListener(listener: AnalyticsListener) = analytics.remove(listener)
    override fun getAvailableCommands(): Player.Commands = commands

    // --- What is playing

    override fun getPlaybackState(): Int = info.playbackState
    override fun getPlaybackSuppressionReason(): Int = info.suppression
    override fun getPlayerError(): ExoPlaybackException? = info.error
    override fun getPlayWhenReady(): Boolean = info.playWhenReady
    override fun isLoading(): Boolean = info.isLoading
    override fun getCurrentTimeline(): Timeline = info.timeline
    override fun getCurrentTracks(): Tracks = info.tracks
    override fun getPlaybackParameters(): PlaybackParameters = info.parameters
    override fun getMediaMetadata(): MediaMetadata = metadata
    override fun getCurrentMediaItemIndex(): Int = if (info.timeline.isEmpty()) max(0, emptyIndex) else max(0, info.index)
    override fun getCurrentPeriodIndex(): Int = getCurrentMediaItemIndex()
    override fun getDuration(): Long = getContentDuration()

    override fun getCurrentPosition(): Long = if (info.timeline.isEmpty()) emptyPositionMs else Util.usToMs(info.positionUs)

    override fun getBufferedPosition(): Long =
        if (info.timeline.isEmpty()) emptyPositionMs else Util.usToMs(max(info.bufferedUs, info.positionUs))

    override fun getTotalBufferedDuration(): Long = Util.usToMs(info.totalBufferedUs)
    override fun isPlayingAd(): Boolean = false
    override fun getContentPosition(): Long = getCurrentPosition()
    override fun getContentBufferedPosition(): Long = getBufferedPosition()
    override fun getAudioFormat(): Format? = streamFormat
    override fun getAudioDecoderCounters(): DecoderCounters? = counters
    override fun isReleased(): Boolean = gone

    // --- The playlist

    override fun setMediaItems(mediaItems: List<MediaItem>, resetPosition: Boolean) =
        setMediaSources(sourcesOf(mediaItems), resetPosition)

    override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) =
        setMediaSources(sourcesOf(mediaItems), startIndex, startPositionMs)

    override fun addMediaItems(index: Int, mediaItems: List<MediaItem>) = addMediaSources(index, sourcesOf(mediaItems))

    private fun sourcesOf(items: List<MediaItem>): List<MediaSource> = items.map { sourceFactory.createMediaSource(it) }

    override fun setMediaSource(mediaSource: MediaSource) = setMediaSources(listOf(mediaSource))
    override fun setMediaSource(mediaSource: MediaSource, startPositionMs: Long) =
        setMediaSources(listOf(mediaSource), 0, startPositionMs)

    override fun setMediaSource(mediaSource: MediaSource, resetPosition: Boolean) = setMediaSources(listOf(mediaSource), resetPosition)
    override fun setMediaSources(mediaSources: List<MediaSource>) = setMediaSources(mediaSources, true)
    override fun setMediaSources(mediaSources: List<MediaSource>, resetPosition: Boolean) =
        if (resetPosition) replaceAll(mediaSources, C.INDEX_UNSET, C.TIME_UNSET, true)
        else replaceAll(mediaSources, getCurrentMediaItemIndex(), getCurrentPosition(), false)

    override fun setMediaSources(mediaSources: List<MediaSource>, startMediaItemIndex: Int, startPositionMs: Long) =
        if (startMediaItemIndex == C.INDEX_UNSET) replaceAll(mediaSources, getCurrentMediaItemIndex(), getCurrentPosition(), false)
        else replaceAll(mediaSources, startMediaItemIndex, startPositionMs, false)

    private fun replaceAll(list: List<MediaSource>, startIndex: Int, startMs: Long, toDefault: Boolean) {
        val queued = queue(list)
        sources.clear()
        queued.forEach { sources[it.entry.uid] = it.source }
        val timeline = if (queued.isEmpty()) PlaylistTimeline.NONE else PlaylistTimeline(queued.map { it.entry })
        if (!timeline.isEmpty() && !toDefault && startIndex >= timeline.getWindowCount()) {
            throw IllegalStateException("No song $startIndex in a playlist of ${timeline.getWindowCount()}")
        }
        val index = if (toDefault) timeline.getFirstWindowIndex(shuffle) else startIndex
        val positionUs = if (toDefault || startMs == C.TIME_UNSET) 0 else Util.msToUs(startMs)
        val state = when {
            info.playbackState == Player.STATE_IDLE -> Player.STATE_IDLE
            timeline.isEmpty() -> Player.STATE_ENDED
            else -> Player.STATE_BUFFERING
        }
        val before = info
        if (timeline.isEmpty()) {
            emptyIndex = if (index == C.INDEX_UNSET) 0 else index
            emptyPositionMs = if (startMs == C.TIME_UNSET) 0 else startMs
        }
        val next = masked(before, timeline, timeline.entries.getOrNull(index)?.uid, positionUs).withState(state)
        pendingAcks++
        engine.setSources(queued, timeline, index, positionUs, state)
        show(
            next, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED,
            if (!before.timeline.isEmpty() && before.uid !== next.uid) Player.DISCONTINUITY_REASON_REMOVE else NONE,
        )
    }

    private fun queue(list: List<MediaSource>): List<QueuedSource> =
        list.map { QueuedSource(PlaylistEntry(Uid(), it.getMediaItem()), it) }

    override fun addMediaSource(mediaSource: MediaSource) = addMediaSources(listOf(mediaSource))
    override fun addMediaSource(index: Int, mediaSource: MediaSource) = addMediaSources(index, listOf(mediaSource))
    override fun addMediaSources(mediaSources: List<MediaSource>) = addMediaSources(getMediaItemCount(), mediaSources)

    override fun addMediaSources(index: Int, mediaSources: List<MediaSource>) {
        require(index >= 0)
        val at = min(index, getMediaItemCount())
        if (info.timeline.isEmpty()) {
            // The first songs of an empty playlist start where it was told to.
            if (emptyIndex == C.INDEX_UNSET || emptyIndex >= mediaSources.size) setMediaSources(mediaSources, true)
            else setMediaSources(mediaSources, emptyIndex, emptyPositionMs)
            return
        }
        val queued = queue(mediaSources)
        queued.forEach { sources[it.entry.uid] = it.source }
        change(info.timeline.inserted(at, queued.map { it.entry }), queued)
    }

    override fun removeMediaItems(fromIndex: Int, toIndex: Int) {
        require(fromIndex >= 0 && toIndex >= fromIndex)
        val size = getMediaItemCount()
        val to = min(toIndex, size)
        if (fromIndex >= size || fromIndex == to) return
        change(info.timeline.removed(fromIndex, to), emptyList())
    }

    override fun moveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int) {
        require(fromIndex >= 0 && toIndex >= fromIndex && newIndex >= 0)
        val size = getMediaItemCount()
        val to = min(toIndex, size)
        val target = min(newIndex, size - (to - fromIndex))
        if (fromIndex >= size || fromIndex == to || fromIndex == target) return
        change(info.timeline.moved(fromIndex, to, target), emptyList())
    }

    override fun replaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: List<MediaItem>) {
        require(fromIndex >= 0 && toIndex >= fromIndex)
        val size = getMediaItemCount()
        if (fromIndex > size) return
        val to = min(toIndex, size)
        val entries = info.timeline.entries
        val sameBytes = mediaItems.size == to - fromIndex &&
            mediaItems.indices.all { sources.getValue(entries[fromIndex + it].uid).canUpdateMediaItem(mediaItems[it]) }
        if (sameBytes) {
            var timeline = info.timeline
            mediaItems.forEachIndexed { i, item ->
                val entry = entries[fromIndex + i]
                sources.getValue(entry.uid).updateMediaItem(item)
                timeline = timeline.replaced(fromIndex + i, entry.copy(item = item))
            }
            change(timeline, emptyList())
            return
        }
        val fresh = sourcesOf(mediaItems)
        if (info.timeline.isEmpty()) {
            setMediaSources(fresh)
            return
        }
        val queued = queue(fresh)
        queued.forEach { sources[it.entry.uid] = it.source }
        change(info.timeline.inserted(to, queued.map { it.entry }).removed(fromIndex, to), queued)
    }

    /** A playlist changed around what plays. If that song is gone, the one after it takes its place. */
    private fun change(timeline: PlaylistTimeline, added: List<QueuedSource>) {
        val before = info
        val left = timeline.entries.mapTo(HashSet()) { it.uid }
        sources.keys.retainAll(left)
        val stays = before.uid != null && before.uid in left
        var uid = before.uid
        var positionUs = before.positionUs
        var state = before.playbackState
        if (!stays) {
            uid = songAfter(before.timeline, before.index, left)
            positionUs = 0
            if (uid == null) {
                // Nothing follows: rest at the first song, or at nothing.
                uid = timeline.entries.getOrNull(timeline.getFirstWindowIndex(shuffle))?.uid
                if (state != Player.STATE_IDLE) state = Player.STATE_ENDED
            } else if (state == Player.STATE_READY) {
                state = Player.STATE_BUFFERING
            }
            if (timeline.isEmpty()) {
                emptyIndex = C.INDEX_UNSET
                emptyPositionMs = 0
            }
        }
        val next = if (stays) before.copy(timeline = timeline) else masked(before, timeline, uid, positionUs).withState(state)
        pendingAcks++
        engine.setPlaylist(added, timeline, uid, positionUs, state)
        show(next, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED, if (stays) NONE else Player.DISCONTINUITY_REASON_REMOVE)
    }

    private fun songAfter(old: PlaylistTimeline, from: Int, left: Set<Any>): Any? {
        var at = from
        repeat(old.getWindowCount()) {
            at = old.getNextWindowIndex(at, repeats, shuffle)
            if (at == C.INDEX_UNSET) return null
            val uid = old.entries[at].uid
            if (uid in left) return uid
        }
        return null
    }

    override fun clearMediaItems() = removeMediaItems(0, Int.MAX_VALUE)

    // --- Playing

    override fun prepare() {
        if (info.playbackState != Player.STATE_IDLE) return
        val command = focus.update(info.playWhenReady, Player.STATE_BUFFERING)
        val state = if (info.timeline.isEmpty()) Player.STATE_ENDED else Player.STATE_BUFFERING
        pendingAcks++
        engine.prepare()
        show(info.copy(playbackState = state, error = null), Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE, NONE)
        focusAnswered(command)
    }

    override fun setPlayWhenReady(playWhenReady: Boolean) {
        updatePlayWhenReady(playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
    }

    /** Shown at once; whether the sound may be had is known a moment later, as in Media3. */
    private fun updatePlayWhenReady(play: Boolean, reason: Int) {
        if (gone) return
        // iOS does not promise to say when an interruption is over. When the session may be had again, it is.
        if (play && interrupted && AudioSession.activate()) interrupted = false
        val suppression = when {
            interrupted && !handlesFocus -> Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
            !play && info.suppression == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS -> info.suppression
            else -> Player.PLAYBACK_SUPPRESSION_REASON_NONE
        }
        sendPlayWhenReady(play, reason, suppression)
        if (handlesFocus) focusAnswered(focus.update(info.playWhenReady, info.playbackState))
    }

    private fun focusAnswered(command: Int) {
        if (!handlesFocus) return
        if (command == AudioFocus.DO_NOT_PLAY && info.playWhenReady) {
            laterOnMain {
                if (!gone && info.playWhenReady) applyPlayWhenReady(true, command, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
            }
        } else if (command != AudioFocus.DO_NOT_PLAY) {
            applyPlayWhenReady(info.playWhenReady, command, info.playWhenReadyReason)
        }
    }

    private fun applyPlayWhenReady(wanted: Boolean, command: Int, reason: Int) {
        if (gone) return
        val play = wanted && command != AudioFocus.DO_NOT_PLAY
        val why = when {
            command == AudioFocus.DO_NOT_PLAY -> Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
            else -> reason
        }
        val suppression = when {
            command == AudioFocus.WAIT -> Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
            else -> Player.PLAYBACK_SUPPRESSION_REASON_NONE
        }
        sendPlayWhenReady(play, why, suppression)
    }

    private fun sendPlayWhenReady(play: Boolean, reason: Int, suppression: Int) {
        if (info.playWhenReady == play && info.suppression == suppression && info.playWhenReadyReason == reason) return
        pendingAcks++
        engine.setPlayWhenReady(play, reason, suppression)
        show(
            info.copy(playWhenReady = play, playWhenReadyReason = reason, suppression = suppression),
            Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED, NONE,
        )
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long, seekCommand: Int, isRepeatingCurrentItem: Boolean) {
        if (mediaItemIndex == C.INDEX_UNSET) return
        require(mediaItemIndex >= 0)
        val timeline = info.timeline
        if (!timeline.isEmpty() && mediaItemIndex >= timeline.getWindowCount()) return
        val before = info
        val entry = timeline.entries.getOrNull(mediaItemIndex)
        if (entry == null) {
            emptyIndex = mediaItemIndex
            emptyPositionMs = if (positionMs == C.TIME_UNSET) 0 else positionMs
        }
        var positionUs = if (positionMs == C.TIME_UNSET) 0 else max(0, Util.msToUs(positionMs))
        if (entry != null && entry.durationUs != C.TIME_UNSET) positionUs = min(positionUs, entry.durationUs)
        var next = masked(before, timeline, entry?.uid, positionUs)
        if (before.playbackState == Player.STATE_READY || before.playbackState == Player.STATE_ENDED && !timeline.isEmpty()) {
            next = next.withState(Player.STATE_BUFFERING)
        }
        pendingAcks++
        engine.seekTo(entry?.uid, positionUs)
        show(next, Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED, Player.DISCONTINUITY_REASON_SEEK, repeating = isRepeatingCurrentItem)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        if (info.parameters == playbackParameters) return
        pendingAcks++
        engine.setParameters(playbackParameters)
        show(info.copy(parameters = playbackParameters), Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED, NONE)
    }

    override fun stop() {
        focus.update(info.playWhenReady, Player.STATE_IDLE)
        pendingAcks++
        engine.stop()
        show(
            info.copy(bufferedUs = info.positionUs, totalBufferedUs = 0, isLoading = false, playbackState = Player.STATE_IDLE),
            Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED, NONE,
        )
    }

    override fun release() {
        if (gone) return
        gone = true
        Log.i(TAG, "Release")
        system.release()
        focus.release()
        // The app frees its processors as soon as this returns, so it waits
        // for the playback thread to have let go of them.
        if (!engine.release(RELEASE_TIMEOUT_MS)) {
            Log.e(TAG, "The playback thread did not let go in $RELEASE_TIMEOUT_MS ms")
        }
        analytics.send(NONE) { it.onPlayerReleased(eventTime()) }
        listeners.release()
        analytics.release()
        info = info.copy(playbackState = Player.STATE_IDLE, isLoading = false, bufferedUs = info.positionUs, totalBufferedUs = 0)
    }

    // --- Settings

    override fun getRepeatMode(): Int = repeats
    override fun setRepeatMode(repeatMode: Int) {
        if (repeats == repeatMode) return
        repeats = repeatMode
        engine.setRepeat(repeats, shuffle)
        listeners.queue(Player.EVENT_REPEAT_MODE_CHANGED) { it.onRepeatModeChanged(repeatMode) }
        updateCommands()
        listeners.flush()
    }

    override fun getShuffleModeEnabled(): Boolean = shuffle
    override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
        if (shuffle == shuffleModeEnabled) return
        shuffle = shuffleModeEnabled
        engine.setRepeat(repeats, shuffle)
        listeners.queue(Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED) { it.onShuffleModeEnabledChanged(shuffleModeEnabled) }
        updateCommands()
        listeners.flush()
    }

    override fun getSeekBackIncrement(): Long = seekBackMs
    override fun getSeekForwardIncrement(): Long = seekForwardMs
    override fun getMaxSeekToPreviousPosition(): Long = maxSeekToPreviousMs

    override fun getTrackSelectionParameters(): TrackSelectionParameters = trackParameters
    override fun setTrackSelectionParameters(parameters: TrackSelectionParameters) {
        if (parameters == trackParameters) return
        trackParameters = parameters
        engine.setAudioWanted(C.TRACK_TYPE_AUDIO !in parameters.disabledTrackTypes)
        listeners.send(Player.EVENT_TRACK_SELECTION_PARAMETERS_CHANGED) { it.onTrackSelectionParametersChanged(parameters) }
    }

    override fun getPlaylistMetadata(): MediaMetadata = listMetadata
    override fun setPlaylistMetadata(mediaMetadata: MediaMetadata) {
        if (mediaMetadata == listMetadata) return
        listMetadata = mediaMetadata
        listeners.send(Player.EVENT_PLAYLIST_METADATA_CHANGED) { it.onPlaylistMetadataChanged(mediaMetadata) }
    }

    override fun getAudioAttributes(): AudioAttributes = attributes
    override fun setAudioAttributes(audioAttributes: AudioAttributes, handleAudioFocus: Boolean) {
        if (gone) return
        if (attributes != audioAttributes) {
            attributes = audioAttributes
            listeners.queue(Player.EVENT_AUDIO_ATTRIBUTES_CHANGED) { it.onAudioAttributesChanged(audioAttributes) }
        }
        handlesFocus = handleAudioFocus
        // Playing on beside other apps is a property of the whole app's session on iOS.
        AudioSession.setMixWithOthers(!handleAudioFocus)
        focus.setAttributes(audioAttributes.takeIf { handleAudioFocus })
        focusAnswered(focus.update(info.playWhenReady, info.playbackState))
        listeners.flush()
    }

    override fun getVolume(): Float = level
    override fun setVolume(volume: Float) {
        val within = volume.coerceIn(0f, 1f)
        if (level == within) return
        level = within
        engine.setVolume(within * focusVolume)
        listeners.send(Player.EVENT_VOLUME_CHANGED) { it.onVolumeChanged(within) }
    }

    override fun mute() {
        if (level != 0f) levelBeforeMute = level
        setVolume(0f)
    }

    override fun unmute() {
        if (level == 0f) setVolume(levelBeforeMute)
    }

    override fun setHandleAudioBecomingNoisy(handleAudioBecomingNoisy: Boolean) {
        becomingNoisy = handleAudioBecomingNoisy
    }

    override fun setWakeMode(wakeMode: Int) {}
    override fun setPreferredAudioDevice(audioDeviceInfo: AudioDeviceInfo?) {}
    override fun setSeekParameters(seekParameters: SeekParameters?) {
        this.seekParameters = seekParameters ?: SeekParameters.DEFAULT
    }

    override fun getSeekParameters(): SeekParameters = seekParameters
    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {
        if (skipSilence == skipSilenceEnabled) return
        skipSilence = skipSilenceEnabled
        engine.setSkipSilence(skipSilenceEnabled)
        listeners.send(Player.EVENT_SKIP_SILENCE_ENABLED_CHANGED) { it.onSkipSilenceEnabledChanged(skipSilenceEnabled) }
    }

    override fun getSkipSilenceEnabled(): Boolean = skipSilence
    override fun setPauseAtEndOfMediaItems(pauseAtEndOfMediaItems: Boolean) {
        pauseAtEnd = pauseAtEndOfMediaItems
        engine.setPauseAtEnd(pauseAtEndOfMediaItems)
    }

    override fun getPauseAtEndOfMediaItems(): Boolean = pauseAtEnd
    override fun setPreloadConfiguration(preloadConfiguration: ExoPlayer.PreloadConfiguration) {
        preload = preloadConfiguration
    }

    override fun getPreloadConfiguration(): ExoPlayer.PreloadConfiguration = preload

    // The phone's own volume is the listener's: iOS shows it and moves it, and lets no app do so.
    override fun getDeviceInfo(): DeviceInfo = DeviceInfo.UNKNOWN
    override fun getDeviceVolume(): Int = 0
    override fun isDeviceMuted(): Boolean = false
    override fun setDeviceVolume(volume: Int) {}
    override fun setDeviceVolume(volume: Int, flags: Int) {}
    override fun increaseDeviceVolume() {}
    override fun increaseDeviceVolume(flags: Int) {}
    override fun decreaseDeviceVolume() {}
    override fun decreaseDeviceVolume(flags: Int) {}
    override fun setDeviceMuted(muted: Boolean) {}
    override fun setDeviceMuted(muted: Boolean, flags: Int) {}

    // --- What the engine says

    private fun onUpdate(update: InfoUpdate) {
        if (gone) return
        pendingAcks -= update.acks
        if (update.discontinuity != NONE) pendingDiscontinuity = update.discontinuity
        if (pendingAcks != 0) return
        val news = update.info
        var reason = NONE
        if (pendingDiscontinuity != NONE) {
            val same = news.uid === info.uid && news.sequence == info.sequence && news.jumpedToUs == info.positionUs
            if (!same && !(news.timeline.isEmpty() && info.timeline.isEmpty())) reason = pendingDiscontinuity
            pendingDiscontinuity = NONE
        }
        show(news, Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE, reason, jumpedToUs = news.jumpedToUs)
    }

    /** The one place where [info] changes: tells everyone what is different, in Media3's order. */
    private fun show(
        next: PlaybackInfo,
        timelineReason: Int,
        discontinuity: Int,
        jumpedToUs: Long = next.positionUs,
        repeating: Boolean = false,
    ) {
        val before = info
        val oldIndex = if (before.timeline.isEmpty()) emptyIndex else max(0, before.index)
        info = next

        val timelineChanged = before.timeline != next.timeline
        val transition = transitionReason(next, before, discontinuity, timelineChanged, repeating)
        if (transition != NONE) streamMetadata = MediaMetadata.EMPTY
        if (transition != NONE || before.streamMetadata != next.streamMetadata) {
            streamMetadata = streamMetadata.buildUpon().populateFromMetadata(next.streamMetadata).build()
        }
        val newMetadata = getCurrentMediaItem()
            ?.let { streamMetadata.buildUpon().populate(it.mediaMetadata).build() }
            ?: streamMetadata
        val metadataChanged = newMetadata != metadata
        metadata = newMetadata

        if (timelineChanged) {
            listeners.queue(Player.EVENT_TIMELINE_CHANGED) { it.onTimelineChanged(next.timeline, timelineReason) }
        }
        if (discontinuity != NONE) {
            val from = previousPosition(discontinuity, before, oldIndex)
            val to = positionInfo(next, jumpedToUs)
            listeners.queue(Player.EVENT_POSITION_DISCONTINUITY) { it.onPositionDiscontinuity(from, to, discontinuity) }
        }
        if (transition != NONE) {
            val item = getCurrentMediaItem()
            listeners.queue(Player.EVENT_MEDIA_ITEM_TRANSITION) { it.onMediaItemTransition(item, transition) }
        }
        if (before.error !== next.error) {
            listeners.queue(Player.EVENT_PLAYER_ERROR) { it.onPlayerErrorChanged(next.error) }
            next.error?.let { error -> listeners.queue(Player.EVENT_PLAYER_ERROR) { it.onPlayerError(error) } }
        }
        if (before.tracks != next.tracks) {
            listeners.queue(Player.EVENT_TRACKS_CHANGED) { it.onTracksChanged(next.tracks) }
        }
        if (metadataChanged) {
            listeners.queue(Player.EVENT_MEDIA_METADATA_CHANGED) { it.onMediaMetadataChanged(newMetadata) }
        }
        if (before.isLoading != next.isLoading) {
            listeners.queue(Player.EVENT_IS_LOADING_CHANGED) { it.onIsLoadingChanged(next.isLoading) }
        }
        if (before.playbackState != next.playbackState) {
            listeners.queue(Player.EVENT_PLAYBACK_STATE_CHANGED) { it.onPlaybackStateChanged(next.playbackState) }
        }
        if (before.playWhenReady != next.playWhenReady || before.playWhenReadyReason != next.playWhenReadyReason) {
            listeners.queue(Player.EVENT_PLAY_WHEN_READY_CHANGED) {
                it.onPlayWhenReadyChanged(next.playWhenReady, next.playWhenReadyReason)
            }
        }
        if (before.suppression != next.suppression) {
            listeners.queue(Player.EVENT_PLAYBACK_SUPPRESSION_REASON_CHANGED) { it.onPlaybackSuppressionReasonChanged(next.suppression) }
        }
        if (before.isPlaying != next.isPlaying) {
            listeners.queue(Player.EVENT_IS_PLAYING_CHANGED) { it.onIsPlayingChanged(next.isPlaying) }
        }
        if (before.parameters != next.parameters) {
            listeners.queue(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED) { it.onPlaybackParametersChanged(next.parameters) }
        }
        updateCommands()
        tellAnalytics(before, next, discontinuity, transition)
        listeners.flush()
        // An error stops the player by itself, and with it the claim on the sound.
        if (before.playbackState != Player.STATE_IDLE && next.playbackState == Player.STATE_IDLE && !gone) {
            focus.update(next.playWhenReady, Player.STATE_IDLE)
        }
    }

    private fun transitionReason(
        next: PlaybackInfo, before: PlaybackInfo, discontinuity: Int, timelineChanged: Boolean, repeating: Boolean,
    ): Int {
        if (next.timeline.isEmpty() && before.timeline.isEmpty()) return NONE
        if (next.timeline.isEmpty() != before.timeline.isEmpty()) return Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
        if (before.uid !== next.uid) {
            return when {
                discontinuity == Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> Player.MEDIA_ITEM_TRANSITION_REASON_AUTO
                discontinuity == Player.DISCONTINUITY_REASON_SEEK -> Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
                else -> Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED
            }
        }
        if (discontinuity == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && before.sequence < next.sequence) {
            return Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        }
        if (discontinuity == Player.DISCONTINUITY_REASON_SEEK && repeating) return Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
        return NONE
    }

    private fun positionInfo(of: PlaybackInfo, positionUs: Long): Player.PositionInfo {
        val index = if (of.timeline.isEmpty()) max(0, emptyIndex) else max(0, of.index)
        val ms = if (of.timeline.isEmpty()) emptyPositionMs else Util.usToMs(positionUs)
        val item = of.timeline.entries.getOrNull(index)?.item
        return Player.PositionInfo(of.uid, index, item, of.uid, index, ms, ms, C.INDEX_UNSET, C.INDEX_UNSET)
    }

    private fun previousPosition(reason: Int, before: PlaybackInfo, oldIndex: Int): Player.PositionInfo {
        val entry = before.timeline.entries.getOrNull(before.index)
        val index = if (entry == null) max(0, oldIndex) else before.index
        // A song that ran out ended at its end, whatever the last look at the clock said.
        val ended = reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && entry != null && entry.durationUs != C.TIME_UNSET
        val ms = Util.usToMs(if (ended) entry!!.durationUs else before.positionUs)
        return Player.PositionInfo(before.uid, index, entry?.item, before.uid, index, ms, ms, C.INDEX_UNSET, C.INDEX_UNSET)
    }

    /** [from] moved to another place, before the engine has said what is there. */
    private fun masked(from: PlaybackInfo, timeline: PlaylistTimeline, uid: Any?, positionUs: Long): PlaybackInfo =
        from.copy(timeline = timeline).at(uid, from.sequence, if (uid == null) 0 else positionUs)

    private fun PlaybackInfo.withState(state: Int): PlaybackInfo = copy(playbackState = state)

    private fun availableNow(): Player.Commands {
        val seekable = isCurrentMediaItemSeekable()
        val previous = hasPreviousMediaItem()
        val next = hasNextMediaItem()
        val live = isCurrentMediaItemLive()
        val empty = info.timeline.isEmpty()
        return Player.Commands.Builder()
            .addAll(*PERMANENT_COMMANDS)
            .addIf(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, seekable)
            .addIf(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, previous)
            .addIf(Player.COMMAND_SEEK_TO_PREVIOUS, !empty && (previous || !live || seekable))
            .addIf(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, next)
            .addIf(Player.COMMAND_SEEK_TO_NEXT, !empty && (next || live && isCurrentMediaItemDynamic()))
            .addIf(Player.COMMAND_SEEK_BACK, seekable)
            .addIf(Player.COMMAND_SEEK_FORWARD, seekable)
            .build()
    }

    private fun updateCommands() {
        val now = availableNow()
        if (now == commands) return
        commands = now
        listeners.queue(Player.EVENT_AVAILABLE_COMMANDS_CHANGED) { it.onAvailableCommandsChanged(now) }
    }

    private fun eventTime() = AnalyticsListener.EventTime(
        SystemClock.elapsedRealtime(), info.timeline, getCurrentMediaItemIndex(),
        info.uid?.let { MediaSource.MediaPeriodId(it, info.sequence) }, getCurrentPosition(), getCurrentPosition(), getTotalBufferedDuration(),
    )

    private fun tellAnalytics(before: PlaybackInfo, next: PlaybackInfo, discontinuity: Int, transition: Int) {
        val at = eventTime()
        if (transition != NONE) {
            val item = getCurrentMediaItem()
            analytics.queue(NONE) { it.onMediaItemTransition(at, item, transition) }
        }
        if (discontinuity != NONE) {
            val from = previousPosition(discontinuity, before, 0)
            val to = positionInfo(next, next.jumpedToUs)
            analytics.queue(NONE) { it.onPositionDiscontinuity(at, from, to, discontinuity) }
        }
        if (before.error !== next.error) next.error?.let { e -> analytics.queue(NONE) { it.onPlayerError(at, e) } }
        if (before.playbackState != next.playbackState) analytics.queue(NONE) { it.onPlaybackStateChanged(at, next.playbackState) }
        if (before.playWhenReady != next.playWhenReady) {
            analytics.queue(NONE) { it.onPlayWhenReadyChanged(at, next.playWhenReady, next.playWhenReadyReason) }
        }
        if (before.isPlaying != next.isPlaying) analytics.queue(NONE) { it.onIsPlayingChanged(at, next.isPlaying) }
        if (before.parameters != next.parameters) analytics.queue(NONE) { it.onPlaybackParametersChanged(at, next.parameters) }
        analytics.flush()
    }

    private inner class EngineListener : PlayerEngine.Listener {
        private fun main(work: () -> Unit) = laterOnMain { work() }
        private fun analyze(event: (AnalyticsListener, AnalyticsListener.EventTime) -> Unit) = main {
            val at = eventTime()
            analytics.send(NONE) { event(it, at) }
        }

        override fun onUpdate(update: InfoUpdate) = main { this@ExoPlayerImpl.onUpdate(update) }

        override fun onAudioEnabled() {
            val fresh = DecoderCounters()
            main { counters = fresh }
            analyze { l, at -> l.onAudioEnabled(at, fresh) }
        }

        override fun onDecoder(name: String, tookMs: Long) {
            val now = SystemClock.elapsedRealtime()
            analyze { l, at ->
                l.onAudioDecoderInitialized(at, name, now, tookMs)
            }
        }

        override fun onInputFormat(format: Format) {
            main { streamFormat = format }
            analyze { l, at -> l.onAudioInputFormatChanged(at, format, null) }
        }

        override fun onPositionAdvancing(playoutStartMs: Long) = analyze { l, at -> l.onAudioPositionAdvancing(at, playoutStartMs) }
        override fun onUnderrun(bufferSize: Int, bufferSizeMs: Long, sinceFeedMs: Long) =
            analyze { l, at -> l.onAudioUnderrun(at, bufferSize, bufferSizeMs, sinceFeedMs) }

        override fun onSinkError(e: Exception) = analyze { l, at -> l.onAudioSinkError(at, e) }
        override fun onDecoderReleased(name: String) = analyze { l, at -> l.onAudioDecoderReleased(at, name) }

        override fun onAudioDisabled() {
            analyze { l, at -> l.onAudioDisabled(at, counters ?: DecoderCounters()) }
            main { streamFormat = null }
        }
    }

    /** One song's place in a playlist. Two are the same only when they are one. */
    private class Uid

    private companion object {
        const val TAG = "ExoPlayerImpl"
        const val NONE = -1

        /** Longer than Media3's half second: freeing a DSP engine still at work would end the app. */
        const val RELEASE_TIMEOUT_MS = 3000L

        val PERMANENT_COMMANDS = intArrayOf(
            Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_SET_SPEED_AND_PITCH,
            Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
            Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA, Player.COMMAND_SET_PLAYLIST_METADATA,
            Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_GET_TRACKS,
            Player.COMMAND_GET_AUDIO_ATTRIBUTES, Player.COMMAND_SET_AUDIO_ATTRIBUTES, Player.COMMAND_GET_VOLUME,
            Player.COMMAND_SET_VOLUME, Player.COMMAND_RELEASE, Player.COMMAND_SET_TRACK_SELECTION_PARAMETERS,
            Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
        )
    }
}
