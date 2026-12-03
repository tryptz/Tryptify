package tf.tryptify.desktop.pages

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tf.monochrome.android.audio.eq.SpectrogramBands
import tf.monochrome.android.audio.eq.SpectrogramRules
import tf.monochrome.android.ui.player.Spectrogram3DOverlay
import tf.tryptify.desktop.player.rememberCover
import tf.tryptify.desktop.shell.AppMark
import tf.tryptify.desktop.shell.ShellLayout
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.str

/**
 * The song that is playing, with the window to itself.
 *
 * The phone's player has "Behind the player" for its 3D spectrogram: the
 * water along the bottom of the screen, behind the controls. A 16:9 window
 * is that picture's shape, so here it is the page: the water runs the width
 * of the window, under the frame's glass (which bends it, as it bends any
 * page), and the song stands over it. The lyrics will stand there too.
 *
 * It is the phone's view ([Spectrogram3DOverlay], in `shared/`) fed by the
 * player's own spectra, coloured as the phone colours it.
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
    // As the phone colours it: the water is the theme's accent, its tops and
    // the light in its ridges the cover's own colour, turned to over a moment
    // when the song changes. No cover: the theme's second colour.
    val base = scheme.primary
    val glow by animateColorAsState(cover?.colors?.dominant ?: scheme.tertiary, tween(COLOUR_BLEND_MILLIS))
    val silence = remember { FloatArray(SpectrogramRules.OUTPUT_BINS) { SpectrogramBands.SILENCE_DB } }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("now-playing")) {
        // The cover's colour, washed down from the top: the page is the song's.
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to lerp(glow, scheme.background, 0.45f).copy(alpha = 0.6f),
                    0.7f to Color.Transparent,
                ),
            ),
        )
        if (player != null && track != null) {
            Spectrogram3DOverlay(
                bins = { silence },
                settings = state.spectrogram,
                color = base,
                glow = glow,
                isPlaying = player.playing,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(STAGE_SHARE).testTag("stage-spectrogram"),
                resetKey = track.file,
                feed = player.feed,
            )
        }
        val wide = maxWidth >= 900.dp
        Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = layout.pagePaddingDp.dp)) {
            Spacer(Modifier.height(8.dp))
            if (player == null || track == null) {
                Text(str(K.NOT_PLAYING), style = MaterialTheme.typography.headlineSmall, color = scheme.onSurface)
                Spacer(Modifier.height(8.dp))
                FilesHint()
                Spacer(Modifier.height(16.dp))
                if (player != null) OpenFilesButton(state)
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val side = if (wide) 168.dp else 96.dp
                    Box(
                        Modifier.size(side).clip(RoundedCornerShape(if (wide) 16.dp else 10.dp)).background(scheme.onSurface.copy(alpha = 0.08f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (cover != null) {
                            Image(cover.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().testTag("stage-cover"))
                        } else {
                            AppMark(color = scheme.onSurfaceVariant.copy(alpha = 0.5f), modifier = Modifier.fillMaxSize(0.4f))
                        }
                    }
                    Spacer(Modifier.width(if (wide) 24.dp else 16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            track.title,
                            style = if (wide) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineSmall,
                            color = scheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("stage-title"),
                        )
                        if (track.artist.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                track.artist,
                                style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (track.album.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                track.album,
                                style = MaterialTheme.typography.bodyLarge,
                                color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Notices(player)
            }
        }
    }
}

private const val COLOUR_BLEND_MILLIS = 600

/** How much of the window's height the water takes, from the bottom up. */
private const val STAGE_SHARE = 0.62f
