package tf.monochrome.android.ui.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.takeOrElse
import kotlinx.coroutines.delay
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.VisualizerEngineStatus
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.ui.components.overArtScrim
import tf.monochrome.android.visualizer.ProjectMEngineRepository
import androidx.compose.ui.res.stringResource
import tf.monochrome.android.R

/** Visual treatment of the hero artwork area. */
enum class PlayerHeroStyle { Square, CircularProgress, Visualizer }

/**
 * Hero artwork area for the main player. Defaults to a large rounded-square
 * album cover; supports a circular progress-ring variant and a full-bleed
 * projectM visualizer. The visualizer mode keeps the original overlay controls.
 */
@Composable
fun PlayerHero(
    modifier: Modifier = Modifier,
    style: PlayerHeroStyle,
    isFullscreen: Boolean = false,
    track: Track?,
    /** The track is playing its Dolby Atmos mix: the quality pill says so. */
    dolbyAtmos: Boolean = false,
    isPlaying: Boolean,
    /**
     * The play head as a 0..1 fraction, as a lambda rather than a value. Only
     * the progress ring reads it, and it reads it in the draw phase — passing
     * the number itself recomposed this whole hero (and the artwork inside it)
     * four times a second on a screen where nothing else had changed.
     */
    progress: () -> Float,
    albumColors: AlbumColors,
    // How long the artwork takes to change track, and whether the change was
    // asked for. See [MorphingCoverArt].
    blendMillis: Int = MANUAL_MORPH_MS,
    userTrackChanges: Int = 0,
    visualizerSensitivity: Int,
    visualizerBrightness: Int,
    visualizerEngineStatus: VisualizerEngineStatus,
    visualizerEngineEnabled: Boolean,
    visualizerShowFps: Boolean,
    visualizerRepository: ProjectMEngineRepository,
    visualizerTouchWaveform: Boolean,
    currentVisualizerPreset: VisualizerPreset?,
    visualizerAutoShuffle: Boolean,
    onToggleVisualizerShuffle: (Boolean) -> Unit,
    onNextPreset: () -> Unit,
    onOpenPresetBrowser: () -> Unit,
    isPresetFavorite: Boolean,
    onTogglePresetFavorite: () -> Unit,
    onToggleFullscreen: () -> Unit = {},
    /**
     * A provider for the same reason as [progress]: the analyzer publishes a
     * fresh array every FFT frame, and taking the array itself recomposed
     * this whole hero at that rate. Only the overlay's frame loop calls it.
     */
    spectrumBins: (() -> FloatArray)? = null,
    spectrumColor: Color = PlayerGlowBlue,
    waterfall: tf.monochrome.android.domain.model.SpectrumWaterfallSettings = tf.monochrome.android.domain.model.SpectrumWaterfallSettings.DEFAULT,
    spectrogram3d: tf.monochrome.android.domain.model.Spectrogram3DSettings = tf.monochrome.android.domain.model.Spectrogram3DSettings.DEFAULT,
    /** 3D spectrogram › Behind the player: the player draws it as its background, and the cover leaves it out. */
    spectrogramInBackground: Boolean = false,
    /** The album's second colour: the 3D spectrogram's glow. Null takes [spectrumColor]. */
    spectrumGlow: Color? = null,
    /** The cover's view, when the player holds it; null keeps it here. */
    coverVisual: CoverVisual? = null,
    onCoverVisual: ((CoverVisual) -> Unit)? = null,
    /** The 3D spectrogram's own switch, when the player holds it; null keeps it here. */
    spectrogramOn: Boolean? = null,
    onSpectrogramOn: ((Boolean) -> Unit)? = null,
    waveSettings: tf.monochrome.android.domain.model.WaveCandySettings? = null,
    onWaveSettings: (tf.monochrome.android.domain.model.WaveCandySettings) -> Unit = {},
    showSpectrum: Boolean = true,
    onToggleShowSpectrum: () -> Unit = {},
    /** The cover's own view on or off, by its value; null toggles it with [onToggleShowSpectrum]. */
    onShowSpectrum: ((Boolean) -> Unit)? = null,
    /** The analyzer is on in Settings, so the cover's views can show; false dims the row and it writes nothing. */
    coverViewsEnabled: Boolean = true,
    onEnterVisualizer: () -> Unit = {},
    onExitVisualizer: () -> Unit = {},
    /**
     * The ambient preset row is across the bottom of the art, so the
     * visualizer-entry button moves up out of its corner. See HeroCoverArt.
     */
    displaceVisualizerEntry: Boolean = false,
    /** Raised on a tap anywhere on the art, to bring that row back with it. */
    onArtTap: () -> Unit = {},
) {
    if (style == PlayerHeroStyle.Visualizer) {
        VisualizerHero(
            modifier = modifier,
            isFullscreen = isFullscreen,
            isPlaying = isPlaying,
            track = track,
            visualizerSensitivity = visualizerSensitivity,
            visualizerBrightness = visualizerBrightness,
            visualizerEngineStatus = visualizerEngineStatus,
            visualizerEngineEnabled = visualizerEngineEnabled,
            visualizerShowFps = visualizerShowFps,
            visualizerRepository = visualizerRepository,
            visualizerTouchWaveform = visualizerTouchWaveform,
            currentVisualizerPreset = currentVisualizerPreset,
            visualizerAutoShuffle = visualizerAutoShuffle,
            onToggleVisualizerShuffle = onToggleVisualizerShuffle,
            onNextPreset = onNextPreset,
            onOpenPresetBrowser = onOpenPresetBrowser,
            isPresetFavorite = isPresetFavorite,
            onTogglePresetFavorite = onTogglePresetFavorite,
            onToggleFullscreen = onToggleFullscreen,
            spectrumBins = spectrumBins,
            spectrumColor = spectrumColor,
            waveSettings = waveSettings,
            onWaveSettings = onWaveSettings,
            showSpectrum = showSpectrum,
            onToggleShowSpectrum = onToggleShowSpectrum,
            onExitVisualizer = onExitVisualizer,
        )
        return
    }

    Crossfade(
        targetState = style,
        animationSpec = tween(durationMillis = 600),
        label = "HeroStyleCrossfade",
        modifier = modifier,
    ) { targetStyle ->
        when (targetStyle) {
            PlayerHeroStyle.CircularProgress -> CircularProgressHero(
                track = track,
                progress = progress,
                accent = albumColors.vibrant,
                blendMillis = blendMillis,
                userTrackChanges = userTrackChanges,
                onEnterVisualizer = onEnterVisualizer,
            )
            else -> SquareArtHero(
                track = track,
                dolbyAtmos = dolbyAtmos,
                isPlaying = isPlaying,
                spectrumBins = spectrumBins,
                spectrumColor = spectrumColor,
                waterfall = waterfall,
                spectrogram3d = spectrogram3d,
                spectrogramInBackground = spectrogramInBackground,
                spectrumGlow = spectrumGlow,
                coverVisual = coverVisual,
                onCoverVisual = onCoverVisual,
                spectrogramOn = spectrogramOn,
                onSpectrogramOn = onSpectrogramOn,
                waveSettings = waveSettings,
            onWaveSettings = onWaveSettings,
                showSpectrum = showSpectrum,
                onToggleShowSpectrum = onToggleShowSpectrum,
                onShowSpectrum = onShowSpectrum,
                coverViewsEnabled = coverViewsEnabled,
                blendMillis = blendMillis,
                userTrackChanges = userTrackChanges,
                onEnterVisualizer = onEnterVisualizer,
                displaceVisualizerEntry = displaceVisualizerEntry,
                onArtTap = onArtTap,
            )
        }
    }
}

