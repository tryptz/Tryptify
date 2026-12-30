package tf.monochrome.android.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import kotlin.math.pow
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import tf.monochrome.android.audio.tempo.SoundIndex
import tf.monochrome.android.audio.tempo.SoundWindow
import tf.monochrome.android.audio.tempo.TrackSound
import kotlinx.coroutines.cancel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import tf.monochrome.android.audio.dsp.seed
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import tf.monochrome.android.audio.dsp.DspEngineManager
import tf.monochrome.android.audio.dsp.MixBusProcessor
import tf.monochrome.android.audio.eq.AutoEqProcessor
import tf.monochrome.android.audio.eq.ParametricEqProcessor
import tf.monochrome.android.audio.eq.SpectrumAnalyzerTap
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.repository.LibraryRepository
import tf.monochrome.android.data.scrobbling.ScrobblingService
import tf.monochrome.android.domain.model.EqBand
import tf.monochrome.android.ui.main.MainActivity
import tf.monochrome.android.visualizer.ProjectMAudioTapProcessor
import tf.monochrome.android.visualizer.PresetRotationMode
import tf.monochrome.android.visualizer.ProjectMEngineRepository
import tf.monochrome.android.widget.NowPlayingSnapshot
import tf.monochrome.android.widget.NowPlayingSnapshotStore
import tf.monochrome.android.widget.NowPlayingWidget
import androidx.glance.appwidget.updateAll
import javax.inject.Inject

@AndroidEntryPoint
class PlaybackService : MediaSessionService() {

    @Inject lateinit var queueManager: QueueManager
    @Inject lateinit var listContinuation: ListContinuation
    @Inject lateinit var streamResolver: StreamResolver
    @Inject lateinit var serverAccess: tf.monochrome.android.data.api.ApiServerAccess
    @Inject lateinit var mediaDataSources: MediaDataSources
    @Inject lateinit var preferences: PreferencesManager
    @Inject lateinit var speedOverride: SpeedOverride
    @Inject lateinit var libraryRepository: LibraryRepository
    @Inject lateinit var scrobblingService: ScrobblingService
    @Inject lateinit var subsonicRepository: tf.monochrome.android.data.subsonic.SubsonicRepository
    @Inject lateinit var discordPresence: tf.monochrome.android.data.presence.DiscordPresenceManager
    @Inject lateinit var shareLinks: tf.monochrome.android.share.ShareLinks
    @Inject lateinit var projectMEngineRepository: ProjectMEngineRepository
    @Inject lateinit var channelDetectorProcessor: tf.monochrome.android.audio.dsp.ChannelDetectorProcessor
    @Inject lateinit var downmixProcessor: tf.monochrome.android.audio.dsp.DownmixProcessor
    @Inject lateinit var spatialPlacement: tf.monochrome.android.audio.dsp.spatial.SpatialPlacementStore
    /** Trypt Mania's players run copies of the chain, kept in step by [publishGameSeed]. */
    @Inject lateinit var gameAudio: tf.monochrome.android.audio.usb.UsbGameAudio
    @Inject lateinit var usbExclusiveController: tf.monochrome.android.audio.usb.UsbExclusiveController
    @Inject lateinit var mixBusProcessor: MixBusProcessor
    // The mixer's Atmos upmix: stereo → 9.1.6 ahead of the mixer, off unless a mix turns it on.
    @Inject lateinit var upmixProcessor: tf.monochrome.android.audio.dsp.UpmixProcessor
    // The playing track's tempo, for the speed control's BPM unit.
    @Inject lateinit var bpmTap: tf.monochrome.android.audio.tempo.BpmTapProcessor
    // Each local track's dynamic range, measured once as it plays through, for
    // the library galaxy: the tap at the head of the chain, and what keeps it.
    @Inject lateinit var dynamicRangeTap: tf.monochrome.android.audio.meter.DynamicRangeTapProcessor
    @Inject lateinit var replayGainProcessor: tf.monochrome.android.audio.replaygain.ReplayGainProcessor
    @Inject lateinit var replayGainNow: tf.monochrome.android.audio.replaygain.ReplayGainNow
    @Inject lateinit var dynamicRangeRecorder: DynamicRangeRecorder
    // A library track's own BPM tag, over the estimate from its audio.
    @Inject lateinit var taggedTempo: TaggedTempo
    // The Oxford post-chain, injected so a blend's DSP copy can be seeded with
    // whatever these are set to right now.
    @Inject lateinit var inflatorEffect: tf.monochrome.android.audio.dsp.oxford.InflatorEffect
    @Inject lateinit var compressorEffect: tf.monochrome.android.audio.dsp.oxford.CompressorEffect
    @Inject lateinit var crossfeedEffect: tf.monochrome.android.audio.dsp.crossfeed.CrossfeedEffect
    @Inject lateinit var dspManager: DspEngineManager
    @Inject lateinit var autoEqProcessor: AutoEqProcessor
    @Inject lateinit var variRateProcessor: tf.monochrome.android.audio.resample.VariRateAudioProcessor
    @Inject lateinit var stretchProcessor: tf.monochrome.android.audio.stretch.StretchAudioProcessor
    @Inject lateinit var parametricEqProcessor: ParametricEqProcessor
    @Inject lateinit var spectrumAnalyzerTap: SpectrumAnalyzerTap
    @Inject lateinit var scratchTape: tf.monochrome.android.audio.scratch.ScratchTape
    @Inject lateinit var scratchController: tf.monochrome.android.audio.scratch.ScratchController
    @Inject lateinit var unifiedTrackRegistry: UnifiedTrackRegistry
    @Inject lateinit var preparingPlay: PreparingPlay
    @Inject lateinit var playbackState: PlaybackStateRepository
    @Inject lateinit var playbackSignals: PlaybackSignals
    // The Audio Pipeline panel's window into the decoder. Nothing else in
    // the app can see a Format: the UI reaches the player through a
    // MediaController, which carries neither one nor any decoder identity.
    @Inject lateinit var audioPipelineMonitor: tf.monochrome.android.audio.pipeline.AudioPipelineMonitor
    @Inject lateinit var libusbDriver: tf.monochrome.android.audio.usb.LibusbUacDriver
    @Inject lateinit var shizukuPeq: tf.monochrome.android.audio.eq.shizuku.ShizukuPeqController
    @Inject lateinit var bypassVolumeController: tf.monochrome.android.audio.usb.BypassVolumeController
    // Atmos: the sample tap preserves raw E-AC-3 frames (which carry the JOC/OAMD
    // the FFmpeg decoder discards) into atmosFrameBuffer; atmosAudioProcessor
    // pairs each with the decoded bed PCM and renders objects to binaural stereo.
    @Inject lateinit var atmosAudioProcessor: tf.monochrome.android.audio.atmos.AtmosAudioProcessor
    @Inject lateinit var atmosFrameBuffer: tf.monochrome.android.audio.atmos.AtmosFrameBuffer

    /** Shared Atmos tap — used both as the player's factory and to wrap the
     *  directly-built DASH/progressive sources. Built via an annotated helper:
     *  an @OptIn on the property itself does not reach the lazy {} lambda as
     *  far as lint's UnsafeOptInUsageError detector is concerned. */
    private val atmosTapFactory by lazy { buildAtmosTapFactory() }

    @OptIn(UnstableApi::class)
    private fun buildAtmosTapFactory() =
        tf.monochrome.android.audio.atmos.AtmosTapMediaSourceFactory(
            DefaultMediaSourceFactory(buildDataSourceFactory(), tf.monochrome.android.audio.wav.TryptifyExtractors.factory), atmosFrameBuffer)

    /** The app's one way to read a song's bytes ([MediaDataSources]), shared with the preview and the lyrics transcriber. */
    private fun buildDataSourceFactory(): androidx.media3.datasource.DataSource.Factory =
        mediaDataSources.factory(RADIO_USER_AGENT)

    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer

    /** How long the audio track stays off while the chain is configured again. */
    private val reconfigureGapMs = 150L
    private var outputsLogged = false

