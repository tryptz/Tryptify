package tf.monochrome.android.ui.player

import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.ui.navigation.trackArtistAction
import tf.monochrome.android.ui.navigation.trackAlbumAction
import tf.monochrome.android.ui.navigation.popBackStackSafe
import androidx.activity.compose.BackHandler
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import tf.monochrome.android.audio.stretch.PitchEngine
import tf.monochrome.android.audio.stretch.PitchQuality
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlin.math.abs
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import tf.monochrome.android.ui.components.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import tf.monochrome.android.ui.components.AddToPlaylistSheet
import tf.monochrome.android.ui.components.CreatePlaylistDialog
import tf.monochrome.android.ui.components.GlassPanel
import tf.monochrome.android.ui.navigation.LocalMiniPlayerGlass
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import tf.monochrome.android.ui.main.LocalImmersiveFullScreen
import tf.monochrome.android.ui.main.SystemBarsHidden
import androidx.navigation.NavController
import tf.monochrome.android.domain.model.NowPlayingViewMode
import tf.monochrome.android.domain.model.VisualLinkTargets
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.RepeatMode
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.navigation.openArtist
import tf.monochrome.android.ui.theme.ColorBlend
import tf.monochrome.android.audio.PitchRatio
import tf.monochrome.android.audio.SpeedUnit
import kotlin.math.roundToInt
import java.util.Locale
import tf.monochrome.android.ui.navigation.navigateSafe
import tf.monochrome.android.ui.navigation.navigateTool
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import tf.monochrome.android.R

/**
 * Stateful entry point for the main player. Collects every flow from
 * [PlayerViewModel], builds a flattened [MainPlayerUiState], owns the modal
 * sheets and the sleep timer, then hands a pure layout to [MainPlayerScreen].
 */