@Composable
private fun SquareArtHero(
    track: Track?,
    dolbyAtmos: Boolean,
    isPlaying: Boolean,
    spectrumBins: (() -> FloatArray)?,
    spectrumColor: Color,
    waterfall: tf.monochrome.android.domain.model.SpectrumWaterfallSettings,
    spectrogram3d: tf.monochrome.android.domain.model.Spectrogram3DSettings,
    spectrogramInBackground: Boolean = false,
    spectrumGlow: Color?,
    /** The cover's view, when the player holds it; null keeps it here. */
    coverVisual: CoverVisual? = null,
    onCoverVisual: ((CoverVisual) -> Unit)? = null,
    /** The 3D spectrogram's own switch, when the player holds it; null keeps it here. */
    spectrogramOn: Boolean? = null,
    onSpectrogramOn: ((Boolean) -> Unit)? = null,
    waveSettings: tf.monochrome.android.domain.model.WaveCandySettings? = null,
    onWaveSettings: (tf.monochrome.android.domain.model.WaveCandySettings) -> Unit = {},
    showSpectrum: Boolean,
    onToggleShowSpectrum: () -> Unit,
    onShowSpectrum: ((Boolean) -> Unit)? = null,
    coverViewsEnabled: Boolean = true,
    blendMillis: Int,
    userTrackChanges: Int,
    onEnterVisualizer: () -> Unit,
    displaceVisualizerEntry: Boolean = false,
    onArtTap: () -> Unit = {},
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(PlayerDesignTokens.AlbumArtAspectRatio)
            .shadow(
                elevation = 14.dp,
                shape = RectangleShape,
                spotColor = Color.Black,
                ambientColor = Color.Black,
            ),
        shape = RectangleShape,
        color = Color.Transparent,
    ) {
        HeroCoverArt(
            track = track,
            isPlaying = isPlaying,
            spectrumBins = spectrumBins,
            spectrumColor = spectrumColor,
            waterfall = waterfall,
            spectrogram3d = spectrogram3d,
            spectrogramInBackground = spectrogramInBackground,
            spectrumGlow = spectrumGlow,
            coverVisual = coverVisual,
            onCoverVisual = onCoverVisual,
            spectrogramOn = spectrogramOn,
            onSpectrogramOn = onSpectrogramOn,
            waveSettings = waveSettings,
            onWaveSettings = onWaveSettings,
            showSpectrum = showSpectrum,
            onToggleShowSpectrum = onToggleShowSpectrum,
            onShowSpectrum = onShowSpectrum,
            coverViewsEnabled = coverViewsEnabled,
            quality = track?.audioQuality,
            dolbyAtmos = dolbyAtmos,
            blendMillis = blendMillis,
            userTrackChanges = userTrackChanges,
            onEnterVisualizer = onEnterVisualizer,
            displaceVisualizerEntry = displaceVisualizerEntry,
            onArtTap = onArtTap,
        )
    }
}

