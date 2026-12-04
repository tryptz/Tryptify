package tf.tryptify.desktop.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import tf.tryptify.desktop.shell.PanelView
import tf.tryptify.desktop.shell.StageView
import tf.tryptify.desktop.visualizer.MilkDropEngine
import tf.tryptify.desktop.visualizer.MilkDropView
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import tf.monochrome.android.audio.eq.SpectrogramBands
import tf.monochrome.android.audio.eq.SpectrogramRules
import tf.monochrome.android.ui.player.AlbumColors
import tf.monochrome.android.ui.player.LocalLyricBackdrop
import tf.monochrome.android.ui.player.LocalLyricsFx
import tf.monochrome.android.ui.player.LocalSpectrogramFeed
import tf.monochrome.android.ui.player.LyricBackdrop
import tf.monochrome.android.ui.player.LyricBackdropFx
import tf.monochrome.android.ui.player.LyricLetterCapture
import tf.monochrome.android.ui.player.LyricsHeroBox
import tf.monochrome.android.ui.player.PlayerBlurredArtBackground
import tf.monochrome.android.ui.player.Spectrogram3DOverlay
import tf.monochrome.android.ui.player.SpectrogramLamp
import tf.monochrome.android.ui.player.aim
import tf.monochrome.android.ui.player.rememberBassPulse
import tf.monochrome.android.ui.player.rememberLyricRayLight
import tf.tryptify.desktop.audio.FilePlayer
import tf.tryptify.desktop.audio.Track
import tf.tryptify.desktop.player.LyricSceneBox
import tf.tryptify.desktop.player.Cover
import tf.tryptify.desktop.player.LyricsState
import tf.tryptify.desktop.player.rememberCover
import tf.tryptify.desktop.player.rememberLyrics
import tf.tryptify.desktop.shell.AppMark
import tf.tryptify.desktop.shell.ShellLayout
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.str

/**
 * The song that is playing, with the window to itself: the phone's player,
 * laid out for a 16:9 window.
 *
 * It is built of the phone's own pieces, in the phone's order from the back
 * (`MainPlayerRoute`): the cover blurred across everything under a dark
 * scrim, the lyrics' light and shadow, the 3D spectrogram along the bottom
 * ("Behind the player"), then the song and its words. The words are the
 * phone's lyric view with every effect it has ([LyricsHeroBox]), and what is
 * being sung lights the water, as there.
 *
 * What a wide window changes is where things stand: the song at the top
 * left, the words down the right, the water the width of the window under
 * the frame's glass, which bends it as it bends any page.
 *
 * The page is dark whatever the theme, as the phone's player is: its words
 * are white, and so is everything written on it here.
 *
 * [insets] is what the frame covers on every side: the page itself runs
 * under all of it.
 */
@Composable
fun NowPlayingPage(state: ShellState, layout: ShellLayout, insets: PaddingValues) {
    val scheme = MaterialTheme.colorScheme
    val player = state.files
    val track = player?.queue?.getOrNull(player.index)
    val cover = rememberCover(track?.file)
    val words = rememberLyrics(track?.file)
    // No cover: the theme's own colours, so the page still belongs to the window.
    val colours = cover?.colors ?: AlbumColors(dominant = lerp(scheme.tertiary, Color.Black, 0.35f), vibrant = scheme.primary)
    val dominant by animateColorAsState(colours.dominant, tween(COLOUR_BLEND_MILLIS))
    val vibrant by animateColorAsState(colours.vibrant, tween(COLOUR_BLEND_MILLIS))
    Box(Modifier.fillMaxSize().testTag("now-playing")) {
        Box(Modifier.fillMaxSize().background(Color.Black))
        PlayerBlurredArtBackground(
            // A cover's address here is the file whose tags hold it (CoverPicture.kt).
            coverUrl = track?.file?.path?.takeIf { cover != null },
            albumColors = AlbumColors(dominant, vibrant),
            blendMillis = COLOUR_BLEND_MILLIS,
        )
        if (player == null || track == null) {
            Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = layout.pagePaddingDp.dp)) {
                Spacer(Modifier.height(8.dp))
                Text(str(K.NOT_PLAYING), style = MaterialTheme.typography.headlineSmall, color = Color.White)
                Spacer(Modifier.height(8.dp))
                FilesHint(ink = Color.White.copy(alpha = 0.75f))
                Spacer(Modifier.height(16.dp))
                if (player != null) OpenFilesButton(state)
            }
        } else {
            Stage(state, layout, insets, player, track, cover, words, AlbumColors(dominant, vibrant))
        }
    }
}