@Composable
fun MainPlayerRoute(
    navController: NavController,
    playerViewModel: PlayerViewModel,
) {
    val currentTrack by playerViewModel.currentTrack.collectAsStateWithLifecycle()
    val decodingEac3 by playerViewModel.decodingEac3.collectAsStateWithLifecycle()
    val miniGlass by playerViewModel.miniPlayerGlass.collectAsStateWithLifecycle()
    val currentUnified by playerViewModel.currentUnifiedTrack.collectAsStateWithLifecycle()
    val queue by playerViewModel.queue.collectAsStateWithLifecycle()
    val currentIndex by playerViewModel.currentIndex.collectAsStateWithLifecycle()
    val isPlaying by playerViewModel.isPlaying.collectAsStateWithLifecycle()
    val isBuffering by playerViewModel.isBuffering.collectAsStateWithLifecycle()
    // Held as State, never read with `.value` in this composable: the play head
    // ticks four times a second, and reading it here recomposed the entire
    // player — hero, glass, artwork and all — for a number only the scrubber
    // and the progress ring consume. They read it themselves, further down.
    val positionState = playerViewModel.positionMs.collectAsStateWithLifecycle()
    val durationState = playerViewModel.durationMs.collectAsStateWithLifecycle()
    val shuffleEnabled by playerViewModel.shuffleEnabled.collectAsStateWithLifecycle()
    val repeatMode by playerViewModel.repeatMode.collectAsStateWithLifecycle()
    val isLiked by playerViewModel.isCurrentTrackLiked.collectAsStateWithLifecycle()
    val playlists by playerViewModel.playlists.collectAsStateWithLifecycle()
    val downloadState by playerViewModel.currentTrackDownloadState.collectAsStateWithLifecycle()
    val isDownloadedRemote by playerViewModel.isCurrentTrackDownloaded.collectAsStateWithLifecycle()
    val isLocalTrack by playerViewModel.isCurrentTrackLocal.collectAsStateWithLifecycle()
    // A local file is already on disk — show it as on-device rather than
    // offering a download that would try to fetch it from the catalog.
    val isDownloaded = isDownloadedRemote || isLocalTrack
    val lyrics by playerViewModel.currentLyrics.collectAsStateWithLifecycle()
    val isLyricsLoading by playerViewModel.isLyricsLoading.collectAsStateWithLifecycle()
    val viewMode by playerViewModel.nowPlayingViewMode.collectAsStateWithLifecycle()
    val blurredBackground by playerViewModel.playerBlurredBackground.collectAsStateWithLifecycle()
    val playbackSpeed by playerViewModel.playbackSpeed.collectAsStateWithLifecycle()
    val preservePitch by playerViewModel.preservePitch.collectAsStateWithLifecycle()
    val pitchSemitones by playerViewModel.pitchSemitones.collectAsStateWithLifecycle()
    val pitchEngine by playerViewModel.pitchEngine.collectAsStateWithLifecycle()
    val pitchQuality by playerViewModel.pitchQuality.collectAsStateWithLifecycle()
    val speedUnit by playerViewModel.speedUnit.collectAsStateWithLifecycle()
    val trackBpm by playerViewModel.trackBpm.collectAsStateWithLifecycle()
    val compressorEnabled by playerViewModel.compressorEnabled.collectAsStateWithLifecycle()
    val inflatorEnabled by playerViewModel.inflatorEnabled.collectAsStateWithLifecycle()
    val replayGainEnabled by playerViewModel.replayGainEnabled.collectAsStateWithLifecycle()
    val crossfeedEnabled by playerViewModel.crossfeedEnabled.collectAsStateWithLifecycle()
    val autoEqEnabled by playerViewModel.autoEqEnabled.collectAsStateWithLifecycle()
    val systemWideAutoEqEnabled by playerViewModel.systemWideAutoEqEnabled.collectAsStateWithLifecycle()
    val toneControls by playerViewModel.toneControls.collectAsStateWithLifecycle()

    val visualizerSensitivity by playerViewModel.visualizerSensitivity.collectAsStateWithLifecycle()
    val visualizerBrightness by playerViewModel.visualizerBrightness.collectAsStateWithLifecycle()
    val visualizerFullscreen by playerViewModel.visualizerFullscreen.collectAsStateWithLifecycle()
    val visualizerTouchWaveform by playerViewModel.visualizerTouchWaveform.collectAsStateWithLifecycle()
    val visualizerShowFps by playerViewModel.visualizerShowFps.collectAsStateWithLifecycle()
    val visualizerEngineStatus by playerViewModel.visualizerEngineStatus.collectAsStateWithLifecycle()
    val visualizerEngineEnabled by playerViewModel.visualizerEngineEnabled.collectAsStateWithLifecycle()
    val visualizerAutoShuffle by playerViewModel.visualizerAutoShuffle.collectAsStateWithLifecycle()
    val currentVisualizerPreset by playerViewModel.currentVisualizerPreset.collectAsStateWithLifecycle()
    val visualizerPresets by playerViewModel.visualizerPresets.collectAsStateWithLifecycle()
    val visualizerFavoritePresetIds by playerViewModel.visualizerFavoritePresetIds.collectAsStateWithLifecycle()
    val visualizerFlaggedPresetIds by playerViewModel.visualizerFlaggedPresetIds.collectAsStateWithLifecycle()
    val canGoToPreviousVisualizerPreset by
        playerViewModel.canGoToPreviousVisualizerPreset.collectAsStateWithLifecycle()
    val spectrumBins by playerViewModel.spectrumAnalyzer.spectrumBins.collectAsStateWithLifecycle()
    val spectrumAnalyzerEnabled by playerViewModel.spectrumAnalyzerEnabled.collectAsStateWithLifecycle()
    val spectrumShowOnNowPlaying by playerViewModel.spectrumShowOnNowPlaying.collectAsStateWithLifecycle()
    // The cover's own view (Spectrum or Wave), on or off.
    val showNpSpectrum = spectrumAnalyzerEnabled && spectrumShowOnNowPlaying
    // The 3D spectrogram behind the player: its own switch, alone or beside
    // the cover's view (the owner, 2026-12-10). On only where it can show:
    // with the analyzer on in Settings and on a phone that draws it.
    val spectrogram3dOn by playerViewModel.spectrogram3dOn.collectAsStateWithLifecycle()
    val show3dSpectrogram = spectrogramSwitchOn(
        analyzerEnabled = spectrumAnalyzerEnabled,
        saved = spectrogram3dOn,
        supported = SPECTROGRAM_3D_SUPPORTED,
    )
    val isFullscreenActive = viewMode == NowPlayingViewMode.VISUALIZER && visualizerFullscreen
    // Whether it is drawn: not under the full-screen visualizer, which covers
    // all of it (spectrogramBehindPlayer).
    val spectrogramBackground = spectrogramBehindPlayer(on = show3dSpectrogram, fullScreenVisualizer = isFullscreenActive)

    // Tie the FFT tap to the STARTED lifecycle, not just composition, so it
    // releases when the app is backgrounded (the Visualizer/Audio effect
    // otherwise kept sampling and draining battery while off-screen) and
    // re-acquires on return. Two stakes, each its own: the cover's view wants
    // the display's spectrum; the 3D spectrogram wants only its own spectra,
    // and only while it is drawn.
    if (showNpSpectrum) {
        LifecycleStartEffect(Unit) {
            playerViewModel.acquireSpectrum()
            onStopOrDispose { playerViewModel.releaseSpectrum() }
        }
    }
    if (spectrogramBackground) {
        LifecycleStartEffect(Unit) {
            playerViewModel.acquireSpectrogram()
            onStopOrDispose { playerViewModel.releaseSpectrogram() }
        }
    }

    // --- Local UI state owned by the route ---
    // The square cover is the only hero the player offers now; the visualizer
    // swaps it out below on its own.
    val heroStyle = PlayerHeroStyle.Square
    var showLyricsSheet by rememberSaveable { mutableStateOf(false) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var showPresetSheet by rememberSaveable { mutableStateOf(false) }
    var showSpeedSheet by rememberSaveable { mutableStateOf(false) }
    var showSleepSheet by rememberSaveable { mutableStateOf(false) }
    var showPipelineSheet by rememberSaveable { mutableStateOf(false) }
    var showConnectSheet by rememberSaveable { mutableStateOf(false) }
    val connectViewModel: ConnectViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val connectState by connectViewModel.state.collectAsStateWithLifecycle()
    // Another device's song, followed: this player is that song's then, its
    // cover, lyrics, timeline and controls (PlayerViewModel.followed). The
    // Connect panel used to be opened over the player for it, with the
    // phone's own paused song behind.
    val followed by playerViewModel.followed.collectAsStateWithLifecycle()
    // Overflow › "Add to playlist" and the create-playlist follow-up it opens.
    // Held as the pending track rather than a flag so the follow-up dialog
    // still knows what to add after the picker sheet is gone.
    var addToPlaylistFor by remember { mutableStateOf<Track?>(null) }
    var showSongMenu by remember { mutableStateOf(false) }
    var createPlaylistFor by remember { mutableStateOf<Track?>(null) }
    // Sleep timer lives in PlayerViewModel (shared, nav-host-scoped) so the
    // countdown keeps running when this destination leaves composition.
    val sleepMinutes by playerViewModel.sleepTimerMinutes.collectAsStateWithLifecycle()
    // The countdown ticks every second, but only its minute is shown: derived,
    // so the route recomposes when the minute turns over, not with every tick.
    val sleepRemainingMsState = playerViewModel.sleepTimerRemainingMs.collectAsStateWithLifecycle()
    val sleepRemainingMinutes by remember(sleepRemainingMsState) {
        derivedStateOf { ((sleepRemainingMsState.value + 59_999) / 60_000).toInt() }
    }

    // Expanded lyrics: the SAME hero lyric surface grows to full-bleed while
    // MainPlayerScreen collapses the player chrome — no separate overlay.
    // Synced-only: lyrics without timestamps never expand, and losing sync
    // (track change, unsynced source) or leaving lyrics mode collapses.
    val legacyPlayer = tf.monochrome.android.performance.LocalLowPerformance.current.legacyPlayer
    var lyricsExpanded by rememberSaveable { mutableStateOf(false) }
    // The legacy layout has no expanded-lyrics state — it never collapses its
    // chrome — so expansion is disabled there rather than left to flip an
    // invisible flag. Without this the hero still toggled it: nothing moved on
    // screen, but the BackHandler below then swallowed a back press and the
    // player wouldn't close.
    val lyricsCanExpand = lyrics?.isSynced == true && !legacyPlayer
    LaunchedEffect(viewMode, lyricsCanExpand) {
        if (viewMode != NowPlayingViewMode.LYRICS || !lyricsCanExpand) lyricsExpanded = false
    }
    BackHandler(enabled = lyricsExpanded) { lyricsExpanded = false }

    LaunchedEffect(isPlaying) { playerViewModel.setVisualizerPlaybackPaused(!isPlaying) }

    // Surface stream-resolution failures (offline / dead instance) that the
    // ViewModel now reports instead of silently looping.
    val playbackError by playerViewModel.playbackError.collectAsStateWithLifecycle()
    val playbackErrorContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(playbackError) {
        playbackError?.let {
            android.widget.Toast.makeText(playbackErrorContext, playbackErrorContext.getString(it), android.widget.Toast.LENGTH_SHORT).show()
            playerViewModel.clearPlaybackError()
        }
    }

    val lyricsFx by playerViewModel.lyricsFx.collectAsStateWithLifecycle()
    val visualLinks by playerViewModel.visualLinks.collectAsStateWithLifecycle()
    val liveSpeed by playerViewModel.liveSpeed.collectAsStateWithLifecycle()
    val playerGlass by playerViewModel.playerGlass.collectAsStateWithLifecycle()
    val playerDynamicColor by playerViewModel.playerDynamicColor.collectAsStateWithLifecycle()
    val dynamicColors by playerViewModel.dynamicColors.collectAsStateWithLifecycle()

    val extractedColors = rememberAlbumColors(currentTrack?.coverUrl)
    // Player tint follows album art only when BOTH the master "Dynamic Colors"
    // switch and the player-specific toggle are on — so turning off Dynamic
    // Colors makes the whole player static (background, glow, accents,
    // glass), not just the app-wide theme. Otherwise the theme primary drives
    // the same pipeline.
    val themeAccent = MaterialTheme.colorScheme.primary
    val albumColors = if (dynamicColors && playerDynamicColor) {
        extractedColors
    } else {
        AlbumColors(dominant = themeAccent, vibrant = themeAccent)
    }
    // Background wash and every accent that reads `vibrant` — hero ring,
    // spectrum, glass tint — cross over together, over the "Blend Between
    // Tracks" length. Both used to run on fixed tweens (1800ms and 1300ms),
    // which meant the player finished repainting while a 6s blend was still
    // half the previous track. Linear for the same reason the palette is: it
    // is pacing an audio crossfade, not decorating a tap.
    val colorTransitionMs by playerViewModel.colorTransitionMs.collectAsStateWithLifecycle()
    val colorBlendMs = tf.monochrome.android.ui.theme.motionMillis(
        ColorBlend.millisFor(colorTransitionMs)
    )
    // Lets the artwork tell a skip from a song ending; see MorphingCoverArt.
    val userTrackChanges by playerViewModel.userTrackChanges.collectAsStateWithLifecycle()
    // Held as State and never read in this body. Each frame of the fade (half
    // a second by default, up to eight) changes both colours, and read here
    // they recomposed the whole route with every frame. They are read where
    // they are used instead: the screen call, the hero slot, the glass locals
    // and the system bars, each in a scope of its own, and the god rays' light
    // reads its colour in the draw phase.
    val dominantFade = androidx.compose.animation.animateColorAsState(
        targetValue = albumColors.dominant,
        animationSpec = androidx.compose.animation.core.tween(
            durationMillis = colorBlendMs,
            easing = androidx.compose.animation.core.LinearEasing,
        ),
        label = "playerBackground",
    )
    val vibrantFade = androidx.compose.animation.animateColorAsState(
        targetValue = albumColors.vibrant,
        animationSpec = androidx.compose.animation.core.tween(
            durationMillis = colorBlendMs,
            easing = androidx.compose.animation.core.LinearEasing,
        ),
        label = "playerAccent",
    )
    val spectrumColor = MaterialTheme.colorScheme.primary
    val waveCandySettings by playerViewModel.waveCandy.collectAsStateWithLifecycle()
    val waterfallSettings by playerViewModel.spectrumWaterfall.collectAsStateWithLifecycle()
    val spectrogram3dSettings by playerViewModel.spectrogram3d.collectAsStateWithLifecycle()
    // The 3D spectrogram's feed, read where it is drawn: not collected, so a
    // new analysis recomposes nothing here.
    val spectrogramFeed: () -> FloatArray = remember(playerViewModel) {
        { playerViewModel.spectrumAnalyzer.spectrogramBins.value }
    }
    // The cover's view (Spectrum, Wave Candy, 3D spectrogram), read here so
    // the Lyrics view can keep it under the lyrics. Saved
    // (PlayerViewModel.coverVisual): held only in this composable, it was
    // back on the first view every time the player or the app was left.
    val coverVisual by playerViewModel.coverVisual.collectAsStateWithLifecycle()

    // OR'd with the app-wide setting so leaving the visualiser doesn't hand the
    // status bar back to someone who asked for full screen everywhere.
    SystemBarsHidden(isFullscreenActive || LocalImmersiveFullScreen.current)
    PlayerSystemBarAppearance(dominantFade)

    // --- Sheets ---
    if (showLyricsSheet) {
        // The sheet is composed here, outside the player's provider below, so
        // it used to read the defaults: no Bluetooth delay, the stock font and
        // size, 1x speed. It gets the listener's own settings handed in.
        CompositionLocalProvider(
            LocalLyricsFx provides lyricsFx,
            LocalPlaybackSpeed provides liveSpeed,
        ) {
            LyricsSheet(
                lyrics = lyrics,
                isLoading = isLyricsLoading,
                positionMs = playerViewModel.positionMs,
                onSeekTo = playerViewModel::seekTo,
                onDismiss = { showLyricsSheet = false },
            )
        }
    }
    if (showQueueSheet) {
        QueueSheet(playerViewModel = playerViewModel, onDismiss = { showQueueSheet = false })
    }
    // The preset browser is NOT called here with its siblings either, and for
    // the same reason as the speed panel below: it goes to the `overlay` slot so
    // it renders beside the player's haze source and can blur the visualizer it
    // is picking presets for.
    // The speed panel is NOT called here with its siblings. It is handed to
    // MainPlayerScreen's `overlay` slot below so it renders inside the player's
    // own window, next to the haze source — the only place a pane can actually
    // blur this screen. See SpeedPanel.
    if (showSleepSheet) {
        SleepTimerSheet(
            activeMinutes = sleepMinutes,
            remainingMinutes = sleepRemainingMinutes,
            onSelect = { playerViewModel.setSleepTimer(it) },
            onDismiss = { showSleepSheet = false },
        )
    }

    addToPlaylistFor?.let { pending ->
        AddToPlaylistSheet(
            playlists = playlists,
            onDismiss = { addToPlaylistFor = null },
            onPlaylistSelected = { playlist ->
                playerViewModel.addTrackToPlaylist(playlist.id, pending)
                addToPlaylistFor = null
            },
            onCreateNew = {
                addToPlaylistFor = null
                createPlaylistFor = pending
            },
        )
    }
    createPlaylistFor?.let { pending ->
        CreatePlaylistDialog(
            onDismiss = { createPlaylistFor = null },
            onSubmit = { name, description ->
                playerViewModel.createPlaylist(name, description, listOf(pending))
                createPlaylistFor = null
            },
        )
    }

    // Where "3 / 12" sits: the phone's place in its own queue, or, for a
    // song followed on another device, which device plays it. That song is
    // not in this phone's queue, so a place in it would be wrong.
    val queueLabel = followed?.let { stringResource(R.string.connect_playing_on, it.deviceName) }
        ?: if (queue.isNotEmpty()) "${(currentIndex + 1).coerceAtLeast(1)} / ${queue.size}" else ""

    // ── Ambient MilkDrop ────────────────────────────────────────────────
    //
    // Never at the same time as the hero visualizer. ProjectMEngineRepository
    // refcounts its surfaces and the FIRST attachment owns the native bridge;
    // renderFrame needs that bridge's GL objects current, so a second view on
    // a second context would draw from objects it does not have. The two are
    // different compositions of the same engine, so this is not a limitation
    // anyone should feel — but it is a crash if it is ever ignored.
    //
    // Off on the legacy player too: that path is the low-performance profile,
    // which is the last place to run a GL composite behind the whole screen.
    //
    // Declared this high because three places need them: Audio tools' own
    // Visualizer chip (which has to read lit while ambient is the thing on
    // screen), the hero slot — Ambient › "Remove album cover" fades the square
    // artwork out so MilkDrop's atmosphere is the whole show — and the
    // background layer itself.
    val ambient by playerViewModel.ambientVisualizer.collectAsStateWithLifecycle()

    /**
     * What the user asked for. Drives the Audio tools chip.
     *
     * Ambient wins over the hero visualizer, not the other way round. The two
     * can never run together — see the refcount note above — and this used to
     * resolve that by standing ambient down whenever the view mode was
     * VISUALIZER. Engaging the ambient toggle then appeared to do nothing,
     * because the square hero visualizer kept the engine. Ambient is the more
     * specific request, so it takes the engine and the hero drops back to
     * artwork.
     */
    val ambientEnabled = ambient.enabled && !legacyPlayer

    // Leave VISUALIZER when ambient takes over, so the stored view mode
    // matches what is on screen. Without it the mode stays VISUALIZER behind
    // the ambient background, which silently disables the hero's swipe-to-skip
    // and leaves fullscreen latched on something no longer rendering.
    LaunchedEffect(ambientEnabled, viewMode) {
        if (ambientEnabled && viewMode == NowPlayingViewMode.VISUALIZER) {
            playerViewModel.setNowPlayingViewMode(NowPlayingViewMode.COVER_ART)
        }
    }

    // Preparing the engine is a first-run preset install on its own dispatcher.
    // Ask for it as soon as ambient is switched on: the only other callers are
    // the fullscreen visualizer and Settings, so with ambient on over the cover
    // art nothing had asked, and the overlay attached to an engine that had not
    // started installing.
    LaunchedEffect(ambientEnabled) {
        if (ambientEnabled) playerViewModel.visualizerRepository.requestPrepare()
    }

    /**
     * What can actually be drawn.
     *
     * Attaching the overlay before the engine is ready put a TextureView's GL
     * setup and the native init in the middle of the player's open animation —
     * the player stuttered, waiting on a visualizer that had not loaded. Until
     * it is ready the ordinary blurred backdrop stands in and the cover stays
     * put, so opening is instant and MilkDrop arrives when it is genuinely
     * able to draw.
     */
    val ambientActive = ambientEnabled && visualizerEngineStatus.isNativeReady

    // Every reason the ambient visualizer can fail to appear is a boolean in
    // this one expression, and none of them was observable. "It is not turning
    // on" could be the setting, the legacy-player exclusion, or an engine that
    // never reported ready — three very different bugs that look identical on
    // screen. Logged on change only, so it is one line per transition rather
    // than one per recomposition.
    LaunchedEffect(ambientEnabled, legacyPlayer, ambient.hideCover, ambientActive) {
        android.util.Log.i(
            "AmbientVisualizer",
            "gate: setting=${ambient.enabled} legacyPlayer=$legacyPlayer " +
                "nativeReady=${visualizerEngineStatus.isNativeReady} " +
                "hideCover=${ambient.hideCover} -> active=$ambientActive",
        )
    }

    /**
     * Audio tools' Visualizer chip. One lambda for both layouts — the glass and
     * legacy players wire these controls twice, and this file already carries a
     * scar from a parameter added to one branch and not the other.
     */
    val onVisualizerToggle: () -> Unit = {
        when {
            // On means the ambient background, off means no visualizer. The
            // chip never hands over the square hero MilkDrop.
            //
            // It used to: ambient on -> tap -> ambient off -> tap -> square
            // visualizer. Reading that as a three-state cycle is a mistake —
            // the two are not peers. Ambient is a property of the player's
            // background, the hero one replaces the artwork, and someone who
            // has chosen the background one is not asking to be offered the
            // other on the next tap. Worse, that second tap left the ambient
            // *setting* switched off behind it, so the chip had quietly
            // undone a Settings toggle the user had deliberately turned on.
            //
            // Tests the setting, not ambientActive, so it works mid-load
            // rather than waiting for the engine to come up.
            ambientEnabled ->
                playerViewModel.setAmbientVisualizerEnabled(false)
            // The legacy player cannot host the ambient overlay (see
            // ambientEnabled), so there — and only there — the chip still
            // means the hero visualizer, which is the only one it can show.
            legacyPlayer ->
                playerViewModel.setNowPlayingViewMode(
                    if (viewMode == NowPlayingViewMode.VISUALIZER) {
                        NowPlayingViewMode.COVER_ART
                    } else {
                        NowPlayingViewMode.VISUALIZER
                    }
                )
            else -> {
                playerViewModel.setAmbientVisualizerEnabled(true)
                // Ambient wins over the hero visualizer, and the effect above
                // enforces that — but it runs after composition. Standing the
                // hero one down here keeps the swap to a single frame.
                if (viewMode == NowPlayingViewMode.VISUALIZER) {
                    playerViewModel.setNowPlayingViewMode(NowPlayingViewMode.COVER_ART)
                }
            }
        }
    }

    val state = MainPlayerUiState(
        track = currentTrack,
        sourceType = currentUnified?.sourceType,
        artists = currentUnified?.artists ?: emptyList(),
        qualityBadge = currentUnified?.qualityBadge,
        channelBadge = currentUnified?.channelBadge ?: currentTrack?.channelBadge,
        isThxSpatialAudio = currentUnified?.isThxSpatialAudio ?: currentTrack?.isThxSpatialAudio ?: false,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isLiveStream = currentUnified?.source is
            tf.monochrome.android.domain.model.PlaybackSource.RadioStream,
        isLiked = isLiked,
        playbackSpeed = playbackSpeed,
        shuffleEnabled = shuffleEnabled,
        repeatMode = repeatMode,
        viewMode = viewMode,
        audioQuality = currentTrack?.audioQuality,
        outputLabel = stringResource(R.string.output_default),
        soundLabel = "AutoEQ",
        // In the listener's own unit. This was the raw ratio, so a speed set
        // in semitones read as "+3 st" in the panel and "1.19x" here.
        speedLabel = speedUnit.format(playbackSpeed, trackBpm),
        sleepTimerLabel = if (sleepMinutes > 0) stringResource(R.string.minutes_short, sleepRemainingMinutes) else stringResource(R.string.state_off),
        sleepTimerActive = sleepMinutes > 0,
        queueLabel = queueLabel,
        // Where the fade is heading. The screen is handed the colours of this
        // frame of it at its call below (`shownState`), so this body does not
        // read the fade; nothing here reads these.
        albumColors = albumColors,
        colorBlendMs = colorBlendMs,
        // Lit for what the chip actually controls: ambient on the glass
        // player, the hero view mode on the legacy one. Tracking both
        // everywhere would light the chip over a square visualizer it no
        // longer turns off, so a tap would appear to do nothing.
        // ambientEnabled, not ambientActive: the chip reflects the setting, so
        // it reads lit the moment ambient is switched on rather than waiting
        // for the engine to finish loading.
        visualizerActive = if (legacyPlayer) {
            viewMode == NowPlayingViewMode.VISUALIZER
        } else {
            ambientEnabled
        },
        waveformActive = showNpSpectrum,
        compressorEnabled = compressorEnabled,
        inflatorEnabled = inflatorEnabled,
        crossfeedEnabled = crossfeedEnabled,
        replayGainEnabled = replayGainEnabled,
        autoEqEnabled = autoEqEnabled,
        systemWideAutoEqEnabled = systemWideAutoEqEnabled,
        toneControls = toneControls,
    )

    // Bass-reactive lyrics: one shared pulse (single analyzer stake) drives
    // both the active line's pump and the full-screen glow layer; the line
    // registry carries the active line's screen bounds to that layer, so the
    // glow draws with NO clipping ancestor and can never be cut by a canvas.
    val glyphAnchors = remember { LyricGlyphAnchors() }
    val albumArtAnchor = remember { LyricGlyphAnchors() }
    val lyricsBeatOn = viewMode == NowPlayingViewMode.LYRICS && lyricsFx.bassReact > 0.01f
    // The same reactive glow can bloom behind the album cover in cover-art view
    // when the Studio toggle is on. Cover-art and lyrics views are mutually
    // exclusive, so both share ONE pulse / analyzer stake — never two FFT taps.
    val albumGlowOn = lyricsFx.glowBehindArt && lyricsFx.bassReact > 0.01f &&
        // A halo at zero brightness is the same case as the legacy guard below:
        // drawArtGlow returns immediately, so staking the tap buys nothing.
        // A linked brightness can rise from zero, so a link keeps it staked.
        (lyricsFx.effectiveArtGlowBrightness > 0.001f ||
            visualLinks.any { it.target == "lyrics.artGlowBrightness" && !it.paused }) &&
        viewMode == NowPlayingViewMode.COVER_ART &&
        // Only MainPlayerScreen is handed the fxUnderlay that draws this glow.
        // Without the guard the legacy layout still staked the FFT tap and woke
        // on every frame to compute a pulse nothing would ever draw — the exact
        // cost the legacy player exists to avoid.
        !legacyPlayer
    val beatOn = lyricsBeatOn || albumGlowOn
    val beatPulse: androidx.compose.runtime.State<Float>? =
        if (beatOn) rememberBassPulse(playerViewModel.spectrumAnalyzer, lyricsFx) else null
    // The visual settings that follow the music here: the lyrics' only while
    // the lyrics are what the player shows (that is where they are drawn),
    // apart from the cover glow's, which is drawn in cover-art view; the
    // player's own controls' whenever the player is up, the ambient
    // visualizer's while it is the background. The UI panels and the CRT
    // effect follow the app's own driver, which shows through this one.
    val appLive = LocalVisualLinks.current
    val lyricsShown = viewMode == NowPlayingViewMode.LYRICS
    // The 3D spectrogram's own links run while it is drawn, behind the
    // player; the ambient visualizer's while it plays.
    val spectrogramShown = spectrogramBackground
    val playerLinks = remember(visualLinks, lyricsShown, ambientActive, spectrogramShown) {
        visualLinks.filter {
            it.target.startsWith("player.") ||
                (lyricsShown && it.target.startsWith("lyrics.")) ||
                it.target in VisualLinkTargets.COVER_KEYS ||
                (ambientActive && it.target.startsWith("visualizer.") && !VisualLinkTargets.isSpectrogramKey(it.target)) ||
                (spectrogramShown && VisualLinkTargets.isSpectrogramKey(it.target))
        }
    }
    val visualLive = rememberVisualLinkDriver(
        tap = playerViewModel.spectrumAnalyzer,
        links = playerLinks,
        active = true,
        delayMs = LocalOutputSyncMs.current,
        parent = appLive,
    )
    androidx.compose.runtime.LaunchedEffect(beatOn) {
        LyricsDebug.log("beat engine ${if (beatOn) "on (the links' analysis)" else "off"}")
        if (!beatOn) { glyphAnchors.reset(); albumArtAnchor.reset() }
    }
    // Log the active lyrics-FX configuration whenever it changes, and when the
    // lyrics view is entered/left — so the Debug Log shows exactly what the
    // lyric renderer is running.
    androidx.compose.runtime.LaunchedEffect(lyricsFx) { LyricsDebug.log(LyricsDebug.summary(lyricsFx)) }
    androidx.compose.runtime.LaunchedEffect(viewMode == NowPlayingViewMode.LYRICS) {
        LyricsDebug.log("view mode: ${if (viewMode == NowPlayingViewMode.LYRICS) "LYRICS active" else "lyrics inactive"}")
    }

    // Hero dissolve progress (album/visualizer <-> lyrics), hoisted so the slot
    // stays full-width for the WHOLE fade — otherwise leaving lyrics snapped the
    // still-visible lyric surface from full-width back to the square instantly.
    val lyricsProgress by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (viewMode == NowPlayingViewMode.LYRICS) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 450),
        label = "lyricsHeroDissolve",
    )
    // Slot is the full-width lyric rectangle whenever the lyric surface is at all
    // visible (dissolving in or out). derivedStateOf flips only at the threshold.
    val lyricsSlotWide by remember { derivedStateOf { lyricsProgress > 0.001f } }

    // The cover as shader input for the glass, so panes refract the artwork
    // itself rather than the field the shader reconstructs. Only loaded while
    // the blurred background is on — that is the only time the artwork is what
    // is actually behind them.
    val backdropArt = rememberBackdropArt(currentTrack?.coverUrl, blurredBackground)

    // The lyrics' light and shadow belong to the background, under the glass
    // UI (LyricBackdropFx, in fxUnderlay below). The lyric view sends a copy
    // of its letters here; the light is made here so the backdrop, the lyric
    // glass and the shadow share one. The legacy layout has no fxUnderlay to
    // draw it in, so it gets no backdrop and its lyric view draws both itself.
    val lyricLetters = remember { LyricLetterCapture() }
    val lyricsRayLight = if (!legacyPlayer && lyricsSlotWide) {
        rememberLyricRayLight(
            accentOf = remember(vibrantFade) { { vibrantFade.value } },
            pulse = beatPulse,
            // Remembered: a new lambda each recomposition was a new light (and a
            // new backdrop and render effects) each time the player recomposed.
            band = remember(lyricLetters) { { lyricLetters.bandInRoot() } },
            lettersBox = remember(lyricLetters) { { lyricLetters.boxInRoot } },
            fx = lyricsFx,
            debugName = "player",
            // Out until something is sung, and when it is over.
            level = remember(lyricLetters) { { lyricLetters.lightLevel() } },
            // Built out here, before the provider below, so it is handed the
            // links rather than reading them from a local it is not inside.
            live = visualLive,
        )
    } else {
        null
    }
    val lyricBackdrop = if (legacyPlayer) null else remember(lyricLetters, lyricsRayLight) {
        LyricBackdrop(lyricLetters, lyricsRayLight)
    }

    CompositionLocalProvider(
        LocalLyricBackdrop provides lyricBackdrop,
        LocalLyricsFx provides lyricsFx,
        LocalVisualLinks provides visualLive,
        LocalPlaybackSpeed provides liveSpeed,
        LocalLyricsSpectrum provides playerViewModel.spectrumAnalyzer,
        LocalLyricGlyphAnchors provides glyphAnchors.takeIf { lyricsBeatOn },
        LocalBeatPulse provides beatPulse,
        LocalSpectrogramBins provides spectrogramFeed,
        LocalSpectrogramFeed provides playerViewModel.spectrumAnalyzer.spectrogramFeed,
        // The transport buttons' refractive glass parameters (Studio › Player Glass).
        LocalPlayerGlass provides playerGlass,
        LocalGlassArea provides LinkArea.PLAYER,
    ) {
    // What is behind the glass and what it stands over, from this frame of the
    // colour fade. Provided in a scope of their own so the fade recomposes the
    // panes that read them and not this whole body.
    PlayerGlassColors(
        blurredBackground = blurredBackground,
        art = backdropArt,
        dominant = dominantFade,
        vibrant = vibrantFade,
    ) {
    // topBar and hero are content, not chrome — the artwork, lyrics, queue and
    // visualizer are the same whichever layout is drawing around them. Hoisted
    // into slots so both the current and the legacy screen are handed one copy
    // instead of the hero being forked along with the chrome.
    val openedSaved by playerViewModel.openedSaved.collectAsStateWithLifecycle()
    val openedUnified = playerViewModel.unifiedFor(currentTrack)?.takeIf { playerViewModel.isOpenedFile(currentTrack) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val topBarSlot: @Composable () -> Unit = {
        PlayerTopBar(
            speedLabel = state.speedLabel,
            onCollapse = { navController.popBackStackSafe() },
            onOutputClick = { showPipelineSheet = true },
            onDevicesClick = { showConnectSheet = true },
            devicesOnline = connectState.devices.any { it.id != connectViewModel.myId },
            onSpeedClick = { showSpeedSheet = true },
            onMoreClick = { showSongMenu = true },
        )
    }

    // The ⋮: the playing song's menu, the same glass pane a song row opens
    // (TrackContextMenu), with the same actions. Under them, what belongs to
    // the player rather than the song. It used to be a Material dropdown of
    // its own with half the actions, and no Like, Track info or Trypt Mania.
    val menuTrack = currentTrack
    if (showSongMenu && menuTrack != null) {
        val menuUnified = playerViewModel.unifiedFor(menuTrack)
        // "Add to library", while a song opened from another app plays and is not in the library yet.
        val addOpenedToLibrary: (() -> Unit)? = openedUnified?.takeIf { it.id !in openedSaved }?.let { track ->
            {
                playerViewModel.addOpenedToLibrary(track) { outcome ->
                    val message = when (outcome) {
                        is tf.monochrome.android.data.opened.OpenedAudioRepository.Added.Saved ->
                            context.getString(R.string.opened_added_where, outcome.folder)
                        is tf.monochrome.android.data.opened.OpenedAudioRepository.Added.Failed ->
                            context.getString(R.string.opened_add_failed) + " · " +
                                context.getString(tf.monochrome.android.ui.opened.reasonFor(outcome.failure))
                    }
                    android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }
        tf.monochrome.android.ui.components.TrackContextMenu(
            track = menuTrack,
            isLiked = isLiked,
            onDismiss = { showSongMenu = false },
            onPlayNext = { playerViewModel.playNext(menuTrack) },
            onAddToQueue = { playerViewModel.addToQueue(listOf(menuTrack)) },
            onToggleLike = playerViewModel::toggleLikeCurrentTrack,
            onAddToPlaylist = { addToPlaylistFor = menuTrack },
            // A file on the phone has nothing to download, as in every list.
            onDownloadTrack = if (isLocalTrack) null else ({ playerViewModel.downloadTrack(menuTrack) }),
            // How the download stands: its progress, done, or failed.
            downloadLabel = playerDownloadLabel(downloadState, isDownloaded),
            onShareFile = { playerViewModel.shareTrack(menuTrack) },
            onShareLink = { playerViewModel.shareLink(menuTrack) },
            onGoToAlbum = navController.trackAlbumAction(menuTrack, menuUnified),
            onGoToArtist = navController.trackArtistAction(menuTrack, menuUnified),
            // A library file's own path: Track info reads its tags from it.
            filePath = (menuUnified?.source as? tf.monochrome.android.domain.model.PlaybackSource.LocalFile)?.filePath,
            extraActions = { dismiss ->
                val on = MaterialTheme.colorScheme.primary
                tf.monochrome.android.ui.components.SongMenuItem(
                    icon = Icons.Default.Shuffle,
                    label = stringResource(if (shuffleEnabled) R.string.shuffle_on else R.string.shuffle_off),
                    tint = on.takeIf { shuffleEnabled },
                    onClick = { playerViewModel.toggleShuffle(); dismiss() },
                )
                tf.monochrome.android.ui.components.SongMenuItem(
                    icon = if (repeatMode == RepeatMode.ONE) Icons.Default.RepeatOne else Icons.Default.Repeat,
                    label = stringResource(
                        when (repeatMode) {
                            RepeatMode.OFF -> R.string.repeat_off
                            RepeatMode.ONE -> R.string.repeat_one
                            RepeatMode.ALL -> R.string.repeat_all
                        }
                    ),
                    tint = on.takeIf { repeatMode != RepeatMode.OFF },
                    onClick = { playerViewModel.cycleRepeatMode(); dismiss() },
                )
                if (addOpenedToLibrary != null) {
                    tf.monochrome.android.ui.components.SongMenuItem(
                        icon = Icons.Default.LibraryAdd,
                        label = stringResource(R.string.opened_add),
                        onClick = { addOpenedToLibrary(); dismiss() },
                    )
                }
                // Not for a song followed on another device: the editor times
                // the phone's own song against the phone's own player.
                if (followed == null) tf.monochrome.android.ui.components.SongMenuItem(
                    icon = Icons.Default.EditNote,
                    label = stringResource(R.string.action_edit_lyrics),
                    onClick = { navController.navigateTool(Screen.LyricsEditor); dismiss() },
                )
                tf.monochrome.android.ui.components.SongMenuItem(
                    icon = Icons.Default.AutoAwesome,
                    label = stringResource(R.string.player_visuals_studio),
                    onClick = { navController.navigateTool(Screen.LyricsFxStudio); dismiss() },
                )
                tf.monochrome.android.ui.components.SongMenuItem(
                    icon = Icons.Default.Settings,
                    label = stringResource(R.string.settings),
                    onClick = { navController.navigateTool(Screen.Settings, Screen.Settings.createRoute()); dismiss() },
                )
            },
        )
    }
    // Ambient › "Remove album cover": the preset row fades itself out after a
    // few seconds so the atmosphere is unobstructed, and a tap on the space the
    // cover vacated brings it back.
    //
    // Attached to the hero *region* (via MainPlayerScreen's heroRegionModifier)
    // rather than to the hero slot. The slot is the inscribed square — side =
    // min(width, height) — so on a tall phone it misses the strips above and
    // below it, which to the eye are the same empty area. "Anywhere above the
    // song title" is the region, not the square.
    //
    // A pointerInput rather than a tap-catching overlay Box: an overlay would
    // sit between the finger and the hero's swipe-to-skip. As a modifier on an
    // ancestor it cooperates instead — detectTapGestures consumes the down, but
    // detectHorizontalDragGestures awaits its own with requireUnconsumed =
    // false, so the swipe still runs, and a drag consumes the movement, which
    // cancels the pending tap.
    //
    // Only attached while the row is actually on screen, so nothing new
    // consumes downs in the ordinary cover mode. lyricsSlotWide is the same
    // predicate the lyric surface is composed under.
    var ambientPresetReveal by remember { mutableIntStateOf(0) }
    val revealPresetControls =
        if (ambientActive && !lyricsSlotWide) {
            Modifier.pointerInput(Unit) { detectTapGestures { ambientPresetReveal++ } }
        } else {
            Modifier
        }

    // The 3D spectrogram is always the player's own background, along the
    // bottom of the screen, while its switch is on (spectrogramBackground,
    // above); the cover never draws a second one.
    // The words being sung light the 3D surface: the god rays' own light
    // where there is one, else the accent.
    val lyricLamp: (SpectrogramLamp) -> Unit = remember(lyricLetters, lyricsRayLight, vibrantFade) {
        { lamp ->
            lyricLetters.aim(lamp, lyricsRayLight?.color ?: lerp(vibrantFade.value, Color.White, 0.35f))
        }
    }
    // The 3D spectrogram behind the player: along the bottom of the screen,
    // edge to edge, under the title, the controls and the lyrics, which the
    // glass over it frosts and bends like the rest of what lies there. Both
    // layouts draw it in the layer under their UI.
    val spectrogramUnderlay: @Composable () -> Unit = {
        if (spectrogramBackground) {
            Box(Modifier.fillMaxSize()) {
                Spectrogram3DOverlay(
                    bins = spectrogramFeed,
                    settings = spectrogram3dSettings,
                    color = spectrumColor,
                    glow = dominantFade.value,
                    isPlaying = isPlaying,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .fillMaxHeight(SPECTROGRAM_BACKGROUND_SHARE),
                    resetKey = currentTrack?.id,
                    // Only while lyrics are up: the lyric view's light is not
                    // kept current after it leaves.
                    lyricLight = if (lyricsSlotWide) lyricLamp else null,
                )
            }
        }
    }
    val heroSlot: @Composable (Modifier) -> Unit = { heroModifier ->
        // Manual dissolve between the album art / visualizer and the lyric
        // surface (lyricsProgress is hoisted above). The built-in Crossfade
        // snapped here; an explicit alpha animation is reliable, and it lets
        // the fading art stay a centred square while the lyrics fill the
        // full-width slot.
        // Compose each side only while it is at all visible — derivedStateOf
        // flips at the thresholds, not on every animation frame, so the
        // (expensive) art/visualizer doesn't recompose mid-dissolve.
        val showAlbumHero by remember { derivedStateOf { lyricsProgress < 0.999f } }
        val showLyricsHero by remember { derivedStateOf { lyricsProgress > 0.001f } }

        // Ambient › "Remove album cover": the square art stands down (fades,
        // not pops) so the MilkDrop atmosphere is the whole show — the
        // backdrop behind is untouched. The swipe-to-skip gestures live on
        // the slot itself, so they keep working over the empty region.
        val ambientHideCoverAlpha by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (ambientActive && ambient.hideCover) 0f else 1f,
            animationSpec = tween(durationMillis = 400),
            label = "ambientHideCover",
        )

        // Composed only while something of the cover is actually visible.
        //
        // Alpha is a draw-phase property, so a hero faded to 0 still hit-tests
        // — and the cover carries its own tap target (onEnterVisualizer, at
        // PlayerHero.kt's 0.86f circle) across most of the slot. Invisible, it
        // was swallowing every tap aimed at the empty region above the song
        // title, which is where the ambient preset row asks to be tapped to
        // come back. It also meant those taps were quietly requesting the
        // square visualizer, which the "ambient wins" effect then had to undo.
        //
        // Gated on the animated alpha rather than on the setting, so the cover
        // still fades out and back in instead of popping on the frame the
        // toggle flips.
        val heroVisible = showAlbumHero && ambientHideCoverAlpha > 0.001f

        // Horizontal swipe across the hero skips tracks, matching the
        // gesture (and the 50px threshold) the mini player already uses.
        //
        // detectHorizontalDragGestures, not detectDragGestures: the
        // latter consumes vertical drags too, which would swallow the
        // pull-up that opens the audio-tools sheet and the lyric list's
        // own scrolling. Suppressed entirely in visualizer mode, where
        // horizontal drags belong to the touch waveform.
        val swipeSkipEnabled = viewMode != NowPlayingViewMode.VISUALIZER
        // Art offset, in px, driven by the finger and then animated out
        // and back in. An Animatable rather than a plain float so the
        // release animation and a mid-flight new drag can't fight: a
        // fresh snapTo cancels whatever animation is running.
        val heroOffset = remember { androidx.compose.animation.core.Animatable(0f) }
        val heroScope = rememberCoroutineScope()
        // The songs either side of this one, whose covers ride in beside it
        // as the finger moves (SwipeNeighbours). Held still from the moment
        // a swipe starts until its cover has landed: the skip moves the
        // queue, and the live pair would then be the songs either side of
        // the new one.
        // None while another device's song is followed: the songs either
        // side of it are that device's, and this phone's queue is not it. The
        // swipe still skips there.
        val following = followed != null
        val liveNeighbours = remember(queue, currentIndex, repeatMode, following) {
            if (following) SwipeNeighbours.NONE else SwipeNeighbours.of(queue, currentIndex, repeatMode)
        }
        val currentNeighbours by rememberUpdatedState(liveNeighbours)
        var swipeNeighbours by remember { mutableStateOf<SwipeNeighbours?>(null) }
        val neighbours = swipeNeighbours ?: liveNeighbours
        // The cover a committed swipe brought in, held where the playing one
        // goes while the player changes song under it and the hero's own
        // cover dissolves to it, then faded off: so the cover that slid in is
        // the one that stays, with no flash of the old one between.
        var landing by remember { mutableStateOf<Track?>(null) }
        val landingAlpha = remember { androidx.compose.animation.core.Animatable(1f) }
        val trackSwipe = Modifier.pointerInput(swipeSkipEnabled) {
            if (!swipeSkipEnabled) return@pointerInput
            val width = size.width.toFloat().coerceAtLeast(1f)
            // Commit distance. Compose's own touch slop only decides
            // when a drag *starts*; this is how far it has to travel
            // before it counts as a skip. Scaled off the art's width
            // (~22%) rather than a fixed pixel count, so it asks for the
            // same proportion of a gesture on any screen density.
            val skipThreshold = width * 0.22f
            // The neighbour's cover is in place: the playing one goes and the
            // player changes song under the landed cover, then lets it go.
            suspend fun land(track: Track, skip: () -> Unit) {
                landingAlpha.snapTo(1f)
                landing = track
                skip()
                heroOffset.snapTo(0f)
                kotlinx.coroutines.delay(MANUAL_MORPH_MS + 80L)
                landingAlpha.animateTo(0f, tween(160))
                landing = null
            }
            detectHorizontalDragGestures(
                onDragStart = { swipeNeighbours = currentNeighbours },
                onDragEnd = {
                    heroScope.launch {
                        val dx = heroOffset.value
                        val beside = swipeNeighbours ?: currentNeighbours
                        when {
                            // The next or previous cover is beside this one:
                            // carried the rest of the way in, it becomes the
                            // song.
                            dx < -skipThreshold && beside.next != null -> {
                                // A cover's width and the gap: where the next one is in place.
                                heroOffset.animateTo(-(width + NeighbourGap.toPx()), tween(200))
                                land(beside.next) { playerViewModel.skipToNext() }
                            }
                            dx > skipThreshold && beside.previous != null -> {
                                heroOffset.animateTo(width + NeighbourGap.toPx(), tween(200))
                                land(beside.previous) { playerViewModel.skipToPreviousTrack() }
                            }
                        // None to show (an end of the queue): carry the
                        // outgoing art the rest of the way off, switch
                        // track, then bring the incoming one in from the
                        // opposite edge — so the direction of travel
                        // matches the direction of the swipe.
                            dx < -skipThreshold -> {
                                heroOffset.animateTo(-width, tween(140))
                                playerViewModel.skipToNext()
                                heroOffset.snapTo(width)
                                heroOffset.animateTo(0f, tween(260))
                            }
                            dx > skipThreshold -> {
                                heroOffset.animateTo(width, tween(140))
                                playerViewModel.skipToPrevious()
                                heroOffset.snapTo(-width)
                                heroOffset.animateTo(0f, tween(260))
                            }
                            // Under the threshold: spring back, no skip.
                            else -> heroOffset.animateTo(0f, spring())
                        }
                        swipeNeighbours = null
                    }
                },
                onDragCancel = {
                    heroScope.launch {
                        heroOffset.animateTo(0f, spring())
                        swipeNeighbours = null
                    }
                },
                onHorizontalDrag = { change, amount ->
                    change.consume()
                    heroScope.launch { heroOffset.snapTo(heroOffset.value + amount) }
                },
            )
        }

        BoxWithConstraints(
            modifier = heroModifier.then(trackSwipe),
            contentAlignment = Alignment.Center,
        ) {
            if (heroVisible) {
                // `&& !ambientEnabled` is the mutual exclusion itself, not a
                // tidy-up: one boolean decides both surfaces in the same
                // composition, so the hero visualizer is gone in the very
                // frame ambient turns on. The LaunchedEffect above corrects
                // the stored view mode, but it runs after composition —
                // leaning on it would leave one frame with both attached, and
                // both attached is the crash the refcount note warns about.
                val effectiveStyle = if (
                    viewMode == NowPlayingViewMode.VISUALIZER && !ambientEnabled
                ) {
                    PlayerHeroStyle.Visualizer
                } else {
                    heroStyle
                }
                // Keep the art a centred square whenever the slot is the
                // lyric rectangle (i.e. any time lyrics are on screen,
                // including the fade-out). Bound it by the SHORTER side so the
                // dissolving art is neither stretched vertically by the taller
                // portrait slot nor pushed past the top and bottom of the
                // landscape row, which is wider than it is tall; otherwise it
                // fills the slot.
                val artMod = (if (lyricsSlotWide) {
                    if (maxWidth <= maxHeight) {
                        Modifier.fillMaxWidth().aspectRatio(1f)
                    } else {
                        Modifier.fillMaxHeight().aspectRatio(1f)
                    }
                } else {
                    Modifier.fillMaxSize()
                }).let { base ->
                    // Report the cover's screen bounds so the reactive glow
                    // can bloom behind it (only while that toggle is active).
                    if (albumGlowOn) base.onGloballyPositioned { coords ->
                        albumArtAnchor.lineCenter = coords.boundsInRoot().center
                        albumArtAnchor.lineHalf =
                            Size(coords.size.width / 2f, coords.size.height / 2f)
                    } else base
                }
                // The covers either side, at a cover's width from the playing
                // one, coming in as it goes out. Only the square and round
                // covers: the visualizer takes no swipe.
                val neighbourStyle = if (effectiveStyle == PlayerHeroStyle.CircularProgress) {
                    PlayerHeroStyle.CircularProgress
                } else {
                    PlayerHeroStyle.Square
                }
                if (swipeSkipEnabled && effectiveStyle != PlayerHeroStyle.Visualizer) {
                    listOf(neighbours.next to 1f, neighbours.previous to -1f).forEach { (track, side) ->
                        if (track != null) {
                            NeighbourCover(
                                track = track,
                                style = neighbourStyle,
                                modifier = artMod.graphicsLayer {
                                    // A cover's width and a gap away, so the two read as two covers.
                                    val step = size.width.coerceAtLeast(1f) + NeighbourGap.toPx()
                                    translationX = heroOffset.value + side * step
                                    // Seen only from the side it comes in on, and
                                    // brighter the further it has come; at rest,
                                    // nothing (in landscape it would sit beside
                                    // the art).
                                    val travelled = (heroOffset.value * -side / step).coerceIn(0f, 1f)
                                    alpha = (1f - lyricsProgress) * ambientHideCoverAlpha * travelled
                                },
                            )
                        }
                    }
                }
                PlayerHero(
                    modifier = artMod.graphicsLayer {
                        // Follows the finger, then rides the release
                        // animation out and the next cover in.
                        translationX = heroOffset.value
                        // Fade with distance so the swap happens while
                        // the art is already dim, hiding the instant at
                        // which the cover actually changes. Read in the
                        // draw phase, so a drag costs no recomposition.
                        val travelled =
                            (abs(heroOffset.value) / size.width.coerceAtLeast(1f))
                                .coerceIn(0f, 1f)
                        alpha = (1f - lyricsProgress) *
                            (1f - travelled * 0.85f) * ambientHideCoverAlpha
                    },
                    style = effectiveStyle,
                    isFullscreen = isFullscreenActive,
                    track = currentTrack,
                    // Atmos only when the track has an Atmos mix and that mix
                    // is what is decoding: a failed Atmos lookup plays stereo.
                    dolbyAtmos = currentTrack?.isDolbyAtmos == true && decodingEac3,
                    isPlaying = isPlaying,
                    progress = {
                        val d = durationState.value
                        if (d > 0) (positionState.value.toFloat() / d).coerceIn(0f, 1f) else 0f
                    },
                    albumColors = AlbumColors(dominantFade.value, vibrantFade.value),
                    blendMillis = colorBlendMs,
                    userTrackChanges = userTrackChanges,
                    visualizerSensitivity = visualizerSensitivity,
                    visualizerBrightness = visualizerBrightness,
                    visualizerEngineStatus = visualizerEngineStatus,
                    visualizerEngineEnabled = visualizerEngineEnabled,
                    visualizerShowFps = visualizerShowFps,
                    visualizerRepository = playerViewModel.visualizerRepository,
                    visualizerTouchWaveform = visualizerTouchWaveform,
                    currentVisualizerPreset = currentVisualizerPreset,
                    visualizerAutoShuffle = visualizerAutoShuffle,
                    onToggleVisualizerShuffle = playerViewModel::setVisualizerShuffle,
                    onNextPreset = playerViewModel::nextVisualizerPreset,
                    onOpenPresetBrowser = { showPresetSheet = true },
                    isPresetFavorite = currentVisualizerPreset?.id?.let { it in visualizerFavoritePresetIds } ?: false,
                    onTogglePresetFavorite = {
                        currentVisualizerPreset?.id?.let { playerViewModel.toggleVisualizerFavoritePreset(it) }
                    },
                    onToggleFullscreen = playerViewModel::toggleVisualizerFullscreen,
                    spectrumBins = { spectrumBins },
                    spectrumColor = spectrumColor,
                    waterfall = waterfallSettings,
                    spectrogram3d = spectrogram3dSettings,
                    // Behind the player whenever its switch is on, so the
                    // cover never draws one of its own.
                    spectrogramInBackground = show3dSpectrogram,
                    coverVisual = coverVisual,
                    onCoverVisual = playerViewModel::setCoverVisual,
                    spectrogramOn = show3dSpectrogram,
                    onSpectrogramOn = playerViewModel::setSpectrogram3dOn,
                    // With the analyzer off in Settings no view can show: the
                    // row is there, dimmed, and writes nothing.
                    coverViewsEnabled = spectrumAnalyzerEnabled,
                    // The album's other colour lights the 3D spectrogram's ridges from within.
                    spectrumGlow = dominantFade.value,
                    waveSettings = waveCandySettings,
                    onWaveSettings = playerViewModel::setWaveCandy,
                    showSpectrum = showNpSpectrum,
                    onToggleShowSpectrum = {
                        playerViewModel.setSpectrumShowOnNowPlaying(!spectrumShowOnNowPlaying)
                    },
                    onShowSpectrum = playerViewModel::setSpectrumShowOnNowPlaying,
                    onEnterVisualizer = { playerViewModel.setNowPlayingViewMode(NowPlayingViewMode.VISUALIZER) },
                    onExitVisualizer = { playerViewModel.setNowPlayingViewMode(NowPlayingViewMode.COVER_ART) },
                    displaceVisualizerEntry = ambientActive,
                    // The art has its own clickable, so a tap on it never
                    // reaches the region-level reveal detector — the preset row
                    // would fade after four seconds with no way back. Raising
                    // it from here brings both sets of controls up together.
                    onArtTap = { ambientPresetReveal++ },
                )
                landing?.let { track ->
                    NeighbourCover(
                        track = track,
                        style = neighbourStyle,
                        modifier = artMod.graphicsLayer {
                            alpha = (1f - lyricsProgress) * ambientHideCoverAlpha * landingAlpha.value
                        },
                    )
                }
            }
            // The 3D spectrogram under the lyrics is lit by the word being
            // sung: the lyric view is asked to follow the word for it.
            // A link on Light from the lyrics can raise it from zero, so a
            // link keeps the lamp fed as a value above zero does.
            val lampWanted = showLyricsHero && spectrogramBackground &&
                (spectrogram3dSettings.lyricLight > 0f ||
                    visualLinks.any { it.target == VisualLinkTargets.SPECTROGRAM_LYRIC_LIGHT && !it.paused })
            androidx.compose.runtime.SideEffect { lyricLetters.wantsLamp = lampWanted }
            // Spectrum or Wave, beside the 3D spectrogram behind when that is on too.
            if (showLyricsHero && lyricsFx.visualizerUnderLyrics && showNpSpectrum) {
                // Lyrics FX › Visualizer under the lyrics: the cover's
                // visualizer stays along the bottom as the art goes, and the
                // lyrics below are drawn over it.
                LyricsVisualizerBand(
                    visual = coverVisual,
                    bins = { spectrumBins },
                    color = spectrumColor,
                    glow = dominantFade.value,
                    waterfall = waterfallSettings,
                    waveSettings = waveCandySettings,
                    spectrogram3d = spectrogram3dSettings,
                    isPlaying = isPlaying,
                    resetKey = currentTrack?.id,
                    lyricLight = lyricLamp,
                    // Out to the phone's edges: expanded lyrics keep a margin
                    // for the words and stop above the navigation bar, and
                    // the visualizer is not words.
                    modifier = Modifier
                        .fillMaxSize()
                        .bleedToScreenEdges(toBottom = lyricsExpanded)
                        .graphicsLayer { alpha = lyricsProgress },
                )
            }
            if (showLyricsHero) {
                // Fx/spectrum/beat locals are provided once around the
                // whole player (see the route-level provider). Rendered on
                // top of the art so it fades in over it.
                LyricsHeroBox(
                    lyrics = lyrics,
                    isLoading = isLyricsLoading,
                    albumColors = AlbumColors(dominantFade.value, vibrantFade.value),
                    positionMs = playerViewModel.positionMs,
                    // One element, two states: compact taps expand
                    // (synced lyrics only); expanded line taps seek and
                    // gap taps collapse.
                    onSeekTo = { timeMs ->
                        if (lyricsExpanded) playerViewModel.seekTo(timeMs)
                        else if (lyricsCanExpand) lyricsExpanded = true
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = lyricsProgress }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = lyricsCanExpand,
                        ) { lyricsExpanded = !lyricsExpanded },
                )
            }

            // Ambient: the preset controls live on the visualizer hero, which
            // does not exist in this view mode, so they come here instead.
            //
            // Shown whenever ambient is running, not only once the cover is
            // gone. With the cover still up there was no way to change preset
            // from the player at all — the atmosphere was running behind the
            // artwork with its controls nowhere. Over the art they sit across
            // the bottom, which is why the art's own Visualizer button stands
            // above them in its corner (displaceVisualizerEntry, below).
            //
            // Suppressed while the lyric surface is up, since that owns the
            // slot.
            if (ambientActive && !showLyricsHero) {
                AmbientPresetControls(
                    canGoBack = canGoToPreviousVisualizerPreset,
                    onRandomPreset = playerViewModel::randomVisualizerPreset,
                    onPreviousPreset = playerViewModel::previousVisualizerPreset,
                    onNextPreset = playerViewModel::nextVisualizerPreset,
                    onOpenPresetBrowser = { showPresetSheet = true },
                    isFavorite = currentVisualizerPreset?.id
                        ?.let { it in visualizerFavoritePresetIds } ?: false,
                    onToggleFavorite = {
                        currentVisualizerPreset?.id?.let {
                            playerViewModel.toggleVisualizerFavoritePreset(it)
                        }
                    },
                    revealKey = ambientPresetReveal,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    // The two floating panels, hoisted.
    //
    // Both layouts show the same two, and the glass layout takes them through
    // MainPlayerScreen's `overlay` slot while the legacy one hangs them itself
    // — so the wiring existed twice, fourteen identical arguments each, in two
    // mutually exclusive branches. Adding a parameter to one and not the other
    // compiles perfectly and silently leaves the legacy player without the
    // control; this branch added four of them for the pitch engine, twice.
    // `overlay` is `BoxScope.() -> Unit` and the legacy branch sits in a Box,
    // so one lambda serves both.
    // The overlay draws the backdrop itself, so it needs the cover as a
    // bitmap. Only decoded while it is actually on.
    val ambientCover = rememberCoverBitmap(currentTrack?.coverUrl, enabled = ambientActive)

    val playerPanels: @Composable BoxScope.() -> Unit = {
        VisualizerPresetPanel(
            visible = showPresetSheet,
            presets = visualizerPresets,
            selectedPresetId = currentVisualizerPreset?.id,
            favoritePresetIds = visualizerFavoritePresetIds,
            flaggedPresetIds = visualizerFlaggedPresetIds,
            onPresetSelected = playerViewModel::selectVisualizerPreset,
            onToggleFavorite = playerViewModel::toggleVisualizerFavoritePreset,
            onSettingsClick = {
                navController.navigateTool(Screen.Settings, Screen.Settings.createRoute())
            },
            onDismiss = { showPresetSheet = false },
        )
        AudioPipelinePanel(
            visible = showPipelineSheet,
            track = currentUnified,
            onDismiss = { showPipelineSheet = false },
        )
        ConnectPanel(
            visible = showConnectSheet,
            onDismiss = { showConnectSheet = false },
            viewModel = connectViewModel,
        )
        SpeedPanel(
            visible = showSpeedSheet,
            speed = playbackSpeed,
            preservePitch = preservePitch,
            pitchSemitones = pitchSemitones,
            onPitchSemitonesChange = playerViewModel::setPitchSemitones,
            pitchEngine = pitchEngine,
            onPitchEngineChange = playerViewModel::setPitchEngine,
            pitchQuality = pitchQuality,
            onPitchQualityChange = playerViewModel::setPitchQuality,
            speedUnit = speedUnit,
            trackBpm = trackBpm,
            onMeasureTrackBpm = playerViewModel::measureTrackBpm,
            onTrackBpmSet = playerViewModel::setTrackBpm,
            onSpeedUnitChange = playerViewModel::setSpeedUnit,
            onSpeedChange = playerViewModel::setPlaybackSpeed,
            onPreservePitchChange = playerViewModel::setPreservePitch,
            onDismiss = { showSpeedSheet = false },
        )
    }

    // The player's source tag: the catalog the song was picked from, and where
    // its audio actually comes from when that is somewhere else.
    val playedFrom by playerViewModel.playedFrom.collectAsStateWithLifecycle()
    val trackSource = tf.monochrome.android.ui.components.LocalTrackSource.current
    // A file on a device followed has no catalog here: no tag, rather than
    // TIDAL's, which a number nobody claims would get.
    val pickedFrom = if (followed?.playableHere == false) null
    else currentUnified?.sourceType ?: state.track?.let(trackSource)
    val playerSource = pickedFrom?.let { it to playedFrom }

    Box(modifier = Modifier.fillMaxSize()) {
    androidx.compose.runtime.CompositionLocalProvider(
        tf.monochrome.android.ui.components.LocalPlayerSource provides playerSource,
    ) {
        // This frame of the colour fade, read in this lambda's own scope: the
        // screen recomposes with it, the route around it does not.
        val shownState = state.copy(albumColors = AlbumColors(dominantFade.value, vibrantFade.value))
        if (legacyPlayer) {
            // Settings › System › Performance › "Legacy player" — the pre-glass
            // layout, recovered from history. Same state, same slots; no shader,
            // no frame clock, no gravity sensor. The blurred cover layer and the
            // beat-FX underlay are not passed because neither existed then;
            // the 3D spectrogram behind the player is, as in the glass one.
            tf.monochrome.android.ui.player.legacy.LegacyMainPlayerScreen(
                underlay = spectrogramUnderlay,
                state = shownState,
                positionState = positionState,
                durationState = durationState,
                isFullscreen = isFullscreenActive,
                formatTime = playerViewModel::formatTime,
                onToggleLike = playerViewModel::toggleLikeCurrentTrack,
                onArtistClick = { artistId ->
                    navController.openArtist(currentUnified?.sourceType ?: SourceType.API, artistId)
                },
                onSeekCommit = playerViewModel::seekToFraction,
                onPrevious = playerViewModel::skipToPrevious,
                onRewind10 = playerViewModel::rewind10,
                onPlayPause = playerViewModel::togglePlayPause,
                onForward10 = playerViewModel::forward10,
                onNext = playerViewModel::skipToNext,
                onTimer = { showSleepSheet = true },
                onMixer = { navController.navigateTool(Screen.Mixer) },
                onPlaylist = { showQueueSheet = true },
                onOutput = { navController.navigateTool(Screen.Settings, Screen.Settings.createRoute()) },
                onSound = { navController.navigateTool(Screen.Equalizer) },
                onSpeed = { showSpeedSheet = true },
                onVisualizer = onVisualizerToggle,
                onWaveform = { playerViewModel.setSpectrumShowOnNowPlaying(!spectrumShowOnNowPlaying) },
                onCompressorToggle = playerViewModel::setCompressorEnabled,
                onInflatorToggle = playerViewModel::setInflatorEnabled,
                onCrossfeedToggle = playerViewModel::setCrossfeedEnabled,
                onAutoEqToggle = playerViewModel::setAutoEqEnabled,
                onLyrics = {
                    playerViewModel.setNowPlayingViewMode(
                        if (viewMode == NowPlayingViewMode.LYRICS) NowPlayingViewMode.COVER_ART
                        else NowPlayingViewMode.LYRICS
                    )
                },
                topBar = topBarSlot,
                hero = heroSlot,
                lyricsMode = lyricsSlotWide,
            )
        } else {
            MainPlayerScreen(
                miniGlass = miniGlass,
                state = shownState,
                positionState = positionState,
                durationState = durationState,
                isFullscreen = isFullscreenActive,
                formatTime = playerViewModel::formatTime,
                onToggleLike = playerViewModel::toggleLikeCurrentTrack,
                onArtistClick = { artistId, artistName ->
                    // Source-aware so a local song's artist opens the local artist
                    // page; the name rides along because a catalogue row can
                    // arrive with an id of 0 and nothing but what it is called.
                    navController.openArtist(
                        currentUnified?.sourceType ?: SourceType.API, artistId, artistName,
                    )
                },
                onSeekCommit = playerViewModel::seekToFraction,
                onPrevious = playerViewModel::skipToPrevious,
                onPlayPause = playerViewModel::togglePlayPause,
                onNext = playerViewModel::skipToNext,
                onLyrics = {
                    playerViewModel.setNowPlayingViewMode(
                        if (viewMode == NowPlayingViewMode.LYRICS) NowPlayingViewMode.COVER_ART
                        else NowPlayingViewMode.LYRICS
                    )
                },
                onShuffle = playerViewModel::toggleShuffle,
                onTimer = { showSleepSheet = true },
                onMixer = { navController.navigateTool(Screen.Mixer) },
                onPlaylist = { showQueueSheet = true },
                onSound = { navController.navigateTool(Screen.Equalizer) },
                onSpeed = { showSpeedSheet = true },
                onVisualizer = onVisualizerToggle,
                onWaveform = { playerViewModel.setSpectrumShowOnNowPlaying(!spectrumShowOnNowPlaying) },
                onCompressorToggle = playerViewModel::setCompressorEnabled,
                onInflatorToggle = playerViewModel::setInflatorEnabled,
                onCrossfeedToggle = playerViewModel::setCrossfeedEnabled,
                onCompressorOpen = { navController.navigateTool(Screen.Oxford, Screen.Oxford.createRoute(tab = 0)) },
                onInflatorOpen = { navController.navigateTool(Screen.Oxford, Screen.Oxford.createRoute(tab = 1)) },
                onCrossfeedOpen = { navController.navigateTool(Screen.Crossfeed) },
                onReplayGainToggle = playerViewModel::setReplayGainEnabled,
                onReplayGainOpen = {
                    navController.navigateTool(
                        Screen.Settings,
                        Screen.Settings.createRoute(tf.monochrome.android.ui.settings.SETTINGS_TAB_AUDIO),
                    )
                },
                onAutoEqToggle = playerViewModel::setAutoEqEnabled,
                onSystemWideAutoEqToggle = playerViewModel::setSystemWideAutoEq,
                onToneControlsChange = playerViewModel::setToneControls,
                topBar = topBarSlot,
                hero = heroSlot,
                heroRegionModifier = revealPresetControls,
                fxUnderlay = {
                    if (beatPulse != null) {
                        // Cover-art view uses the album anchor with an edge-hugging
                        // bloom; lyrics view keeps the line-anchored glow. Only one is
                        // ever active (the views are mutually exclusive).
                        LyricsFxLayer(
                            anchors = if (albumGlowOn) albumArtAnchor else glyphAnchors,
                            pulse = beatPulse,
                            accent = albumColors.vibrant,
                            fx = lyricsFx,
                            edgeHug = albumGlowOn,
                        )
                    }
                    // The lyrics' shadow and god rays, over the glow: full
                    // screen, so the shafts run on under the title, the
                    // progress tube and the glass, which frost and bend them.
                    // Faded with the lyrics.
                    if (lyricBackdrop != null && lyricsSlotWide) {
                        LyricBackdropFx(
                            backdrop = lyricBackdrop,
                            modifier = Modifier.graphicsLayer { alpha = lyricsProgress },
                        )
                    }
                    // The 3D spectrogram, behind the player.
                    spectrogramUnderlay()
                },
                lyricsExpanded = lyricsExpanded,
                // Slot stays the full-width rectangle for the whole dissolve, not just
                // while viewMode==LYRICS, so leaving lyrics doesn't snap it to square.
                lyricsMode = lyricsSlotWide,
                blurredBackground = blurredBackground,
                ambientBackground = if (ambientActive) {
                    {
                        AmbientVisualizerLayer(
                            repository = playerViewModel.visualizerRepository,
                            settings = ambient,
                            cover = ambientCover,
                            dominant = albumColors.dominant,
                            isPlaying = isPlaying,
                        )
                    }
                } else {
                    null
                },
                overlay = playerPanels,
            )
        }
    }
        // The legacy layout has no `overlay` slot and no haze source of its own,
        // so the same panels hang here instead. LocalPlayerHaze is null on that
        // path and GlassPanel falls back to plain translucent glass — the same
        // pane the modal sheet used to give everyone.
        if (legacyPlayer) {
            playerPanels()
        }
    }
    }
    }
}

/**
 * The player's glass backdrop ([LocalPlayerBackdrop]) and the ground its panes
 * work their ink out against ([LocalGlassGround]), from this frame of the
 * colour fade. Both locals are dynamic, so a new frame recomposes the panes
 * that read them and skips [content]: the route that calls this does not read
 * the fade at all.
 */
@Composable
private fun PlayerGlassColors(
    blurredBackground: Boolean,
    art: BackdropArt?,
    dominant: androidx.compose.runtime.State<Color>,
    vibrant: androidx.compose.runtime.State<Color>,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        // Tell the lyric glass what's behind it so it can lens the real album
        // tones when the blurred album background is on.
        LocalPlayerBackdrop provides PlayerBackdrop(
            blurredArt = blurredBackground,
            dominant = dominant.value,
            secondary = vibrant.value,
            art = art,
        ),
        // What the player's glass stands over: its own dark background, not the
        // theme's. Every pane works its text colour out from this.
        tf.monochrome.android.ui.components.LocalGlassGround provides playerGlassGround(dominant.value),
        content = content,
    )
}


/**
 * Hand the status and navigation bars to the player's own background.
 *
 * The app sets their appearance once, from the theme's background. That is
 * right for every other screen and wrong for this one: the player does not use
 * the theme's background, it paints the album colour washed into black. On a
 * light theme the system went on drawing dark icons, and the home indicator
 * vanished into the bottom of the gradient.
 *
 * Each bar is judged against the pixels actually under it rather than one
 * verdict for the screen, because the two ends of [dynamicPlayerBackground] are
 * nothing like each other: the top carries the album wash, the bottom is flat
 * [PlayerDesignTokens.BackgroundBlack]. Both stops are translucent, so they are
 * composited over that same black before being measured — reading the stop
 * colour neat would call a half-transparent wash far brighter than it lands.
 *
 * The blurred-artwork background, when it is on, only ever darkens both ends
 * further (black at 0.58 over the top, 0.72 over the bottom), so the gradient
 * alone is the bright case and deciding from it cannot leave a bar too light.
 *
 * Restored on the way out rather than left set, or backing out to a light theme
 * would keep the player's icons and the rest of the app would lose its own.
 */
@Composable
private fun PlayerSystemBarAppearance(albumDominant: androidx.compose.runtime.State<Color>) {
    val view = LocalView.current
    val window = (view.context as? android.app.Activity)?.window

    val ground = PlayerDesignTokens.BackgroundBlack
    // `lightBars` in the platform's sense: dark icons, for a light background.
    // Derived, so a colour fade recomposes this only on the frame the verdict
    // flips, which is the frame it flipped on when it was worked out each time.
    val lightStatus by remember(albumDominant) {
        derivedStateOf {
            val wash = lerp(albumDominant.value, Color.Black, 0.5f)
            lerp(ground, wash, wash.alpha * 0.5f).luminance() > 0.5f
        }
    }
    val lightNav = ground.luminance() > 0.5f

    DisposableEffect(lightStatus, lightNav, window, view) {
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val hadLightStatus = controller?.isAppearanceLightStatusBars
        val hadLightNav = controller?.isAppearanceLightNavigationBars
        controller?.isAppearanceLightStatusBars = lightStatus
        controller?.isAppearanceLightNavigationBars = lightNav
        onDispose {
            hadLightStatus?.let { controller?.isAppearanceLightStatusBars = it }
            hadLightNav?.let { controller?.isAppearanceLightNavigationBars = it }
        }
    }
}

/**
 * Playback speed, on glass that actually frosts the player behind it.
 *
 * This was a [ModalBottomSheet], and that is why it never hazed. A modal sheet
 * is its own window; the player's backdrop was captured into a layer belonging
 * to the window behind it, and a haze effect cannot sample a layer from another
 * window — handing the state across yields a pane frosting a picture it cannot
 * read, which paints its own base colour and reads as a solid slab. There is no
 * setting that fixes that; the pane has to move.
 *
 * So it lives in the player's window now, handed to [MainPlayerScreen]'s
 * `overlay` slot, where it is a sibling of the haze source exactly as the
 * audio-tools sheet is, and [LocalPlayerHaze] is a real backdrop to blur.
 *
 * The scrim, the slide and the swipe are the price of leaving [ModalBottomSheet]
 * behind. The panel stays mounted while [visible] is false so the exit animation
 * has something to play on — dropping it the instant it is dismissed would make
 * it vanish rather than leave.
 *
 * **Swipe to close.** A pane that arrives by sliding up from the bottom edge is
 * expected to leave by being pushed back down, and this one could only be closed
 * by the scrim or by Back — on a tall phone the scrim is a thin strip at the top
 * of the screen, which is a long reach for the gesture the thumb is already
 * making. [dragY] follows the finger downward (never up: there is nothing above
 * to reveal), the scrim thins out with it so the player shows through as the
 * panel goes, and letting go past a third of the panel's height, or with any
 * real downward flick, dismisses. Anything short of that springs back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.SpeedPanel(
    visible: Boolean,
    speed: Float,
    preservePitch: Boolean,
    pitchSemitones: Float,
    onPitchSemitonesChange: (Float) -> Unit,
    pitchEngine: PitchEngine,
    onPitchEngineChange: (PitchEngine) -> Unit,
    pitchQuality: PitchQuality,
    onPitchQualityChange: (PitchQuality) -> Unit,
    speedUnit: SpeedUnit,
    /** The track's own tempo, or null while it is being measured. */
    trackBpm: Float?,
    /** Measure the track's tempo again: a tap on the BPM number. */
    onMeasureTrackBpm: () -> Unit,
    /** The listener's own figure for the track's tempo: a long-press on it. */
    onTrackBpmSet: (Float) -> Unit,
    onSpeedUnitChange: (SpeedUnit) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onPreservePitchChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    // Ahead of the player's own Back handling while the panel is up, and out of
    // the way entirely when it is not.
    BackHandler(enabled = visible) { onDismiss() }

    val dragScope = rememberCoroutineScope()
    // How far the finger has pushed the panel down, in pixels. An Animatable
    // rather than a plain float so the spring back has something to run on.
    val dragY = remember { Animatable(0f) }
    var panelHeight by remember { mutableFloatStateOf(0f) }
    // Reset on the way IN, not on the way out: dismissing mid-drag should let
    // the exit slide continue from wherever the finger left the panel, and only
    // the next opening needs it flush with the bottom edge again.
    LaunchedEffect(visible) { if (visible) dragY.snapTo(0f) }
    val dragState = rememberDraggableState { delta ->
        dragScope.launch { dragY.snapTo((dragY.value + delta).coerceAtLeast(0f)) }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.matchParentSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Draw-phase read, so thinning the scrim under the drag costs no
                // recomposition of anything behind it.
                .graphicsLayer {
                    alpha = if (panelHeight > 0f) {
                        (1f - dragY.value / panelHeight).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                }
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        Box(
            modifier = Modifier
                .onSizeChanged { panelHeight = it.height.toFloat() }
                .graphicsLayer { translationY = dragY.value },
        ) {
        GlassPanel(
            // The real thing at last: the player's background layer, which this
            // pane is a sibling of rather than a descendant.
            hazeState = LocalPlayerHaze.current,
            // The mini player's material, like every other floating pane in the
            // app that isn't the transport itself.
            glass = LocalMiniPlayerGlass.current,
            avoidNavigationBar = false,
            // Frosted, as the audio-tools sheet is: a sheet of text over the player.
            frosted = true,
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // The swipe lives on the content, not on the box around the
                // panel. [GlassPanel] floors its own bottom sibling that
                // consumes every pointer event the panel's children did not
                // want, so a gesture handler outside the panel is handed
                // nothing but already-consumed changes and never crosses touch
                // slop. Inside, it sits above that backstop and is hit first.
                //
                // The sliders below are unaffected: they claim horizontal
                // movement and consume it, and this claims vertical, so
                // whichever way the finger goes first takes the gesture.
                .draggable(
                    state = dragState,
                    orientation = Orientation.Vertical,
                    onDragStopped = { velocity ->
                        val far = panelHeight > 0f && dragY.value > panelHeight * 0.3f
                        // Velocity is px/s and positive downward. A flick closes
                        // from anywhere; a slow drag has to clear the distance.
                        if (far || velocity > 900f) {
                            onDismiss()
                        } else {
                            dragY.animateTo(0f, spring(stiffness = 400f))
                        }
                    },
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // The panel takes its accents from the active theme. These were
            // PlayerGlowMint and a fixed magenta, which read as two neon
            // imports on every theme that isn't dark-and-cool — mint sitting
            // on a warm amber panel being the case that prompted this.
            val speedAccent = MaterialTheme.colorScheme.primary
            val muted = MaterialTheme.colorScheme.onSurfaceVariant

            // Grab bar. Half affordance, half instruction: the swipe below is
            // invisible without it, and this is the shape every sheet on the
            // platform uses to say "push me down".
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .size(width = 38.dp, height = 4.dp)
                    .background(muted.copy(alpha = 0.45f), RoundedCornerShape(percent = 50)),
            )

            // Title, readout, reset. The panel used to offer four ways to set
            // the same number at once — a slider, a semitone stepper, a row of
            // five presets and a Nightcore pill — stacked over a second engine
            // with a stepper of its own, and the whole thing ran most of the
            // screen. One control per unit now: the multiplier is a slider,
            // semitones are a stepper, and this row says where both stand.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Default.Speed,
                    contentDescription = null,
                    tint = speedAccent,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.speed),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.weight(1f))
                // Whichever unit is selected leads; another trails in small
                // type, because they answer different questions — "how much
                // faster", "how much higher", "how fast is the music now" —
                // and one control drives them all.
                val playedBpm = SpeedUnit.playedBpm(speed, trackBpm)
                Text(
                    text = when (speedUnit) {
                        SpeedUnit.BPM -> playedBpm?.let { SpeedUnit.formatBpm(it) } ?: stringResource(R.string.detecting)
                        else -> speedUnit.format(speed, trackBpm)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = speedAccent,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (speedUnit != SpeedUnit.MULTIPLIER) {
                        String.format(Locale.US, "%.2fx", speed)
                    } else if (PitchRatio.isOnSemitone(speed)) {
                        "${PitchRatio.formatSemitones(PitchRatio.nearestSemitone(speed))} st"
                    } else {
                        String.format(Locale.US, "%+.2f st", PitchRatio.semitonesFor(speed))
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = muted,
                )
                // The reset was a "Reset to 1.0x" text button on a line of its
                // own. It is one tap either way, and as an icon it costs the
                // panel nothing — disabled at 1.0x, so the row does not reflow
                // when there is nothing to undo.
                IconButton(
                    onClick = { onSpeedChange(1f) },
                    enabled = abs(speed - 1f) > 0.001f,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.speed_reset),
                        tint = speedAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Unit toggle. Not just a relabelling: in semitones the panel
            // steps whole intervals at exact 2^(n/12) ratios, so every value it
            // can reach is in tune; in BPM it steps whole beats per minute of
            // the track's detected tempo; in multiplier units the slider stays
            // continuous, for the speeds that are neither. The panel's own
            // capsule (SpeedControls.kt), like everything below it.
            SpeedSegmented(
                options = listOf(stringResource(R.string.speed_unit_multiplier), stringResource(R.string.speed_unit_semitones), "BPM"),
                selectedIndex = speedUnit.ordinal,
                accent = speedAccent,
                onSelect = { onSpeedUnitChange(SpeedUnit.entries[it]) },
                modifier = Modifier.fillMaxWidth(),
            )

            // One control, chosen by the unit.
            // Semitones step exactly, because that is the only way to hit an
            // interval by hand; BPM steps to whole beats per minute, because
            // that is how a tempo is matched; the multiplier slides, because
            // every value between is a real speed there.
            val controlModifier = Modifier.fillMaxWidth()
            when (speedUnit) {
                SpeedUnit.SEMITONES -> SpeedStepper(
                    value = PitchRatio.formatSpeed(speed, semitoneUnit = true),
                    accent = speedAccent,
                    onDecrement = { onSpeedChange(PitchRatio.step(speed, -1)) },
                    onIncrement = { onSpeedChange(PitchRatio.step(speed, 1)) },
                    decrementLabel = stringResource(R.string.semitone_down),
                    incrementLabel = stringResource(R.string.semitone_up),
                    canDecrement = PitchRatio.step(speed, -1) < speed - 0.0001f,
                    canIncrement = PitchRatio.step(speed, 1) > speed + 0.0001f,
                    modifier = controlModifier,
                )
                SpeedUnit.BPM -> {
                    val played = SpeedUnit.playedBpm(speed, trackBpm)
                    val source = trackBpm
                    fun stepTo(direction: Int): Float? =
                        if (played == null || source == null) null
                        else SpeedUnit.speedFor(SpeedUnit.stepBpm(played, direction), source)
                    val down = stepTo(-1)
                    val up = stepTo(1)
                    // The number is measured once per track and then holds. Tap it
                    // to measure again; long-press it to type the song's own
                    // tempo when the measurement got it wrong (half or double is
                    // the usual miss). Typing it leaves the speed alone — the
                    // played tempo follows from it.
                    var editingBpm by remember { mutableStateOf(false) }
                    if (editingBpm) {
                        BpmEntryDialog(
                            current = source ?: DEFAULT_TYPED_BPM,
                            onDismiss = { editingBpm = false },
                            onSet = { bpm ->
                                onTrackBpmSet(bpm)
                                editingBpm = false
                            },
                        )
                    }
                    SpeedStepper(
                        onValueClick = onMeasureTrackBpm,
                        valueClickLabel = stringResource(R.string.bpm_measure_again),
                        onValueLongPress = { editingBpm = true },
                        valueLongPressLabel = stringResource(R.string.bpm_type_song_tempo),
                        value = played?.let { "${it.roundToInt()} BPM" } ?: stringResource(R.string.detecting),
                        accent = speedAccent,
                        onDecrement = { down?.let(onSpeedChange) },
                        onIncrement = { up?.let(onSpeedChange) },
                        decrementLabel = stringResource(R.string.bpm_slower),
                        incrementLabel = stringResource(R.string.bpm_faster),
                        canDecrement = down != null && down < speed - 0.0001f,
                        canIncrement = up != null && up > speed + 0.0001f,
                        modifier = controlModifier,
                    )
                    // Hold left or right to bend the tempo smoothly; the
                    // stepper above stays for exact whole-BPM moves.
                    if (played != null && source != null) {
                        Spacer(Modifier.height(10.dp))
                        BpmNudge(
                            playedBpm = played,
                            accent = speedAccent,
                            onBpmChange = { bpm -> onSpeedChange(SpeedUnit.speedFor(bpm, source)) },
                        )
                    }
                }
                SpeedUnit.MULTIPLIER -> Slider(
                    value = speed,
                    // Full precision, snapped onto an exact semitone only
                    // when the drag already lands near one (a 0.01 grid was
                    // up to 13.5 cents off an equal-tempered interval).
                    onValueChange = { onSpeedChange(PitchRatio.snap(it)) },
                    valueRange = PitchRatio.MIN_SPEED..PitchRatio.MAX_SPEED,
                    colors = SliderDefaults.colors(
                        thumbColor = speedAccent,
                        activeTrackColor = speedAccent,
                    ),
                    modifier = controlModifier,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = stringResource(R.string.preserve_pitch), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = if (preservePitch) {
                            stringResource(R.string.preserve_pitch_on)
                        } else {
                            stringResource(R.string.preserve_pitch_off)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
                Switch(
                    checked = preservePitch,
                    onCheckedChange = onPreservePitchChange,
                    colors = tf.monochrome.android.ui.components.glassSwitchColors(),
                )
            }

            // Transposition without tempo. A different engine from the speed
            // control above: that one resamples (exact ratio, tempo follows),
            // this runs a phase vocoder (tempo stays put, and pitch lands
            // within 0.18 Hz -- the analysis block is sized for that). It costs
            // about 350 ms of latency, so it is only engaged off zero.
            //
            // The rule separates the two engines; the whole section is one row
            // now — label, readout, both steppers — where it used to be a
            // header and a stepper row of its own, which made the panel read
            // as one long list with the speed control repeated at the bottom.
            HorizontalDivider(color = muted.copy(alpha = 0.18f))
            // Six dp of gap and a readout at its natural width, not a weighted
            // one: label, value, both steppers and the reset have to share a
            // 320dp content width on a small phone, and "-24 st" given the
            // leftovers would ellipsize rather than push the row.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Default.Tune,
                    contentDescription = null,
                    tint = speedAccent,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.pitch),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(Modifier.weight(1f))
                SpeedStepper(
                    value = "${PitchRatio.formatSemitones(pitchSemitones.roundToInt())} st",
                    accent = speedAccent,
                    onDecrement = {
                        onPitchSemitonesChange((pitchSemitones.roundToInt() - 1).coerceAtLeast(-24).toFloat())
                    },
                    onIncrement = {
                        onPitchSemitonesChange((pitchSemitones.roundToInt() + 1).coerceAtMost(24).toFloat())
                    },
                    decrementLabel = stringResource(R.string.pitch_down),
                    incrementLabel = stringResource(R.string.pitch_up),
                    canDecrement = pitchSemitones.roundToInt() > -24,
                    canIncrement = pitchSemitones.roundToInt() < 24,
                    compact = true,
                )
                IconButton(
                    onClick = { onPitchSemitonesChange(0f) },
                    enabled = pitchSemitones != 0f,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.pitch_reset),
                        tint = speedAccent,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Which engine, and only once there is something to transpose.
            //
            // Not in the row above, which the comment there explains is already
            // sharing 320dp between a label, a readout, two steppers and the
            // reset; a fifth control in it would ellipsize the readout on a
            // small phone. Not always visible either -- at zero pitch nothing
            // here does anything, and a panel that shows three dead rows to
            // everyone who never transposes is how a control surface turns into
            // a wall.
            AnimatedVisibility(
                visible = pitchSemitones != 0f,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SpeedSegmented(
                        options = PitchEngine.entries.map { it.label },
                        selectedIndex = PitchEngine.entries.indexOf(pitchEngine),
                        accent = speedAccent,
                        onSelect = { onPitchEngineChange(PitchEngine.entries[it]) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = pitchEngine.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )

                    // Applies to both engines, meaning something different to
                    // each: WSOLA's grain and search radius, the vocoder's
                    // analysis block. Lower is lighter on both, which is the
                    // reason it is reachable rather than a constant -- the
                    // vocoder's block was chosen for accuracy alone and drops
                    // out on real hardware at the top setting.
                    SpeedSegmented(
                        options = PitchQuality.entries.map { it.label },
                        selectedIndex = PitchQuality.entries.indexOf(pitchQuality),
                        accent = speedAccent,
                        onSelect = { onPitchQualityChange(PitchQuality.entries[it]) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // The number that actually decides it, which is not the
                    // same number for the two engines.
                    Text(
                        text = when (pitchEngine) {
                            PitchEngine.WSOLA ->
                                stringResource(R.string.pitch_wsola_floor, pitchQuality.bassFloorHz.toString())
                            PitchEngine.VOCODER ->
                                stringResource(R.string.pitch_vocoder_error, pitchQuality.vocoderErrorHz.toString())
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = muted,
                    )
                }
            }
        }
        }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SleepTimerSheet(
    activeMinutes: Int,
    remainingMinutes: Int,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(text = stringResource(R.string.sleep_timer), style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 15, 30, 45, 60).forEach { minutes ->
                    tf.monochrome.android.ui.mixer.GlassChoiceChip(
                        label = if (minutes == 0) stringResource(R.string.state_off) else stringResource(R.string.minutes_short, minutes),
                        selected = activeMinutes == minutes,
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = { onSelect(minutes); onDismiss() },
                    )
                }
            }
            Text(
                text = if (activeMinutes > 0) {
                    pluralStringResource(R.plurals.sleep_timer_pauses_in, remainingMinutes, remainingMinutes)
                } else {
                    stringResource(R.string.sleep_timer_off)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Where the song-tempo keyboard starts when nothing has been measured yet. */
private const val DEFAULT_TYPED_BPM = 120f

/**
 * Whether the 3D spectrogram's switch is on here: the [saved] switch, where
 * the view can show at all. Not with the analyzer off in Settings
 * ([analyzerEnabled], "Show Spectrum Analyzer"), and not on a phone that
 * cannot draw it ([supported], below Android 10): a switch that came in by
 * sync from another device held the analyzer there for a view that was never
 * drawn, lit nothing, and could not be turned off from the row.
 */
internal fun spectrogramSwitchOn(analyzerEnabled: Boolean, saved: Boolean, supported: Boolean): Boolean =
    analyzerEnabled && saved && supported

/**
 * Whether the 3D spectrogram plays behind the whole player: always, while
 * its switch is [on] ([spectrogramSwitchOn]; the owner, 2026-12-09: "make the
 * 3d spectrum always behind player"), and since 2026-12-10 that switch is its
 * own, beside the cover's view, so it plays alone or with Spectrum or Wave on
 * the cover ("3d and spectrum or wave can be on at the same time or each
 * single"). It used to be one of the cover's views, and before that a
 * Settings switch with the water on the cover; [Spectrogram3DSettings.background]
 * is no longer read, but saved looks and themes still carry it. In the legacy
 * layout too ("no old layout, it just uses the new behavior", the owner):
 * it is drawn in that layout's own layer under its UI.
 *
 * Not under the full-screen visualizer ([fullScreenVisualizer]), which lies
 * over the whole player: the view was made, fed and drawn there every frame
 * (its spectra, its mesh, its shader over two fifths of the screen) with
 * none of it to be seen. Its music links and its stake in the analyzer rest
 * with it.
 */
internal fun spectrogramBehindPlayer(on: Boolean, fullScreenVisualizer: Boolean): Boolean = on && !fullScreenVisualizer