@Composable
private fun CircularProgressHero(
    track: Track?,
    progress: () -> Float,
    accent: Color,
    blendMillis: Int,
    userTrackChanges: Int,
    onEnterVisualizer: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth().aspectRatio(1f).padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val ringStroke = 8.dp
        Box(
            modifier = Modifier
                .fillMaxSize(0.86f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onEnterVisualizer,
                ),
        ) {
            MorphingCoverArt(
                trackKey = track?.id,
                coverUrl = track?.coverUrl,
                contentDescription = track?.title ?: stringResource(R.string.album_art),
                blendMillis = blendMillis,
                userTrackChanges = userTrackChanges,
                modifier = Modifier.fillMaxSize(),
                shape = CircleShape,
            )
        }
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = ringStroke.toPx()
            val inset = stroke / 2f
            drawArc(
                color = Color.White.copy(alpha = 0.18f),
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
            drawArc(
                color = accent,
                startAngle = -90f,
                sweepAngle = 360f * progress().coerceIn(0f, 1f),
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = Size(size.width - stroke, size.height - stroke),
                style = Stroke(width = stroke, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun VisualizerHero(
    modifier: Modifier,
    isFullscreen: Boolean,
    isPlaying: Boolean,
    track: Track?,
    visualizerSensitivity: Int,
    visualizerBrightness: Int,
    visualizerEngineStatus: VisualizerEngineStatus,
    visualizerEngineEnabled: Boolean,
    visualizerShowFps: Boolean,
    visualizerRepository: ProjectMEngineRepository,
    visualizerTouchWaveform: Boolean,
    currentVisualizerPreset: VisualizerPreset?,
    visualizerAutoShuffle: Boolean,
    onToggleVisualizerShuffle: (Boolean) -> Unit,
    onNextPreset: () -> Unit,
    onOpenPresetBrowser: () -> Unit,
    isPresetFavorite: Boolean,
    onTogglePresetFavorite: () -> Unit,
    onToggleFullscreen: () -> Unit,
    spectrumBins: (() -> FloatArray)?,
    spectrumColor: Color,
    waveSettings: tf.monochrome.android.domain.model.WaveCandySettings? = null,
    onWaveSettings: (tf.monochrome.android.domain.model.WaveCandySettings) -> Unit = {},
    showSpectrum: Boolean,
    onToggleShowSpectrum: () -> Unit,
    onExitVisualizer: () -> Unit,
) {
    // Keyed on an interaction counter so each tap restarts the 2s countdown
    // (a tap just before the deadline used to give a near-zero window).
    var showOverlay by remember { mutableStateOf(true) }
    var overlayInteraction by remember { mutableIntStateOf(0) }
    LaunchedEffect(overlayInteraction) {
        showOverlay = true
        delay(2000)
        showOverlay = false
    }
    // In fullscreen the system bars are hidden and the exit button lives in
    // the auto-hiding overlay — without this, Back pops the whole player and
    // (fullscreen being a persisted pref) reopening lands right back here.
    BackHandler(enabled = isFullscreen) { onToggleFullscreen() }
    Surface(
        // Outside fullscreen the visualizer is locked to the album-art aspect
        // ratio so its dimensions match the cover artwork exactly.
        modifier = if (isFullscreen) modifier else modifier.aspectRatio(PlayerDesignTokens.AlbumArtAspectRatio),
        // Square corners (matching the album-art hero) in both states.
        shape = RectangleShape,
        color = Color.Black,
    ) {
        val interactionSource = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = { overlayInteraction++ },
                )
        ) {
            VisualizerComponent(
                isPlaying = isPlaying,
                sensitivity = visualizerSensitivity,
                brightness = visualizerBrightness,
                modifier = Modifier.fillMaxSize(),
                engineStatus = visualizerEngineStatus,
                engineEnabled = visualizerEngineEnabled,
                showFps = visualizerShowFps,
                isFullscreen = isFullscreen,
                touchWaveformEnabled = visualizerTouchWaveform,
                repository = visualizerRepository,
            )

            AnimatedVisibility(
                visible = showOverlay,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    IconButton(
                        onClick = onToggleFullscreen,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(16.dp)
                            .background(Color.Black.copy(alpha = 0.3f), shape = RoundedCornerShape(999.dp)),
                    ) {
                        Icon(
                            imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = if (isFullscreen) stringResource(R.string.action_exit_fullscreen) else stringResource(R.string.action_fullscreen),
                            tint = Color.White,
                        )
                    }
                    IconButton(
                        onClick = onExitVisualizer,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp)
                            .background(Color.Black.copy(alpha = 0.3f), shape = RoundedCornerShape(999.dp)),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_exit_visualizer), tint = Color.White)
                    }

                    VisualizerHeroOverlay(
                        currentPreset = currentVisualizerPreset,
                        autoShuffle = visualizerAutoShuffle,
                        engineStatus = visualizerEngineStatus,
                        onToggleShuffle = onToggleVisualizerShuffle,
                        onNextPreset = onNextPreset,
                        onOpenPresetBrowser = onOpenPresetBrowser,
                        isFavorite = isPresetFavorite,
                        onToggleFavorite = onTogglePresetFavorite,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }
    }
}

@Composable
private fun VisualizerHeroOverlay(
    currentPreset: VisualizerPreset?,
    autoShuffle: Boolean,
    engineStatus: VisualizerEngineStatus,
    onToggleShuffle: (Boolean) -> Unit,
    onNextPreset: () -> Unit,
    onOpenPresetBrowser: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.padding(10.dp)
            .overArtScrim(shape = RoundedCornerShape(18.dp), tintAlpha = 0.26f),
        shape = RoundedCornerShape(18.dp),
        color = Color.Transparent,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = currentPreset?.displayName ?: stringResource(R.string.visualizer_bundled_presets),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = engineStatus.badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (autoShuffle) PlayerGlowMint.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.1f),
                    contentColor = if (autoShuffle) PlayerGlowMint else Color.White.copy(alpha = 0.72f),
                ) {
                    Text(
                        text = if (autoShuffle) stringResource(R.string.visualizer_shuffle) else stringResource(R.string.visualizer_manual),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                VisualizerActionPill(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.Shuffle,
                    label = if (autoShuffle) stringResource(R.string.visualizer_shuffle) else stringResource(R.string.visualizer_manual),
                    accent = if (autoShuffle) PlayerGlowMint else Color.White,
                    onClick = { onToggleShuffle(!autoShuffle) },
                )
                VisualizerActionPill(
                    modifier = Modifier.weight(1f),
                    icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    label = if (isFavorite) stringResource(R.string.preset_saved) else stringResource(R.string.preset_save),
                    accent = if (isFavorite) PlayerGlowPink else Color.White,
                    onClick = onToggleFavorite,
                )
                VisualizerActionPill(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.SkipNext,
                    label = stringResource(R.string.action_next),
                    accent = PlayerGlowBlue,
                    onClick = onNextPreset,
                )
                VisualizerActionPill(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Default.LibraryMusic,
                    label = stringResource(R.string.visualizer_presets),
                    accent = PlayerGlowGold,
                    onClick = onOpenPresetBrowser,
                )
            }
        }
    }
}

