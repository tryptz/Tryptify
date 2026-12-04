package tf.tryptify.desktop.player

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import tf.monochrome.android.ui.player.AlbumColors
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.ui.player.LocalBeatPulse
import tf.monochrome.android.ui.player.LocalLyricBackdrop
import tf.monochrome.android.ui.player.LocalLyricGlyphAnchors
import tf.monochrome.android.ui.player.LocalLyricsBass
import tf.monochrome.android.ui.player.LocalLyricsFx
import tf.monochrome.android.ui.player.LyricBackdrop
import tf.monochrome.android.ui.player.LyricBackdropFx
import tf.monochrome.android.ui.player.LyricGlyphAnchors
import tf.monochrome.android.ui.player.LyricLetterCapture
import tf.monochrome.android.ui.player.LyricsBass
import tf.monochrome.android.ui.player.LyricsFxLayer
import tf.monochrome.android.ui.player.SpectrogramLamp
import tf.monochrome.android.ui.player.aim
import tf.monochrome.android.ui.player.rememberBassPulse
import tf.monochrome.android.ui.player.rememberLyricRayLight

/** What a lyric view's surroundings offer whoever draws beside it. */
@Stable
internal class LyricScene(
    /** Aims the 3D spectrogram's lamp at what is being sung, in the light the words have. */
    val lamp: (SpectrogramLamp) -> Unit,
)

/**
 * Everything the phone's player makes round its lyric view, in its order
 * (`MainPlayerRoute`): the copy of the letters, the one light made from it
 * (the rays, the shadow, the lyric glass and the water all share it), the
 * beat's pulse from the sound being heard, then the rays and the shadow
 * drawn under [content], and the glow that blooms behind the sung line.
 *
 * [content] holds the lyric view (`LyricsHeroBox`) and whatever stands with
 * it. With [lit] off nothing is made or drawn: a song with no words.
 *
 * [bass] is where the kick is heard; null leaves the words still.
 */
@Composable
internal fun LyricSceneBox(
    fx: LyricsFxSettings,
    colours: AlbumColors,
    lit: Boolean,
    bass: LyricsBass?,
    debugName: String,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(LyricScene) -> Unit,
) {
    val letters = remember { LyricLetterCapture() }
    val anchors = remember { LyricGlyphAnchors() }
    val vibrantNow by rememberUpdatedState(colours.vibrant)
    CompositionLocalProvider(LocalLyricsFx provides fx, LocalLyricsBass provides bass) {
        val beatOn = lit && fx.bassReact > 0.01f
        val pulse = if (beatOn) rememberBassPulse() else null
        if (!beatOn) anchors.reset()
        val light = if (lit) {
            rememberLyricRayLight(
                accentOf = remember { { vibrantNow } },
                pulse = pulse,
                band = remember(letters) { { letters.bandInRoot() } },
                lettersBox = remember(letters) { { letters.boxInRoot } },
                fx = fx,
                debugName = debugName,
                level = remember(letters) { { letters.lightLevel() } },
            )
        } else {
            null
        }
        val backdrop = remember(letters, light) { LyricBackdrop(letters, light) }
        val scene = remember(letters, light) {
            // The god rays' own light where there is one, else the accent, lifted.
            LyricScene { lamp -> letters.aim(lamp, light?.color ?: lerp(vibrantNow, Color.White, 0.35f)) }
        }
        CompositionLocalProvider(
            LocalLyricBackdrop provides backdrop,
            LocalBeatPulse provides pulse,
            LocalLyricGlyphAnchors provides anchors.takeIf { beatOn },
        ) {
            Box(modifier.fillMaxSize()) {
                // The glow first, the shadow and the rays over it: the phone's order.
                if (pulse != null) LyricsFxLayer(anchors = anchors, pulse = pulse, accent = colours.vibrant, fx = fx)
                if (lit) LyricBackdropFx(backdrop)
                content(scene)
            }
        }
    }
}
