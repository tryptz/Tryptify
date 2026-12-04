package tf.monochrome.android.ui.player

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.SubcomposeAsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import tf.monochrome.android.R

// The phone's way to a cover's picture and to the two lines the lyric view
// says for itself. The view (LyricsHero.kt, BlurredCoverLayer.kt) is shared
// with the Windows build, which has a file of this name of its own.

/**
 * The cover at [coverUrl], stretched to fill, for a backdrop. [decodePx] is
 * the side to decode it at where it is drawn under a blur, or null for the
 * size it is drawn.
 */
@Composable
internal fun CoverPicture(coverUrl: String, decodePx: Int?, modifier: Modifier = Modifier) {
    SubcomposeAsyncImage(
        model = ImageRequest.Builder(LocalContext.current)
            .data(coverUrl)
            // Covers the gap between the request starting and the bitmap
            // arriving, which a dissolve between two covers knows nothing about.
            .crossfade(true)
            .apply { if (decodePx != null) size(decodePx) }
            .build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

/**
 * The side to decode a full-screen cover at under a [blurRadius] blur, or null
 * to decode it at the size it is drawn. Modifier.blur does nothing below
 * Android 12, where the cover is drawn sharp, so there it keeps its full size.
 *
 * The screen's size comes from the configuration, which is known from the
 * first frame. A size that arrived a frame late would change the request
 * under a cover that had just started loading, and load it twice.
 */
@Composable
internal fun rememberBlurredCoverDecodePx(blurRadius: Dp): Int? {
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val radiusPx = with(density) { blurRadius.toPx() }
    val longSidePx = with(density) {
        maxOf(configuration.screenWidthDp, configuration.screenHeightDp).dp.roundToPx()
    }
    return remember(radiusPx, longSidePx) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@remember null
        blurredCoverDecodePx(radiusPx, longSidePx)
    }
}

@Composable
internal fun lyricsLoadingText(): String = stringResource(R.string.lyrics_loading)

@Composable
internal fun lyricsNoneText(): String = stringResource(R.string.lyrics_none)

/**
 * One cover of the mini player's dissolve (`MorphingCoverArt`, shared), by
 * its address, cropped to its box. No crossfade of Coil's own: the dissolve
 * between two covers is the art's, and one inside it would run twice.
 */
@Composable
internal fun MorphingCoverLayer(coverUrl: String, modifier: Modifier) {
    AsyncImage(
        model = coverUrl,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}