/**
 * How long the ambient preset row stays up after the last interaction.
 *
 * The row exists so someone can change preset without leaving the atmosphere;
 * it is not a permanent chrome. Four seconds is long enough to read the three
 * glyphs and reach one, short enough that the visualizer is unobstructed the
 * rest of the time.
 */
private const val AMBIENT_CONTROLS_IDLE_MS = 4_000L

/**
 * Preset controls for ambient mode's "Remove album cover" state.
 *
 * With the cover gone the MilkDrop atmosphere is the whole player, but the
 * preset controls live on [VisualizerHeroOverlay] — which only exists in
 * VISUALIZER view mode, not here. This puts the three that matter into the
 * space the cover vacated: back, browse, forward.
 *
 * Laid out edge to edge rather than as one centred pill. Three glyphs in a
 * shared pill sat as a single object floating in the middle of an otherwise
 * empty field, which reads as a widget dropped on the artwork; pushed to the
 * margins they read as the frame around it, and the centre — the part of the
 * atmosphere worth looking at — is left clear. Browse stays in the middle
 * because it is the one that opens something, and because SpaceBetween puts
 * it exactly on the axis the transport below is already centred on.
 *
 * Individually glassed for the same reason: with the row spanning the width,
 * one pill would have to be a full-width bar.
 *
 * Fades itself out after [AMBIENT_CONTROLS_IDLE_MS] of no interaction, and a
 * tap anywhere on the vacated cover slot brings it back — the caller signals
 * that by bumping [revealKey]. [AnimatedVisibility] rather than an alpha
 * animation so the buttons leave the composition when they finish fading:
 * invisible tap targets parked over a fullscreen visualizer would swallow
 * taps meant for it.
 *
 * Deliberately small. The player's own language is bare outlined glyphs in
 * slim glass — the transport and the action dock carry no labels — so a
 * full-width slab with a preset-name banner and three captioned pills read as
 * a dialog rather than as part of the player. The current preset's name lives
 * in the browser this opens, which is where someone reading names is already
 * going.
 *
 * Track skip is deliberately absent. The transport is still on screen below,
 * and the hero slot's swipe-to-skip gesture keeps working over this region —
 * so these buttons are unambiguously about presets.
 *
 * @param revealKey bump to bring the row back and restart the idle timer.
 */
@Composable
internal fun AmbientPresetControls(
    canGoBack: Boolean,
    onPreviousPreset: () -> Unit,
    onNextPreset: () -> Unit,
    onOpenPresetBrowser: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    revealKey: Int,
    modifier: Modifier = Modifier,
) {
    // Bumped by the row's own buttons. Kept separate from revealKey so the
    // caller does not have to observe presses it has no other use for; both
    // key the same effect, so either one restarts the timer.
    var selfPoke by remember { mutableIntStateOf(0) }
    var visible by remember { mutableStateOf(true) }

    LaunchedEffect(revealKey, selfPoke) {
        visible = true
        delay(AMBIENT_CONTROLS_IDLE_MS)
        visible = false
    }

    AnimatedVisibility(
        visible = visible,
        // Quick in so a reveal tap feels answered, slow out so the row does
        // not appear to be snatched away from a finger on its way to it.
        enter = fadeIn(tween(140)),
        exit = fadeOut(tween(520)),
        modifier = modifier,
    ) {
        // A Box with three aligned children rather than a four-way
        // SpaceBetween row. Browse has to stay on the centre axis the transport
        // below is centred on, and four evenly spaced buttons would push it off
        // it. Aligning the ends and the middle independently keeps browse
        // centred no matter how many buttons the right group grows.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            AmbientPresetButton(
                icon = Icons.Default.SkipPrevious,
                label = stringResource(R.string.preset_previous),
                enabled = canGoBack,
                onClick = { selfPoke++; onPreviousPreset() },
                modifier = Modifier.align(Alignment.CenterStart),
            )
            AmbientPresetButton(
                icon = Icons.Default.LibraryMusic,
                label = stringResource(R.string.preset_browser),
                accent = PlayerGlowGold,
                onClick = { selfPoke++; onOpenPresetBrowser() },
                modifier = Modifier.align(Alignment.Center),
            )
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Same reading as the hero overlay's: filled and pink once the
                // preset is liked, outline and white until then.
                AmbientPresetButton(
                    icon = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    label = if (isFavorite) stringResource(R.string.preset_unlike) else stringResource(R.string.preset_like),
                    accent = if (isFavorite) PlayerGlowPink else Color.White,
                    onClick = { selfPoke++; onToggleFavorite() },
                )
                AmbientPresetButton(
                    icon = Icons.Default.SkipNext,
                    label = stringResource(R.string.preset_next),
                    onClick = { selfPoke++; onNextPreset() },
                )
            }
        }
    }
}

