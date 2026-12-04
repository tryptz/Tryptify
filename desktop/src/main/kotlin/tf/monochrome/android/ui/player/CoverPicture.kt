package tf.monochrome.android.ui.player

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import tf.tryptify.desktop.player.coverFile
import tf.tryptify.desktop.player.rememberCover
import tf.tryptify.desktop.strings.str

// The Windows build's way to a cover's picture and to the two lines the
// lyric view says for itself. The view (LyricsHero.kt, BlurredCoverLayer.kt)
// is the phone's, shared; the phone's file of this name asks Coil and its
// string resources.

/**
 * The cover at [coverUrl], stretched to fill, for a backdrop. Here a cover's
 * address is the music file whose tags hold it, as a path or a `file:`
 * address ([coverFile]): there is no catalogue on Windows yet, and so no
 * address of any other kind.
 */
@Composable
internal fun CoverPicture(coverUrl: String, decodePx: Int?, modifier: Modifier = Modifier) {
    val cover = rememberCover(coverFile(coverUrl)) ?: return
    Image(cover.image, contentDescription = null, contentScale = ContentScale.Crop, modifier = modifier)
}

/**
 * The side to decode a cover at when it is drawn under a blur. Always the
 * size it has: a cover from a file's tags is decoded once for the bar, the
 * panel and this, and kept (`player/Cover.kt`).
 */
@Composable
internal fun rememberBlurredCoverDecodePx(blurRadius: Dp): Int? = null

@Composable
internal fun lyricsLoadingText(): String = str("lyrics_loading")

@Composable
internal fun lyricsNoneText(): String = str("lyrics_none")

/** One cover of the mini player's dissolve (`MorphingCoverArt`, shared): the file's own, as [CoverPicture]. */
@Composable
internal fun MorphingCoverLayer(coverUrl: String, modifier: Modifier) {
    CoverPicture(coverUrl, decodePx = null, modifier = modifier)
}