/** The song, its words and the water under them. */
@Composable
private fun Stage(
    state: ShellState,
    layout: ShellLayout,
    insets: PaddingValues,
    player: FilePlayer,
    track: Track,
    cover: Cover?,
    words: LyricsState,
    colours: AlbumColors,
) {
    val scheme = MaterialTheme.colorScheme
    val silence = remember { FloatArray(SpectrogramRules.OUTPUT_BINS) { SpectrogramBands.SILENCE_DB } }
    val showWords = words.loading || words.has
    // The place in the song for the words: every frame, to the millisecond.
    val place = remember(player) { MutableStateFlow(player.placeNow()) }
    if (words.has) {
        LaunchedEffect(player) {
            while (true) withFrameNanos { place.value = player.placeNow() }
        }
    }
    CompositionLocalProvider(LocalSpectrogramFeed provides player.feed) {
        // The light, the rays, the shadow and the beat round the words, as the phone's player makes them.
        LyricSceneBox(fx = state.lyricsFx, colours = colours, lit = showWords, bass = player, debugName = "player") { scene ->
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val engine = state.milkdrop
                val milkdrop = engine != null && state.stageView == StageView.MilkDrop
                if (milkdrop) {
                    // The whole page, as the phone's ambient MilkDrop is the whole player's ground.
                    MilkDropView(engine!!, Modifier.fillMaxSize().testTag("stage-milkdrop"))
                    // A new song is a new preset where the listener chose "Each track". The song the page
                    // opened on is not a new one.
                    val song by rememberUpdatedState(track.file)
                    LaunchedEffect(engine) { snapshotFlow { song }.drop(1).collect { engine.songChanged() } }
                    // What is written over it stays readable whatever the preset draws.
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = MILKDROP_SCRIM)))
                } else Spectrogram3DOverlay(
                    bins = { silence },
                    settings = state.spectrogram,
                    // As the phone colours it: the theme's accent, the cover's own colour in its tops.
                    color = scheme.primary,
                    glow = colours.dominant,
                    isPlaying = player.playing,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(STAGE_SHARE).testTag("stage-spectrogram"),
                    resetKey = track.file,
                    // The words being sung light the water.
                    lyricLight = if (words.has) scene.lamp else null,
                    feed = player.feed,
                )
                val wide = maxWidth >= 900.dp
                // Beside the words on a wide window; above them on a narrow one, small.
                val beside = wide && showWords
                Row(Modifier.fillMaxSize().padding(insets).padding(horizontal = layout.pagePaddingDp.dp)) {
                    Column(Modifier.weight(if (beside) 0.42f else 1f).fillMaxHeight()) {
                        Spacer(Modifier.height(8.dp))
                        SongBlock(track, cover, large = wide && !beside)
                        Spacer(Modifier.height(12.dp))
                        Notices(player, ink = Color.White.copy(alpha = 0.75f))
                        if (engine != null) StageViews(state, engine)
                        if (showWords && !beside) {
                            Spacer(Modifier.height(8.dp))
                            Words(words, colours, place, player, Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                    if (beside) {
                        Spacer(Modifier.width(24.dp))
                        Words(words, colours, place, player, Modifier.weight(0.58f).fillMaxHeight())
                    }
                }
            }
        }
    }
}

/** Which picture moves behind the song, and what MilkDrop has to say about itself. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StageViews(state: ShellState, engine: MilkDropEngine) {
    val chosen = state.stageView
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        Choice(str(K.SPECTROGRAM_3D), chosen == StageView.Water, "stage-view-water") { state.chooseStageView(StageView.Water) }
        Choice(str(K.MILKDROP), chosen == StageView.MilkDrop, "stage-view-milkdrop") { state.chooseStageView(StageView.MilkDrop) }
        if (chosen == StageView.MilkDrop && engine.status is MilkDropEngine.Status.Running) {
            // There only when there is a preset to go back to.
            if (engine.canGoBack) Choice(str(K.PREVIOUS_PRESET), false, "stage-milkdrop-previous") { engine.previous() }
            Choice(str(K.NEXT_PRESET), false, "stage-milkdrop-next") { engine.next() }
            // The library, in the panel beside the page: lit while it is open there.
            val browsing = state.panelOpen && state.panelView == PanelView.Presets
            Choice(str(K.PRESETS), browsing, "stage-milkdrop-presets") { if (browsing) state.panelOpen = false else state.openPresets() }
        }
    }
    if (chosen != StageView.MilkDrop) return
    val said = when (val status = engine.status) {
        MilkDropEngine.Status.Preparing -> str(K.MILKDROP_PREPARING)
        is MilkDropEngine.Status.Unavailable -> str(K.MILKDROP_UNAVAILABLE, status.why)
        else -> engine.presetName
    }
    if (said != null) {
        Spacer(Modifier.height(8.dp))
        Text(
            said,
            style = MaterialTheme.typography.bodyMedium,
            color = Color.White.copy(alpha = 0.75f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 520.dp).testTag("stage-milkdrop-status"),
        )
    }
}

@Composable
private fun Words(words: LyricsState, colours: AlbumColors, place: MutableStateFlow<Long>, player: FilePlayer, modifier: Modifier) {
    LyricsHeroBox(
        lyrics = words.lyrics,
        isLoading = words.loading,
        albumColors = colours,
        positionMs = place,
        // A line clicked is where the song goes, as a tap on the phone.
        onSeekTo = { millis -> if (player.durationMillis > 0) player.seekTo(millis.toFloat() / player.durationMillis) },
        modifier = modifier.testTag("stage-lyrics"),
    )
}

@Composable
private fun SongBlock(track: Track, cover: Cover?, large: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val side = if (large) 168.dp else 96.dp
        Box(
            Modifier.size(side).clip(RoundedCornerShape(if (large) 16.dp else 10.dp)).background(Color.White.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                Image(cover.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().testTag("stage-cover"))
            } else {
                AppMark(color = Color.White.copy(alpha = 0.5f), modifier = Modifier.fillMaxSize(0.4f))
            }
        }
        Spacer(Modifier.width(if (large) 24.dp else 16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = if (large) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("stage-title"),
            )
            if (track.artist.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    track.artist,
                    style = if (large) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                    color = Color.White.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (track.album.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    track.album,
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private const val COLOUR_BLEND_MILLIS = 600

/** How dark the veil over MilkDrop is: enough for white words on a white preset. */
private const val MILKDROP_SCRIM = 0.28f

/** How much of the window's height the water takes, from the bottom up. */
private const val STAGE_SHARE = 0.62f