/**
 * One glyph in [AmbientPresetControls]. Sized to the transport's own icons
 * rather than to a labelled pill, and carrying its own glass disc now that
 * the row has no shared pill to sit in. The 40dp tap target is the whole
 * disc, so the smaller glyph does not make it harder to hit.
 */
@Composable
private fun AmbientPresetButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    accent: Color = Color.White,
    modifier: Modifier = Modifier,
) {
    // Sized by the button, not by the Surface. IconButton carries
    // minimumInteractiveComponentSize (48dp), which a 40dp Surface would be
    // fighting; letting the glass wrap a 40dp IconButton is the same shape
    // the shared pill used to get and keeps the disc exactly on the glyph.
    Surface(
        modifier = modifier.overArtScrim(shape = CircleShape, tintAlpha = 0.22f),
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = Color.White,
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(40.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (enabled) accent.copy(alpha = 0.92f) else accent.copy(alpha = 0.30f),
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/**
 * A quick multiplier on the waterfall's averaging time, from the button on the
 * art. The factors are the old fixed releases' time constants against
 * NORMAL's, so each step still moves the way it always did at the default
 * averaging time.
 */
/**
 * The cover's three views, in the order the cover lists them. A view this
 * phone or this player cannot show (Wave Candy without its settings, the 3D
 * spectrogram below Android 10 or without the analyzer) is left out.
 */
enum class CoverVisual {
    SPECTRUM,
    WAVE_CANDY,
    SPECTROGRAM_3D;

    /**
     * This as the cover's own view: Spectrum or Wave Candy. The 3D
     * spectrogram is not one since 2026-12-10 but its own switch, behind the
     * player, so it reads as the spectrum here.
     */
    fun onCover(): CoverVisual = if (this == SPECTROGRAM_3D) SPECTRUM else this

    companion object {
        /** The view saved under [name]; the first one for no name or one this build does not know. */
        fun named(name: String?): CoverVisual = entries.firstOrNull { it.name == name } ?: SPECTRUM

        /**
         * The views the cover offers, always in this order, whichever is on:
         * the listener picks one by its name and nothing moves. A button that
         * walked them and showed the next one's icon changed under the finger
         * at every tap ("way too confusing", the owner, 2026-12-09).
         */
        fun offered(waveAvailable: Boolean, spectrogramAvailable: Boolean): List<CoverVisual> =
            entries.filter {
                when (it) {
                    SPECTRUM -> true
                    WAVE_CANDY -> waveAvailable
                    SPECTROGRAM_3D -> spectrogramAvailable
                }
            }
    }
}

private enum class SpectrumSpeed(@androidx.annotation.StringRes val label: Int, val timeScale: Float) {
    SLOW(R.string.hero_speed_slow, 4f),
    NORMAL(R.string.hero_speed_normal, 1f),
    FAST(R.string.hero_speed_fast, 0.34f),
    HYPER(R.string.hero_speed_hyper, 0.17f);

    fun next(): SpectrumSpeed = entries[(ordinal + 1) % entries.size]
}

@Composable
private fun HeroCoverArt(
    track: Track?,
    isPlaying: Boolean,
    spectrumBins: (() -> FloatArray)? = null,
    spectrumColor: Color = PlayerGlowBlue,
    waterfall: tf.monochrome.android.domain.model.SpectrumWaterfallSettings = tf.monochrome.android.domain.model.SpectrumWaterfallSettings.DEFAULT,
    spectrogram3d: tf.monochrome.android.domain.model.Spectrogram3DSettings = tf.monochrome.android.domain.model.Spectrogram3DSettings.DEFAULT,
    /** 3D spectrogram › Behind the player: the player draws it as its background, and the cover leaves it out. */
    spectrogramInBackground: Boolean = false,
    /** The album's second colour: the 3D spectrogram's glow. Null takes [spectrumColor]. */
    spectrumGlow: Color? = null,
    /** The cover's view, when the player holds it; null keeps it here. */
    coverVisual: CoverVisual? = null,
    onCoverVisual: ((CoverVisual) -> Unit)? = null,
    /** The 3D spectrogram's own switch, when the player holds it; null keeps it here. */
    spectrogramOn: Boolean? = null,
    onSpectrogramOn: ((Boolean) -> Unit)? = null,
    waveSettings: tf.monochrome.android.domain.model.WaveCandySettings? = null,
    onWaveSettings: (tf.monochrome.android.domain.model.WaveCandySettings) -> Unit = {},
    showSpectrum: Boolean = true,
    onToggleShowSpectrum: () -> Unit = {},
    /** The cover's own view on or off, by its value; null toggles it with [onToggleShowSpectrum]. */
    onShowSpectrum: ((Boolean) -> Unit)? = null,
    /** The analyzer is on in Settings, so the views can show; false dims the row and it writes nothing. */
    coverViewsEnabled: Boolean = true,
    quality: String? = null,
    dolbyAtmos: Boolean = false,
    blendMillis: Int = MANUAL_MORPH_MS,
    userTrackChanges: Int = 0,
    onEnterVisualizer: (() -> Unit)? = null,
    /**
     * The ambient preset row is sitting across the bottom of this art, so the
     * Visualizer button stands just above it, in the same corner, rather than
     * share that corner with "next preset".
     */
    displaceVisualizerEntry: Boolean = false,
    /** Also raised on a tap anywhere on the art, so that row can come back with these. */
    onArtTap: () -> Unit = {},
) {
    val spectrumEnabled = showSpectrum
    // The cover's own view on or off, by the value meant. The row used to
    // toggle it from the value on screen: with the analyzer off in Settings
    // that value is always "off", and a tap on Spectrum turned a saved "on"
    // off, and on again at the next tap, with nothing to see either time.
    val showSpectrumAs: (Boolean) -> Unit = onShowSpectrum ?: { on -> if (on != spectrumEnabled) onToggleShowSpectrum() }
    var spectrumSpeed by remember { mutableStateOf(SpectrumSpeed.NORMAL) }
    // Which picture the spectrum button puts on the art: the FFT envelope,
    // Wave Candy's scope or the 3D spectrogram. Saveable so a rotation keeps it.
    // Held by the player when it passes one, so the Lyrics view can keep the
    // same visualizer under the lyrics and a trip there and back keeps the
    // choice; otherwise here.
    var ownVisual by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(CoverVisual.SPECTRUM) }
    val currentVisual = (coverVisual ?: ownVisual).onCover()
    val setVisual: (CoverVisual) -> Unit = onCoverVisual ?: { ownVisual = it }
    // The 3D spectrogram is its own switch, beside the cover's view: on
    // alone, or with Spectrum or Wave at once (the owner, 2026-12-10).
    var ownSpectrogram by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val spectrogramSwitch = spectrogramOn ?: ownSpectrogram
    val setSpectrogram: (Boolean) -> Unit = onSpectrogramOn ?: { ownSpectrogram = it }
    val waveAvailable = waveSettings != null
    val spectrogramAvailable = spectrumBins != null && SPECTROGRAM_3D_SUPPORTED
    val waveCandy = currentVisual == CoverVisual.WAVE_CANDY && waveAvailable
    // On the cover only where nothing draws it behind the player, and only
    // while the cover's own view is off: the player always has it behind.
    val spectrogram = spectrogramSwitch && spectrogramAvailable && !spectrogramInBackground && !spectrumEnabled
    // Wave Candy's two channels apart, or summed into one line.
    // The kick: Wave Candy's lines swell on it. The cover itself stays still;
    // it used to punch in on every kick, and a cover bouncing to the bass
    // was taken out.
    val kick = rememberKickPulse(
        enabled = spectrumEnabled && waveCandy && isPlaying && waveSettings?.kickEnabled == true,
        onsetRatio = waveSettings?.kickOnsetRatio ?: 1.45f,
    )

    // The glass spectrum lies on the cover itself, so the cover is what it
    // refracts — always, not only while the blurred background is on as for
    // the rest of the player's glass: here the artwork really is behind it.
    // The box records itself as the frame the cover is cropped into, so the
    // pane lenses the slice of the cover it covers, not the window's.
    val glassSpectrum = spectrumEnabled && !waveCandy &&
        spectrumBins != null && waterfall.style == tf.monochrome.android.domain.model.WaterfallStyle.GLASS
    val coverFrame = rememberBackdropAnchor()
    val coverArt = rememberBackdropArt(track?.coverUrl, enabled = glassSpectrum)

    // Controls show on a tap, then fade. When idle there is nothing on the
    // art at all. They carry words now (the views by name), so they stay long
    // enough to be read: 2.5 s from the last tap, where icons had 1.2.
    // Keyed on an interaction counter (bumped by showControls()) so every tap
    // RESTARTS the countdown — controls used to fade after first appearing
    // even while the user was actively using one.
    var controlsVisible by remember { mutableStateOf(true) }
    var controlsInteraction by remember { mutableIntStateOf(0) }
    val showControls = { controlsInteraction++ }
    LaunchedEffect(controlsInteraction) {
        controlsVisible = true
        delay(CONTROLS_SHOWN_MS)
        controlsVisible = false
    }
    val controlsAlpha by animateFloatAsState(
        targetValue = if (controlsVisible) 1f else 0f,
        animationSpec = tween(durationMillis = 220),
        label = "controlsFade",
    )
    val interactive = controlsAlpha > 0.5f

    Box(
        modifier = Modifier
            .fillMaxSize()
            .backdropFrame(coverFrame)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { showControls(); onArtTap() }
    ) {
        MorphingCoverArt(
            trackKey = track?.id,
            coverUrl = track?.coverUrl,
            contentDescription = track?.title ?: stringResource(R.string.album_art),
            blendMillis = blendMillis,
            userTrackChanges = userTrackChanges,
            modifier = Modifier.fillMaxSize(),
        )

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = 0.12f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.52f),
                        )
                    )
                )
        )

        if (spectrumEnabled && waveCandy && waveSettings != null) {
            // The bottom quarter of the art — the cover stays readable above
            // it. The native layout places the lines within whatever box it is
            // given, so the band is just the box.
            BoxWithConstraints(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            ) {
                WaveCandyOverlay(
                    settings = waveSettings,
                    accent = spectrumColor,
                    kick = kick,
                    isPlaying = isPlaying,
                    modifier = Modifier.fillMaxWidth().height(maxHeight * 0.25f),
                )
            }
        } else if (spectrogram && spectrumBins != null) {
            // The bottom 40% of the art: a low camera needs the height for the
            // peaks to rise out of the landscape.
            BoxWithConstraints(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            ) {
                // A hand on it is a hand on the record: the sound follows the
                // finger (ScratchController). Only here, on the cover.
                val scratch = rememberScratchHandle()
                Spectrogram3DOverlay(
                    bins = LocalSpectrogramBins.current ?: spectrumBins,
                    settings = spectrogram3d,
                    color = spectrumColor,
                    glow = spectrumGlow ?: spectrumColor,
                    isPlaying = isPlaying,
                    modifier = Modifier.fillMaxWidth().height(maxHeight * 0.4f)
                        .scratchRecord(scratch) { spectrogram3d.secondsAcross },
                    resetKey = track?.id,
                    scratch = scratch,
                )
            }
        } else if (spectrumEnabled && spectrumBins != null) {
            BoxWithConstraints(
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            ) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalPlayerBackdrop provides LocalPlayerBackdrop.current.copy(
                        art = coverArt,
                        fit = BackdropArtFit.ROOT,
                    ),
                ) {
                    SpectrumOverlay(
                        bins = spectrumBins,
                        color = spectrumColor,
                        modifier = Modifier.fillMaxWidth(),
                        height = maxHeight * 0.35f,
                        timeScale = spectrumSpeed.timeScale,
                        waterfall = waterfall,
                        resetKey = track?.id,
                        glassArtFrame = coverFrame,
                    )
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize().graphicsLayer { alpha = controlsAlpha }) {
            // The views by name, every one the cover can show, always in the
            // same order and place, the one on screen lit: Off, Spectrum,
            // Wave, 3D. Under them, the shown view's own setting. Nothing in
            // the top line moves when a view is picked (the owner,
            // 2026-12-09: "they need labels and to all stay and not
            // shuffle"). The quality badge shares that line; on a narrow
            // cover the views scroll before they push it off.
            // The cover's own view, if on (Spectrum or Wave), and the 3D
            // spectrogram's switch beside it.
            val shownView: CoverVisual? = when {
                !spectrumEnabled -> null
                waveCandy -> CoverVisual.WAVE_CANDY
                else -> CoverVisual.SPECTRUM
            }
            val spectrogramLit = spectrogramSwitch && spectrogramAvailable
            Column(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverViewPicker(
                        offered = CoverVisual.offered(waveAvailable, spectrogramAvailable),
                        shown = shownView,
                        spectrogram = spectrogramLit,
                        // With the analyzer off in Settings none of them can
                        // show: the row is dimmed and takes no tap. It used
                        // to take them, save 3D on with nothing lit, and
                        // show it the day the analyzer was turned on again.
                        enabled = interactive && coverViewsEnabled,
                        onPick = { view ->
                            if (view == null) {
                                showSpectrumAs(false)
                            } else {
                                setVisual(view)
                                showSpectrumAs(true)
                            }
                            showControls()
                        },
                        onSpectrogram = { on -> setSpectrogram(on); showControls() },
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .then(if (coverViewsEnabled) Modifier else Modifier.alpha(VIEWS_OFF_ALPHA)),
                    )
                    // Quality badge (top-right). While the Dolby Atmos mix
                    // plays it shows the Dolby mark instead, since the stereo
                    // tier is not what is playing.
                    if (quality != null || dolbyAtmos) {
                        CoverQualityBadge(quality = quality, dolbyAtmos = dolbyAtmos, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                // The shown view's own setting, by what it is set to. The 3D
                // spectrogram's speed is set in Settings only.
                when {
                    shownView == CoverVisual.SPECTRUM -> HeroTextChip(
                        label = stringResource(R.string.hero_speed_chip, stringResource(spectrumSpeed.label)),
                        enabled = interactive,
                        onClick = { spectrumSpeed = spectrumSpeed.next(); showControls() },
                    )
                    shownView == CoverVisual.WAVE_CANDY && waveSettings != null -> HeroTextChip(
                        label = stringResource(if (waveSettings.stereo) R.string.hero_wave_stereo else R.string.hero_wave_mono),
                        contentDescription = stringResource(
                            if (waveSettings.stereo) R.string.hero_waveform_mono else R.string.hero_waveform_stereo,
                        ),
                        enabled = interactive,
                        onClick = { onWaveSettings(waveSettings.copy(stereo = !waveSettings.stereo)); showControls() },
                    )
                }
            }

            // The full-screen visualizer, by name, in the bottom-right corner
            // always. While the ambient preset row lies across the bottom of
            // the art it stands just above that row, in the same corner: it
            // used to move up into the views' row, one more button that came
            // and went there.
            if (onEnterVisualizer != null) {
                HeroTextChip(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 10.dp, bottom = if (displaceVisualizerEntry) ABOVE_PRESET_ROW else 2.dp),
                    icon = Icons.Default.Fullscreen,
                    label = stringResource(R.string.hero_visualizer),
                    contentDescription = stringResource(R.string.action_open_visualizer),
                    enabled = interactive,
                    onClick = { onEnterVisualizer(); showControls() },
                )
            }
        }
    }
}

