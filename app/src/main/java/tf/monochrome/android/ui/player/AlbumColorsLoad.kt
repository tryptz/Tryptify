package tf.monochrome.android.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import tf.monochrome.android.ui.theme.DynamicColorExtractor

// The phone's way to a cover's colours (Palette over Coil). The colours'
// type and everything drawn from them is PlayerDesignTokens.kt.

@Composable
fun rememberAlbumColors(imageUrl: String?): AlbumColors {
    val context = LocalContext.current
    // Deliberately not keyed on imageUrl: keying it reset the colours to these
    // neutral defaults the instant the track changed, so the player crossfaded
    // old → grey → new and showed a grey wash in the middle of every
    // transition. Holding the previous track's colours until the next ones are
    // extracted makes it a single move, and means a cover that fails to decode
    // leaves the player looking like the last one that worked rather than grey.
    var colors by remember {
        mutableStateOf(AlbumColors(Color(0xFF1B1B1B), Color(0xFF7EB6FF)))
    }

    LaunchedEffect(imageUrl) {
        if (imageUrl.isNullOrBlank()) return@LaunchedEffect
        // Shares DynamicColorExtractor's single Palette pass and its cache. This
        // used to decode the bitmap and run Palette a second time for the same
        // URL — the theme's extractor had already done it on every track change
        // — so the two could also disagree about what a cover looks like.
        val extracted = DynamicColorExtractor.extract(context, imageUrl) ?: return@LaunchedEffect
        val dominant = extracted.dominant
        val vibrant = extracted.vibrant
        if (dominant == null && vibrant == null) return@LaunchedEffect
        colors = AlbumColors(
            dominant = dominant ?: Color(0xFF1B1B1B),
            vibrant = vibrant ?: dominant ?: Color(0xFF7EB6FF),
        )
    }

    return colors
}