    /**
     * Configures the audio chain again for the song that is playing: a
     * multichannel one, or with [stereoToo] any (the Atmos settings do
     * nothing to stereo; the mixer's upmix is for stereo alone).
     * Disabling the audio track resets the renderer and its sink; enabling it
     * again starts them on the same song at the same place, through
     * configure().
     */
    private fun reconfigureAudioChain(stereoToo: Boolean = false) {
        if (!::player.isInitialized) return
        val channels = channelDetectorProcessor.state.value?.channelCount ?: return
        if (channels <= 2 && !stereoToo) return
        if (player.playbackState == Player.STATE_IDLE || player.currentMediaItem == null) return
        val parameters = player.trackSelectionParameters
        if (C.TRACK_TYPE_AUDIO in parameters.disabledTrackTypes) return
        android.util.Log.i(tf.monochrome.android.audio.atmos.AtmosAudioProcessor.TAG, "reconfiguring the audio chain for the playing song (${channels}ch source)")
        runCatching {
            player.trackSelectionParameters =
                parameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
        }.onFailure { android.util.Log.w("PlaybackService", "audio chain reconfigure failed", it); return }
        // Put back a moment later, not at once: the selector takes its
        // parameters on this thread and the player acts on them on its own,
        // so off-and-on in one go is seen there as no change at all.
        serviceScope.launch {
            kotlinx.coroutines.delay(reconfigureGapMs)
            runCatching {
                player.trackSelectionParameters = player.trackSelectionParameters
                    .buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false).build()
            }.onFailure { android.util.Log.w("PlaybackService", "audio track not re-enabled", it) }
        }
    }
    private var soundJob: kotlinx.coroutines.Job? = null

    private fun measureSound(item: MediaItem?) {
        soundJob?.cancel()
        bpmTap.soundWindow = null
        val mediaId = item?.mediaId?.toLongOrNull() ?: return
        val track = unifiedTrackRegistry[mediaId] ?: return
        if (track.legacyId != mediaId || !track.id.startsWith("api_") &&
            !track.id.startsWith("qobuz_") && !track.id.startsWith("deezer_")) return
        soundJob = serviceScope.launch {
            val cached = withContext(Dispatchers.IO) {
                SoundIndex.restore(cacheDir)
                SoundIndex.snapshot[track.id]
            }
            if (cached != null) return@launch
            val readings = mutableListOf<TrackSound>()
            repeat(3) {
                val window = withContext(Dispatchers.Default) { SoundWindow() }
                bpmTap.soundWindow = window
                try {
                    while (!window.ready) kotlinx.coroutines.delay(1500)
                } finally {
                    if (bpmTap.soundWindow === window) bpmTap.soundWindow = null
                }
                val sound = withContext(Dispatchers.Default) { window.analyze() }
                if (sound != null) readings.add(sound)
            }
            if (readings.isNotEmpty()) withContext(Dispatchers.IO) {
                SoundIndex.record(cacheDir, track.id, TrackSound.combine(readings))
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** When the play under way has been heard long enough to scrobble. */
    private val scrobbles = tf.monochrome.android.data.scrobbling.ScrobbleTracker()
    private var scrobbleClock = android.os.SystemClock.elapsedRealtime()
    private var scrobblePlaying = false

    // Last track the ProjectM preset was advanced for — so a real track change
    // (skip, previous, pick a new song) rolls the visualizer to a fresh preset
    // immediately instead of waiting on the rotation timer.
    private var lastPresetTrackId: String? = null

    private fun createSessionActivity(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    @OptIn(UnstableApi::class, FlowPreview::class)
    override fun onCreate() {
        super.onCreate()

        // Tuned for hi-fi streaming: buffer 30 s minimum and 120 s cap so a
        // brief cell-signal dip mid-track doesn't rebuffer, and the 48 kHz
        // Opus / FLAC / ALAC tail has room without starving the audio
        // thread. See androidx.media3.exoplayer.DefaultLoadControl defaults —
        // this widens the ceiling by 2-3× to absorb hi-bitrate streams.
        //
        // bufferForPlaybackMs is what the listener actually feels: nothing is
        // heard until that much media is buffered, on every start and every
        // skip. It used to sit at 2_500, described as "down from the 5 s
        // default" — but DEFAULT_BUFFER_FOR_PLAYBACK_MS *is* 2500, so the
        // start-up threshold had never been lowered at all. 750 ms is enough
        // for the decoder to keep ahead on a local file or a warm stream, and
        // it comes straight off time-to-first-sound. The post-underrun
        // threshold stays at 5 s, so a genuinely struggling connection still
        // refills properly instead of churning.
        //
        // The buffer is held in the Java heap, so its size in bytes is capped
        // too, and the cap wins over the 30 s minimum. With time first, the
        // 30 s were kept whatever they weighed: about 21 MB for 24-bit/192 kHz
        // FLAC and 84 MB for DSD256, a third of the heap Android gives the
        // app. At BUFFER_BYTES lossy and CD-quality streams still get their
        // full two minutes; only the hi-res formats hold less time (about
        // 23 s of 24/192, 6 s of DSD256, read from a local file anyway), and
        // with the cap reached playback starts or resumes on what there is
        // rather than waiting for the minimum.
        val loadControl = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs */ 30_000,
                /* maxBufferMs */ 120_000,
                /* bufferForPlaybackMs */ 750,
                /* bufferForPlaybackAfterRebufferMs */ 5_000,
            )
            .setPrioritizeTimeOverSizeThresholds(false)
            .setTargetBufferBytes(BUFFER_BYTES)
            .build()

        player = ExoPlayer.Builder(this, buildRenderersFactory())
            // Tap raw E-AC-3 access units on their way to the FFmpeg decoder so
            // the Atmos JOC/OAMD side-data survives for atmosAudioProcessor.
            // Covers the setMediaItem paths (local files included); the direct
            // setMediaSource paths below build their own sources and are not
            // tapped yet.
            .setMediaSourceFactory(atmosTapFactory)
            // Focus handling off until the preference has been read; the
            // ignoreAudioFocus collector below turns it on a moment later for
            // everyone who has not chosen to play alongside other apps. Built
            // with it on, a cold start from a headset button took focus before
            // the setting arrived, and the app that had it (a game) lost it
            // for good: exactly what that setting exists to prevent.
            .setAudioAttributes(musicAttributes, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setLoadControl(loadControl)
            // Feed the sound every 10 ms, as before Media3 1.11. Its dynamic
            // scheduling (on by default) sleeps for up to half the track's
            // 500 ms buffer and then writes it in one go, so every tap in the
            // chain (meters, spectrum, visualizer, beat engine, scratch tape)
            // got a quarter second of sound at once and nothing in between:
            // every audio-driven picture moved in steps (seen on device,
            // 2026-12-08). The crossfade tail players are built the same way.
            .experimentalSetDynamicSchedulingEnabled(false)
            .build()
            .apply {
                // Spins up the next media item's decoder + fills 10 s of its
                // buffer before the current track ends. Paired with the DSP
                // engine's live reconfigure path (no destroy/create), this
                // is what makes cross-sample-rate transitions silent.
                setPreloadConfiguration(
                    ExoPlayer.PreloadConfiguration(
                        /* targetPreloadDurationUs */ 10_000_000L,
                    )
                )
            }

        player.addAnalyticsListener(audioPipelineAnalytics())
        // Play, pause, seeks, songs and speed for Tryptify Connect, without it holding a controller.
        playbackSignals.attach(player)
        tf.monochrome.android.widget.SpeedWidgetPlayback.attach(serviceScope, player, bpmTap.bpm, speedOverride.value)

        player.addListener(object : Player.Listener {
            // Keep the home-screen now-playing widget live: the widget uses
            // updatePeriodMillis=0 (no polling), so it only refreshes when the
            // service pushes an update on a real playback change.
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // The time up to now was heard (or not) as it was playing before.
                tickScrobble()
                scrobblePlaying = isPlaying
                if (!isPlaying) saveHeard()
                // Also what wakes the blend watcher — see startCrossfadeWatcher.
                playingSignal.value = isPlaying
                // A track change waits here to become a play: see notePlay.
                if (isPlaying) commitPendingPlay()
                // Where the play head most likely sits until the app closes,
                // so this is the one save that must not be throttled away.
                playbackState.savePosition(player.currentPosition, player.duration, flush = true)
                refreshNowPlayingWidget()
                // Discord draws the progress bar from timestamps and animates
                // it on its own, so a pause has to be pushed or the bar runs
                // on through music that stopped.
                queueManager.currentTrack.value?.let { pushDiscordPresence(it) }
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                refreshNowPlayingWidget()
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                // A seek moves the play head without changing the track, and
                // Discord is animating a bar from timestamps that just went
                // stale — it would keep counting from where the track used to
                // be. Only seeks: track changes come through the queue watcher.
                if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                    // A seek is a new run at the end of the track.
                    crossfadeArmed = true
                    // ...and a dynamic range measured across it is not the track's.
                    dynamicRangeRecorder.seeked(newPosition.positionMs)
                    queueManager.currentTrack.value?.let { pushDiscordPresence(it) }
                    playbackState.savePosition(player.currentPosition, player.duration, flush = true)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_ENDED -> {
                        // Played to its end: its dynamic range is whole.
                        dynamicRangeRecorder.trackEnded()
                        val currentTrack = queueManager.currentTrack.value
                        // For a live station this is not "the song finished" —
                        // it is the server hanging up, which Icecast does
                        // routinely. Scrobbling it would credit a station to a
                        // city on someone's Last.fm, and advancing would end
                        // playback for good on a one-item queue. Reconnect
                        // instead, bounded so a station that has gone dark for
                        // good doesn't spin forever.
                        if (currentTrack != null && isLiveStream(currentTrack)) {
                            if (liveReconnects++ < MAX_LIVE_RECONNECTS) {
                                player.prepare()
                                player.play()
                            } else {
                                liveReconnects = 0
                                onTrackEnded()
                            }
                            return
                        }
                        // The last seconds heard count before it moves on.
                        tickScrobble()
                        onTrackEnded()
                    }
                    Player.STATE_READY -> {
                        consecutivePlayerErrors = 0
                        liveReconnects = 0
                        // The queue watcher pushes the presence as soon as the
                        // track changes, which is before the player has the
                        // item and therefore before its position means
                        // anything. This is the correction, once it does.
                        queueManager.currentTrack.value?.let { pushDiscordPresence(it) }
                        applyVolume()
                        applyPlaybackSpeed()
                        applyEq()
                        applyParametricEq()
                    }
                    Player.STATE_BUFFERING, Player.STATE_IDLE -> {
                        // No action needed
                    }
                }
            }

            /**
             * Pre-queuing a track means the player can now fail on an item the
             * service never explicitly started — a Qobuz fetch that 404s, a
             * file deleted since it was queued. Without a handler that stops
             * playback dead with no recovery, so drop the window and retry the
             * position QueueManager points at (the gapless hand-off has already
             * advanced it). Once the retries are spent the track is given up on
             * and the queue moves along, so a bad item can't trap it.
             *
             * The retries are spaced out, and this is the whole point of them.
             * Retrying in the same breath meant a track that was merely slow —
             * a cold stream, a signal dip on the hand-off — hit the identical
             * not-ready condition on the retry, and the second failure moved on
             * within milliseconds of the first. With nothing to slow it down
             * that walked the queue at a few hundred ms a track. A real fetch
             * needs a moment before it counts as failed.
             */
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                dropGaplessNext()
                val attempt = consecutivePlayerErrors++
                // A live station gets a far longer rope than a track does. Two
                // failures is ~3.6 s, which any signal dip on mobile data will
                // spend without trying — and on a one-item station queue giving
                // up means playback simply stops, with nothing to move on to and
                // no sign of why. A track that can't be fetched is dead; a
                // station that can't be reached this second usually isn't.
                val live = queueManager.currentTrack.value?.let { isLiveStream(it) } == true
                val budget = if (live) MAX_LIVE_PLAYER_ERRORS else MAX_CONSECUTIVE_PLAYER_ERRORS
                val failed = queueManager.currentTrack.value
                android.util.Log.i(
                    "PlaybackService",
                    "song ${queueManager.currentQueueIndex + 1} of ${queueManager.currentQueue.size} (id ${failed?.id}) failed " +
                        "(${error.errorCodeName}), attempt ${attempt + 1} of ${budget + 1}: " +
                        if (attempt >= budget) "moving on" else "retrying",
                )
                if (attempt >= budget) {
                    consecutivePlayerErrors = 0
                    onTrackEnded()
                    return
                }
                // Backs off further each time, so a stream that needs a second
                // gets one and a genuinely dead item still fails promptly.
                val backoffMs = PLAYER_ERROR_RETRY_DELAY_MS * (attempt + 1)
                val target = queueManager.currentTrack.value?.id
                playerErrorRecovery?.cancel()
                playerErrorRecovery = serviceScope.launch {
                    kotlinx.coroutines.delay(backoffMs)
                    // A skip, a new queue or a sleep timer during the wait owns
                    // the player now — retrying would yank it back.
                    if (queueManager.currentTrack.value?.id != target) return@launch
                    playQueue()
                }
            }

            /**
             * Recovers a start that audio focus refused.
             *
             * Only the refusal that lands within [FOCUS_RETRY_WINDOW_MS] of the
             * service's own play() request is retried — that's the request
             * failing, not the user starting a podcast halfway through a song,
             * which arrives later and with a different reason. Bounded retries,
             * and any successful start clears the counter, so this can never
             * turn into the app fighting another for the audio device.
             */
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) {
                    autoPlayRetries = 0
                    return
                }
                if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) return
                if (System.currentTimeMillis() - playRequestedAt > FOCUS_RETRY_WINDOW_MS) return
                if (autoPlayRetries >= MAX_AUTO_PLAY_RETRIES) return

                autoPlayRetries++
                serviceScope.launch {
                    kotlinx.coroutines.delay(FOCUS_RETRY_DELAY_MS)
                    if (!player.playWhenReady) startPlayback()
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                // A new track gets its own blend at its own end, and its own tempo.
                crossfadeArmed = true
                // And its own loudness.
                applyReplayGain(mediaItem)
                bpmTap.newTrack()
                measureSound(mediaItem)
                // A tagged library track's tempo is its tag: no estimate.
                taggedTempo.trackChanged(mediaItem)
                // The one before ran into this one (gapless, or a repeat) only
                // on an automatic move: then its dynamic range is whole.
                dynamicRangeRecorder.trackChanged(
                    mediaItem,
                    previousPlayedThrough = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                        reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
                )
                // Integrated loudness and range are per track. The tap runs a
                // buffer ahead of what is heard, so this lands a moment into
                // the new track rather than exactly on it — a few hundred ms of
                // intro, which the gate would mostly discard anyway.
                tf.monochrome.android.audio.eq.LoudnessNative.reset()
                // A gapless hand-off: the player moved to the item we
                // pre-queued, so it advanced the queue for us. Bring
                // QueueManager into line *without* re-resolving — calling
                // playQueue() here would tear down the very hand-off that just
                // happened and reintroduce the gap.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                    player.currentMediaItemIndex > 0
                ) {
                    queueManager.next()
                    trimPlayedItems()
                    // There is no STATE_READY between gapless items, so the
                    // volume is re-asserted here — it's the only hook the
                    // hand-off gives us.
                    applyVolume()
                    preloadNextTracks()
                }
                // The window advanced, so the memo below is about the track
                // that just played. A repeat-one queue would otherwise keep the
                // same key and never re-evaluate.
                lastGaplessAttempt = null
                syncGaplessNext()

                // Every track change, however it came about — a tap in the
                // app (a playlist change), the player moving on by itself, a
                // repeat — is a play once it is heard. See notePlay.
                notePlay(mediaItem, reason)

                // Whenever the playing track actually changes and auto-shuffle is
                // on, jump the ProjectM visualizer to a new preset right away — so
                // skipping/selecting a song rolls the preset instead of leaving the
                // old one up until the rotation timer fires. (No-op when the engine
                // isn't running, e.g. the visualizer view is closed.) Fires for any
                // transition reason so replacing the queue with a new song counts.
                val newTrackId = mediaItem?.mediaId
                if (newTrackId != null && newTrackId != lastPresetTrackId) {
                    lastPresetTrackId = newTrackId
                    // Only the per-track mode. The timer changes presets on
                    // its own clock and does not want a second source doing it
                    // at track boundaries as well.
                    if (projectMEngineRepository.rotationMode.value ==
                        PresetRotationMode.Track
                    ) {
                        projectMEngineRepository.nextPreset()
                    }
                }
            }
        })

        // Wrap the ExoPlayer so Media3's notification + lock-screen surface
        // working next / previous controls. The wrapper routes those commands
        // through our QueueManager-backed skipToNext / skipToPrevious because
        // we resolve stream URLs one track at a time and ExoPlayer's own
        // playlist is never the source of truth for queue position.
        val forwardingPlayer = QueueForwardingPlayer(
            delegate = player,
            queueManager = queueManager,
            onNext = ::skipToNext,
            onPrev = ::skipToPrevious,
            // While a DAC is claimed the session's volume is the DAC level, so
            // the hardware keys reach it with the app in the background too.
            dacVolume = bypassVolumeController,
            isExclusive = { bypassVolumeController.steersOutput(libusbDriver.isOpen.value) },
        )
        // A hand on the cover's 3D spectrogram scratches this player's song.
        scratchController.attach(player) { bypassVolumeController.steersOutput(libusbDriver.isOpen.value) }
        mediaSession = MediaSession.Builder(this, forwardingPlayer)
            .setSessionActivity(createSessionActivity())
            .setCallback(PlaybackResumptionCallback())
            // Media3's own loader (the same two it uses when none is given),
            // with one in between that answers a subsonic-cover:// reference
            // with the picture: the notification, the lock screen and
            // Bluetooth otherwise got "unknown protocol" and no cover.
            .setBitmapLoader(
                androidx.media3.session.CacheBitmapLoader(
                    SubsonicCoverBitmapLoader(
                        others = androidx.media3.datasource.DataSourceBitmapLoader(this),
                        scope = CoroutineScope(serviceScope.coroutineContext + Dispatchers.IO),
                    ) { ref -> subsonicRepository.coverArtBytes(ref) },
                ),
            )
            .build()
        // The session hears when the DAC is claimed or let go, a stream
        // goes to Android's output despite it, or Trypt Mania plays its own
        // there, and when its level moves, so the system volume panel
        // follows it. On the main thread, where the session listens.
        serviceScope.launch {
            combine(
                libusbDriver.isOpen,
                bypassVolumeController.dacCarriesStream,
                bypassVolumeController.androidStreamAudible,
            ) { open, carries, audible -> open && carries && !audible }
                .distinctUntilChanged()
                .collect { forwardingPlayer.onExclusiveChanged() }
        }
        serviceScope.launch {
            bypassVolumeController.levelDb.collect { forwardingPlayer.onDeviceVolumeChanged() }
        }
        // The DAC has one stream. Trypt Mania taking it (a run's song, a
        // preview) pauses the player, as any other sound taking the output
        // would; nothing resumes it, and its next play takes the stream back
        // (LibusbAudioSink, StreamLease).
        serviceScope.launch {
            libusbDriver.streamHolder.collect { holder ->
                if (holder == tf.monochrome.android.audio.usb.StreamClaimant.GAME && player.playWhenReady) {
                    player.pause()
                }
            }
        }

        // The DAC is being handed to other apps (the Quick Settings tile,
        // UsbExclusiveController.releaseForOtherApps): paused before it
        // closes, so the song does not carry on from the phone's speaker.
        serviceScope.launch {
            usbExclusiveController.pauseForRelease.collect { if (player.playWhenReady) player.pause() }
        }

        // Scrobbles by time heard, checked every couple of seconds: see
        // ScrobbleTracker for why not on the track's end. Only while playing,
        // parked on [playingSignal] otherwise like the position watcher: a
        // paused tick hears nothing, so it can never make a play due, and the
        // pause itself is counted up to its moment by onIsPlayingChanged.
        serviceScope.launch {
            while (true) {
                if (!playingSignal.value) {
                    playingSignal.first { it }
                    continue
                }
                kotlinx.coroutines.delay(2_000)
                tickScrobble()
            }
        }

        // Seamlessly apply playback speed when settings change, or the
        // listening party's or the lyrics editor's while it overrides them.
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                preferences.playbackSpeed,
                preferences.preservePitch,
                speedOverride.value,
            ) { speed, preservePitch, override ->
                override?.let { it.speed to it.keepPitch } ?: (speed to preservePitch)
            }.collect { (speed, preservePitch) ->
                pushPlaybackParameters(speed, preservePitch)
            }
        }

        // Independent transposition. Separate from the speed flow because it is
        // a separate operation on a separate engine, but it feeds the same
        // AutoEQ pre-warp: both scale frequency downstream of the EQ, so the
        // correction has to invert their product.
        serviceScope.launch {
            preferences.pitchSemitones.collect { semitones ->
                lastSemitones = semitones
                stretchProcessor.setSemitones(semitones)
                pushAutoEqWarp()
            }
        }

        // Which algorithm does that transposition. The two have very different
        // latencies -- tens of milliseconds for WSOLA against 350 for the
        // vocoder -- and the AutoEQ pre-warp glide is matched to whichever is
        // running, so the warp is re-pushed on every change.
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                preferences.pitchEngine,
                preferences.pitchQuality,
            ) { engine, quality -> engine to quality }
                .collect { (engine, quality) ->
                    lastPitchEngine = engine
                    lastPitchQuality = quality
                    stretchProcessor.setEngine(engine, quality)
                    pushAutoEqWarp()
                }
        }

        // Multichannel handling: fold 5.1/7.1 down to stereo (default) or,
        // when the user turns the toggle off, pass multichannel PCM through
        // to AudioTrack untouched — where Android's spatializer can take it.
        // The chain runs at that width, up to 16 channels: the mixer as one
        // lane per channel pair, both EQs per channel, speed and
        // transposition per channel. Takes effect on the next pipeline
        // reconfigure (track change / seek), like the other DSP toggles.
        //
        // The Atmos speaker render (Atmos page › Speakers) outputs the layout's
        // channels itself, so while it targets a multichannel layout the fold
        // must stay out of its way; the connected output's channel count feeds
        // the layout auto-detect.
        registerOutputChannelTracking()
        serviceScope.launch {
            combine(
                preferences.multichannelDownmixEnabled,
                preferences.rendererProfile,
                outputChannelCount,
            ) { enabled, profile, channels ->
                enabled && !profile.speakerLayout(channels).isMultichannel
            }.distinctUntilChanged().collect { enabled ->
                downmixProcessor.setEnabled(enabled)
                upmixProcessor.foldEnabled = enabled
            }
        }
        upmixProcessor.afterAtmosRender = { atmosAudioProcessor.rendersConfiguredStream }
        // A Binaural Room on the mixer's master renders a wide stream for
        // headphones itself; the fold after it must not place it again.
        downmixProcessor.mixerRenderedRoom = { mixBusProcessor.roomTookBed }
        upmixProcessor.onNeedsConfigure = { serviceScope.launch { reconfigureAudioChain(stereoToo = true) } }
        // The Atmos stage, the fold and the upmix each decide in configure()
        // whether they are in the chain and how wide their output is, and
        // Media3 configures a chain once a stream: a seek only flushes it.
        // So turning the binaural render on, or changing the speaker layout
        // or the fold, did nothing to the song playing; it took a skip to the
        // next one to hear it. When such a setting changes under a
        // multichannel song, the audio renderer is taken out and put back,
        // which configures the chain again where the song is (a short gap).
        serviceScope.launch {
            combine(
                preferences.multichannelDownmixEnabled,
                preferences.rendererProfile,
                outputChannelCount,
                headphonesConnected,
            ) { fold, profile, channels, headphones ->
                listOf(fold, atmosAudioProcessor.configurationKey(profile, channels, headphones))
            }.distinctUntilChanged().drop(1).collect {
                // After the collectors above have handed the processors the change.
                kotlinx.coroutines.yield()
                reconfigureAudioChain()
            }
        }
        // Preamp + LFE path follow the Atmos page's Downmix settings, so
        // plain multichannel PCM folds the same way the Atmos fallback does.
        serviceScope.launch {
            preferences.rendererProfile.collect { profile ->
                downmixProcessor.setPreampDb(profile.downmixPreampDb)
                downmixProcessor.setLfeLowpass(profile.lfeLowpass)
                // The spatial map's binaural fold uses the Atmos renderer's
                // headphone settings, so the two sound alike.
                downmixProcessor.setHeadphoneRender(
                    profile.binauralStrength,
                    profile.heightVirtualization,
                    profile.bassManagement,
                    profile.crossoverHz,
                )
            }
        }

        // Listen to EQ + tone changes and apply them. Tone shelves are folded into
        // the in-app AutoEQ processor whenever the system-wide effect isn't the one
        // handling this app's audio, so tone works independent of the system-wide
        // toggle (and without double-processing when it IS on). The preamp in
        // front of them sets the tone's level too (AutoPreamp).
        // Gapless playback. The setting was wired to the Settings screen but
        // never read here, so the toggle did nothing at all; this is what makes
        // it live. Flipping it off drops any pre-queued item immediately rather
        // than waiting for the next transition.
        serviceScope.launch {
            preferences.gaplessPlayback.collect { enabled ->
                gaplessEnabled = enabled
                // A blend needs gapless (CrossfadeRamp.blends): one running
                // when it is turned off stops, and its second player with it.
                if (!enabled) crossfade.cancel()
                syncGaplessNext()
            }
        }
        serviceScope.launch {
            preferences.gaplessNoResample.collect { noResample ->
                gaplessNoResample = noResample
                syncGaplessNext()
            }
        }

        // Mirrored here purely to seed a blend's own DSP chain. DspEngineManager
        // pushes both of these into the injected MixBusProcessor singleton, but
        // a chain copy is built outside its reach and would otherwise start at
        // the 1024 default with the mixer on regardless of what the user set.
        serviceScope.launch {
            preferences.replayGainSettings.collect {
                replayGainSettings = it
                applyReplayGain()
            }
        }
        serviceScope.launch { preferences.dspBlockSize.collect { dspBlockSize = it; publishGameSeed() } }
        serviceScope.launch { preferences.dspEnabled.collect { dspEnabled = it; publishGameSeed() } }
        // The rest of what a game chain follows: the Oxford stages and the
        // Crossfeed, set from their screens straight onto the singletons, and
        // the engine's own state. Debounced: a knob being dragged is many
        // changes, and each seed reads the engine's state back.
        serviceScope.launch {
            kotlinx.coroutines.flow.merge(
                inflatorEffect.state.map { },
                compressorEffect.state.map { },
                crossfeedEffect.state.map { },
                dspManager.stateChanges,
            ).debounce(120L).collect { publishGameSeed() }
        }
        serviceScope.launch { preferences.hiResHalOutputEnabled.collect { hiResHalEnabled = it } }

        // "Play alongside other apps" (issue #131). With focus handling off the
        // player never requests audio focus, so there is nothing for a game or
        // a video to take away: both play at once, and Android 12's forced
        // fade-out does not apply either, since it only acts on an app that
        // was granted focus. Applied live — Media3 abandons or requests focus
        // as the flag changes — and the focus-loss retry in
        // onPlayWhenReadyChanged has nothing to react to while it is off.
        serviceScope.launch {
            preferences.ignoreAudioFocus.collect { ignore ->
                player.setAudioAttributes(musicAttributes, /* handleAudioFocus = */ !ignore)
            }
        }

        // Blend length. Any non-zero value takes over from the gapless window,
        // so re-derive that whenever it changes. Exclusive USB DAC turns it to
        // none: a blend running when it is turned on stops, and its second
        // player with it.
        serviceScope.launch {
            blendLengthMs().distinctUntilChanged().collect { ms ->
                crossfadeMs = ms
                if (crossfadeMs == 0L) crossfade.cancel()
                syncGaplessNext()
            }
        }
        startCrossfadeWatcher()
        startPositionPersistWatcher()

        // Re-read the player position on a connection change. The last song event
        // may have happened minutes ago, or before the Discord window was attached.
        serviceScope.launch {
            tf.monochrome.android.data.presence.discordConnectionChanges(
                preferences.discordConnection,
                tf.monochrome.android.data.presence.DiscordSocial.attachment,
            ).collect { enabled ->
                discordPresence.resetConnection()
                if (enabled) queueManager.currentTrack.value?.let { pushDiscordPresence(it) }
            }
        }

        // The Discord card mirrors the queue's current track.
        //
        // It used to be pushed from onMediaItemTransition, which was wrong in a
        // way that only showed up on a device: that handler ignores
        // MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED, and the ordinary way
        // this service starts a track is player.setMediaItem — a playlist
        // change. So the card was set by the first track and then never again,
        // and Discord happily animated its progress bar to the end of a song
        // that had long since finished. Only the gapless hand-off, which
        // pre-queues and transitions with REASON_AUTO, ever got through.
        //
        // currentTrack has no such gaps: every route to a new track moves it —
        // playlist replacement, the gapless hand-off, a crossfade, a skip by
        // hand — and it going null is every route to nothing playing at all.
        // That last part matters as much as the first: Discord holds a presence
        // until the connection that set it closes, so without it the final
        // track of the night sits on the profile for as long as the service
        // lives, which for a foreground media service is hours.
        serviceScope.launch {
            queueManager.currentTrack
                .distinctUntilChanged { a, b -> a?.id == b?.id }
                .collect { track ->
                    if (track == null) discordPresence.clear()
                    else pushDiscordPresence(track)
                }
        }

        // Anything that reorders, extends or truncates the queue — drag to
        // reorder, play-next, clear-upcoming, a shuffle or repeat-mode change —
        // can invalidate what we pre-queued. Re-deriving the window on every
        // queue emission is cheap (it no-ops when already correct) and means no
        // individual mutation has to remember to tell us.
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                queueManager.queue,
                queueManager.repeatMode,
            ) { _, _ -> Unit }.collect { syncGaplessNext() }
        }

        serviceScope.launch {
            // Eight sources exceeds combine's typed overloads (max 5), so this
            // uses the vararg form and casts each slot back out by position.
            kotlinx.coroutines.flow.combine(
                preferences.eqEnabled,
                preferences.eqBandsJson,
                preferences.eqBandsRJson,
                preferences.eqStereoMode,
                preferences.eqPreamp,
                preferences.systemToneControls,
                preferences.systemWideAutoEqEnabled,
                preferences.eqAutoPreamp,
                libusbDriver.isStreaming,
                shizukuPeq.active,
            ) { v ->
                EqApply(
                    enabled = v[0] as Boolean,
                    bandsJson = v[1] as String?,
                    bandsRJson = v[2] as String?,
                    stereo = v[3] as Boolean,
                    preamp = v[4] as Double,
                    tone = v[5] as tf.monochrome.android.domain.model.ToneControls,
                    systemWide = v[6] as Boolean,
                    autoPreamp = v[7] as Boolean,
                    exclusiveDac = v[8] as Boolean,
                    shizukuPeq = v[9] as Boolean,
                )
            }
                // DataStore re-emits its whole Preferences on EVERY write to
                // ANY key, so without this dedup an unrelated setting change
                // re-decodes every band and rebuilds the entire filter chain.
                // Same reasoning as SystemAudioEqController's observer.
                .distinctUntilChanged()
                // Coalesce EQ slider and graph drags. The editors already hold
                // their writes back to the tail of a gesture; this bounds the
                // rebuild rate for every other producer of these keys too.
                .debounce(EQ_APPLY_DEBOUNCE_MS)
                .collectLatest { applyEqSettings(it) }
        }

        // Listen to Parametric EQ changes and apply them
        serviceScope.launch {
            kotlinx.coroutines.flow.combine(
                preferences.paramEqEnabled,
                preferences.paramEqBandsJson,
                preferences.paramEqPreamp
            ) { enabled, bandsJson, preamp ->
                Triple(enabled, bandsJson, preamp)
            }
                .distinctUntilChanged()
                .debounce(EQ_APPLY_DEBOUNCE_MS)
                .collectLatest { (enabled, bandsJson, preamp) ->
                    applyParametricEqSettings(enabled, bandsJson, preamp)
                }
        }

        // Restore DSP mixer state when the native engine becomes ready
        serviceScope.launch {
            var hasRestored = false
            mixBusProcessor.engineReady.collect { ready ->
                if (ready && !hasRestored) {
                    dspManager.restoreState()
                    hasRestored = true
                } else if (ready && hasRestored) {
                    // Re-apply when the engine comes back after a format
                    // change or a pipeline reset. The manager reapplies from its own
                    // live copy — reading the persisted state here rolled any
                    // edit made in the half second before the track change back
                    // to its previous value, and then saved it that way.
                    dspManager.reapplyAfterEngineRecreated()
                }
            }
        }
    }

    /**
     * Feeds the Audio Pipeline panel the two facts only this process can see.
     *
     * `Format` and the decoder's name never leave the player: the UI talks to
     * playback through a `MediaController`, which carries neither. Everything
     * else the panel shows is already a singleton somebody observes — the
     * channel detector, the DSP engine, the USB controller — so this listener
     * is the whole of the new plumbing.
     *
     * The decoder is deliberately forgotten when it is released and the format
     * is not. A decoder is torn down between tracks and built again for the
     * next one, and in that gap the app genuinely does not know what will
     * decode what comes next; leaving the previous name on screen would be a
     * confident answer to a question nobody can answer yet. Media3 reports the
     * new format before the old decoder goes, so the format has no such gap.
     */
    @OptIn(UnstableApi::class)
    private fun audioPipelineAnalytics(): AnalyticsListener = object : AnalyticsListener {
        // The audio really playing out, after a pause, a seek or a new track —
        // for a blend, the moment the incoming track can be heard, which a
        // change of codec, rate or channel count puts well after "playing".
        override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
            audioStarts++
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: androidx.media3.common.Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
        ) {
            audioPipelineMonitor.onStreamFormat(
                tf.monochrome.android.audio.pipeline.DecodedStream(
                    mimeType = format.sampleMimeType,
                    sampleRate = format.sampleRate.takeIf { it != Format.NO_VALUE },
                    channelCount = format.channelCount.takeIf { it != Format.NO_VALUE },
                    // averageBitrate is what a container actually states;
                    // `bitrate` prefers the peak, which reads as an
                    // implausibly high number for a VBR file.
                    bitrate = format.averageBitrate.takeIf { it != Format.NO_VALUE }
                        ?: format.bitrate.takeIf { it != Format.NO_VALUE },
                    pcmBits = pcmBitsOf(format.pcmEncoding),
                    pcmIsFloat = format.pcmEncoding == C.ENCODING_PCM_FLOAT,
                )
            )
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            audioPipelineMonitor.onDecoderInitialized(decoderName)
        }

        override fun onAudioDecoderReleased(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
        ) {
            audioPipelineMonitor.onDecoderReleased()
        }

        override fun onAudioDisabled(
            eventTime: AnalyticsListener.EventTime,
            decoderCounters: androidx.media3.exoplayer.DecoderCounters,
        ) {
            audioPipelineMonitor.onIdle()
        }
    }

    /**
     * PCM depth from a Media3 encoding constant, or null when it says nothing.
     *
     * Null rather than a default of 16: "the decoder did not report a depth"
     * and "the decoder reported 16-bit" are different facts, and the panel
     * prints them differently.
     */
    @OptIn(UnstableApi::class)
    private fun pcmBitsOf(encoding: Int): Int? = when (encoding) {
        C.ENCODING_PCM_8BIT -> 8
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> 32
        C.ENCODING_PCM_FLOAT -> 32
        else -> null
    }

    @OptIn(UnstableApi::class)
    private fun buildRenderersFactory(): DefaultRenderersFactory {
        val audioBus = projectMEngineRepository.audioBus
        // NextRenderersFactory extends DefaultRenderersFactory and appends
        // FFmpeg-based renderers (prebuilt libavcodec + libavformat) after
        // the platform ones. We subclass it so our AudioSink override (with
        // the custom AudioProcessor chain — DSP, EQ, spectrum tap, ProjectM
        // tee) still applies while the FFmpeg renderer handles any format
        // MediaCodec can't (DSD, APE, TAK, WavPack, MPC, TrueHD, DTS, …).
        return object : io.github.anilbeesetti.nextlib.media3ext.ffdecoder.NextRenderersFactory(this@PlaybackService) {
            init {
                setExtensionRendererMode(EXTENSION_RENDERER_MODE_ON)

                // Decode to 32-bit float instead of 16-bit integer.
                //
                // This is what makes bit depths above 16 reachable at all.
                // FfmpegAudioRenderer emits either 16-bit or float and never
                // 24-bit, so without this the PCM reaching LibusbAudioSink is
                // 16-bit whatever the file holds, and a 24/96 FLAC negotiated
                // a 16-bit alt on the DAC. Float carries a 24-bit mantissa, so
                // the sink can now pack genuine 24-bit samples for the USB
                // stream (see LibusbAudioSink.packFloatForUsb).
                //
                // This is the RENDERER's float output, which is all the
                // exclusive path needs: LibusbAudioSink sees the renderer's
                // format before the delegate does. The sink's own float output
                // is a separate flag and must stay off — see buildAudioSink.
                setEnableAudioFloatOutput(true)

                // Hand ALAC to FFmpeg instead of the platform decoder.
                //
                // EXTENSION_RENDERER_MODE_ON puts the FFmpeg renderers *after*
                // the MediaCodec ones, so any format the platform advertises
                // wins. This device advertises c2.qti.alac.{sw,hw}.decoder, so
                // ALAC files went there and came out silent, while Atmos
                // (E-AC-3) played fine precisely because it has no platform
                // decoder here and fell through to FFmpeg.
                //
                // Returning no decoders for audio/alac makes
                // MediaCodecAudioRenderer report the format unsupported, so
                // ExoPlayer moves on to FfmpegAudioRenderer — the same decoder
                // already carrying the Atmos path. The bundled libavcodec does
                // include ALAC, so nothing is lost by skipping the vendor one.
                setMediaCodecSelector { mimeType, secure, tunneling ->
                    if (MimeTypes.AUDIO_ALAC.equals(mimeType, ignoreCase = true)) {
                        emptyList()
                    } else {
                        androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                            .getDecoderInfos(mimeType, secure, tunneling)
                    }
                }
            }

            // Wrap the platform-default MediaCodecAdapter.Factory in
            // ImportanceMediaCodecAdapterFactory so every codec we configure
            // (AAC, Opus, ALAC, Vorbis, FLAC, …) gets KEY_IMPORTANCE = 0 set
            // in its MediaFormat. That marks our codecs as the last to be
            // reclaimed by Android's IResourceManagerService — without it,
            // mid-track and during cross-format transitions logcat shows
            // `E MediaCodec: Released by resource manager` followed by
            // audio dropouts.
            //
            // Cached so successive calls return the same wrapper instance
            // (DefaultRenderersFactory calls getCodecAdapterFactory() per
            // renderer construction).
            private var cachedImportanceFactory:
                androidx.media3.exoplayer.mediacodec.MediaCodecAdapter.Factory? = null

            override fun getCodecAdapterFactory():
                androidx.media3.exoplayer.mediacodec.MediaCodecAdapter.Factory {
                cachedImportanceFactory?.let { return it }
                // SourceDepthMediaCodecAdapterFactory keeps 16-bit sources
                // decoding to 16-bit, for the reason given on the class.
                val wrapped = ImportanceMediaCodecAdapterFactory(
                    SourceDepthMediaCodecAdapterFactory(super.getCodecAdapterFactory())
                )
                cachedImportanceFactory = wrapped
                return wrapped
            }

            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink {
                return try {
                    val defaultSink = DefaultAudioSink.Builder(context)
                        // Puts the Atmos speaker layout's real channel mask on
                        // the track (Media3 derives masks from the count only).
                        .setAudioTrackProvider(
                            tf.monochrome.android.audio.atmos.AtmosAudioTrackProvider {
                                atmosAudioProcessor.layoutForTrack
                            }
                        )
                        // Float output: on, but DefaultAudioSink never gets to
                        // act on it by itself.
                        //
                        // DefaultAudioSink.configure builds its pipeline one of
                        // two ways, and they are not equivalent:
                        //
                        //   if (shouldUseFloatOutput(...)) {
                        //     pipelineProcessors.addAll(toFloatPcmAvailableAudioProcessors)
                        //   } else {
                        //     pipelineProcessors.addAll(toIntPcmAvailableAudioProcessors)
                        //     pipelineProcessors.add(audioProcessorChain.getAudioProcessors())
                        //   }
                        //
                        // The float branch has no custom chain: handed a hi-res
                        // stream directly it would play with the mixer, both
                        // EQs, the spectrum and the projectM feed silently gone.
                        // The int branch has one, but narrows to 16 bits first.
                        //
                        // LibusbAudioSink stands in front and never hands this
                        // sink a hi-res stream it would take down the float
                        // branch unprocessed: it either runs the DSP itself in
                        // float and passes the finished float here (hi-res
                        // output — the reason this is on), or narrows to 16-bit
                        // itself so the int branch and its chain run as before.
                        // 16-bit sources come straight through to the int
                        // branch, unchanged.
                        .setEnableFloatOutput(true)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        // Our own chain rather than setAudioProcessors, which
                        // would wrap these in DefaultAudioProcessorChain and send
                        // every speed change to Sonic. Sonic handles a vinyl-style
                        // change (pitch riding the tempo) with two-point linear
                        // interpolation and no band-limiting; this routes that
                        // case to a windowed-sinc resampler and leaves genuine
                        // time-stretching with Sonic. Same processor order
                        // otherwise.
                        .setAudioProcessorChain(
                            tf.monochrome.android.audio.resample.TryptifyAudioProcessorChain(
                                arrayOf(
                                channelDetectorProcessor, // Passive tap: reports source channel count/layout + per-channel activity
                                bpmTap,                 // Passive tap: the track's own tempo, before the mixer and the speed change
                                dynamicRangeTap,        // Passive tap: the track's dynamic range, for the galaxy; off unless measuring
                                // ReplayGain after the taps (they hear the song as decoded) and before
                                // the mixer, so its dynamics and the EQ preamps see songs at one level.
                                replayGainProcessor,
                                atmosAudioProcessor,    // Atmos: multichannel bed → object render → binaural stereo or speakers; inactive for ≤2ch
                                // The mixer before the fold, so it sees the song's own layout: a
                                // 9.1.6 bed spreads one channel group per bus (nine of them), and
                                // is folded to stereo only after it has been mixed. With the fold
                                // first, every multichannel song reached the mixer as plain stereo.
                                // An Atmos speaker render reaches it as the layout's speakers, so
                                // up to 7.1.4 is mixed per speaker group; 9.1.4 / 9.1.6 travel as a
                                // 24-channel frame, past its 16, and it steps aside for those.
                                // Stereo → 9.1.6 when the mix's Atmos upmix is on, so the mixer gets
                                // nine channel groups to work on; inactive otherwise and for >2ch.
                                upmixProcessor,
                                mixBusProcessor,        // DSP engine (mixer/effects), up to 16 channels
                                downmixProcessor,       // Multichannel→stereo fold-down; inactive (NOT_SET) for mono/stereo
                                autoEqProcessor,        // AutoEQ (independent, always-on when enabled)
                                parametricEqProcessor,  // Parametric EQ (after AutoEQ, stacks on top)
                                spectrumAnalyzerTap,    // Passive FFT tap for the Parametric EQ editor visualizer
                                scratchTape,            // The last seconds heard, for scratching the 3D spectrogram
                                TeeAudioProcessor(
                                    ProjectMAudioTapProcessor(audioBus)
                                )
                                ),
                                variRateProcessor,
                                stretchProcessor,
                            )
                        )
                        .build()
                    // Wrap with LibusbAudioSink: a no-op when the user
                    // hasn't enabled exclusive mode (forwards everything
                    // to defaultSink). When the toggle is on AND
                    // UsbExclusiveController has a libusb device handle
                    // open, configure() spins up the iso pump and
                    // handleBuffer() routes PCM to the DAC directly,
                    // bypassing AudioTrack + the HAL.
                    //
                    // Processors are passed in so the libusb path runs
                    // the SAME DSP / EQ / spectrum / ProjectM-tap chain
                    // DefaultAudioSink would. The processors are
                    // singletons but only one of the two paths
                    // configures + drains them at a time (bypassActive
                    // gates inside LibusbAudioSink), so there's no
                    // contention.
                    // Time-stretching for the two paths that run the DSP in
                    // the sink. DefaultAudioSink's int branch keeps Media3's
                    // Sonic; this one also takes float, so hi-res and USB
                    // streams change speed at their own resolution. One
                    // instance, like the other shared stages: only one of
                    // the two paths runs at a time.
                    val timeStretch = tf.monochrome.android.audio.resample.FloatSonicAudioProcessor()
                    tf.monochrome.android.audio.usb.LibusbAudioSink(
                        delegate = defaultSink,
                        driver = libusbDriver,
                        volumeController = bypassVolumeController,
                        processors = listOf(
                            // First, and only doing anything for 24/32-bit
                            // sources: every stage after it accepts 16-bit or
                            // float and nothing else, so without this a 24-bit
                            // file configured the whole chain out of existence
                            // — mixer, both EQs, spectrum and the visualizer
                            // feed all skipped, with the audio still playing
                            // perfectly because an empty chain passes buffers
                            // through untouched. DefaultAudioSink gets the
                            // equivalent from Media3; this chain is ours to
                            // feed.
                            //
                            // Behind FloatPcmGuard, as the hi-res chain is: a
                            // decoder that declares float and writes 16-bit
                            // sends samples far past full scale, which the DAC
                            // played at full scale whatever its level.
                            tf.monochrome.android.audio.usb.FloatPcmGuard(),
                            tf.monochrome.android.audio.usb.ToFloatPcmAudioProcessor(),
                            channelDetectorProcessor,
                            bpmTap,
                            dynamicRangeTap,
                            replayGainProcessor,
                            atmosAudioProcessor,
                            upmixProcessor,
                            // Mixer before the fold, as in the chain above.
                            mixBusProcessor,
                            downmixProcessor,
                            autoEqProcessor,
                            parametricEqProcessor,
                            spectrumAnalyzerTap,
                            scratchTape,
                            // Transport stages last, and in the same order as
                            // TryptifyAudioProcessorChain builds them
                            // (resampler then transposer), so the two compose
                            // identically on both paths and the AutoEQ
                            // pre-warp — which runs upstream of both — still
                            // inverts their product.
                            //
                            // Varispeed: pitch riding the tempo, the way a
                            // record does. The ratio cannot arrive the usual
                            // way here — DefaultAudioSink only runs its
                            // chain's applyPlaybackParameters from its own
                            // processing path, and in bypass it never
                            // processes a buffer, so this would sit at unity
                            // forever. LibusbAudioSink pushes the ratio itself
                            // from setPlaybackParameters instead.
                            variRateProcessor,
                            // Transposition. Without it the semitone buttons
                            // set a field nothing on the exclusive path was
                            // reading: pitch silently did nothing over USB and
                            // only the pre-warp moved. Needs no sample-rate
                            // change — configure() returns the input format
                            // untouched, so the DAC keeps the rate it
                            // negotiated — and at zero semitones queueInput
                            // passes the block straight through, so
                            // bit-perfect output survives.
                            stretchProcessor,
                            // Speed with pitch preserved. Without it that mode
                            // did nothing over USB. Not in the chain until a
                            // speed is used, and exact at 1.00x after that,
                            // so bit-perfect output survives here too.
                            timeStretch,
                            // ProjectM tap intentionally omitted from
                            // the bypass chain — the inline pump runs
                            // on the renderer thread and the visualizer
                            // bus sometimes blocks on its consumer.
                            // Spectrum tap is light-weight and fine.
                        ),
                        resampler = variRateProcessor,
                        timeStretch = timeStretch,
                        // A crossfade's tail mixes in here while the DAC is
                        // ours (see CrossfadeController / MixFeedAudioSink).
                        crossfadeMix = usbCrossfadeMix,
                        // The hi-res HAL path: the same DSP, run here in float
                        // and handed to defaultSink finished (see the note on
                        // setEnableFloatOutput). Speed included, with the
                        // transport stages last in the int branch's order, so
                        // a speed change never moves the stream off this path.
                        // With the projectM tap, which the normal HAL path
                        // has and this one must not lose.
                        halProcessors = listOf(
                            tf.monochrome.android.audio.usb.ToFloatPcmAudioProcessor(),
                            channelDetectorProcessor,
                            bpmTap,
                            dynamicRangeTap,
                            replayGainProcessor,
                            atmosAudioProcessor,
                            upmixProcessor,
                            // Mixer before the fold, as in the chain above.
                            mixBusProcessor,
                            downmixProcessor,
                            autoEqProcessor,
                            parametricEqProcessor,
                            spectrumAnalyzerTap,
                            scratchTape,
                            TeeAudioProcessor(ProjectMAudioTapProcessor(audioBus)),
                            variRateProcessor,
                            stretchProcessor,
                            timeStretch,
                        ),
                        hiResHalEnabled = { hiResHalEnabled },
                        scratchTape = scratchTape,
                    )
                } catch (error: Exception) {
                    projectMEngineRepository.reportAudioTapFailure(
                        "projectM audio tap unavailable: ${error.message ?: "unknown error"}"
                    )
                    val fallback = checkNotNull(
                        super.buildAudioSink(
                            context,
                            // False for the same reason as above: float output
                            // drops the sink's processor chain, which on this
                            // path is the default one carrying Sonic.
                            false,
                            enableAudioTrackPlaybackParams
                        )
                    )
                    tf.monochrome.android.audio.usb.LibusbAudioSink(
                        delegate = fallback,
                        driver = libusbDriver,
                        volumeController = bypassVolumeController,
                        // Nothing else runs here, but a float stream that is
                        // really 16-bit must still not reach the DAC as static.
                        processors = listOf(tf.monochrome.android.audio.usb.FloatPcmGuard()),
                    )
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        // A normal way to end a session, and for a paused one the last moment
        // we get.
        if (player != null && player.mediaItemCount > 0) {
            playbackState.savePosition(player.currentPosition, player.duration, flush = true)
        }
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    /**
     * Tell Discord what's playing, if the listener asked for that.
     *
     * The play head is only believed when the player is actually holding this
     * track. The queue moves to the next song before the player is loaded with
     * it, so asking then would hand Discord the *previous* track's position —
     * and since the card's progress bar is drawn from a start timestamp, that
     * is not a small error but a bar that opens part-filled and finishes early.
     * Mismatched means the track is starting, which means zero; STATE_READY
     * pushes again once the player agrees.
     *
     * The manager is a no-op when the feature is off, which is the normal case,
     * so this stays a cheap call on a hot path.
     */
    private fun pushDiscordPresence(track: tf.monochrome.android.domain.model.Track) {
        val player = mediaSession?.player ?: return
        val loaded = player.currentMediaItem?.mediaId == track.id.toString()
        val unified = unifiedTrackRegistry[track.id]
        // The link a share would send, made here with no network call: the
        // card's button opens the song in Tryptify, or on tryptify.com.
        val songUrl = runCatching {
            shareLinks.linkFor(track, unified?.source, unified?.pageUrl)
                ?.let { tf.monochrome.android.share.SharedLink.url(it) }
        }.onFailure { android.util.Log.w("PlaybackService", "presence song link", it) }.getOrNull()
        discordPresence.update(
            tf.monochrome.android.data.presence.DiscordPresence.NowPlaying(
                title = track.title,
                artist = track.artist?.name,
                album = track.album?.title,
                artworkAsset = track.album?.cover?.let {
                    tf.monochrome.android.domain.model.buildCoverUrl(it, 640)
                },
                // The badge's rhythm and colour are resolved in the manager,
                // which already runs off the main thread and holds the graph
                // and the palette cache — this only hands it the two inputs.
                genreId = unified?.genreId,
                // The SAME size the rest of the app asks for, deliberately.
                // DynamicColorExtractor caches by URL and Coil caches by URL, so
                // a different size here is a different key in both: it made
                // every track fetch a second copy of its own cover and run a
                // second software decode and Palette pass, duplicating work the
                // player had already done a moment earlier.
                artworkUrl = track.album?.cover?.let {
                    tf.monochrome.android.domain.model.buildCoverUrl(it, 640)
                },
                songUrl = songUrl,
                positionMs = if (loaded) player.currentPosition.coerceAtLeast(0L) else 0L,
                // The player's duration is unset until the track is prepared;
                // the catalogue's is in seconds and always there.
                durationMs = (player.duration.takeIf { loaded && it > 0 })
                    ?: (track.duration * 1000L),
                // A track the player hasn't reached yet is starting, not paused
                // — reading isPlaying here would badge every new song "Paused".
                paused = loaded && !player.isPlaying,
            ),
        )
    }

    @OptIn(UnstableApi::class)
    // Largest channel count an attached HDMI / USB output reports (null: none,
    // or it lists no counts), for the Atmos speaker layout auto-detect.
    private val outputChannelCount = kotlinx.coroutines.flow.MutableStateFlow<Int?>(null)
    private val headphonesConnected = kotlinx.coroutines.flow.MutableStateFlow(false)
    private var outputDeviceCallback: android.media.AudioDeviceCallback? = null

    private fun registerOutputChannelTracking() {
        val audioManager = getSystemService(android.media.AudioManager::class.java) ?: return
        fun refresh() {
            val outputs = audioManager.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
            // A DAC held in exclusive mode counts by its own formats: Android
            // stops listing it while the app drives it (its driver is taken
            // off the device), and a 7.1 stream would be folded to stereo
            // the moment it started.
            val exclusive = libusbDriver.channelCounts.value.maxOrNull()
            val channels = (
                outputs.filter { it.type in EXTERNAL_OUTPUT_TYPES }.mapNotNull { it.channelCounts.maxOrNull() } +
                    listOfNotNull(exclusive)
                ).maxOrNull()
            outputChannelCount.value = channels
            atmosAudioProcessor.deviceChannelCount = channels
            // Headphones, for the binaural render's automatic setting: a
            // wired or Bluetooth pair, or a USB output of two channels (a
            // DAC; a wider one is a speaker interface).
            val headphones = outputs.any {
                it.type in HEADPHONE_TYPES ||
                    (it.type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE && (it.channelCounts.maxOrNull() ?: 2) <= 2)
            } || (exclusive != null && exclusive <= 2)
            if (headphonesConnected.value != headphones || !outputsLogged) {
                outputsLogged = true
                android.util.Log.i(
                    tf.monochrome.android.audio.atmos.AtmosAudioProcessor.TAG,
                    "outputs: " + outputs
                        .joinToString { "type${it.type}/${it.channelCounts.maxOrNull() ?: 0}ch" } +
                        " -> headphones=$headphones",
                )
            }
            headphonesConnected.value = headphones
            atmosAudioProcessor.headphones = headphones
        }
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(added: Array<out android.media.AudioDeviceInfo>?) = refresh()
            override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) = refresh()
        }
        outputDeviceCallback = callback
        // Called back on the main looper; fires once immediately with the current set.
        audioManager.registerAudioDeviceCallback(callback, android.os.Handler(android.os.Looper.getMainLooper()))
        refresh()
        // And again when the exclusive DAC is opened or let go.
        serviceScope.launch { libusbDriver.channelCounts.collect { refresh() } }
    }

    override fun onDestroy() {
        outputDeviceCallback?.let {
            getSystemService(android.media.AudioManager::class.java)?.unregisterAudioDeviceCallback(it)
        }
        outputDeviceCallback = null
        // Discord holds a presence until the connection that set it closes, so
        // leaving without this parks the last track on the profile for good.
        // shutdown(), not clear(): the service is going away now, so there is
        // nothing for the between-tracks grace period to wait for.
        discordPresence.shutdown()
        // Before the player is released and stops answering. Lands on the
        // repository's own scope, so cancelling serviceScope doesn't take it.
        mediaSession?.player?.let {
            if (it.mediaItemCount > 0) {
                playbackState.savePosition(it.currentPosition, it.duration, flush = true)
            }
        }
        if (::player.isInitialized) endPlay()
        crossfade.release()
        playbackSignals.detach()
        tf.monochrome.android.widget.SpeedWidgetPlayback.detach()
        // While the engine still answers: a change no game player has asked
        // for yet is read now, and the singleton lets go of this service.
        if (::gameAudio.isInitialized) gameAudio.retireSeed()
        if (::player.isInitialized) scratchController.detach(player)
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        bpmTap.soundWindow = null
        serviceScope.cancel()
        super.onDestroy()
    }

    fun playTrack(track: tf.monochrome.android.domain.model.Track) {
        serviceScope.launch {
            try {
                val (mediaItem, trackStream) = streamResolver.resolveMediaItem(track)

                if (mediaItem == null) {
                    // Stream URL couldn't be resolved (offline / API error /
                    // blank URL). Skipping is preferable to feeding ExoPlayer
                    // a MediaItem with no localConfiguration — that path NPEs
                    // inside DefaultMediaSourceFactory.
                    onTrackEnded()
                    return@launch
                }

                player.setMediaItem(mediaItem)
                player.prepare()
                startPlayback()
                // Recorded by the track change this causes (notePlay).
            } catch (e: Exception) {
                // Skip to next on error
                onTrackEnded()
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun playQueue() {
        val currentTrack = queueManager.currentTrack.value ?: return
        // Unified tracks (local files, encrypted collections) go through a
        // different resolver — they aren't HiFi API streams and the legacy
        // resolver can't handle them. Consult the shared registry first so
        // notification / lock-screen next / previous taps route correctly
        // for mixed queues.
        val unifiedTrack = unifiedTrackRegistry[currentTrack.id]
        // A track end or a skip from the notification waits for a YouTube or
        // SoundCloud song to be made ready just as a tap does, and the play
        // button's spinner says so (PreparingPlay).
        val turn = preparingPlay.begin(
            prepares = unifiedTrack?.source is tf.monochrome.android.domain.model.PlaybackSource.Scxyt,
        )
        serviceScope.launch {
            try {
                if (unifiedTrack != null) {
                    val resolved = streamResolver.resolveUnifiedTrack(unifiedTrack)
                    // A newer play started while this one was made ready, and
                    // the player is that one's now: a fetch that ends late
                    // must not play over it, nor skip it by failing.
                    if (!preparingPlay.isLatest(turn)) return@launch
                    if (!resolved.isPlayable) {
                        onTrackEnded()
                        return@launch
                    }
                    player.setMediaItem(resolved.mediaItem)
                    player.prepare()
                    startPlayback()
                    // Recorded by the track change this causes (notePlay).

                    // Warmed as the catalogue path below is. Without it a
                    // track end, a blend or a notification skip left the next
                    // song cold, which for a YouTube song is a whole fetch.
                    preloadNextTracks()
                    return@launch
                }

                val (mediaItem, trackStream) = streamResolver.resolveMediaItem(currentTrack)
                if (!preparingPlay.isLatest(turn)) return@launch

                if (mediaItem == null) {
                    onTrackEnded()
                    return@launch
                }

                val streamUrl = trackStream?.streamUrl
                if (streamUrl != null && streamUrl.isNotBlank()) {
                    // A TrypT HiFi Atmos file (/api/tidal/atmos-file) needs its server's password.
                    val dataSourceFactory = DefaultDataSource.Factory(
                        this@PlaybackService,
                        androidx.media3.datasource.ResolvingDataSource.Factory(
                            androidx.media3.datasource.DefaultHttpDataSource.Factory(),
                        ) { spec -> serverAccess.withPassword(spec) },
                    )

                    val source = if (trackStream.isDash) {
                        // The MPD XML inline as a data: URI, or an .mpd link
                        // as it is: encoded, the link's own text would be read
                        // as the manifest (see dashManifestUri).
                        DashMediaSource.Factory(dataSourceFactory)
                            .createMediaSource(MediaItem.fromUri(dashManifestUri(streamUrl).toUri()))
                    } else {
                        ProgressiveMediaSource.Factory(dataSourceFactory, tf.monochrome.android.audio.wav.TryptifyExtractors.factory)
                            .createMediaSource(mediaItem)
                    }

                    // These sources are built directly and so bypass the player's
                    // MediaSource.Factory — wrap them with the Atmos tap too, or
                    // streamed E-AC-3 would lose its JOC/OAMD side-data.
                    player.setMediaSource(atmosTapFactory.wrap(source))
                } else {
                    player.setMediaItem(mediaItem)
                }

                player.prepare()
                startPlayback()
                // Recorded by the track change this causes (notePlay).

                // Preload next tracks
                preloadNextTracks()
                // setMediaItem/setMediaSource above replaced the whole playlist,
                // so any previously pre-queued item is already gone; rebuild the
                // window for the track we just started.
                syncGaplessNext()
            } catch (e: Exception) {
                if (preparingPlay.isLatest(turn)) onTrackEnded()
            }
            // On completion rather than in a finally: a play cancelled before
            // it started (the service going) runs no finally.
        }.invokeOnCompletion { preparingPlay.end(turn) }
    }

    @OptIn(UnstableApi::class)
    fun skipToNext() {
        crossfade.cancel()
        // An explicit skip takes the normal resolve path rather than the
        // pre-queued item: playQueue() replaces the playlist outright, which
        // also discards the window. Dropping it up front keeps the player from
        // briefly auto-advancing into it if the track ends mid-skip.
        dropGaplessNext()
        val nextTrack = queueManager.next()
        if (nextTrack != null) {
            playQueue()
        } else {
            // The last song: on into the next list, if one is coming.
            serviceScope.launch {
                when (listContinuation.next()) {
                    ListContinuation.Outcome.MOVED -> playQueue()
                    ListContinuation.Outcome.NOTHING -> player.stop()
                    ListContinuation.Outcome.OVERTAKEN -> Unit
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    fun skipToPrevious() {
        val at = "at ${player.currentPosition} ms, song ${queueManager.currentQueueIndex + 1} of ${queueManager.currentQueue.size}"
        // If more than 3 seconds in, restart current track
        if (player.currentPosition > 3000) {
            android.util.Log.i("PlaybackService", "previous: restart ($at, past 3 s)")
            player.seekTo(0)
            return
        }
        crossfade.cancel()
        dropGaplessNext()
        if (queueManager.currentQueueIndex == 0) {
            // The first song: back to the last song of the list before, if
            // there is one; otherwise it restarts, as it always has.
            serviceScope.launch {
                val outcome = listContinuation.stepBack()
                android.util.Log.i("PlaybackService", "previous: first song ($at), list before: $outcome")
                when (outcome) {
                    ListContinuation.Outcome.MOVED -> playQueue()
                    ListContinuation.Outcome.NOTHING -> if (queueManager.previous() != null) playQueue()
                    ListContinuation.Outcome.OVERTAKEN -> Unit
                }
            }
            return
        }
        android.util.Log.i("PlaybackService", "previous: back one ($at)")
        val prevTrack = queueManager.previous()
        if (prevTrack != null) {
            playQueue()
        }
    }

    fun seekTo(positionMs: Long) {
        player.seekTo(positionMs)
    }

    fun togglePlayPause() {
        if (player.isPlaying) {
            player.pause()
        } else {
            startPlayback()
        }
    }

    private fun onTrackEnded() {
        val nextTrack = queueManager.next()
        if (nextTrack != null) {
            playQueue()
        } else {
            // Normally the next list is in the queue by now; a short last
            // song can end before it has loaded.
            serviceScope.launch {
                if (listContinuation.next() == ListContinuation.Outcome.MOVED) playQueue()
            }
        }
    }

    fun setPlaybackSpeed(speed: Float, preservePitch: Boolean) {
        pushPlaybackParameters(speed, preservePitch)
    }

    private fun applyPlaybackSpeed() {
        serviceScope.launch {
            val override = speedOverride.value.value
            pushPlaybackParameters(
                override?.speed ?: preferences.playbackSpeed.first(),
                override?.keepPitch ?: preferences.preservePitch.first(),
            )
        }
    }

    /**
     * The single place speed/pitch reaches the player.
     *
     * Media3 runs its pitch shift (SonicAudioProcessor) at the *end* of the
     * sink's processor chain, downstream of our EQ — so a pitch that rides the
     * tempo scales the AutoEQ correction along with the music, sliding every
     * band off the headphone resonance it was measured against. AutoEqProcessor
     * pre-warps its bands by the inverse to cancel that, which only works if it
     * is told the same ratio the player got. Centralised here so a new caller
     * can't set one without the other.
     */
    private fun pushPlaybackParameters(speed: Float, preservePitch: Boolean) {
        val pitch = if (preservePitch) 1.0f else speed
        player.playbackParameters = PlaybackParameters(speed, pitch)
        lastPitchRatio = pitch
        pushAutoEqWarp()
    }

    /**
     * Tells AutoEQ how much frequency scaling happens after it, and how long to
     * take moving there.
     *
     * The two pitch stages compound: a vinyl-style speed change resamples, an
     * independent transposition runs the phase vocoder, and both sit downstream
     * of the EQ, so what the correction has to invert is their product.
     *
     * The transition window is the vocoder's own latency. The pre-warp is
     * applied upstream of it, so an instant re-warp would land at the output
     * about 350 ms before the pitch change it compensates for — audibly
     * correcting for a pitch that has not arrived. Spreading it over the same
     * window keeps them in step. With only the resampler engaged the latency is
     * a few dozen samples, so the default feel-based window is used instead.
     */
    @OptIn(UnstableApi::class)
    private fun pushAutoEqWarp() {
        val total = lastPitchRatio * 2f.pow(lastSemitones / 12f)
        val sampleRate = runCatching { player.audioFormat?.sampleRate ?: 0 }.getOrDefault(0)
        val latencyFrames = stretchProcessor.latencyFrames()
        val latencyMs =
            if (sampleRate > 0 && latencyFrames > 0) {
                (latencyFrames * 1000L / sampleRate).toInt()
            } else {
                0
            }
        if (latencyMs > 0) {
            autoEqProcessor.setPitchRatio(total, glideMillis = latencyMs)
        } else {
            autoEqProcessor.setPitchRatio(total)
        }
    }

    /** Mirrors what [pushPlaybackParameters] last sent, for seeding blend copies. */
    @Volatile private var lastPitchRatio = 1.0f

    /** Mirrors the independent transposition, for the same reason. */
    @Volatile private var lastSemitones = 0f

    /** And which engine runs it, so a blend's tail transposes the same way. */
    @Volatile private var lastPitchEngine: tf.monochrome.android.audio.stretch.PitchEngine? = null
    @Volatile private var lastPitchQuality: tf.monochrome.android.audio.stretch.PitchQuality? = null

    // Volume has two independent inputs — the user slider and the crossfade
    // ramp — and both would otherwise want to own player.volume outright.
    // They're kept apart here: [baseVolume] is the level the track should play
    // at, [crossfadeGain] is where the blend has got to, and only [pushVolume]
    // multiplies them onto the player. Without this, a STATE_READY landing in
    // the middle of a blend reset the ramp to full and the incoming track
    // slammed in at once.
    @Volatile private var baseVolume = 1f
    @Volatile private var crossfadeGain = 1f

    private fun pushVolume() {
        val effective = baseVolume * crossfadeGain
        player.volume = effective
        // Mirror to the libusb bypass path. Player.volume runs
        // inside DefaultAudioSink which we skip when bypass is
        // hot, so without this line the volume slider and the blend
        // ramp only apply on the AudioFlinger fallback.
        bypassVolumeController.setVolume(effective)
    }

    // Whether the stale-volume repair has run in this service (see
    // PreferencesManager.resetLegacyBypassVolumeOnce): before the first read,
    // so the first track does not play at the stale level.
    @Volatile private var legacyVolumeChecked = false

    @Volatile private var replayGainSettings = tf.monochrome.android.audio.replaygain.ReplayGainSettings()

    /**
     * Sets ReplayGain's stage to [mediaItem]'s gain (see ReplayGain): on every
     * change of track and of the setting. Its tags are the playing
     * UnifiedTrack's: a library file's, an opened file's or a collection's.
     * Any other song (a stream, an untagged file) has none, and is measured
     * as it plays instead (ReplayGainProcessor.follow). An album, for the
     * Smart mode, is the song between songs of its own album in the queue.
     *
     * On a gapless hand-off the stage has already run ahead into the next
     * track, so its gain glides in a moment into it; a skip or a seek starts
     * the new stream at its gain.
     */
    private fun applyReplayGain(mediaItem: MediaItem? = player.currentMediaItem) {
        val settings = replayGainSettings
        if (settings.mode == tf.monochrome.android.audio.replaygain.ReplayGainMode.OFF || mediaItem == null) {
            replayGainProcessor.setGain(1f)
            replayGainNow.set(null)
            return
        }
        val queue = queueManager.currentQueue
        val track = PlayRecording.trackFor(
            mediaId = mediaItem.mediaId,
            current = queueManager.currentTrack.value,
            queue = queue,
            unifiedIdOf = { unifiedTrackRegistry[it]?.id },
        )
        val index = track?.let { t -> queue.indexOfFirst { it.id == t.id } } ?: -1
        val inAlbum = index >= 0 && tf.monochrome.android.audio.replaygain.ReplayGain.playingAnAlbum(
            previousAlbumId = queue.getOrNull(index - 1)?.album?.id,
            albumId = queue[index].album?.id,
            nextAlbumId = queue.getOrNull(index + 1)?.album?.id,
        )
        val tags = tf.monochrome.android.audio.replaygain.ReplayGain.of(track?.let { unifiedTrackRegistry[it.id] })
        if (tags.isEmpty) {
            // No tags (a stream, an untagged file): measured as it plays, and
            // turned down to the target as the reading builds.
            replayGainProcessor.follow(settings.targetLufs, key = mediaItem.mediaId)
            replayGainNow.set(tf.monochrome.android.audio.replaygain.ReplayGainNow.Reading(tagged = false, gainDb = 0f))
            return
        }
        val linear = tf.monochrome.android.audio.replaygain.ReplayGain.linear(tags, settings, inAlbum)
        replayGainProcessor.setGain(linear)
        replayGainNow.set(
            tf.monochrome.android.audio.replaygain.ReplayGainNow.Reading(
                tagged = true,
                gainDb = 20f * kotlin.math.log10(linear),
            ),
        )
    }

    private fun applyVolume() {
        serviceScope.launch {
            if (!legacyVolumeChecked) {
                preferences.resetLegacyBypassVolumeOnce()
                legacyVolumeChecked = true
            }
            baseVolume = preferences.volume.first().toFloat()
            pushVolume()
        }
    }

    // --- Blending between tracks ------------------------------------------
    //
    // One slider governs the whole transition: at 0s tracks butt up against
    // each other with no gap (the pre-queued window below), and any value above
    // that overlaps them instead. The two are mutually exclusive by
    // construction — an overlap needs the next track started *early*, which is
    // the opposite of handing it to the player to follow on seamlessly — so a
    // non-zero blend switches the gapless window off.
    //
    // [crossfadeMs] is the blend that applies, not the slider: none while the
    // exclusive USB DAC is on (CrossfadeRamp.blendMs). Everything here reads
    // it, so the gapless window carries the songs then rather than leave a gap.

    @Volatile private var crossfadeMs = 0L

    /** The blend length that applies, in ms, as the settings change. */
    private fun blendLengthMs(): Flow<Long> =
        combine(preferences.crossfadeDuration, preferences.usbExclusiveBitPerfectEnabled) { seconds, exclusiveUsb ->
            CrossfadeRamp.blendMs(seconds.coerceAtLeast(0) * 1_000L, exclusiveUsb)
        }

    /** Where a blend's tail joins the exclusive USB stream. */
    @OptIn(UnstableApi::class)
    private val usbCrossfadeMix = tf.monochrome.android.audio.usb.UsbCrossfadeMix()

    /**
     * Mirrors [player]'s playing state as something suspendable. Player.Listener
     * is a callback, and the blend watcher needs to *wait* for playback rather
     * than poll for it.
     */
    private val playingSignal = kotlinx.coroutines.flow.MutableStateFlow(false)

    // Live copies of the two DSP settings a blend's chain has to be told about;
    // defaults match PreferencesManager's until the collectors above land.
    @Volatile private var dspBlockSize = 1024
    @Volatile private var dspEnabled = false
    // Read by LibusbAudioSink on the playback thread at configure time.
    @Volatile private var hiResHalEnabled = true

    // What the player is: music. Given again whenever the audio-focus
    // preference changes, since Media3 takes the two together.
    private val musicAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()

    // Type left inferred, like atmosTapFactory above: spelling CrossfadeController
    // out here is itself an opt-in usage that an @OptIn on the property doesn't
    // cover, so lint flags the declaration even when every call site is clean.
    private val crossfade by lazy { buildCrossfadeController() }

    /**
     * The settings last pushed to the live chain, kept so a blend's copy can be
     * seeded with exactly what is playing rather than re-deriving it from
     * preferences and risking the two drifting apart.
     */
    private data class AppliedEq(
        val bandsL: List<EqBand>,
        val bandsR: List<EqBand>,
        val preamp: Float,
        val enabled: Boolean,
    ) {
        companion object {
            val NONE = AppliedEq(emptyList(), emptyList(), 0f, false)
        }
    }

    /** Shared by both EQ appliers; these were built fresh on every apply. */
    private val eqJson = Json { ignoreUnknownKeys = true }

    @Volatile private var lastAutoEq = AppliedEq.NONE
    @Volatile private var lastParametricEq = AppliedEq.NONE

    /**
     * A second processing chain for a blend's outgoing tail, carrying the same
     * DSP graph and EQ curves as the track that is already playing. Released
     * with the blend, which destroys its native engine — see [DspChain].
     */
    /**
     * The chain's settings as they stand, for a copy to follow (the blend's
     * tail once, the game's players as they change). Reads the engine's
     * state back, so not for every frame.
     */
    @OptIn(UnstableApi::class)
    private fun currentDspSeed(): tf.monochrome.android.audio.dsp.DspSeed {
        val autoEq = lastAutoEq
        val paramEq = lastParametricEq
        return tf.monochrome.android.audio.dsp.DspSeed(
            // Without the upmix switch: a copy runs its own chain, which
            // has no upmix stage, and the engine needs only the buses.
            dspStateJson = runCatching {
                // Without the knob links too: they are handed over apart from
                // the state, and a copy plays at the knobs' own values.
                tf.monochrome.android.audio.dsp.model.KnobLinkCodec.strip(
                    tf.monochrome.android.audio.dsp.model.MixUpmix.strip(dspManager.getStateJson()),
                )
            }.getOrNull(),
            autoEqBandsL = autoEq.bandsL,
            autoEqBandsR = autoEq.bandsR,
            autoEqPreamp = autoEq.preamp,
            autoEqEnabled = autoEq.enabled,
            parametricBands = paramEq.bandsL,
            parametricPreamp = paramEq.preamp,
            parametricEnabled = paramEq.enabled,
            // Straight off the live singletons — whatever is playing right now.
            inflator = inflatorEffect.state.value,
            compressor = compressorEffect.state.value,
            crossfeed = crossfeedEffect.state.value,
            crossfeedRoomHrtf = crossfeedEffect.roomHrtf,
            blockSize = dspBlockSize,
            dspEnabled = dspEnabled,
        )
    }

    /**
     * Hands the settings as they stand to Trypt Mania's chains; called wherever
     * one lands on the singletons. Read only while a game player is alive
     * (or when the next one comes), not on every knob turn for nobody.
     */
    @OptIn(UnstableApi::class)
    private fun publishGameSeed() {
        if (!::gameAudio.isInitialized) return
        gameAudio.publishSeed(::currentDspSeed)
    }

    @OptIn(UnstableApi::class)
    private fun buildSeededDspChain(): tf.monochrome.android.audio.dsp.DspChain {
        val chain = tf.monochrome.android.audio.dsp.DspChain.createCopy(spatialPlacement)
        // Built while the outgoing track still plays on the main chain (see
        // CrossfadeController.start), so this is that track's gain, and its
        // tail keeps it while the main chain moves to the next track's.
        // The level it is at, which for a measured song is not the gain set.
        // And the tail starts there: started by the mode, a raised song would
        // drop to unity and glide back up just as the blend begins.
        val level = replayGainProcessor.appliedGain
        chain.replayGain.setGain(level)
        chain.replayGain.seedLevel(level)
        chain.seed(currentDspSeed(), lastPitchRatio * 2f.pow(lastSemitones / 12f))
        // The copy's native engine only exists once ExoPlayer configures it
        // with a format, which is after the blend has started.
        chain.observeEngine(serviceScope)
        return chain
    }

    @OptIn(UnstableApi::class)
    private fun buildCrossfadeController(): CrossfadeController =
        CrossfadeController(
            context = this,
            scope = serviceScope,
            dataSourceFactory = buildDataSourceFactory(),
            dspChainFactory = ::buildSeededDspChain,
            // While the DAC is exclusively ours, the tail is mixed into the
            // main stream instead of playing through Android.
            usbMix = {
                usbCrossfadeMix.takeIf {
                    libusbDriver.isStreaming.value &&
                        libusbDriver.holdsStream(tf.monochrome.android.audio.usb.StreamClaimant.PLAYER)
                }
            },
        ) { gain ->
            crossfadeGain = gain
            pushVolume()
        }

    /**
     * Whether a blend can run right now. Never with the exclusive USB DAC
     * switched on ([crossfadeMs] is none then). Should the DAC still be
     * streaming when one starts, the tail is mixed into the main stream before
     * it reaches the DAC (UsbCrossfadeMix), so there is still one stream and
     * one owner.
     */
    @OptIn(UnstableApi::class)
    private fun canCrossfade(): Boolean = CrossfadeRamp.blends(gaplessEnabled, crossfadeMs)


    /** Counts [AnalyticsListener.onAudioPositionAdvancing] on the main player. */
    @Volatile private var audioStarts = 0L

    /**
     * Whether this play-through of the track may still blend. Cleared when a
     * blend starts — so one abandoned for a slow tail is not retried every
     * poll — and set again by a new track or a seek.
     */
    @Volatile private var crossfadeArmed = true

    /**
     * Blends the current track into the next one.
     *
     * The tail is prepared while the main player is still playing the track,
     * and the main player only moves on once the tail is audibly carrying it
     * ([CrossfadeController.start]) — so the outgoing song never drops out at
     * the start of a blend, however long the tail took to open and seek. It
     * plays at the main player's speed, pitch and transposition, and the
     * blend is timed in heard time, so it lasts as long as the setting at any
     * speed.
     */
    @OptIn(UnstableApi::class)
    private fun beginCrossfade(fadeFromMs: Long) {
        val item = player.currentMediaItem ?: return
        val params = player.playbackParameters
        crossfadeArmed = false
        crossfade.start(
            item = item,
            fadeFromMs = fadeFromMs,
            trackDurationMs = player.duration,
            crossfadeMs = crossfadeMs,
            tailVolume = baseVolume,
            playback = CrossfadeController.Playback(
                speed = params.speed,
                pitch = params.pitch,
                semitones = lastSemitones,
                engine = lastPitchEngine,
                quality = lastPitchQuality,
            ),
            mainPositionMs = { player.currentPosition },
            onHandOff = {
                // The outgoing track's last seconds heard count before the
                // incoming one starts its own play (see ScrobbleTracker).
                tickScrobble()
                incomingStartsAfter = audioStarts
                // Start the incoming track silent; the ramp brings it up.
                crossfadeGain = 0f
                pushVolume()
                onTrackEnded()
            },
            // Until the next track's audio is genuinely leaving the device,
            // there is nothing to fade in, and the blend waits.
            incomingSounding = { audioStarts > incomingStartsAfter },
        )
        // If the tail could not be built, the track just ends the ordinary way.
    }

    /** [audioStarts] at the hand-off; the incoming track sounds once it moves past. */
    @Volatile private var incomingStartsAfter = Long.MAX_VALUE

    /**
     * Writes the play head down periodically, so a session that ends without
     * warning still comes back to roughly the right second. The event hooks
     * cover every ending we are told about; they do not cover being killed
     * under memory pressure while playing, which is how a long session usually
     * ends.
     *
     * Parks on [playingSignal] like the blend watcher below — a free-running
     * loop would repeat that watcher's old mistake (see its ~345,000 wakes a
     * day), and worse here, since each wake touches the disk.
     */
    private fun startPositionPersistWatcher() {
        serviceScope.launch {
            while (true) {
                if (!player.isPlaying) {
                    playingSignal.first { it }
                    continue
                }
                kotlinx.coroutines.delay(POSITION_PERSIST_INTERVAL_MS)
                if (!player.isPlaying) continue
                playbackState.savePosition(player.currentPosition, player.duration)
            }
        }
    }

    /**
     * Watches the play head so a blend can begin before the track runs out.
     *
     * There is no callback for "the playhead reached duration - blend", so this
     * has to poll — but only when there is something to poll for. The comment
     * here used to claim it ran "only while a blend length is actually set" and
     * it did nothing of the sort: the loop ticked four times a second for the
     * life of the service, and since the default blend is zero, the overwhelmingly
     * common case was waking ~345,000 times a day to evaluate `canCrossfade()`
     * as false. It now parks on the preference and on playback, so a gapless
     * user costs nothing and a blending one costs a few comparisons a second
     * while a track is actually running.
     */
    @OptIn(UnstableApi::class)
    private fun startCrossfadeWatcher() {
        serviceScope.launch {
            while (true) {
                // Suspends until a blend length applies; wakes on the next
                // preference change rather than on a timer. The length that
                // applies, not the slider's: with the exclusive USB DAC on, a
                // slider above zero would wake this at once, every time.
                if (crossfadeMs == 0L) {
                    blendLengthMs().first { it > 0L }
                    continue
                }
                // Nor while gapless is off, which a blend needs.
                if (!gaplessEnabled) {
                    preferences.gaplessPlayback.first { it }
                    continue
                }
                if (!player.isPlaying) {
                    playingSignal.first { it }
                    continue
                }
                kotlinx.coroutines.delay(CROSSFADE_POLL_MS)
                if (!canCrossfade() || crossfade.isRunning || !crossfadeArmed) continue
                if (!player.isPlaying) continue
                if (queueManager.peekNext() == null) continue
                val speed = player.playbackParameters.speed
                val position = player.currentPosition
                val duration = player.duration
                if (CrossfadeRamp.shouldPrepare(position, duration, crossfadeMs, speed, CROSSFADE_LEAD_MS)) {
                    val fadeFrom = CrossfadeRamp.fadeStartMs(position, duration, crossfadeMs, speed, CROSSFADE_LEAD_MS)
                    if (fadeFrom == null) {
                        crossfadeArmed = false // too close to the end to blend at all
                    } else {
                        beginCrossfade(fadeFrom)
                    }
                }
            }
        }
    }

    // --- Gapless playback -------------------------------------------------
    //
    // ExoPlayer can only play one track into the next without a gap if it holds
    // both: the second decoder has to be running before the first track ends.
    // This app otherwise keeps exactly one item in the player and re-resolves
    // on every transition, because a TIDAL stream URL queued minutes ahead
    // would have aged out by the time it was used (see QueueForwardingPlayer).
    //
    // So the player's playlist is kept as a two-item window — [current] or
    // [current, next] — and `next` is only added when it resolves to a URI that
    // survives the wait: an on-device file, or a qobuz:// URI whose resolution
    // is deferred to open time. QueueManager stays the source of truth for
    // queue position; the window is a cache in front of it, re-derived from
    // scratch by [syncGaplessNext] whenever anything moves, so it cannot drift.

    @Volatile private var gaplessEnabled = false
    @Volatile private var gaplessNoResample = true

    /**
     * What [syncGaplessNext] last evaluated, so an unchanged situation is not
     * evaluated again. Keyed on everything the decision depends on.
     */
    private data class GaplessAttempt(
        val trackId: Long,
        val enabled: Boolean,
        val crossfadeMs: Long,
        val noResample: Boolean,
    )
    @Volatile private var lastGaplessAttempt: GaplessAttempt? = null
    private var gaplessJob: kotlinx.coroutines.Job? = null

    private var consecutivePlayerErrors = 0
    private var playerErrorRecovery: kotlinx.coroutines.Job? = null

    /** Times a live station has been reconnected since it last played cleanly. */
    private var liveReconnects = 0

    /** True when this track is a live stream rather than a recording. */
    /** A track change not yet heard, waiting to become a play. */
    private class PendingPlay(
        val track: tf.monochrome.android.domain.model.Track,
        val unified: tf.monochrome.android.domain.model.UnifiedTrack?,
        val repeat: Boolean,
    )

    private var pendingPlay: PendingPlay? = null
    private val playDeduper = PlayDeduper()

    /** The play being heard and when it started (wall clock, ms); null for none. */
    private var countingPlay: PendingPlay? = null
    private var countingSince = 0L

    /** Its row in the stats, once it has been heard long enough to have one. */
    private var recordedPlay: tf.monochrome.android.data.repository.LibraryRepository.RecordedPlay? = null
    private var savedHeardSeconds = 0

    /**
     * Notes the track [mediaItem] plays as the next play, and writes it when it
     * is heard ([commitPendingPlay]): at once if the player is already playing
     * (a gapless or repeat move), else when playback starts. A session restored
     * paused at launch is not a play until it is played.
     *
     * Matched to its queue track by numeric id or by the library id it was
     * queued under ([PlayRecording.trackFor]): a local file plays under the
     * latter, which the old lookup — the id as a number — never matched, so
     * local songs were missing from Recently Played.
     */
    private fun notePlay(mediaItem: MediaItem?, reason: Int) {
        pendingPlay = null
        if (mediaItem == null) return endPlay()
        val track = PlayRecording.trackFor(
            mediaId = mediaItem.mediaId,
            current = queueManager.currentTrack.value,
            queue = queueManager.currentQueue,
            unifiedIdOf = { unifiedTrackRegistry[it]?.id },
        ) ?: return endPlay()
        // A station is not something you listened to, it is somewhere you
        // tuned. Writing it to history fills Recently Played — and the stats
        // Discover builds on — with entries keyed by a synthetic hash, and
        // telling Last.fm about it scrobbles a "track" named after a station
        // and credited to a city.
        if (isLiveStream(track)) return endPlay()
        pendingPlay = PendingPlay(
            track = track,
            unified = unifiedTrackRegistry[track.id],
            repeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT,
        )
        if (player.isPlaying) commitPendingPlay()
    }

    /**
     * Counts what was heard since the last look into the play under way, and
     * writes it to the stats and scrobbles it the moment it has been heard
     * long enough, once each.
     */
    private fun tickScrobble() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (scrobblePlaying) scrobbles.heard(now - scrobbleClock, player.playbackParameters.speed)
        scrobbleClock = now
        val recorded = recordedPlay
        if (recorded != null) {
            // Every half minute, so a play the system kills keeps its time.
            if (scrobbles.heardSeconds - savedHeardSeconds >= 30) saveHeard()
        } else if (scrobbles.counted) {
            countingPlay?.let {
                savedHeardSeconds = scrobbles.heardSeconds
                recordedPlay = libraryRepository.recordPlay(it.track, it.unified, countingSince, savedHeardSeconds)
            }
        }
        scrobbles.due()?.let { (track, startedAt) ->
            val subsonicSongId = subsonicSongId(unifiedTrackRegistry[track.id])
            serviceScope.launch {
                scrobblingService.scrobbleTrack(track, startedAt)
                // The listener's own server counts the play too, by the same rule.
                subsonicSongId?.let { subsonicRepository.reportPlay(it, submission = true, timeMillis = startedAt * 1000) }
            }
        }
    }

    private fun saveHeard() {
        val play = recordedPlay ?: return
        if (scrobbles.heardSeconds == savedHeardSeconds) return
        savedHeardSeconds = scrobbles.heardSeconds
        play.heard(savedHeardSeconds)
    }

    /** The play under way is over: its last seconds count, and nothing after. */
    private fun endPlay() {
        tickScrobble()
        recordedPlay?.finish(scrobbles.heardSeconds)
        recordedPlay = null
        countingPlay = null
        scrobbles.stop()
    }

    private fun subsonicSongId(unified: tf.monochrome.android.domain.model.UnifiedTrack?): String? =
        (unified?.source as? tf.monochrome.android.domain.model.PlaybackSource.Subsonic)?.songId

    /**
     * The pending play has started: Recently Played shows it, and its time
     * heard starts counting. One that repeats the last goes on with its count.
     */
    private fun commitPendingPlay() {
        val pending = pendingPlay ?: return
        pendingPlay = null
        val now = System.currentTimeMillis()
        if (!playDeduper.shouldRecord(pending.track.id, now, pending.repeat) && countingPlay != null) return
        // A song whose tags give no length: the player knows it by now.
        val length = player.duration
        val play = if (pending.track.duration > 0 || length <= 0) pending else PendingPlay(
            pending.track.copy(duration = (length / 1000).toInt()), pending.unified, pending.repeat,
        )
        // The play before it is finished with; this one starts its own count.
        endPlay()
        countingPlay = play
        countingSince = now
        scrobbles.start(play.track, now / 1000)
        serviceScope.launch {
            libraryRepository.addToHistory(play.track, play.unified)
            scrobblingService.updateNowPlaying(play.track)
            subsonicSongId(play.unified)?.let { subsonicRepository.reportPlay(it, submission = false) }
        }
    }

    private fun isLiveStream(track: tf.monochrome.android.domain.model.Track): Boolean =
        unifiedTrackRegistry[track.id]?.source is
            tf.monochrome.android.domain.model.PlaybackSource.RadioStream

    private companion object {
        /** Outputs that may carry more than two channels: their channel count is the device's. */
        val EXTERNAL_OUTPUT_TYPES: Set<Int> = setOf(
            android.media.AudioDeviceInfo.TYPE_HDMI,
            android.media.AudioDeviceInfo.TYPE_HDMI_ARC,
            android.media.AudioDeviceInfo.TYPE_USB_DEVICE,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
        ) + if (android.os.Build.VERSION.SDK_INT >= 31) {
            setOf(android.media.AudioDeviceInfo.TYPE_HDMI_EARC)
        } else {
            emptySet()
        }

        /** Outputs that are a pair of headphones whatever their channel count says. */
        val HEADPHONE_TYPES: Set<Int> = setOf(
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
            android.media.AudioDeviceInfo.TYPE_HEARING_AID,
        ) + if (android.os.Build.VERSION.SDK_INT >= 31) {
            setOf(android.media.AudioDeviceInfo.TYPE_BLE_HEADSET)
        } else {
            emptySet()
        }

        /** Retries a failing position before moving past it. */
        const val MAX_CONSECUTIVE_PLAYER_ERRORS = 2

        /**
         * The most the player's buffer holds, bytes: two minutes of CD-quality
         * FLAC, and the ceiling for everything denser (see onCreate).
         */
        const val BUFFER_BYTES = 16 * 1024 * 1024

        /**
         * How long an EQ preference change settles before the filter chain is
         * rebuilt. Short enough to read as instant on a slider release, long
         * enough that a drag can never rebuild every biquad frame by frame.
         */
        const val EQ_APPLY_DEBOUNCE_MS = 60L

        /**
         * The same, for a live station. Far more generous, and deliberately so:
         * a dropped connection is the normal life of an Icecast stream, and the
         * budget resets the moment it plays again.
         */
        const val MAX_LIVE_PLAYER_ERRORS = 8

        /** Reconnects after the server hangs up before the station is given up on. */
        const val MAX_LIVE_RECONNECTS = 5

        /**
         * Sent on every HTTP request the player makes. A real name because a
         * fair number of community Icecast servers refuse the default one.
         */
        const val RADIO_USER_AGENT = "Tryptify/1.0 ( https://github.com/tryptz/tryptify )"

        /**
         * Grace given to a failing position before it's retried, multiplied by
         * the attempt number — so a track gets ~1.2s and then ~2.4s to come
         * good, and is only abandoned after ~3.6s of genuinely not loading.
         */
        const val PLAYER_ERROR_RETRY_DELAY_MS = 1_200L

        /**
         * How soon after the service asks to play a refusal still counts as
         * "the start-up focus request lost", rather than the user genuinely
         * handing audio to something else mid-track.
         */
        const val FOCUS_RETRY_WINDOW_MS = 1_500L
        const val FOCUS_RETRY_DELAY_MS = 400L
        const val MAX_AUTO_PLAY_RETRIES = 2

        /** How often the play head is checked against the blend threshold. */
        const val CROSSFADE_POLL_MS = 250L

        /**
         * How long before the blend point the tail starts preparing, heard
         * time: enough to open a stream, start a decoder and seek. Shorter
         * than the poll would miss it, so it is several polls long.
         */
        const val CROSSFADE_LEAD_MS = 1_500L

        /** How often a running track writes its position down. */
        const val POSITION_PERSIST_INTERVAL_MS = 10_000L
    }

    /** When the service last asked the player to start, for the check above. */
    @Volatile private var playRequestedAt = 0L
    private var autoPlayRetries = 0

    /**
     * Starts playback, remembering when we asked.
     *
     * Media3 requests audio focus on the way into play(). If that request is
     * refused it flips playWhenReady straight back off, and nothing here used
     * to notice — the track just sat loaded and paused at 0:00 until the user
     * pressed play. The refusal is most likely right after a slow load, when
     * the gap between tracks is longest, which is why it showed up on tracks
     * being heard for the first time.
     */
    private fun startPlayback() {
        playRequestedAt = System.currentTimeMillis()
        player.play()
    }

    /**
     * Removes everything the player has already finished, so the current item
     * is always index 0 and the window is easy to reason about.
     */
    private fun trimPlayedItems() {
        while (player.currentMediaItemIndex > 0) {
            player.removeMediaItem(0)
        }
    }

    /** Drops the pre-queued item, if any. Never touches what's playing. */
    private fun dropGaplessNext() {
        while (player.mediaItemCount > player.currentMediaItemIndex + 1) {
            player.removeMediaItem(player.mediaItemCount - 1)
        }
    }

    /**
     * Makes the player's second slot match whatever QueueManager says plays
     * next — adding, replacing or removing it as needed.
     *
     * Idempotent and safe to call from anywhere: it re-reads the queue rather
     * than tracking deltas, so a reorder, a shuffle toggle, a repeat-mode
     * change or a fresh queue all converge to the right thing.
     */
    private fun syncGaplessNext() {
        if (player.mediaItemCount == 0) return

        val next = queueManager.peekNext()
        // A non-zero blend overlaps the tracks instead, which needs the next
        // one started early rather than queued to follow on.
        if (!gaplessEnabled || crossfadeMs > 0L || next == null) {
            dropGaplessNext()
            return
        }

        val wantedId = next.id.toString()
        val queuedIndex = player.currentMediaItemIndex + 1
        if (player.mediaItemCount > queuedIndex &&
            player.getMediaItemAt(queuedIndex).mediaId == wantedId
        ) {
            return // Already correct.
        }
        // Don't re-run the expensive half for a situation already decided.
        //
        // Most next tracks cannot be pre-queued at all — a TIDAL URL
        // ages out, so warmUpcoming answers false. But it only answers that
        // after running the full local-library match for the track: catalogue
        // id, then ISRC, then MusicBrainz, then a metadata comparison, each a
        // database round trip. For Qobuz it instead re-enters openPartial().
        // Neither result changes until the track or the settings do, and this
        // function is called from six places — one of them every emission of
        // the queue flow. So a queue that couldn't be pre-queued was paying for
        // a full library search over and over while gapless was on, which is
        // exactly when it was least affordable.
        val attempt = GaplessAttempt(next.id, gaplessEnabled, crossfadeMs, gaplessNoResample)
        if (lastGaplessAttempt == attempt) return
        lastGaplessAttempt = attempt

        dropGaplessNext()

        // One attempt in flight at a time. Without this a burst of queue
        // emissions started a warm for each, all racing to append.
        gaplessJob?.cancel()
        gaplessJob = serviceScope.launch {
            // Only pre-queue sources whose URI outlives the wait. This also
            // warms them, so the hand-off has bytes ready.
            if (!streamResolver.warmUpcoming(next)) return@launch

            if (!sampleRatesMatch(next)) return@launch

            val item = resolveGaplessItem(next) ?: return@launch

            // The queue can move while we resolve — re-check before committing,
            // otherwise we'd append a track that is no longer next.
            if (!gaplessEnabled) return@launch
            if (queueManager.peekNext()?.id != next.id) return@launch
            if (player.mediaItemCount != player.currentMediaItemIndex + 1) return@launch

            player.addMediaItem(item)
        }
    }

    /**
     * Whether [next] plays at the same sample rate as what is playing now.
     *
     * A rate change forces DefaultAudioSink to tear down and rebuild its
     * AudioTrack, which is the gap gapless exists to remove — so pre-queuing
     * across one buys nothing and hides a hand-off that cannot be seamless.
     * That transition falls back to the ordinary per-track path instead.
     *
     * Taking the gap is what a bit-perfect player is supposed to do: the only
     * way to avoid it is to resample everything to one fixed rate, which is
     * exactly what this app's USB path exists not to do. Set a blend time if
     * you'd rather cover the transition than hear it.
     *
     * Unknown rates pass. Refusing on missing metadata would disable gapless
     * for every catalogue track that doesn't report a rate, and the fallback if
     * the guess is wrong is just the reconfigure we were trying to avoid.
     */
    @OptIn(UnstableApi::class)
    private fun sampleRatesMatch(next: tf.monochrome.android.domain.model.Track): Boolean {
        // Toggle off: the user would rather the hand-off stayed seamless and
        // let the system resample, so a rate change is no longer a reason to
        // skip pre-queuing.
        if (!gaplessNoResample) return true
        val current = player.audioFormat?.sampleRate?.takeIf { it > 0 } ?: return true
        val upcoming = unifiedTrackRegistry[next.id]?.sampleRate?.takeIf { it > 0 } ?: return true
        return current == upcoming
    }

    /**
     * Resolves [track] to a MediaItem that may be pre-queued, or null when it
     * resolves to something that can't be (a time-limited stream URL, an
     * inline DASH manifest, or nothing playable at all).
     */
    private suspend fun resolveGaplessItem(track: tf.monochrome.android.domain.model.Track): MediaItem? {
        val unified = unifiedTrackRegistry[track.id]
        val item = if (unified != null) {
            // An upcoming track: never ask about another service while the
            // current one is playing; the ask happens when it is reached.
            streamResolver.resolveUnifiedTrack(unified, askForOtherService = false).takeIf { it.isPlayable }?.mediaItem
        } else {
            streamResolver.resolveMediaItem(track, askForOtherService = false).first
        } ?: return null

        val uri = item.localConfiguration?.uri?.toString()
        return item.takeIf { GaplessEligibility.isStableUri(uri) }
    }

    private fun preloadNextTracks() {
        // Warm the next 2 tracks so a skip doesn't start cold. Only durable
        // work is done — see StreamResolver.warmUpcoming; a full resolve here
        // fetched short-lived stream URLs and discarded them, which cost a
        // request at the worst possible moment and bought nothing.
        //
        // Each on its own: a YouTube song next is a whole fetch, and the one
        // after it, or the gapless window built after this, must not wait
        // for that.
        val queue = queueManager.currentQueue
        val currentIdx = queueManager.currentQueueIndex
        for (i in 1..2) {
            val nextIdx = currentIdx + i
            if (nextIdx < queue.size) {
                serviceScope.launch { streamResolver.warmUpcoming(queue[nextIdx], stepsAhead = i) }
            }
        }
    }

    private data class EqApply(
        val enabled: Boolean,
        val bandsJson: String?,
        val bandsRJson: String?,
        val stereo: Boolean,
        val preamp: Double,
        val tone: tf.monochrome.android.domain.model.ToneControls,
        val systemWide: Boolean,
        val autoPreamp: Boolean,
        // The music is leaving through the exclusive USB DAC, round Android's
        // mixer and the system-wide effect on it.
        val exclusiveDac: Boolean,
        // The Shizuku system-wide mode is playing other apps' audio, and
        // leaves this app's out of what it takes.
        val shizukuPeq: Boolean,
    )

    /**
     * Record the current state and push a fresh render to every now-playing
     * widget instance. [serviceScope] runs on the main dispatcher, so the
     * suspend calls are safe to launch here; the whole thing is wrapped so a
     * widget/Glance hiccup can never crash playback.
     *
     * The write comes first and matters more than the redraw. The widget used
     * to read its state by connecting a MediaController back to this service,
     * which *starts* it — so drawing the widget built an ExoPlayer and a
     * MediaSession from scratch and then dropped them. Writing what is already
     * in hand here means the widget has somewhere to read from that costs
     * nothing, and the state outlives the process the way a widget's contents
     * should.
     */
    private fun refreshNowPlayingWidget() {
        serviceScope.launch {
            runCatching {
                NowPlayingSnapshotStore.write(this@PlaybackService, nowPlayingSnapshot())
                NowPlayingWidget().updateAll(this@PlaybackService)
            }
        }
    }

    /** The player's state in the shape the widget stores and draws. */
    private fun nowPlayingSnapshot(): NowPlayingSnapshot {
        val md = player.mediaMetadata
        if (player.currentMediaItem == null && md.title == null) return NowPlayingSnapshot.IDLE
        return NowPlayingSnapshot(
            hasSession = true,
            isPlaying = player.isPlaying,
            title = (md.title ?: md.displayTitle)?.toString().orEmpty(),
            artist = (md.artist ?: md.albumArtist)?.toString().orEmpty(),
            artworkUri = md.artworkUri?.toString(),
            positionMs = player.currentPosition.coerceAtLeast(0L),
            // duration is C.TIME_UNSET (negative) until the item is prepared.
            durationMs = player.duration.let { if (it > 0L) it else 0L },
        )
    }

    /**
     * Apply current EQ settings from preferences
     */
    private fun applyEq() {
        serviceScope.launch {
            try {
                applyEqSettings(
                    EqApply(
                        enabled = preferences.eqEnabled.first(),
                        bandsJson = preferences.eqBandsJson.first(),
                        bandsRJson = preferences.eqBandsRJson.first(),
                        stereo = preferences.eqStereoMode.first(),
                        preamp = preferences.eqPreamp.first(),
                        tone = preferences.systemToneControls.first(),
                        systemWide = preferences.systemWideAutoEqEnabled.first(),
                        autoPreamp = preferences.eqAutoPreamp.first(),
                        exclusiveDac = libusbDriver.isStreaming.value,
                        shizukuPeq = shizukuPeq.active.value,
                    ),
                )
            } catch (e: Exception) {
                // EQ application non-critical
            }
        }
    }

    /**
     * Apply EQ + tone settings to the standalone AutoEQ processor (independent of
     * mixer DSP). When system-wide is ON, the global output-mix effect already
     * corrects THIS app's audio too, so the in-app AutoEQ and tone are fully
     * bypassed here to avoid a double correction. Not through the exclusive
     * USB DAC, though: that stream goes round Android's mixer, the effect
     * never touches it, and bypassed here as well it had no correction at all
     * ([SystemEqCurve.coversOwnPlayback]). When it's OFF, the AutoEQ (when
     * enabled) and the bass/treble tone shelves are applied in-app — so tone works
     * whether or not system-wide is on, and neither is ever applied twice.
     *
     * The preamp sits in front of both, so it sets the tone's level as well as
     * the correction's: it applies while either one changes the sound, the
     * correction switch off included ([AutoPreamp.applied]). Automatic preamp is
     * worked out here from what is playing, so a tone knob turned from the
     * player's Audio panel moves it without the EQ screen open.
     */
    private fun applyEqSettings(cfg: EqApply) {
        // What was last applied, applied again: every STATE_READY (a track
        // starting, a seek, a rebuffer) re-reads the settings, and with nothing
        // changed there is nothing to decode and three AutoEQ designs to skip.
        // Main thread only, like both callers, so a plain field.
        if (cfg == lastEqInput) return
        try {
            if (tf.monochrome.android.audio.eq.SystemEqCurve.coversOwnPlayback(cfg.systemWide, cfg.exclusiveDac, cfg.shizukuPeq)) {
                autoEqProcessor.applyBands(emptyList(), 0f, false)
                lastAutoEq = AppliedEq(emptyList(), emptyList(), 0f, false)
                publishGameSeed()
                lastEqInput = cfg
                return
            }
            fun decode(bandsJson: String?): List<EqBand> =
                if (cfg.enabled && !bandsJson.isNullOrEmpty()) {
                    eqJson.decodeFromString(bandsJson)
                } else {
                    emptyList()
                }
            val autoL = decode(cfg.bandsJson)
            // 2-channel mode gives the right ear its own curve; with the switch
            // off (or no R curve saved yet) the left list drives both ears.
            val autoR = if (cfg.stereo) decode(cfg.bandsRJson).ifEmpty { autoL } else autoL
            // Tone shelves are ear-agnostic: appended to both channels so
            // bass/treble stay centred regardless of the calibration split.
            val toneBands = cfg.tone.toBands()
            val bandsL = autoL + toneBands
            val bandsR = autoR + toneBands
            val preamp = tf.monochrome.android.audio.eq.AutoPreamp.applied(
                correctionOn = cfg.enabled,
                automatic = cfg.autoPreamp,
                manualDb = cfg.preamp.toFloat(),
                correctionL = autoL,
                correctionR = autoR,
                tone = cfg.tone,
            )
            val active = bandsL.any { it.enabled } || bandsR.any { it.enabled } || preamp != 0f
            autoEqProcessor.applyBands(bandsL, bandsR, preamp, active)
            lastAutoEq = AppliedEq(bandsL, bandsR, preamp, active)
            lastEqInput = cfg
            publishGameSeed()
        } catch (e: Exception) {
            // Gracefully handle EQ application errors
        }
    }

    /** The settings [applyEqSettings] last applied in full; null before the first. */
    private var lastEqInput: EqApply? = null

    /** The same for [applyParametricEqSettings]. */
    private var lastParametricEqInput: Triple<Boolean, String?, Double>? = null

    /**
     * Apply current Parametric EQ settings from preferences
     */
    private fun applyParametricEq() {
        serviceScope.launch {
            try {
                val enabled = preferences.paramEqEnabled.first()
                val bandsJson = preferences.paramEqBandsJson.first()
                val preamp = preferences.paramEqPreamp.first()
                applyParametricEqSettings(enabled, bandsJson, preamp)
            } catch (_: Exception) { }
        }
    }

    /**
     * Apply Parametric EQ settings to the standalone ParametricEqProcessor
     */
    private fun applyParametricEqSettings(enabled: Boolean, bandsJson: String?, preamp: Double) {
        // Unchanged since the last apply: skip the decode, and leave the
        // filters running. A new snapshot of the same curve used to rebuild
        // every one of them from silence, which after a mid-song rebuffer
        // could be heard as a click.
        val input = Triple(enabled, bandsJson, preamp)
        if (input == lastParametricEqInput) return
        try {
            val bands = if (!bandsJson.isNullOrEmpty()) {
                eqJson.decodeFromString<List<EqBand>>(bandsJson)
            } else {
                emptyList()
            }
            parametricEqProcessor.applyBands(bands, preamp.toFloat(), enabled)
            lastParametricEq = AppliedEq(bands, bands, preamp.toFloat(), enabled)
            publishGameSeed()
            lastParametricEqInput = input
        } catch (_: Exception) { }
    }

    /**
     * Restores the last-known queue when the user taps play on a detached
     * notification / lock-screen button / BT remote after the MediaSession
     * has been idle. Without this, Media3 falls back to the default
     * `MediaSession.Callback.onPlaybackResumption` which throws
     * `UnsupportedOperationException` (visible in logcat as a big stack
     * trace) and the play tap silently does nothing.
     *
     * Returns the current QueueManager contents rebuilt into MediaItems.
     * The returned items carry only the track id as mediaId — they aren't
     * directly playable; when Media3 calls `player.prepare()` our
     * onMediaItemTransition listener and the existing `playQueue()` path
     * take over to resolve the actual stream URL.
     */
    @OptIn(UnstableApi::class)
    private inner class PlaybackResumptionCallback : MediaSession.Callback {
        @OptIn(UnstableApi::class)
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): com.google.common.util.concurrent.ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val snapshot = queueManager.currentQueue
            val index = queueManager.currentQueueIndex.coerceAtLeast(0)

            // Empty queue on first launch → hand back an empty resumption;
            // Media3 treats that as "nothing to resume" and the user lands
            // on Home instead of the play tap being silently eaten.
            if (snapshot.isEmpty()) {
                return com.google.common.util.concurrent.Futures.immediateFuture(
                    MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L)
                )
            }

            // Media3 1.5.1 hands the returned items straight to
            // PlayerWrapper.setMediaItems → DefaultMediaSourceFactory, which
            // NPEs on any item without a localConfiguration. Returning bare
            // mediaId stubs (as we used to) crashed the session on every
            // BT-remote / lock-screen play tap. Resolve on serviceScope and
            // complete the future when ready.
            //
            // Only the track being resumed. Resolving the whole queue was two
            // bugs: a network request per entry on one tap — hundreds, now that
            // queues survive a restart — and `index` counted the *unfiltered*
            // queue while the list handed back was a mapNotNull, so one earlier
            // failure shifted everything down and resumed the wrong track. The
            // player never held more than one anyway: QueueForwardingPlayer
            // routes next/previous through QueueManager because ExoPlayer's
            // playlist is not this app's queue.
            val future = com.google.common.util.concurrent.SettableFuture
                .create<MediaSession.MediaItemsWithStartPosition>()
            serviceScope.launch {
                val track = snapshot.getOrNull(index.coerceAtMost(snapshot.lastIndex))
                val unified = track?.let { unifiedTrackRegistry[it.id] }
                val mediaItem = when {
                    track == null -> null
                    unified != null ->
                        runCatching { streamResolver.resolveUnifiedTrack(unified) }
                            .getOrNull()
                            ?.takeIf { it.isPlayable }
                            ?.mediaItem
                    else -> runCatching { streamResolver.resolveMediaItem(track) }
                        .getOrDefault(Pair(null, null)).first
                }
                if (mediaItem == null) {
                    future.set(MediaSession.MediaItemsWithStartPosition(emptyList(), 0, 0L))
                    return@launch
                }
                future.set(
                    MediaSession.MediaItemsWithStartPosition(
                        listOf(mediaItem),
                        0,
                        // A play tap from the lock screen, a BT remote or Auto
                        // lands on the same second the app would.
                        playbackState.peekResumePosition(track),
                    )
                )
            }
            return future
        }

        /**
         * Echo controller-provided MediaItems back unchanged. PlayerViewModel
         * already resolves URIs (and other LocalConfiguration) before calling
         * `MediaController.setMediaItem(...)`, so the items the session
         * receives are play-ready. Without this override, the default impl
         * throws `UnsupportedOperationException` on every play tap (visible
         * as a long MediaSessionStub stack trace in logcat) and the
         * downstream PlayerWrapper.setMediaItems then NPEs in
         * DefaultMediaSourceFactory because it gets fed empty items.
         */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): com.google.common.util.concurrent.ListenableFuture<MutableList<MediaItem>> {
            // External controllers (Android Auto, Bluetooth headsets, the
            // Glance widget) routinely send bare MediaItems carrying only a
            // mediaId — no URI, no localConfiguration. Forwarding those to
            // PlayerWrapper.setMediaItems makes DefaultMediaSourceFactory NPE
            // at line 457 (visible in logcat as MediaSessionStub: Session
            // operation failed). Drop them here.
            // And an address to play comes only from this app itself: another
            // app's controller could otherwise make the player open any URI
            // with this app's permissions and sign-ins (a private file, a
            // content:// grant). Media3 already strips the address from
            // items sent across processes; this keeps it that way.
            val own = controller.packageName == this@PlaybackService.packageName
            val playable = mediaItems.filterTo(mutableListOf()) { item ->
                own && item.localConfiguration?.uri?.toString()?.isNotBlank() == true
            }
            return com.google.common.util.concurrent.Futures.immediateFuture(playable)
        }
    }
}