/** How long the cover's controls stay after the last tap: long enough to read their words. */
private const val CONTROLS_SHOWN_MS = 2500L

/** The views' row while the analyzer is off in Settings: there, and plainly not to be used. */
private const val VIEWS_OFF_ALPHA = 0.38f

/**
 * The Visualizer button's distance from the art's bottom while the ambient
 * preset row is there: that row is 60 dp (40 dp buttons, 10 dp above and
 * below, [AmbientPresetControls]), and the button's touch box adds 9 dp under
 * its pill.
 */
private val ABOVE_PRESET_ROW = 56.dp

/**
 * The cover's views in one row, each by its name, each one that is on lit
 * (white, dark text): Off, then [offered] in their fixed order; nothing in
 * the row moves. Spectrum and Wave are the cover's own view, one at a time:
 * a tap turns that one on, a tap on the lit one turns it off ([onPick] null).
 * 3D is its own switch, behind the player, alone or beside either
 * ([spectrogram], [onSpectrogram]; the owner, 2026-12-10). Off turns all of
 * them off, and is lit while none is on.
 *
 * Spectrum, Wave and 3D are announced as switches. Off is a button, selected
 * while it is lit: as a switch it read "Off, on" with nothing showing, and
 * could not be switched. It always sends both ([onPick] null, [onSpectrogram]
 * false), lit or not, each a value and not a toggle: a 3D switch saved on by
 * another device is cleared from a phone whose row does not offer 3D.
 */
