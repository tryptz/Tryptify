package tf.monochrome.android.ui.player

import android.content.ComponentName
import android.content.Context
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import tf.monochrome.android.data.repository.LyricsRace
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.audio.stretch.PitchEngine
import tf.monochrome.android.audio.stretch.PitchQuality
import tf.monochrome.android.data.downloads.DownloadManager
import tf.monochrome.android.data.repository.LibraryRepository
import tf.monochrome.android.data.repository.MusicRepository
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.domain.model.NowPlayingViewMode
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.RepeatMode
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.domain.model.VisualizerEngineStatus
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.player.ListContext
import tf.monochrome.android.player.ListContinuation
import tf.monochrome.android.player.ListRef
import tf.monochrome.android.player.ListTrail
import tf.monochrome.android.player.PlaybackService
import tf.monochrome.android.player.QueueManager
import tf.monochrome.android.player.StreamResolver
import tf.monochrome.android.radio.RadioQueueManager
import tf.monochrome.android.audio.eq.SpectrumAnalyzerTap
import tf.monochrome.android.visualizer.AmbientVisualizerSettings
import tf.monochrome.android.visualizer.ProjectMEngineRepository
import javax.inject.Inject
import tf.monochrome.android.R

@HiltViewModel
class PlayerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val queueManager: QueueManager,
    private val streamResolver: StreamResolver,
    private val repository: MusicRepository,
    private val libraryRepository: LibraryRepository,
    private val downloadManager: DownloadManager,
    private val preferences: PreferencesManager,
    /** How late the output plays: the lyrics poll wakes for the word as heard. */
    private val outputSync: tf.monochrome.android.audio.sync.OutputSyncRepository,
    private val projectMEngineRepository: ProjectMEngineRepository,
    private val unifiedTrackRegistry: tf.monochrome.android.player.UnifiedTrackRegistry,
    private val qobuzIdRegistry: tf.monochrome.android.data.api.QobuzIdRegistry,
    private val trackShareHelper: tf.monochrome.android.share.TrackShareHelper,
    private val radioQueueManager: RadioQueueManager,
    private val listContinuation: ListContinuation,
    val spectrumAnalyzer: SpectrumAnalyzerTap,
    private val bypassVolumeController: tf.monochrome.android.audio.usb.BypassVolumeController,
    private val libusbDriver: tf.monochrome.android.audio.usb.LibusbUacDriver,
    private val inflatorEffect: tf.monochrome.android.audio.dsp.oxford.InflatorEffect,
    private val compressorEffect: tf.monochrome.android.audio.dsp.oxford.CompressorEffect,
    private val crossfeedEffect: tf.monochrome.android.audio.dsp.crossfeed.CrossfeedEffect,
    private val nowPlayingLyrics: tf.monochrome.android.player.NowPlayingLyricsHolder,
    private val timedLyrics: tf.monochrome.android.data.repository.TimedLyricsStore,
    private val playbackState: tf.monochrome.android.player.PlaybackStateRepository,
    private val bpmTap: tf.monochrome.android.audio.tempo.BpmTapProcessor,
    private val sourceConsent: tf.monochrome.android.player.SourceConsent,
    private val audioPipelineMonitor: tf.monochrome.android.audio.pipeline.AudioPipelineMonitor,
    private val playbackPositions: tf.monochrome.android.player.PlaybackPositionSource,
    private val openedAudio: tf.monochrome.android.data.opened.OpenedAudioRepository,
    private val sharedLinkResolver: tf.monochrome.android.share.SharedLinkResolver,
    private val shareLinks: tf.monochrome.android.share.ShareLinks,
    private val preparingPlay: tf.monochrome.android.player.PreparingPlay,
    private val connect: tf.monochrome.android.connect.ConnectController,
) : ViewModel() {

    /**
     * Reference-counted spectrum tap subscription. Screens call acquire on
     * mount and release on dispose; the analyzer keeps running as long as any
     * one subscriber holds a stake.
     */
    fun acquireSpectrum() = spectrumAnalyzer.acquire()
    fun releaseSpectrum() = spectrumAnalyzer.release()

    /** The 3D spectrogram's stake: its own spectra, without the display's analysis. */
    fun acquireSpectrogram() = spectrumAnalyzer.acquireSpectrogram()
    fun releaseSpectrogram() = spectrumAnalyzer.releaseSpectrogram()

    // --- Another device's song, followed (Tryptify Connect) ---

    /**
     * This phone was asked to play a song of its own and it has not started
     * yet. The player shows that song at once, not the other device's while
     * it loads; playing ends the follow by itself.
     */
    private val startingHere = MutableStateFlow(false)
    private var startingHereJob: Job? = null

    /**
     * Another device's song, shown in place of this phone's own while this
     * phone plays nothing (the rule is `ConnectProtocol.follows`). While it
     * is set, everything the player shows is that device's: [currentTrack],
     * [isPlaying], [positionMs] and [durationMs], and so the lyrics, the
     * like and the cover with them; and every control steers that device
     * ([togglePlayPause], the skips, [seekTo]). This phone's own queue and
     * player are untouched underneath, and come back when the follow ends.
     */
    val followed: StateFlow<tf.monochrome.android.connect.ConnectController.Followed?> =
        combine(connect.followed, startingHere) { f, starting -> f.takeIf { !starting } }
            .stateIn(viewModelScope, SharingStarted.Eagerly, connect.followed.value)

    // --- State from QueueManager (runs in-process, no IPC needed) ---
    /** The song the player shows: this phone's own, or the one [followed]. Playing reads `queueManager.currentTrack`. */
    val currentTrack: StateFlow<Track?> = combine(queueManager.currentTrack, followed) { own, f -> f?.track ?: own }
        .stateIn(viewModelScope, SharingStarted.Eagerly, connect.followed.value?.track ?: queueManager.currentTrack.value)

    /**
     * This phone's own song, whatever is followed. For the screens that work
     * on the phone's own audio and must never be handed another device's
     * song or steer it: the lyrics editor, which times the phone's song
     * against the phone's player, and the Discover deck's previews. With
     * [ownIsPlaying], [ownPositionMs], [ownDurationMs], [togglePlayPauseHere]
     * and [seekHere].
     */
    val ownCurrentTrack: StateFlow<Track?> = queueManager.currentTrack

    // The full UnifiedTrack for the current track, when known (carries source,
    // codec/sample-rate/bit-depth, and per-artist credits the legacy Track drops).
    // Used by the player to show the source/format tag and to route artist taps
    // to the right namespace (local vs catalog).
    val currentUnifiedTrack: StateFlow<UnifiedTrack?> = currentTrack
        .map { t -> t?.let { unifiedTrackRegistry[it.id] } }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)
    val queue: StateFlow<List<Track>> = queueManager.queue
    val currentIndex: StateFlow<Int> = queueManager.currentIndex
    val shuffleEnabled: StateFlow<Boolean> = queueManager.shuffleEnabled
    val repeatMode: StateFlow<RepeatMode> = queueManager.repeatMode

    // --- Player state (observed from MediaController) ---
    private val _isPlaying = MutableStateFlow(false)

    /** Whether the song shown plays: on the device [followed], or here. */
    val isPlaying: StateFlow<Boolean> = combine(_isPlaying, followed) { own, f -> f?.now?.playing ?: own }
        .stateIn(viewModelScope, SharingStarted.Eagerly, connect.followed.value?.now?.playing ?: false)

    /** Whether this phone's own player plays ([ownCurrentTrack]). */
    val ownIsPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    // --- Sleep timer ---
    // Owned here (this ViewModel is created at the nav-host level and shared,
    // so it outlives the player destination) rather than in a LaunchedEffect
    // on the player screen: the effect died with the composable, silently
    // discarding the timer whenever the user collapsed the player or opened
    // another screen — playback then never paused.
    private val _sleepTimerMinutes = MutableStateFlow(0)
    val sleepTimerMinutes: StateFlow<Int> = _sleepTimerMinutes.asStateFlow()

    private val _sleepTimerRemainingMs = MutableStateFlow(0L)
    val sleepTimerRemainingMs: StateFlow<Long> = _sleepTimerRemainingMs.asStateFlow()

    private var sleepTimerJob: Job? = null

    /**
     * Arm the sleep timer for [minutes] (restarting if already armed, so
     * re-selecting the same duration begins a fresh countdown), or cancel
     * with 0. Pauses playback when the countdown reaches zero.
     */
    fun setSleepTimer(minutes: Int) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        val m = minutes.coerceAtLeast(0)
        _sleepTimerMinutes.value = m
        _sleepTimerRemainingMs.value = m * 60_000L
        if (m == 0) return
        sleepTimerJob = viewModelScope.launch {
            val endAt = System.currentTimeMillis() + m * 60_000L
            while (true) {
                val left = endAt - System.currentTimeMillis()
                if (left <= 0) break
                _sleepTimerRemainingMs.value = left
                delay(minOf(1_000L, left))
            }
            if (_isPlaying.value) toggleHere()
            _sleepTimerMinutes.value = 0
            _sleepTimerRemainingMs.value = 0L
            sleepTimerJob = null
        }
    }

    private val _positionMs = MutableStateFlow(0L)

    /** Where this phone's own player is ([ownCurrentTrack]). */
    val ownPositionMs: StateFlow<Long> = _positionMs.asStateFlow()

    /**
     * Where this phone's own player is this moment, asked of the player
     * itself: [ownPositionMs] is read up to a quarter second apart while it
     * plays, which a stamp in the lyrics editor would take for its time.
     */
    fun ownPositionNowMs(): Long =
        mediaController?.takeIf { it.isConnected }?.currentPosition?.coerceAtLeast(0) ?: _positionMs.value

    /**
     * A seek just sent to the device followed: shown until that device says
     * where it is now, or [FOLLOW_SEEK_HOLD_MS] pass, so the scrubber does not
     * jump back to the old second while the seek is on its way.
     */
    private class FollowSeek(val device: String, val positionMs: Long, val sentAtServerMs: Long, val untilMs: Long)

    @Volatile private var followSeek: FollowSeek? = null

    /** Turned over by the followed song's clock: its position is worked out each time, never kept. */
    private val followTick = MutableStateFlow(0L)

    private fun followSeekFor(f: tf.monochrome.android.connect.ConnectController.Followed): FollowSeek? =
        followSeek?.takeIf {
            it.device == f.now.device && f.now.at <= it.sentAtServerMs && android.os.SystemClock.elapsedRealtime() < it.untilMs
        }

    /** Where the followed song has got to: from what its device last said and the server's clock. */
    private fun followedPositionMs(f: tf.monochrome.android.connect.ConnectController.Followed): Long =
        followSeekFor(f)?.positionMs
            ?: (tf.monochrome.android.connect.ConnectProtocol.positionAt(f.now, connect.serverNowMs()) * 1000).toLong()

    private fun followedDurationMs(f: tf.monochrome.android.connect.ConnectController.Followed): Long =
        ((f.now.track?.duration?.takeIf { it > 0 } ?: f.track.duration.toDouble()) * 1000).toLong().coerceAtLeast(0)

    /** Where the song shown has got to: on the device [followed], or here. */
    val positionMs: StateFlow<Long> = combine(_positionMs, followed, followTick) { own, f, _ -> if (f != null) followedPositionMs(f) else own }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    /**
     * The app's own lifecycle, started while any of its screens is. The
     * position poll stops while it is not. Declared above the init block that
     * starts the poll, for the reason given at [_activeDownloads].
     */
    private val appLifecycle: Lifecycle = ProcessLifecycleOwner.get().lifecycle

    private val _durationMs = MutableStateFlow(0L)

    /** How long this phone's own song is ([ownCurrentTrack]). */
    val ownDurationMs: StateFlow<Long> = _durationMs.asStateFlow()
    val durationMs: StateFlow<Long> = combine(_durationMs, followed) { own, f -> if (f != null) followedDurationMs(f) else own }
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    // No `progress` flow here on purpose. There was one, and it was a getter
    // that allocated a fresh MutableStateFlow on every read, seeded from the
    // position at that instant and then never updated again — a StateFlow that
    // could not change. Nothing consumed it (both call sites compute the
    // fraction themselves from position and duration), so it was pure garbage
    // per access.

    private val _isBuffering = MutableStateFlow(false)

    /**
     * The player loading, or the song asked for still being made ready before
     * the player can have it (a YouTube or SoundCloud song, PreparingPlay):
     * either way the tap was taken and the play button's spinner shows it.
     */
    val isBuffering: StateFlow<Boolean> = combine(_isBuffering, preparingPlay.waiting) { loading, preparing ->
        loading || preparing
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    // Surfaced to the player UI when a track can't be resolved/streamed. Also
    // used to break the resolve→fail→skip→resolve loop that otherwise ran
    // forever under repeat modes (offline / dead instance).
    // A string resource, not text: the toast resolves it with the activity's
    // context, which is in the app's chosen language; this one's may not be.
    private val _playbackError = MutableStateFlow<Int?>(null)
    val playbackError: StateFlow<Int?> = _playbackError.asStateFlow()
    private var consecutiveResolveFailures = 0
    fun clearPlaybackError() { _playbackError.value = null }

    // --- Active Track Meta (Lyrics / Liked) ---
    private val _isCurrentTrackLiked = MutableStateFlow(false)
    val isCurrentTrackLiked: StateFlow<Boolean> = _isCurrentTrackLiked.asStateFlow()

    private val _currentLyrics = MutableStateFlow<Lyrics?>(null)
    val currentLyrics: StateFlow<Lyrics?> = _currentLyrics.asStateFlow()

    private val _isLyricsLoading = MutableStateFlow(false)
    val isLyricsLoading: StateFlow<Boolean> = _isLyricsLoading.asStateFlow()

    /**
     * The audio being decoded is E-AC-3, the codec that carries a Dolby Atmos
     * mix. The player marks a track as playing in Atmos only then: a track
     * TIDAL lists as Atmos still plays its stereo stream when its Atmos file
     * cannot be had, and the mark used to claim Atmos regardless.
     */
    val decodingEac3: StateFlow<Boolean> = audioPipelineMonitor.stream
        .map { tf.monochrome.android.domain.model.isEac3Codec(mimeType = it?.mimeType) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    // --- Parity Settings ---
    val visualizerSensitivity: StateFlow<Int> = preferences.visualizerSensitivity
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 50)
    val visualizerBrightness: StateFlow<Int> = preferences.visualizerBrightness
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 80)
    val playerDynamicColor: StateFlow<Boolean> = preferences.playerDynamicColor
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    // Master album-colour switch (Appearance › Dynamic Colors). When off, NO
    // surface tints from album art — including the player — so turning it off
    // makes everything static, not just the app-wide theme.
    val dynamicColors: StateFlow<Boolean> = preferences.dynamicColors
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    // "Blend Between Tracks", in seconds. The player reads it to pace its
    // colour crossfade against the audio one rather than a fixed tween.
    val crossfadeDuration: StateFlow<Int> = preferences.crossfadeDuration
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)
    // Appearance › "Color transition", in milliseconds. It used to default to
    // the blend above, which made a six-second audio crossfade a six-second
    // repaint of the window; it is its own short length now.
    val colorTransitionMs: StateFlow<Int> = preferences.colorTransitionMs
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            tf.monochrome.android.ui.theme.ColorBlend.DEFAULT_MS,
        )

    // Counts playback changes the UI asked for (see resolveAndPlay). Only
    // meaningful as "did this move since the last track change" — the artwork
    // uses it to tell a skip from a song ending. Not a count of anything a
    // user would recognise, so nothing should display it.
    private val _userTrackChanges = MutableStateFlow(0)
    val userTrackChanges: StateFlow<Int> = _userTrackChanges.asStateFlow()
    val playerBlurredBackground: StateFlow<Boolean> = preferences.playerBlurredBackground
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val playerGlass: StateFlow<tf.monochrome.android.domain.model.PlayerGlassSettings> = preferences.playerGlass
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.PlayerGlassSettings.INITIAL)
    val miniPlayerGlass: StateFlow<tf.monochrome.android.domain.model.PlayerGlassSettings> = preferences.miniPlayerGlass
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.PlayerGlassSettings.INITIAL)
    val waveCandy: StateFlow<tf.monochrome.android.domain.model.WaveCandySettings> = preferences.waveCandy
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.WaveCandySettings.DEFAULT)
    fun setWaveCandy(settings: tf.monochrome.android.domain.model.WaveCandySettings) {
        viewModelScope.launch { preferences.setWaveCandy(settings) }
    }
    val spectrumWaterfall: StateFlow<tf.monochrome.android.domain.model.SpectrumWaterfallSettings> = preferences.spectrumWaterfall
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.SpectrumWaterfallSettings.DEFAULT)
    fun setSpectrumWaterfall(settings: tf.monochrome.android.domain.model.SpectrumWaterfallSettings) {
        viewModelScope.launch { preferences.setSpectrumWaterfall(settings) }
    }
    val spectrogram3d: StateFlow<tf.monochrome.android.domain.model.Spectrogram3DSettings> = preferences.spectrogram3d
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.Spectrogram3DSettings.DEFAULT)
    fun setSpectrogram3d(settings: tf.monochrome.android.domain.model.Spectrogram3DSettings) {
        viewModelScope.launch { preferences.setSpectrogram3d(settings) }
    }
    val lyricsFx: StateFlow<LyricsFxSettings> = preferences.lyricsFx
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LyricsFxSettings())

    /** The visual settings following the music; empty while Music links are paused. */
    val visualLinks: StateFlow<List<tf.monochrome.android.domain.model.VisualLink>> =
        kotlinx.coroutines.flow.combine(preferences.visualLinks, preferences.musicLinksPaused) { links, paused ->
            if (paused) emptyList() else links
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val nowPlayingViewMode: StateFlow<NowPlayingViewMode> = preferences.nowPlayingViewMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), NowPlayingViewMode.COVER_ART)

    /**
     * The cover's own view (Spectrum or Wave Candy), as the listener left it.
     * Held in memory too, so a tap shows at once, until the saved value has
     * caught up ([PickedSetting]). Started eagerly: it is read by the time
     * the player opens, so the cover never shows the first view and then
     * jumps. Never the 3D spectrogram, which is its own switch
     * ([spectrogram3dOn]); a 3D view an older build saved is turned into that
     * switch (`PreferencesManager.splitCoverViews`), and reads as Spectrum
     * where the phone cannot draw it.
     */
    private val pickedCoverVisual = PickedSetting(
        saved = preferences.coverVisual.map { CoverVisual.named(it).onCover() },
        scope = viewModelScope,
        initial = CoverVisual.SPECTRUM,
        save = { preferences.setCoverVisual(it.name) },
    )
    val coverVisual: StateFlow<CoverVisual> = pickedCoverVisual.value

    fun setCoverVisual(visual: CoverVisual) = pickedCoverVisual.pick(visual.onCover())

    /**
     * The 3D spectrogram behind the player, on or off: its own switch in the
     * cover's row, alone or beside Spectrum or Wave (the owner, 2026-12-10).
     * In memory too, like [coverVisual], so a tap lights at once.
     */
    private val pickedSpectrogram3dOn = PickedSetting(
        saved = preferences.spectrogram3dOn,
        scope = viewModelScope,
        initial = false,
        save = preferences::setSpectrogram3dOn,
    )
    val spectrogram3dOn: StateFlow<Boolean> = pickedSpectrogram3dOn.value

    fun setSpectrogram3dOn(on: Boolean) = pickedSpectrogram3dOn.pick(on)
    val romajiLyrics: StateFlow<Boolean> = preferences.romajiLyrics
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val visualizerEngineEnabled: StateFlow<Boolean> = preferences.visualizerEngineEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val visualizerShowFps: StateFlow<Boolean> = preferences.visualizerShowFps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val visualizerFullscreen: StateFlow<Boolean> = preferences.visualizerFullscreen
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)
    val visualizerTouchWaveform: StateFlow<Boolean> = preferences.visualizerTouchWaveform
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    /**
     * MilkDrop as the player's background rather than instead of the artwork.
     *
     * The initial value is the disabled default rather than the stored one:
     * DataStore has not answered yet on the first frame, and defaulting to
     * "on" would flash a GL surface over the player on every cold start for
     * everybody who has it off — which is everybody, until they turn it on.
     */
    val ambientVisualizer: StateFlow<AmbientVisualizerSettings> = preferences.ambientVisualizer
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AmbientVisualizerSettings())

    /**
     * Turns the ambient MilkDrop background off (or back on) from the player.
     *
     * The setting's home is the Player Visuals Studio, but Audio tools' own
     * Visualizer chip has to be able to switch it off: when ambient is running
     * it *is* the visualizer the user is looking at, so a chip that only knows
     * about the fullscreen view mode leaves no way to stop it from here.
     */
    fun setAmbientVisualizerEnabled(enabled: Boolean) {
        viewModelScope.launch { preferences.setAmbientVisualizerEnabled(enabled) }
    }

    // --- Spectrum analyzer (global prefs) ---
    val spectrumAnalyzerEnabled: StateFlow<Boolean> = preferences.spectrumAnalyzerEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val spectrumShowOnNowPlaying: StateFlow<Boolean> = preferences.spectrumShowOnNowPlaying
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setSpectrumShowOnNowPlaying(enabled: Boolean) {
        viewModelScope.launch { preferences.setSpectrumShowOnNowPlaying(enabled) }
    }

    /**
     * Whether anything is changing the preset, for the player's Shuffle/Manual
     * chip. Which of the rotating modes is in force is a Settings question; the
     * chip only asks whether one of them is.
     */
    val visualizerAutoShuffle: StateFlow<Boolean> = projectMEngineRepository.rotationMode
        .map { it.isRotating }
        // Seeded from the mode that is actually in force. A literal `true` here
        // painted the chip as on for every listener, including the ones whose
        // stored mode is Off, until the mapped flow got round to emitting --
        // so it read as lit and then thought better of it.
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            projectMEngineRepository.rotationMode.value.isRotating,
        )
    val visualizerEngineStatus: StateFlow<VisualizerEngineStatus> = projectMEngineRepository.engineStatus
    val visualizerPresets: StateFlow<List<VisualizerPreset>> = projectMEngineRepository.presets
    val currentVisualizerPreset: StateFlow<VisualizerPreset?> = projectMEngineRepository.currentPreset
    val visualizerFavoritePresetIds: StateFlow<Set<String>> = projectMEngineRepository.favoritePresetIds
    val visualizerFlaggedPresetIds: StateFlow<Set<String>> = projectMEngineRepository.flaggedPresetIds
    val canGoToPreviousVisualizerPreset: StateFlow<Boolean> =
        projectMEngineRepository.canGoToPreviousPreset
    val visualizerRepository: ProjectMEngineRepository
        get() = projectMEngineRepository

    // --- Playback Speed ---
    val playbackSpeed: StateFlow<Float> = preferences.playbackSpeed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)

    private val _liveSpeed = MutableStateFlow(1.0f)

    /**
     * The speed the player is running at, from the player itself rather than
     * the saved setting — a BPM nudge bends it without touching the setting.
     * Lyrics timing converts wall time to song time by it (see LyricClock).
     */
    val liveSpeed: StateFlow<Float> = _liveSpeed.asStateFlow()

    // When true, changing speed preserves the original pitch (tempo-only);
    // when false, pitch shifts with speed (vinyl-style). Applied by
    // PlaybackService via PlaybackParameters.
    val preservePitch: StateFlow<Boolean> = preferences.preservePitch
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setPreservePitch(enabled: Boolean) {
        viewModelScope.launch { preferences.setPreservePitch(enabled) }
    }

    // Transposition that leaves the tempo alone, applied by the phase vocoder
    // rather than by resampling. Independent of playbackSpeed on purpose: the
    // two are different operations with different trade-offs.
    val pitchSemitones: StateFlow<Float> = preferences.pitchSemitones
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0f)

    fun setPitchSemitones(semitones: Float) {
        viewModelScope.launch { preferences.setPitchSemitones(semitones) }
    }

    // Which algorithm does the transposing, and how big a grain it uses. Only
    // meaningful while the pitch is off zero, which is what the panel keys the
    // controls on.
    val pitchEngine: StateFlow<PitchEngine> = preferences.pitchEngine
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PitchEngine.VOCODER)

    fun setPitchEngine(engine: PitchEngine) {
        viewModelScope.launch { preferences.setPitchEngine(engine) }
    }

    val pitchQuality: StateFlow<PitchQuality> = preferences.pitchQuality
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PitchQuality.BALANCED)

    fun setPitchQuality(quality: PitchQuality) {
        viewModelScope.launch { preferences.setPitchQuality(quality) }
    }

    // What the speed control reads in: a multiplier, semitones, or BPM.
    val speedUnit: StateFlow<tf.monochrome.android.audio.SpeedUnit> = preferences.speedUnit
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.audio.SpeedUnit.MULTIPLIER)

    fun setSpeedUnit(unit: tf.monochrome.android.audio.SpeedUnit) {
        viewModelScope.launch { preferences.setSpeedUnit(unit) }
    }

    /**
     * The playing track's own tempo: measured once a few seconds into the
     * track, then held. Null until known, and while a measurement is running.
     */
    val trackBpm: StateFlow<Float?> = bpmTap.bpm

    /** Measure the playing track's tempo again (a tap on the BPM number). */
    fun measureTrackBpm() = bpmTap.measure()

    /** The listener's own figure for the playing track's tempo; speed is untouched. */
    fun setTrackBpm(bpm: Float) = bpmTap.setTempo(bpm)

    // --- Oxford DSP effect toggles (compressor / inflator) ---
    // The effects are @Singleton, so these flows stay in sync with the Oxford
    // screen. Compressor uses an inverted "bypass" flag; inflator uses "effectIn".
    val compressorEnabled: StateFlow<Boolean> = compressorEffect.state
        .map { !it.bypass }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val inflatorEnabled: StateFlow<Boolean> = inflatorEffect.state
        .map { it.effectIn }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setCompressorEnabled(on: Boolean) = compressorEffect.setBypass(!on)

    fun setInflatorEnabled(on: Boolean) = inflatorEffect.setEffectIn(on)

    /** ReplayGain in any mode, for the quick audio panel's switch. */
    val replayGainEnabled: StateFlow<Boolean> = preferences.replayGainSettings
        .map { it.mode != tf.monochrome.android.audio.replaygain.ReplayGainMode.OFF }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * On is the smart mode, as Settings › Audio's own switch sets it (each
     * song's gain, an album's own in an album); its other modes and the
     * target stay there.
     */
    fun setReplayGainEnabled(on: Boolean) {
        viewModelScope.launch {
            preferences.setReplayGainMode(
                if (on) tf.monochrome.android.audio.replaygain.ReplayGainMode.SMART
                else tf.monochrome.android.audio.replaygain.ReplayGainMode.OFF,
            )
        }
    }

    // --- Crossfeed (headphone speaker simulation) ---
    val crossfeedEnabled: StateFlow<Boolean> = crossfeedEffect.state
        .map { it.enabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setCrossfeedEnabled(on: Boolean) = crossfeedEffect.setEnabled(on)

    // --- AutoEQ (headphone correction) ---
    // The in-app correction flag; the same one the Equalizer screen toggles.
    val autoEqEnabled: StateFlow<Boolean> = preferences.eqEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setAutoEqEnabled(on: Boolean) {
        viewModelScope.launch {
            preferences.setEqEnabled(on)
            // The system-wide sub-toggle only shows while AutoEQ is on; clear it
            // on the way out so the global effect can't keep running invisibly.
            if (!on) preferences.setSystemWideAutoEqEnabled(false)
        }
    }

    // --- System-wide AutoEQ (global output-mix effect) ---
    // The SystemAudioEqController (app singleton) observes this preference and
    // attaches/detaches the global effect; the ViewModel only flips the flag.
    val systemWideAutoEqEnabled: StateFlow<Boolean> = preferences.systemWideAutoEqEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    fun setSystemWideAutoEq(on: Boolean) {
        viewModelScope.launch { preferences.setSystemWideAutoEqEnabled(on) }
    }

    // Bass/treble tone shelves for the system-wide effect (after AutoEQ). Local
    // state updates instantly so the knobs + curve are smooth; persistence (which
    // the SystemAudioEqController reacts to) is debounced so a drag doesn't hammer
    // DataStore or re-attach the global effect on every frame.
    private val _toneControls = MutableStateFlow(tf.monochrome.android.domain.model.ToneControls.DEFAULT)
    val toneControls: StateFlow<tf.monochrome.android.domain.model.ToneControls> = _toneControls.asStateFlow()
    private var tonePersistJob: kotlinx.coroutines.Job? = null

    init {
        viewModelScope.launch { preferences.systemToneControls.collect { _toneControls.value = it } }
        // At every start: a 3D view an older build saved as the cover's view
        // becomes the 3D switch on. Nothing of the kind saved, nothing written.
        viewModelScope.launch { preferences.splitCoverViews() }
    }

    fun setToneControls(controls: tf.monochrome.android.domain.model.ToneControls) {
        _toneControls.value = controls
        tonePersistJob?.cancel()
        tonePersistJob = viewModelScope.launch {
            kotlinx.coroutines.delay(120)
            preferences.setSystemToneControls(controls)
        }
    }

    // --- Volume ---
    val volume: StateFlow<Float> = preferences.volume
        .map { it.toFloat() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)

    // --- The USB DAC's own volume (exclusive output) ---
    /**
     * Whether the DAC's level is the volume heard, which is when its volume
     * bar shows: a DAC is claimed, and Trypt Mania is not playing a stream of
     * its own on Android's output (BypassVolumeController.androidStreamAudible).
     */
    val dacExclusive: StateFlow<Boolean> =
        combine(libusbDriver.isOpen, bypassVolumeController.androidStreamAudible) { open, audible -> open && !audible }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** The DAC level in dB, MIN_DB (muted) to 0; see BypassVolumeController. */
    val dacLevelDb: StateFlow<Float> = bypassVolumeController.levelDb

    /** A volume key moved the DAC level: the cue for the glass volume pop-up. */
    val dacVolumeKeyPresses: kotlinx.coroutines.flow.SharedFlow<Unit> = bypassVolumeController.keyPresses

    fun setDacLevelDb(db: Float) {
        bypassVolumeController.setLevelDb(db)
    }

    fun setDacMuted(muted: Boolean) {
        bypassVolumeController.setMuted(muted)
    }

    // --- Global Favorites State ---
    val favoriteTrackIds: StateFlow<Set<Long>> = libraryRepository.getFavoriteTracks()
        .map { tracks -> tracks.map { it.id }.toSet() }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptySet()
        )

    val playlists: StateFlow<List<tf.monochrome.android.data.db.entity.UserPlaylistEntity>> = libraryRepository.getAllPlaylists()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private var mediaController: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null

    // Legacy Track IDs → their UnifiedTrack source live in UnifiedTrackRegistry
    // (a @Singleton) so PlaybackService's notification / media-button skip path
    // can resolve unified tracks too. Don't redeclare here.


    /**
     * Live download state by track id.
     *
     * Declared HERE, above the init block that writes it, and that is not
     * cosmetic. Kotlin runs property initialisers and init blocks in source
     * order, and viewModelScope's dispatcher is Dispatchers.Main.immediate — so
     * a `launch` from init that is already on the main thread starts its body
     * *synchronously, inside the constructor*. Collecting a StateFlow there
     * delivers its current value on the spot, and the assignment lands before
     * a property declared further down has been initialised: a null receiver
     * and a crash on app start, every time, on the first frame.
     *
     * It survived only because the download flow used to be LiveData-backed and
     * so could not emit synchronously. Making it a StateFlow exposed it.
     */
    private val _activeDownloads = MutableStateFlow<Map<Long, tf.monochrome.android.data.downloads.TrackDownloadState>>(emptyMap())
    val activeDownloads: StateFlow<Map<Long, tf.monochrome.android.data.downloads.TrackDownloadState>> = _activeDownloads.asStateFlow()

    init {
        connectToService()
        startPositionPolling()
        followPositionElsewhere()
        // Back from the background, read the position once. The poll was
        // stopped, and a pause or a seek from the notification moved it without
        // anyone here hearing of it: the bar would come back where it was left.
        viewModelScope.launch {
            appLifecycle.currentStateFlow
                .map { appScreensStopped(it) }
                .distinctUntilChanged()
                .collect { stopped -> if (!stopped) syncState() }
        }
        observeCurrentTrackMeta()
        // Before anything is loaded, so the mini player comes back with the
        // scrubber where the user left it. Duration comes from the snapshot:
        // the player has no opinion until it is prepared.
        viewModelScope.launch {
            playbackState.pendingStart.collect { pending ->
                if (pending != null && mediaController?.currentMediaItem == null) {
                    _positionMs.value = pending.positionMs
                    _durationMs.value = pending.durationMs
                }
            }
        }
        // Mirror the now-playing lyrics + position into the app-scoped holder so
        // other screens (the Player Visuals Studio preview) can show the real lyrics.
        viewModelScope.launch { _currentLyrics.collect { nowPlayingLyrics.setLyrics(it) } }
        // Lyrics saved in the editor replace the song's at once, if it is still on.
        viewModelScope.launch {
            timedLyrics.results.collect { (trackId, lyrics) ->
                if (currentTrack.value?.id == trackId) _currentLyrics.value = lyrics
            }
        }
        // The position shown: another device's while it is followed.
        viewModelScope.launch { positionMs.collect { nowPlayingLyrics.setPosition(it) } }
        // The sampler records where in a track a capture came from, and cannot
        // reach a MediaController from its own view model.
        viewModelScope.launch { _positionMs.collect { playbackPositions.update(it) } }
        // One watcher for the whole queue. A song leaves the map when it leaves
        // the queue, so a download needs no watcher of its own: one per song,
        // never stopped, woke on every progress tick of every download and
        // copied the map each time, and "Download all" on an album left
        // hundreds of them running.
        viewModelScope.launch {
            downloadManager.observeAllActiveDownloads().collectLatest { active ->
                _activeDownloads.value = active
            }
        }
        viewModelScope.launch {
            preferences.spectrumFftSize.collect { size ->
                spectrumAnalyzer.fftSize = size
            }
        }
        viewModelScope.launch {
            preferences.spectrumWaterfall.collect { w ->
                spectrumAnalyzer.overlap = w.clamped().overlapPct / 100f
            }
        }
        // The 3D spectrogram's own FFT size and overlap.
        viewModelScope.launch {
            preferences.spectrogram3d.collect { s ->
                spectrumAnalyzer.spectrogramFft = s.fftSize
                spectrumAnalyzer.spectrogramOverlap = s.overlapPct / 100f
            }
        }
    }

    private fun observeCurrentTrackMeta() {
        viewModelScope.launch {
            // Re-fetch when track OR romaji setting changes
            kotlinx.coroutines.flow.combine(currentTrack, romajiLyrics) { track, _ -> track }
                .collectLatest { track ->
                    // A live station has no lyrics and no favourite to observe.
                    // Asking anyway sends a station name and a city to TIDAL and
                    // then to LRCLib, which can only 404 after a fifteen-second
                    // timeout — and leaves the lyrics view spinning for all of
                    // it. Saying so immediately is both faster and true.
                    if (track != null && isLiveStreamTrack(track)) {
                        _currentLyrics.value = null
                        _isLyricsLoading.value = false
                        _isCurrentTrackLiked.value = false
                        return@collectLatest
                    }
                    if (track != null) {
                        // Start fetching lyrics
                        _isLyricsLoading.value = true
                        _currentLyrics.value = null

                        // coroutineScope so BOTH children are children of this
                        // collectLatest emission — a track change cancels the
                        // in-flight lyrics fetch too. Previously the lyrics
                        // `launch` bound to the outer viewModelScope coroutine
                        // and survived, so a slow fetch for a skipped track
                        // could overwrite the current track's lyrics.
                        coroutineScope {
                            launch {
                                // Qobuz tracks must skip the TIDAL /lyrics lookup —
                                // a Qobuz id on TIDAL resolves to a different song,
                                // so its (synced) lyrics would never match. The
                                // resolved source is the authoritative signal;
                                // qobuzIdRegistry is a backstop.
                                // Deezer ids have the same problem.
                                // Local files and collections too: their ids
                                // are hashes, not TIDAL ids (LyricsLookup).
                                val unified = unifiedTrackRegistry[track.id]
                                // So is the number made up for a song followed
                                // on another device that this phone cannot play.
                                val skipTidal = LyricsLookup.skipsTidalById(unified?.sourceType) ||
                                    followed.value?.takeIf { it.track.id == track.id }?.playableHere == false ||
                                    track.deezerId != null ||
                                    qobuzIdRegistry.isQobuzTrack(track.id) ||
                                    qobuzIdRegistry.isDeezerTrack(track.id)
                                // Pass the full Track so the repository can fall
                                // back to LRCLib (track + artist + album +
                                // duration) when TIDAL returns no lyrics — with
                                // a local file's own artist, not its album's.
                                val found = repository.getLyrics(
                                    track.id,
                                    LyricsLookup.trackFor(track, unified),
                                    skipTidal = skipTidal,
                                    // A local file's own lyrics come first (a download's are found by id).
                                    localFile = (unified?.source as? tf.monochrome.android.domain.model.PlaybackSource.LocalFile)?.filePath,
                                    // A song on the listener's server: the lyrics the server keeps for it.
                                    subsonicSongId = (unified?.source as? tf.monochrome.android.domain.model.PlaybackSource.Subsonic)?.songId,
                                ).getOrNull()
                                _currentLyrics.value = found
                                _isLyricsLoading.value = false
                            }
                            // Observe liked status
                            launch {
                                libraryRepository.isFavoriteTrack(track.id).collectLatest { isLiked ->
                                    _isCurrentTrackLiked.value = isLiked
                                }
                            }
                        }
                    } else {
                        _currentLyrics.value = null
                        _isLyricsLoading.value = false
                        _isCurrentTrackLiked.value = false
                    }
                }
        }
    }

    fun toggleLikeCurrentTrack() {
        val track = currentTrack.value ?: return
        // A file on the device followed: its number here is made up, and the
        // like would keep a song this phone can never find again.
        followed.value?.takeIf { it.track.id == track.id && !it.playableHere }?.let { f ->
            android.widget.Toast.makeText(context, context.getString(R.string.connect_like_there, f.deviceName), android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        // Favouriting a station would write a row keyed by a synthetic hash and,
        // with auto-download on, hand that same hash to the downloader — which
        // has nothing to fetch. Stations are favourited on the globe instead,
        // where the thing being kept is the station rather than a fake track.
        if (isLiveStreamTrack(track)) return
        viewModelScope.launch {
            libraryRepository.toggleFavoriteTrack(track)
        }
    }

    fun toggleFavorite(track: Track) {
        viewModelScope.launch {
            libraryRepository.toggleFavoriteTrack(track)
        }
    }

    /**
     * Likes or unlikes [track] from a list, where it may not have been played
     * or queued yet. Registered first, as playing it would, so the like knows
     * what it is: a song on the listener's server is starred there too.
     */
    fun toggleFavoriteUnified(track: UnifiedTrack) {
        val legacy = track.toLegacyTrack()
        unifiedTrackRegistry.put(legacy.id, track)
        toggleFavorite(legacy)
    }

    private fun connectToService() {
        val sessionToken = SessionToken(
            context,
            ComponentName(context, PlaybackService::class.java)
        )
        controllerFuture = MediaController.Builder(context, sessionToken).buildAsync().also { future ->
            future.addListener({
                try {
                    mediaController = future.get()
                    setupPlayerListener()
                    syncState()
                } catch (_: Exception) {
                    // Service not yet available — will retry or user will trigger playback
                }
            }, MoreExecutors.directExecutor())
        }
    }

    private fun setupPlayerListener() {
        mediaController?.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
            }

            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                _liveSpeed.value = playbackParameters.speed
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _isBuffering.value = playbackState == Player.STATE_BUFFERING
                syncState()
            }

            override fun onMediaItemTransition(
                mediaItem: androidx.media3.common.MediaItem?,
                reason: Int
            ) {
                syncState()
                syncPlayedFrom()
            }

            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                syncPlayedFrom()
            }
        })
        syncPlayedFrom()
    }

    private val _playedFrom = MutableStateFlow<SourceType?>(null)

    /**
     * Where the playing song's audio comes from when that is not the catalog
     * it was picked from (Qobuz for a Deezer pick, the device for a download),
     * else null. Shown beside the source tag on the player.
     */
    val playedFrom: StateFlow<SourceType?> = combine(_playedFrom, followed) { own, f -> own.takeIf { f == null } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private fun syncPlayedFrom() {
        val mark = tf.monochrome.android.player.PlayedFrom.of(mediaController?.currentMediaItem?.mediaMetadata)
        _playedFrom.value = when (mark) {
            tf.monochrome.android.player.PlayedFrom.QOBUZ -> SourceType.QOBUZ
            tf.monochrome.android.player.PlayedFrom.LOCAL -> SourceType.LOCAL
            else -> null
        }
    }

    private fun syncState() {
        mediaController?.let { mc ->
            _isPlaying.value = mc.isPlaying
            // This runs the moment the controller connects, and on an empty
            // player Media3 reports position 0 and an unset duration — "no
            // item", not "at the start". Without the guard those zeroes land on
            // the scrubber a frame after the restore paints it.
            if (mc.currentMediaItem == null && playbackState.pendingStart.value != null) return@let
            _durationMs.value = mc.duration.coerceAtLeast(0)
            _positionMs.value = mc.currentPosition.coerceAtLeast(0)
            _liveSpeed.value = mc.playbackParameters.speed
        }
    }

    /**
     * Keeps the followed song's position moving. Nothing is sent or asked:
     * it is worked out from what that device last said and this phone's
     * reckoning of the server's clock, as often as the phone's own position
     * is read (four times a second, sooner when a lyric word is due), and
     * only while a screen is up and that device plays.
     */
    private fun followPositionElsewhere() {
        viewModelScope.launch {
            followed.collectLatest { f ->
                if (f == null) return@collectLatest
                val endMs = followedDurationMs(f).takeIf { it > 0 }
                while (isActive) {
                    if (appScreensStopped(appLifecycle.currentState)) {
                        appLifecycle.currentStateFlow.first { !appScreensStopped(it) }
                        continue
                    }
                    followTick.value++
                    val held = followSeekFor(f)
                    if (held != null) {
                        // A seek is on its way: look again when it has had its time.
                        delay((held.untilMs - android.os.SystemClock.elapsedRealtime()).coerceIn(20L, 250L))
                        continue
                    }
                    val position = followedPositionMs(f)
                    // Paused, or at the end of a song nobody moved on from: nothing more to follow.
                    if (!f.now.playing || (endMs != null && position >= endMs)) break
                    delay(
                        LyricClock.nextPollDelayMs(
                            positionMs = position,
                            speed = f.now.rate.toFloat(),
                            delayMs = 0f, // that device's own output delay is its own business
                            lyrics = _currentLyrics.value,
                        ),
                    )
                }
            }
        }
    }

    /** Steers the device followed, when there is one: the player's controls are that device's then. */
    private fun steersFollowed(action: String, value: Double? = null): Boolean {
        followed.value ?: return false
        connect.remote(action, value)
        return true
    }

    /**
     * This phone is about to play a song of its own while it follows another
     * device: the player shows the phone's song from now, not when its audio
     * starts seconds later. If it never starts, the other device's comes back.
     */
    private fun showOwnWhileStarting() {
        if (connect.followed.value == null) return
        startingHere.value = true
        startingHereJob?.cancel()
        startingHereJob = viewModelScope.launch {
            withTimeoutOrNull(STARTING_HERE_MS) { connect.followed.first { it == null } }
            startingHere.value = false
        }
    }

    private fun startPositionPolling() {
        viewModelScope.launch {
            while (isActive) {
                val mc = mediaController
                if (mc == null || !mc.isPlaying) {
                    // Nothing is moving, so there is nothing to read. This used
                    // to tick four times a second regardless — for the whole
                    // life of the ViewModel, paused or not, controller or not —
                    // to copy the same number onto itself. Wait for playback
                    // instead; seekTo and syncState already publish the position
                    // directly when it changes while paused.
                    _isPlaying.first { it }
                    continue
                }
                if (appScreensStopped(appLifecycle.currentState)) {
                    // Every reader of this position is a screen: the player,
                    // the mini player, the Studio's preview through
                    // NowPlayingLyricsHolder. The widget, Discord and
                    // scrobbling read the service's own player. With the
                    // screen off the poll still woke the main thread four
                    // times a second, and at every lyric word, for nobody.
                    appLifecycle.currentStateFlow.first { !appScreensStopped(it) }
                    continue
                }
                val position = mc.currentPosition.coerceAtLeast(0)
                _positionMs.value = position
                _durationMs.value = mc.duration.coerceAtLeast(0)
                // 4 updates/sec for smooth progress, and sooner when a lyric
                // word or line is due: a fixed 250 ms let the karaoke
                // highlight move only in 250 ms × speed steps of the song.
                delay(
                    LyricClock.nextPollDelayMs(
                        positionMs = position,
                        speed = _liveSpeed.value,
                        delayMs = outputSync.delayMs.value.toFloat(),
                        lyrics = _currentLyrics.value,
                    ),
                )
            }
        }
    }

    // --- Actions ---

    /** Play a single track (sets a 1-item queue). */
    fun playTrack(track: Track) {
        queueManager.setQueue(listOf(track), 0)
        resolveAndPlay()
    }

    /**
     * Play a track within a list (sets the full list as queue). [from] is the
     * playlist, album or folder it is, so playback can carry on into the one
     * beside it ([ListContinuation]).
     */
    fun playTrack(track: Track, trackList: List<Track>, from: ListRef? = null) {
        queueManager.playTrackInQueue(track, trackList, listsFor(from))
        resolveAndPlay()
    }

    /** Play all tracks starting from index 0. */
    fun playAll(tracks: List<Track>, from: ListRef? = null) {
        if (tracks.isEmpty()) return
        queueManager.setQueue(tracks, 0, listsFor(from))
        resolveAndPlay()
    }

    /** Shuffle-play all tracks. */
    fun shufflePlay(tracks: List<Track>, from: ListRef? = null) {
        if (tracks.isEmpty()) return
        try {
            queueManager.setQueue(tracks, 0, listsFor(from))
            queueManager.toggleShuffle()
            resolveAndPlay()
        } catch (t: Throwable) {
            android.util.Log.e("PlayerViewModel", "shufflePlay(${tracks.size}) failed", t)
        }
    }

    // --- Unified Track playback (local files, collections) ---

    /**
     * Play a UnifiedTrack within a list — the correct path for local/collection
     * files. [from] as for [playTrack]; [cut] when [trackList] leaves out the
     * start of that list, so Previous on its first song stays in it.
     */
    fun playUnifiedTrack(
        track: UnifiedTrack,
        trackList: List<UnifiedTrack>,
        from: ListRef? = null,
        cut: Boolean = false,
    ) {
        val legacyTracks = trackList.map { it.toLegacyTrack() }
        // Store source mappings so resolveAndPlay can find the right playback source
        trackList.forEachIndexed { i, ut -> unifiedTrackRegistry.put(legacyTracks[i].id, ut) }
        val legacyTrack = track.toLegacyTrack()
        queueManager.playTrackInQueue(legacyTrack, legacyTracks, listsFor(from)?.copy(headCut = cut))
        resolveAndPlay()
    }

    /**
     * Play a song tapped in search [results]: on its own, with songs like it
     * behind it, not the rest of the results ([ListContinuation]). With
     * "Continue into the next list" off nothing would follow, so the results
     * do. Song radio is stopped first, or it would go on from the song before.
     */
    fun playFromSearch(track: UnifiedTrack, results: List<UnifiedTrack>) {
        viewModelScope.launch {
            if (preferences.continueIntoNextList.first()) {
                radioQueueManager.stopRadio()
                playUnifiedTrack(track, listOf(track))
                radioQueueManager.keepInReserve(results)
            } else {
                playUnifiedTrack(track, results)
            }
        }
    }

    /** The lists [from] is played among, as the screen it was opened from shows them. */
    private fun listsFor(from: ListRef?): ListContext? = from?.let(ListTrail::contextFor)

    /**
     * Play a song another app opened with Tryptify, as a queue of one. Song
     * radio is stopped first, or it would add its picks behind it.
     */
    fun playOpenedFile(track: UnifiedTrack) {
        radioQueueManager.stopRadio()
        playUnifiedTrack(track, listOf(track))
    }

    /** The latest file opened with Tryptify, until [takeOpenedFile] plays it. */
    val openedFile: StateFlow<tf.monochrome.android.data.opened.OpenedAudioRepository.Opened?> = openedAudio.opened

    /** Ids of opened songs already added to the library. */
    val openedSaved: StateFlow<Set<String>> = openedAudio.saved

    /** Plays [item] when it is ready, and marks it taken either way. */
    fun takeOpenedFile(item: tf.monochrome.android.data.opened.OpenedAudioRepository.Opened) {
        openedAudio.taken(item)
        if (item is tf.monochrome.android.data.opened.OpenedAudioRepository.Opened.Ready) playOpenedFile(item.track)
    }

    /**
     * Plays a song or album shared from TrypT-hifi, or a YouTube or SoundCloud
     * song shared from this app (a tryptify.com/listen link), from whichever
     * service this phone has (SharedLinkResolver: the one it was shared from,
     * else the same song elsewhere), as tapping that song on its album's page
     * does, so playback carries on through the album. An
     * album link starts at its first song. A YouTube or SoundCloud song, or a
     * song found on YouTube instead, plays on its own, as an opened file does.
     * Song radio is stopped first, as for an opened file. A toast says when
     * the song plays from YouTube instead, and when nothing here has it.
     */
    fun playSharedLink(link: tf.monochrome.android.share.SharedLink) {
        viewModelScope.launch {
            val words = tf.monochrome.android.locale.AppLanguage.wrap(context)
            fun say(text: String) = android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
            when (val found = sharedLinkResolver.resolve(link)) {
                null -> say(
                    when (link.source) {
                        // Only signed out, with nothing on YouTube by its name either.
                        tf.monochrome.android.share.SharedLink.Source.SOUNDCLOUD ->
                            words.getString(R.string.shared_link_soundcloud_none, link.source.label)
                        // Never for a link that parsed: its id is always one to play.
                        tf.monochrome.android.share.SharedLink.Source.YOUTUBE ->
                            words.getString(R.string.scxyt_error_failed, link.source.label)
                        else -> words.getString(R.string.shared_link_failed, link.source.label)
                    },
                )
                is tf.monochrome.android.share.SharedLinkResolver.Resolved.Album -> {
                    radioQueueManager.stopRadio()
                    playTrack(found.start, found.album.tracks, ListRef.Album(found.album.album.id))
                }
                is tf.monochrome.android.share.SharedLinkResolver.Resolved.Song -> {
                    if (found.substitute) {
                        say(
                            if (link.source == tf.monochrome.android.share.SharedLink.Source.SOUNDCLOUD) {
                                words.getString(R.string.shared_link_youtube_signed_out, link.source.label)
                            } else {
                                words.getString(R.string.shared_link_youtube_instead)
                            },
                        )
                    }
                    radioQueueManager.stopRadio()
                    playUnifiedTrack(found.track, listOf(found.track))
                }
            }
        }
    }

    /** True when [track] plays from a file another app opened, not from the library. */
    fun isOpenedFile(track: Track?): Boolean =
        unifiedFor(track)?.id?.startsWith(tf.monochrome.android.data.opened.OpenedAudio.ID_PREFIX) == true

    /** Copies the opened song [track] into Music/Tryptify and hands the outcome to [onDone]. */
    fun addOpenedToLibrary(
        track: UnifiedTrack,
        onDone: (tf.monochrome.android.data.opened.OpenedAudioRepository.Added) -> Unit,
    ) {
        viewModelScope.launch { onDone(openedAudio.addToLibrary(track)) }
    }

    /**
     * Play a live radio station.
     *
     * A queue of one, and deliberately not [playUnifiedTrack]: song-radio is
     * stood down first. The station planner tops up any queue whose tail is
     * short, and a one-item queue is exactly that — so without this, tuning into
     * a station in Lagos quietly grows a tail of algorithmically chosen songs
     * behind it and the station becomes the first track of a playlist nobody
     * asked for.
     */
    /** One station, on its own. */
    fun playRadioStation(station: UnifiedTrack) = playRadioStations(listOf(station), 0)

    /**
     * Tune in with the rest of the list behind it, so Next moves down the city.
     *
     * This used to be a queue of exactly one, which is why Next did nothing on
     * a station: there was nowhere to go. A city's stations are an ordinary
     * queue — the same shape [playAllUnified] builds — and the transport does
     * not need to know that its entries happen to be live streams.
     *
     * [startIndex] rather than a lookup by id: the directory does not promise
     * unique station uuids (see the deliberately unkeyed list in
     * `WorldRadioScreen`), so "find the one that was tapped" can find the wrong
     * one. The caller knows which row it was.
     *
     * Duplicate ids are still collapsed before the queue is built. Two entries
     * sharing an id would fight over one slot in [unifiedTrackRegistry] — the
     * second overwriting the first — and both would then resolve to the same
     * stream. Dropping the repeat gives a queue whose length matches what it
     * will actually play, and the start index is moved onto the survivor so the
     * tapped row is still what comes out of the speaker.
     */
    fun playRadioStations(stations: List<UnifiedTrack>, startIndex: Int) {
        if (stations.isEmpty()) return
        val plan = planRadioQueue(stations.map { it.id }, startIndex)
        val queue = plan.keep.map { stations[it] }
        if (queue.isEmpty()) return

        radioQueueManager.stopRadio()
        val legacy = queue.map { it.toLegacyTrack() }
        queue.forEachIndexed { i, track -> unifiedTrackRegistry.put(legacy[i].id, track) }
        queueManager.setQueue(legacy, plan.startIndex)
        resolveAndPlay()
    }

    /** True when this track is a live stream, which has no duration to seek in. */
    fun isLiveStreamTrack(track: Track?): Boolean =
        track != null &&
            unifiedTrackRegistry[track.id]?.source is PlaybackSource.RadioStream

    /** Play all unified tracks starting from index 0. */
    fun playAllUnified(tracks: List<UnifiedTrack>, from: ListRef? = null) {
        if (tracks.isEmpty()) return
        val legacyTracks = tracks.map { it.toLegacyTrack() }
        tracks.forEachIndexed { i, ut -> unifiedTrackRegistry.put(legacyTracks[i].id, ut) }
        queueManager.setQueue(legacyTracks, 0, listsFor(from))
        resolveAndPlay()
    }

    /** Shuffle-play all unified tracks. */
    fun shufflePlayUnified(tracks: List<UnifiedTrack>, from: ListRef? = null) {
        if (tracks.isEmpty()) return
        try {
            val legacyTracks = tracks.map { it.toLegacyTrack() }
            tracks.forEachIndexed { i, ut -> unifiedTrackRegistry.put(legacyTracks[i].id, ut) }
            queueManager.setQueue(legacyTracks, 0, listsFor(from))
            queueManager.toggleShuffle()
            resolveAndPlay()
        } catch (t: Throwable) {
            android.util.Log.e("PlayerViewModel", "shufflePlayUnified(${tracks.size}) failed", t)
        }
    }

    /** Add tracks to end of current queue. */
    fun addToQueue(tracks: List<Track>) {
        queueManager.addToQueue(tracks)
    }

    /**
     * Queue UnifiedTracks (search results, downloads): register each in the
     * registry first — same as playAllUnified — so local/Qobuz items resolve
     * to the right playback source when they come up.
     */
    fun addUnifiedToQueue(tracks: List<UnifiedTrack>) {
        if (tracks.isEmpty()) return
        val legacyTracks = tracks.map { it.toLegacyTrack() }
        tracks.forEachIndexed { i, ut -> unifiedTrackRegistry.put(legacyTracks[i].id, ut) }
        queueManager.addToQueue(legacyTracks)
    }

    /** Bulk add from multi-select. */
    fun addTracksToPlaylist(playlistId: String, tracks: List<Track>) {
        viewModelScope.launch {
            tracks.forEach { libraryRepository.addTrackToPlaylist(playlistId, it) }
        }
    }

    /** Bulk unlike from multi-select. */
    fun unlikeTracks(trackIds: Collection<Long>) {
        viewModelScope.launch {
            libraryRepository.removeFavoriteTracks(trackIds)
        }
    }

    /** Bulk remove listening-history entries from multi-select. */
    fun removeFromHistory(trackIds: Collection<Long>) {
        viewModelScope.launch {
            libraryRepository.removeFromHistory(trackIds)
        }
    }

    /** Insert a track right after the current one. */
    fun playNext(track: Track) {
        queueManager.addNextInQueue(track)
    }

    /**
     * Play-next for a UnifiedTrack. Registers the source first — same reason
     * [addUnifiedToQueue] does — so a local file queued from the local library
     * still resolves to its file rather than being looked up as a catalog id.
     */
    fun playNextUnified(track: UnifiedTrack) {
        val legacy = track.toLegacyTrack()
        unifiedTrackRegistry.put(legacy.id, track)
        queueManager.addNextInQueue(legacy)
    }

    // --- Queue editing ---

    /**
     * Reset the queue: drop everything upcoming, keep the current track
     * playing. Stops radio first so it can't instantly refill the tail the
     * user just rejected.
     */
    fun resetQueue() {
        radioQueueManager.onQueueReset()
        queueManager.clearUpcoming()
    }

    fun removeFromQueue(index: Int) {
        val wasCurrent = index == queueManager.currentQueueIndex
        queueManager.removeFromQueue(index)
        // Deleting the playing track slid the next one into its slot, but the
        // player is still on the old audio — resolve & play the new current so
        // the UI and audio don't desync (or stop if the queue drained).
        if (wasCurrent) {
            if (queueManager.currentTrack.value != null) resolveAndPlay()
            else mediaController?.stop()
        }
    }

    fun removeSelectedFromQueue(indices: Set<Int>) {
        val playingId = queueManager.currentTrack.value?.id
        queueManager.removeMany(indices)
        // If the track that was playing got removed, re-sync the player to the
        // new current track (removeMany keeps the current track when it survives,
        // so this only fires when it was actually deleted).
        if (queueManager.currentTrack.value?.id != playingId) {
            if (queueManager.currentTrack.value != null) resolveAndPlay()
            else mediaController?.stop()
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        queueManager.move(fromIndex, toIndex)
    }

    fun playQueueItemNext(index: Int) {
        queueManager.moveToPlayNext(index)
    }

    // --- Radio (queue maker) ---

    val isRadioActive: StateFlow<Boolean> = radioQueueManager.isActive
    val isRadioGenerating: StateFlow<Boolean> = radioQueueManager.isGenerating
    val radioStatusMessage: StateFlow<String?> = radioQueueManager.statusMessage

    /** Start radio seeded from the currently playing track. */
    fun startRadio() {
        radioQueueManager.startRadio()
    }

    /** Queue radio: (re)seed the station from a specific track. */
    fun startRadioFrom(track: Track) {
        radioQueueManager.startRadio(track)
    }

    fun stopRadio() {
        radioQueueManager.stopRadio()
    }

    fun togglePlayPause() {
        followed.value?.let { f ->
            connect.remote(if (f.now.playing) "pause" else "play")
            return
        }
        toggleHere()
    }

    /** Play or pause this phone's own player, whatever is followed ([ownCurrentTrack]). */
    fun togglePlayPauseHere() = toggleHere()

    private fun toggleHere() {
        mediaController?.let { mc ->
            when {
                mc.isPlaying -> mc.pause()
                // A restored session has a queue but the player was never
                // handed an item, and play() on an empty timeline does nothing.
                // The one point where a restore touches the network, on a tap.
                mc.currentMediaItem == null && queueManager.currentTrack.value != null ->
                    resolveAndPlay()
                else -> mc.play()
            }
        }
    }

    fun skipToNext() {
        if (steersFollowed("next")) return
        val next = queueManager.next()
        if (next != null) {
            resolveAndPlay()
        } else {
            // The last song: on into the next list, if one is coming.
            viewModelScope.launch {
                when (listContinuation.next()) {
                    ListContinuation.Outcome.MOVED -> resolveAndPlay()
                    ListContinuation.Outcome.NOTHING -> mediaController?.stop()
                    ListContinuation.Outcome.OVERTAKEN -> Unit
                }
            }
        }
    }

    fun skipToPrevious() {
        if (steersFollowed("prev")) {
            android.util.Log.i("PlayerViewModel", "previous: sent to the followed device")
            return
        }
        val position = mediaController?.currentPosition ?: 0
        // Which way Previous went, and why: a report of it restarting the song
        // instead of going back came with a log that could not say.
        val at = "at ${position} ms, song ${queueManager.currentQueueIndex + 1} of ${queueManager.currentQueue.size}"
        if (position > 3000) {
            android.util.Log.i("PlayerViewModel", "previous: restart ($at, past 3 s)")
            mediaController?.seekTo(0)
            return
        }
        if (queueManager.currentQueueIndex == 0) {
            // The first song: back to the last song of the list before, if
            // there is one; otherwise it restarts, as it always has.
            viewModelScope.launch {
                val outcome = listContinuation.stepBack()
                android.util.Log.i("PlayerViewModel", "previous: first song ($at), list before: $outcome")
                when (outcome) {
                    ListContinuation.Outcome.MOVED -> resolveAndPlay()
                    ListContinuation.Outcome.NOTHING -> if (queueManager.previous() != null) resolveAndPlay()
                    ListContinuation.Outcome.OVERTAKEN -> Unit
                }
            }
            return
        }
        android.util.Log.i("PlayerViewModel", "previous: back one ($at)")
        val prev = queueManager.previous()
        if (prev != null) {
            resolveAndPlay()
        }
    }

    /**
     * The song before this one, always: a swipe to the right on the cover,
     * which shows that song's cover sliding in (SwipeNeighbours) and so goes
     * where it showed, never back to this song's start as the Previous
     * button does more than three seconds in. Under Repeat All the first
     * song's previous is the last.
     */
    fun skipToPreviousTrack() {
        if (steersFollowed("prev")) return
        if (queueManager.previous() != null) resolveAndPlay()
    }

    fun seekTo(positionMs: Long) {
        followed.value?.let { f ->
            connect.remote("seek", positionMs / 1000.0)
            followSeek = FollowSeek(
                f.now.device, positionMs, connect.serverNowMs(),
                android.os.SystemClock.elapsedRealtime() + FOLLOW_SEEK_HOLD_MS,
            )
            followTick.value++
            // That device paused never says more than its answer: let go of the hold by the clock too.
            viewModelScope.launch {
                delay(FOLLOW_SEEK_HOLD_MS + 20)
                followTick.value++
            }
            return
        }
        seekHere(positionMs)
    }

    /** Seeks this phone's own player, whatever is followed ([ownCurrentTrack]). */
    fun seekHere(positionMs: Long) {
        // A live stream has no position to seek to: ExoPlayer reports no
        // duration, every fraction resolves to zero, and seekTo(0) would drop
        // the connection and reconnect at the live edge — so the scrubber that
        // looks like it rewinds would actually restart the stream. Every seek
        // verb the UI offers funnels through here, so one guard covers them all.
        if (isLiveStreamTrack(queueManager.currentTrack.value)) return
        // Scrubbing before play on a restored session: the player holds no
        // item, so the seek is dropped and play starts from the stale position.
        // Move where it will start instead of seeking something unloaded.
        if (mediaController?.currentMediaItem == null && playbackState.pendingStart.value != null) {
            playbackState.overridePendingStart(positionMs)
        } else {
            mediaController?.seekTo(positionMs)
        }
        _positionMs.value = positionMs
    }

    fun seekToFraction(fraction: Float) {
        val pos = (fraction * durationMs.value).toLong()
        seekTo(pos)
    }

    /** Seek relative to the current position, clamped to the track bounds. */
    fun seekBy(deltaMs: Long) {
        val target = (positionMs.value + deltaMs).coerceIn(0L, durationMs.value.coerceAtLeast(0L))
        seekTo(target)
    }

    fun rewind10() = seekBy(-10_000L)

    fun forward10() = seekBy(10_000L)

    fun toggleShuffle() {
        try {
            queueManager.toggleShuffle()
        } catch (t: Throwable) {
            android.util.Log.e("PlayerViewModel", "toggleShuffle failed", t)
        }
    }

    fun cycleRepeatMode() {
        queueManager.cycleRepeatMode()
    }

    fun setVolume(newVolume: Float) {
        viewModelScope.launch {
            preferences.setVolume(newVolume.toDouble())
            mediaController?.volume = newVolume
            // Mirror to the libusb bypass path. mediaController.volume
            // routes to Player.volume → DefaultAudioSink, which we
            // skip when bypass is hot, so a slider drag would
            // otherwise have zero audible effect on the DAC. Matches
            // the existing delegate-path semantics: no ReplayGain
            // re-application on a mid-playback drag (PlaybackService
            // re-applies on the next STATE_READY).
            bypassVolumeController.setVolume(newVolume)
        }
    }

    fun setNowPlayingViewMode(mode: NowPlayingViewMode) {
        viewModelScope.launch {
            if (mode == NowPlayingViewMode.VISUALIZER) {
                preferences.setVisualizerEngineEnabled(true)
            }
            preferences.setNowPlayingViewMode(mode)
        }
    }

    fun setVisualizerShuffle(enabled: Boolean) {
        projectMEngineRepository.setRotationEnabled(enabled)
    }

    fun nextVisualizerPreset() {
        projectMEngineRepository.nextPreset()
    }

    fun randomVisualizerPreset() {
        projectMEngineRepository.nextPreset(randomOnce = true)
    }

    fun previousVisualizerPreset() {
        projectMEngineRepository.previousPreset()
    }

    fun selectVisualizerPreset(preset: VisualizerPreset, fromFavorites: Boolean) {
        projectMEngineRepository.selectPreset(preset, fromFavorites)
    }

    fun toggleVisualizerFavoritePreset(presetId: String) {
        projectMEngineRepository.toggleFavoritePreset(presetId)
    }

    fun setVisualizerPlaybackPaused(paused: Boolean) {
        projectMEngineRepository.setPlaybackPaused(paused)
    }

    fun toggleVisualizerFullscreen() {
        viewModelScope.launch {
            val current = visualizerFullscreen.value
            preferences.setVisualizerFullscreen(!current)
        }
    }

    fun skipToQueueIndex(index: Int) {
        queueManager.skipToIndex(index)
        resolveAndPlay()
    }

    /** A TIDAL track TIDAL could not play, which Qobuz has: waiting for a yes or no. */
    val qobuzOffer: StateFlow<tf.monochrome.android.player.QobuzOffer?> = sourceConsent.offer

    /**
     * Yes: play that song from Qobuz. Allowed for the rest of the session, and
     * played again from its place in the queue — it was skipped while the
     * question was open.
     */
    fun acceptQobuzOffer() {
        val offer = qobuzOffer.value ?: return
        sourceConsent.allow(offer.tidalId)
        val index = queueManager.queue.value.indexOfFirst { it.id == offer.tidalId }
        if (index >= 0) skipToQueueIndex(index)
    }

    /** No: it stays skipped. */
    fun dismissQobuzOffer() = sourceConsent.dismiss()

    fun setPlaybackSpeed(speed: Float) {
        viewModelScope.launch { preferences.setPlaybackSpeed(speed) }
    }

    /**
     * The plays still being resolved, and the queue entry they are for: more
     * than one when the same song was tapped again, all stopped together by
     * a tap on another.
     */
    private val resolveJobs = ArrayList<Job>()
    private var resolvingTrackId: Long? = null

    private fun resolveAndPlay(startPositionMs: Long = 0L) {
        val track = queueManager.currentTrack.value ?: return
        showOwnWhileStarting()
        // Consumed on first use and keyed on the track, so replaying it later
        // starts at the beginning and a skipped-past track never hands its
        // offset to a different one.
        val start = if (startPositionMs > 0L) startPositionMs
        else playbackState.consumePendingStart(track.id)
        // Every playback change the UI asks for funnels through here — taps,
        // transport skips, queue jumps, a removed current track. The player's
        // own end-of-track advance happens inside PlaybackService and never
        // does, which is what lets the artwork tell "you skipped" from "the
        // song ended" and pick a matching transition length. Bumped before the
        // resolve so it is already recorded when the track change lands.
        _userTrackChanges.value++
        // Resolution priority:
        //   1. unifiedTrackRegistry — local files / collections / Qobuz
        //      tracks already promoted to UnifiedTrack at queue time.
        //   2. qobuzIdRegistry — synthesize a QobuzCached UnifiedTrack
        //      for tracks whose ids came in via getQobuzAlbum /
        //      getQobuzArtist / searchQobuz but were enqueued as
        //      legacy Track (e.g. an album-detail screen tap). Without
        //      this step the legacy path below would call TIDAL
        //      /track/?id=<qobuzId> which either 404s or returns the
        //      wrong track because the numeric id doesn't match.
        //   3. Legacy TIDAL path.
        val unifiedTrack = unifiedTrackRegistry[track.id]
            ?: synthesizeQobuzUnifiedTrack(track)
        // A YouTube or SoundCloud song is made ready before the player gets
        // it, for seconds; the play button's spinner shows that wait
        // (PreparingPlay). This play is the newest from here on: one still
        // being made ready comes back to find it is not, and does nothing.
        val turn = preparingPlay.begin(prepares = unifiedTrack?.source is PlaybackSource.Scxyt)
        // A tap on another song stops the one before it, whose fetch nobody
        // waits for any more (YoutubeAudioCache drops it, unless the queue is
        // warming that song). A second tap on the same song leaves the first
        // fetching, for the newer play to join.
        if (resolvingTrackId != track.id) {
            resolveJobs.forEach { it.cancel() }
            resolveJobs.clear()
        }
        resolveJobs.removeAll { it.isCompleted }
        resolvingTrackId = track.id
        resolveJobs += viewModelScope.launch {
            try {
                if (unifiedTrack != null) {
                    // Make sure the synthesized UnifiedTrack lands in the
                    // registry so PlaybackService.onMediaItemTransition can
                    // tag the history row with the right source. Otherwise
                    // Recently Played would re-resolve via TIDAL after process
                    // death.
                    unifiedTrackRegistry.put(track.id, unifiedTrack)
                    val resolved = streamResolver.resolveUnifiedTrack(unifiedTrack)
                    // Superseded meanwhile (a newer tap, a notification skip):
                    // neither played over the newer song nor counted as a
                    // failure, which would skip it.
                    if (!preparingPlay.isLatest(turn)) return@launch
                    if (!resolved.isPlayable) {
                        resolved.failureReason?.let(::tellResolveFailure)
                        handleResolveFailure()
                        return@launch
                    }
                    val mc = awaitMediaController()
                    if (!preparingPlay.isLatest(turn)) return@launch
                    if (mc == null) {
                        handleResolveFailure()
                        return@launch
                    }
                    mc.setMediaItem(resolved.mediaItem, start)
                    mc.prepare()
                    mc.play()
                    onResolveSucceeded()
                    warmUpcoming()
                } else {
                    // Legacy API path
                    val (mediaItem, _) = streamResolver.resolveMediaItem(track)
                    if (!preparingPlay.isLatest(turn)) return@launch
                    if (mediaItem == null) {
                        handleResolveFailure()
                        return@launch
                    }
                    val mc = awaitMediaController()
                    if (!preparingPlay.isLatest(turn)) return@launch
                    if (mc == null) {
                        handleResolveFailure()
                        return@launch
                    }
                    mc.setMediaItem(mediaItem, start)
                    mc.prepare()
                    mc.play()
                    onResolveSucceeded()
                    warmUpcoming()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Stopped by a newer tap: that one plays, and this is no failure.
                throw e
            } catch (_: Exception) {
                if (preparingPlay.isLatest(turn)) handleResolveFailure()
            }
        }.also { job ->
            // On completion rather than in a finally: a job that never starts
            // (its scope already cancelled) runs no finally, and would leave
            // the spinner on.
            job.invokeOnCompletion { preparingPlay.end(turn) }
        }
    }

    /**
     * The connected controller, waiting briefly for the connection if the tap
     * beat it.
     *
     * `mediaController` is assigned asynchronously from [connectToService], so
     * a song tapped in the first moments after the app opens used to resolve
     * fully and then hit a null controller inside a `?.let` — the play was
     * dropped on the floor, and the code still reported success, so nothing
     * retried and no error surfaced. The user just saw a tap do nothing and had
     * to tap again. By the time a resolve finishes the connection is normally
     * long since up, so this almost always returns immediately.
     */
    private suspend fun awaitMediaController(): MediaController? {
        mediaController?.let { return it }
        val future = controllerFuture ?: return null
        return withTimeoutOrNull(CONTROLLER_CONNECT_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                future.addListener(
                    { cont.resume(runCatching { future.get() }.getOrNull()) { _, _, _ -> } },
                    MoreExecutors.directExecutor(),
                )
            }
        }
    }

    /**
     * Warm the next couple of queue entries once playback is under way, so a
     * skip doesn't start from cold. Only the service used to do this, which
     * left every UI-initiated play unwarmed. Detached — it must never hold up
     * the track that's already playing — and each on its own, since a YouTube
     * song next is a whole fetch the one after it must not wait for.
     */
    private fun warmUpcoming() {
        val queue = queueManager.currentQueue
        val currentIdx = queueManager.currentQueueIndex
        for (i in 1..2) {
            val nextIdx = currentIdx + i
            if (nextIdx < queue.size) {
                viewModelScope.launch { streamResolver.warmUpcoming(queue[nextIdx], stepsAhead = i) }
            }
        }
    }

    private fun onResolveSucceeded() {
        consecutiveResolveFailures = 0
        lastResolveFailureReason = null
        _playbackError.value = null
    }

    /** The reason last told, so a run of songs failing for one reason tells it once. */
    private var lastResolveFailureReason: String? = null

    /**
     * Says why a song could not be played, when its source said why (YouTube
     * turning the server away, an age check). The skip goes on as for any
     * failure; a queue of YouTube songs while YouTube refuses the server says
     * so once, not once a song.
     */
    private fun tellResolveFailure(reason: String) {
        if (reason == lastResolveFailureReason) return
        lastResolveFailureReason = reason
        android.widget.Toast.makeText(context, reason, android.widget.Toast.LENGTH_LONG).show()
    }

    /**
     * A track failed to resolve/stream. Advance to the next track, but stop —
     * and surface an error — rather than looping forever: never auto-skip
     * under RepeatMode.ONE, and bail once a full queue's worth of tracks have
     * failed in a row (offline / dead streaming instance).
     */
    private fun handleResolveFailure() {
        consecutiveResolveFailures++
        // Never loaded. Leaving the offset hands it to whatever the skip
        // below lands on.
        playbackState.clearPendingStart()
        val queueSize = queueManager.queue.value.size.coerceAtLeast(1)
        if (repeatMode.value == RepeatMode.ONE) {
            _playbackError.value = R.string.error_play_track
            consecutiveResolveFailures = 0
            return
        }
        if (consecutiveResolveFailures >= queueSize) {
            _playbackError.value = R.string.error_play_tracks
            consecutiveResolveFailures = 0
            return
        }
        skipToNext()
    }

    /**
     * Build a transient UnifiedTrack with PlaybackSource.QobuzCached for a
     * legacy Track whose id was previously registered as Qobuz. Used by
     * resolveAndPlay so a tap on a Qobuz-album track row routes through the
     * cache-on-demand path rather than TIDAL streaming.
     */
    private fun synthesizeQobuzUnifiedTrack(track: Track): UnifiedTrack? {
        // A Deezer pick whose number is also a known Qobuz id is still the
        // Deezer pick; StreamResolver's legacy path routes it by deezerId.
        if (track.deezerId != null) return null
        if (!qobuzIdRegistry.isQobuzTrack(track.id)) return null
        return UnifiedTrack(
            id = "qobuz_${track.id}",
            title = track.title,
            durationSeconds = track.duration,
            trackNumber = track.trackNumber,
            discNumber = track.volumeNumber,
            explicit = track.explicit,
            artistName = track.displayArtist.ifBlank { "Unknown Artist" },
            artistNames = track.artists.map { it.name }
                .ifEmpty { listOfNotNull(track.artist?.name) },
            albumArtistName = track.artist?.name,
            albumTitle = track.album?.title,
            albumId = track.album?.id?.toString(),
            artworkUri = track.coverUrl,
            source = tf.monochrome.android.domain.model.PlaybackSource.QobuzCached(qobuzId = track.id),
            sourceType = tf.monochrome.android.domain.model.SourceType.QOBUZ,
        )
    }

    // --- Downloads ---

    /**
     * Ids of every track with a downloaded copy on disk. Drives the persistent
     * "downloaded" badge on song rows — unlike [activeDownloads] this outlives
     * the transfer and survives a restart.
     */
    val downloadedTrackIds: StateFlow<Set<Long>> =
        libraryRepository.getDownloadedTracks()
            .map { downloads -> downloads.mapTo(mutableSetOf()) { it.id } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    // Live download state for whichever track is currently playing — drives
    // the player's download button visual feedback (queued/downloading arc,
    // completed checkmark, failed indicator).
    @OptIn(ExperimentalCoroutinesApi::class)
    val currentTrackDownloadState: StateFlow<tf.monochrome.android.data.downloads.TrackDownloadState> =
        currentTrack
            .flatMapLatest { track ->
                if (track == null) flowOf(tf.monochrome.android.data.downloads.TrackDownloadState())
                else downloadManager.observeDownloadState(track.id)
            }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                tf.monochrome.android.data.downloads.TrackDownloadState()
            )

    @OptIn(ExperimentalCoroutinesApi::class)
    val isCurrentTrackDownloaded: StateFlow<Boolean> =
        currentTrack
            .flatMapLatest { track ->
                if (track == null) flowOf(false)
                else libraryRepository.isDownloadedFlow(track.id)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * True when the track resolves to a local file — it's already on disk, so
     * download affordances should be hidden and download requests dropped.
     * The registry is rehydrated from history/queue state, so this covers
     * local tracks surfaced through Recently Played and playlists too.
     */
    /**
     * Where a legacy [Track] really comes from, when the app knows. Navigation
     * needs it: a local song's `Track` ids are made up, so "Go to artist"
     * routes by this rather than by them — see `trackArtistAction`.
     */
    fun unifiedFor(track: Track?): tf.monochrome.android.domain.model.UnifiedTrack? =
        track?.let { unifiedTrackRegistry[it.id] }

    fun isLocalTrack(track: Track): Boolean =
        unifiedTrackRegistry[track.id]?.source is tf.monochrome.android.domain.model.PlaybackSource.LocalFile

    /** Drives the player UI: a local file shows as on-device, never downloadable. */
    val isCurrentTrackLocal: StateFlow<Boolean> = currentTrack
        .map { track -> track != null && isLocalTrack(track) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * A song from the listener's own Subsonic server. Its Long id is a hash, so
     * the catalogue paths (download, share-by-fetching) must never see it.
     */
    private fun isOwnServerTrack(track: Track): Boolean =
        unifiedTrackRegistry[track.id]?.source is tf.monochrome.android.domain.model.PlaybackSource.Subsonic

    fun downloadTrack(track: Track) {
        // There is no file behind a live stream to download, and no catalogue
        // download behind a song on the listener's own server.
        if (isLocalTrack(track) || isLiveStreamTrack(track) || isOwnServerTrack(track)) return
        downloadManager.downloadTrack(track)
    }

    /**
     * Registers [tracks] as playing them would, before an action on them from
     * a list (adding them to a playlist): a YouTube or SoundCloud song is then
     * filed and played as one, not by its hashed id alone.
     */
    fun registerUnified(tracks: List<UnifiedTrack>) {
        tracks.forEach { unifiedTrackRegistry.put(it.legacyId, it) }
    }

    /**
     * Downloads [track] from a list, where it may not have been played or
     * queued yet. Registered first, as playing it would, so the download knows
     * where it comes from: a YouTube or SoundCloud song is fetched through its
     * server by its own id, which its hashed Track id does not carry.
     */
    fun downloadUnified(track: UnifiedTrack) {
        val legacy = track.toLegacyTrack()
        unifiedTrackRegistry.put(legacy.id, track)
        downloadTrack(legacy)
    }

    fun downloadAllTracks(tracks: List<Track>) {
        val remote = tracks.filterNot { isLocalTrack(it) || isOwnServerTrack(it) }
        downloadManager.downloadTracks(remote)
    }

    /**
     * Hand the track's audio file to Android's share sheet.
     *
     * A scanned file goes straight to its path. Everything else resolves a
     * downloaded copy, then a Qobuz cache hit, then a fetch on demand.
     *
     * The local branch is the whole point. A [Track] carries no file path, and
     * TrackShareHelper.shareTrack has nowhere to look for one: it finds no
     * download row and no cache entry for a scanned file, and falls through to
     * *downloading the track from Qobuz* — which fails, and reports "No file
     * available to share" about a file sitting on the user's phone. Every
     * screen that shares a legacy Track hit that: the player, playlists, album
     * and artist pages, Favorites, search. Only the unified context menu, which
     * has the UnifiedTrack and its path, ever worked.
     *
     * The lookup is the one already drawing the player's "Downloaded" tick —
     * see [isLocalTrack]. It was answering correctly one menu row above the
     * failure.
     */
    fun shareTrack(track: Track) {
        val unified = unifiedTrackRegistry[track.id]
        if (unified?.source is tf.monochrome.android.domain.model.PlaybackSource.LocalFile) {
            shareUnifiedTrack(unified)
            return
        }
        // The share helper would fetch the file from Qobuz by this hashed id.
        if (unified?.source is tf.monochrome.android.domain.model.PlaybackSource.Subsonic) return
        // So it would for a YouTube or SoundCloud song: only its download is shared.
        if (unified?.source is tf.monochrome.android.domain.model.PlaybackSource.Scxyt) {
            viewModelScope.launch {
                val download = libraryRepository.getDownloadedTrack(track.id)
                if (download != null) {
                    trackShareHelper.shareDownloadedTrack(download)
                } else {
                    // Not downloaded: say how to get a file, and that the link needs none.
                    val text = tf.monochrome.android.locale.AppLanguage.wrap(context).getString(R.string.share_no_file_download_first)
                    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            return
        }
        viewModelScope.launch {
            trackShareHelper.shareTrack(track)
        }
    }

    /**
     * Share [track] as a tryptify.com link that opens and plays it in Tryptify,
     * on whichever service the person it's sent to has (ShareLinks).
     */
    fun shareLink(track: Track) {
        val start = previewStartFor(track.id)
        viewModelScope.launch { shareLinks.shareTrack(track, unifiedFor(track), start) }
    }

    /**
     * Where a shared song's preview starts: where it is playing, when it is
     * the song playing (or paused), so the listener picks the moment by
     * sharing at it. Any other song starts where the server picks.
     */
    private fun previewStartFor(trackId: Long): Int? {
        if (currentTrack.value?.id != trackId) return null
        // Followed on another device: where it is playing there.
        if (followed.value != null) return tf.monochrome.android.share.ShareLinks.previewStart(positionMs.value)
        return tf.monochrome.android.share.ShareLinks.previewStart(mediaController?.currentPosition ?: positionMs.value)
    }

    /** Share a YouTube or SoundCloud song from a list as a tryptify.com link (ShareLinks). */
    fun shareUnifiedLink(track: UnifiedTrack) {
        val legacy = track.toLegacyTrack()
        val start = previewStartFor(legacy.id)
        viewModelScope.launch { shareLinks.shareTrack(legacy, track, start) }
    }

    /** Share an album page's album as a tryptify.com link (ShareLinks). */
    fun shareAlbumLink(albumId: Long, detail: tf.monochrome.android.domain.model.AlbumDetail) {
        viewModelScope.launch { shareLinks.shareAlbum(albumId, detail) }
    }

    fun shareDownloadedTrack(entity: tf.monochrome.android.data.db.entity.DownloadedTrackEntity) {
        trackShareHelper.shareDownloadedTrack(entity)
    }

    /**
     * Share the file behind a UnifiedTrack. A local track shares the scanned
     * file straight away; anything else goes through the normal resolve path.
     */
    fun shareUnifiedTrack(track: UnifiedTrack) {
        val local = track.source as? tf.monochrome.android.domain.model.PlaybackSource.LocalFile
        if (local != null) {
            trackShareHelper.shareLocalPath(local.filePath, track.title)
            return
        }
        // Registered first, as a like or a download from a list is, so
        // shareTrack knows a YouTube or SoundCloud song it has not seen played.
        val legacy = track.toLegacyTrack()
        unifiedTrackRegistry.put(legacy.id, track)
        shareTrack(legacy)
    }

    /** True when this UnifiedTrack is a file already on disk. */
    fun isLocalUnified(track: UnifiedTrack): Boolean =
        track.source is tf.monochrome.android.domain.model.PlaybackSource.LocalFile

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        viewModelScope.launch {
            libraryRepository.addTrackToPlaylist(playlistId, track)
        }
    }

    fun createPlaylist(
        name: String,
        description: String? = null,
        initialTracks: List<Track> = emptyList(),
    ) {
        viewModelScope.launch {
            // Use the id the repository returns so tracks stashed from an
            // "Add to playlist → New Playlist" flow actually land in the new
            // playlist instead of being silently dropped.
            val id = libraryRepository.createPlaylist(name, description)
            initialTracks.forEach { libraryRepository.addTrackToPlaylist(id, it) }
        }
    }

    override fun onCleared() {
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
        super.onCleared()
    }

    // --- Formatting helpers ---
    fun formatTime(ms: Long): String {
        val totalSeconds = (ms / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return "%d:%02d".format(minutes, seconds)
    }

    private companion object {
        // Only ever waited on for a tap that beat the session connection, which
        // in practice resolves in well under a second. The bound is here so a
        // service that never comes up surfaces as a playback error rather than
        // a coroutine parked forever.
        const val CONTROLLER_CONNECT_TIMEOUT_MS = 5_000L

        /** How long a seek sent to the device followed is shown before that device's own word is. */
        const val FOLLOW_SEEK_HOLD_MS = 3_000L

        /** How long the phone's own song is shown, asked for and not yet playing, before the followed one comes back. */
        const val STARTING_HERE_MS = 20_000L
    }
}

/**
 * Whether none of the app's screens is started, as the position poll reads
 * [ProcessLifecycleOwner]: CREATED while the app is in the background or the
 * screen is off. INITIALIZED means androidx.startup never set it up (the
 * manifest already switches one of its initialisers off), and the poll must
 * not then wait for a start that will never come.
 */
internal fun appScreensStopped(state: Lifecycle.State): Boolean = state == Lifecycle.State.CREATED
