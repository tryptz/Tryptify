package tf.tryptify.desktop.player

import tf.tryptify.desktop.shell.SceneThread
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.jetbrains.skia.Image
import org.jetbrains.skia.Bitmap
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.LyricLine
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.ui.player.AlbumColors
import tf.monochrome.android.ui.player.LyricsHeroBox
import tf.tryptify.desktop.shell.OnScreen
import tf.tryptify.desktop.shell.ShellPictures
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import kotlin.math.abs

/**
 * The phone's lyric view with what the player makes round it
 * ([LyricSceneBox]), drawn by this build's Skia: the god rays are the
 * phone's shader, and nothing but a picture says whether it draws here.
 */
class LyricSceneTest {

    private val words = Lyrics(
        lines = listOf(
            LyricLine(0L, "City lights are calling, I follow"),
            LyricLine(1_000L, "Every word I sing turns to gold"),
            LyricLine(6_000L, "Hold the moment, let it glow"),
            LyricLine(8_000L, "Colours rising through the dark"),
        ),
        isSynced = true,
    )

    /** The scene with [fx], a second and a half into the song: the second line is being sung. */
    private fun drawn(fx: LyricsFxSettings, frames: Int = 24): Image {
        val place = MutableStateFlow(0L)
        val colours = AlbumColors(dominant = Color(0xFF14325A), vibrant = Color(0xFFFFB347))
        val scene = ImageComposeScene(640, 360, Density(1f), coroutineContext = SceneThread()) {
            CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
                MaterialTheme {
                    OnScreen {
                        Box(Modifier.fillMaxSize().background(Color(0xFF05070C))) {
                            LyricSceneBox(fx = fx, colours = colours, lit = true, bass = null, debugName = "test") { _ ->
                                LyricsHeroBox(
                                    lyrics = words,
                                    isLoading = false,
                                    albumColors = colours,
                                    positionMs = place,
                                    onSeekTo = {},
                                    modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        try {
            var image = scene.render(0)
            for (frame in 1..frames) {
                place.value = 1_000L + frame * 20L
                image = scene.render(frame * 33_333_333L)
            }
            return image
        } finally {
            scene.close()
        }
    }

    private fun pixels(image: Image): IntArray {
        val bitmap = Bitmap.makeFromImage(image)
        return IntArray(image.width * image.height) { bitmap.getColor(it % image.width, it / image.width) }
    }

    @Test
    fun `the god rays draw here, and they are light the plain look does not have`() {
        val plain = LyricsFxSettings.DEFAULT
        val sunburst = LyricsFxSettings.PRESETS.first { it.first == "Sunburst" }.second
        assertTrue("the theme has no rays to show", sunburst.godRays && !plain.godRays)

        val without = drawn(plain)
        val with = drawn(sunburst)
        ShellPictures.save(without, "lyric-scene-default")
        ShellPictures.save(with, "lyric-scene-sunburst")

        fun light(pixel: Int) = ((pixel shr 16) and 0xFF) + ((pixel shr 8) and 0xFF) + (pixel and 0xFF)
        // The words are there in both: four lines of letters, well off the dark ground (the lines not sung are grey).
        fun letters(p: IntArray) = p.count { light(it) > 150 }
        val a = pixels(without)
        val b = pixels(with)
        assertTrue("no words were drawn: ${letters(a)} pixels of them", letters(a) > 3_000)
        assertTrue("no words were drawn with the rays on: ${letters(b)} pixels of them", letters(b) > 3_000)

        // The rays are light away from the letters: with them, far more of the picture is lifted off the ground.
        fun lifted(p: IntArray) = p.count { light(it) > 60 }
        assertTrue(
            "the rays lit nothing: ${lifted(b)} pixels off the ground with them, ${lifted(a)} without",
            lifted(b) > lifted(a) + 640 * 360 / 40,
        )
        // And the two pictures differ where it counts, not by a pixel of dither.
        var differ = 0
        for (i in a.indices) if (abs(light(a[i]) - light(b[i])) > 30) differ++
        assertTrue("only $differ pixels differ", differ > 640 * 360 / 40)
    }
}