@Composable
internal fun CoverViewPicker(
    offered: List<CoverVisual>,
    shown: CoverVisual?,
    spectrogram: Boolean,
    enabled: Boolean,
    onPick: (CoverVisual?) -> Unit,
    onSpectrogram: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeroTextChip(
            label = stringResource(R.string.hero_view_off),
            selected = shown == null && !spectrogram,
            enabled = enabled,
            role = Role.Button,
            onClick = {
                onPick(null)
                onSpectrogram(false)
            },
        )
        for (view in offered) {
            val on = if (view == CoverVisual.SPECTROGRAM_3D) spectrogram else shown == view
            HeroTextChip(
                label = stringResource(
                    when (view) {
                        CoverVisual.SPECTRUM -> R.string.hero_view_spectrum
                        CoverVisual.WAVE_CANDY -> R.string.hero_view_wave
                        CoverVisual.SPECTROGRAM_3D -> R.string.hero_view_3d
                    },
                ),
                selected = on,
                enabled = enabled,
                role = Role.Switch,
                onClick = {
                    when {
                        view == CoverVisual.SPECTROGRAM_3D -> onSpectrogram(!spectrogram)
                        on -> onPick(null)
                        else -> onPick(view)
                    }
                },
            )
        }
    }
}

/**
 * A small pill with a word on it, for the controls over the cover: the
 * over-art scrim behind white text, or lit (white, dark text) while it is the
 * one on. The pill is 30 dp tall; its touch box is the 48 dp minimum.
 */
@Composable
private fun HeroTextChip(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    icon: ImageVector? = null,
    contentDescription: String? = null,
    role: Role = Role.Button,
) {
    val pill = RoundedCornerShape(999.dp)
    val ink = if (selected) Color.Black else Color.White
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(30.dp)
            // A short word's pill fills its 48 dp touch box, so the gaps
            // between pills are even ("Off" and "3D" stood apart).
            .defaultMinSize(minWidth = 48.dp)
            .clip(pill)
            .then(
                if (selected) Modifier.background(Color.White.copy(alpha = 0.92f), pill)
                else Modifier.overArtScrim(shape = pill, tintAlpha = 0.18f),
            )
            .then(
                if (role == Role.RadioButton) {
                    Modifier.selectable(selected = selected, enabled = enabled, role = role, onClick = onClick)
                } else if (role == Role.Switch) {
                    Modifier.toggleable(value = selected, enabled = enabled, role = role, onValueChange = { onClick() })
                } else {
                    // A lit button (Off, while nothing is on) says so; one
                    // that is not lit says nothing of it.
                    Modifier
                        .clickable(enabled = enabled, role = role, onClick = onClick)
                        .then(if (selected) Modifier.semantics { this.selected = true } else Modifier)
                },
            )
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(imageVector = icon, contentDescription = null, tint = ink, modifier = Modifier.size(14.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** The stream's quality over the cover's top-right corner, or the Dolby mark while the Atmos mix plays. */
@Composable
private fun CoverQualityBadge(quality: String?, dolbyAtmos: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.overArtScrim(shape = RoundedCornerShape(999.dp), tintAlpha = 0.18f),
        shape = RoundedCornerShape(999.dp),
        color = Color.Transparent,
        contentColor = Color.White,
    ) {
        if (dolbyAtmos) {
            Row(
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .semantics { contentDescription = "Dolby Atmos" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    painter = androidx.compose.ui.res.painterResource(R.drawable.ic_dolby_mark),
                    contentDescription = null,
                    modifier = Modifier.size(width = 14.dp, height = 9.8.dp),
                )
                Text(text = "ATMOS", style = MaterialTheme.typography.labelSmall)
            }
        } else {
            Text(
                text = quality.orEmpty(),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun VisualizerActionPill(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.92f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "vizActionScale",
    )
    Surface(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = accent.copy(alpha = 0.14f),
        contentColor = accent,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(15.dp))
            // Auto-sized rather than ellipsised: four pills share one row,
            // and a translation cut to "Préré…" says nothing.
            val pillStyle = MaterialTheme.typography.labelSmall
            androidx.compose.foundation.text.BasicText(
                text = label,
                style = pillStyle.copy(
                    color = pillStyle.color.takeOrElse { androidx.compose.material3.LocalContentColor.current },
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(
                    minFontSize = 8.sp,
                    maxFontSize = pillStyle.fontSize,
                    stepSize = 0.5.sp,
                ),
            )
        }
    }
}
