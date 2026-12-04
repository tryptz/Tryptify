package tf.tryptify.desktop.glass

import tf.tryptify.desktop.shell.SceneThread
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.audio.eq.SpectrogramBands
import tf.monochrome.android.audio.eq.SpectrogramFeed
import tf.monochrome.android.audio.eq.SpectrogramMaker
import tf.monochrome.android.audio.eq.SpectrogramRules
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.monochrome.android.ui.player.Spectrogram3DGpu
import tf.monochrome.android.ui.player.Spectrogram3DOverlay
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * The cover's 3D spectrogram, on this build's Skia, from sound.
 *
 * The picture is the phone's own (`Spectrogram3D.kt`, in `shared/`), and so
 * is the analysis that feeds it (`SpectrogramMaker`). What is this build's
 * is how a mesh is handed to the canvas (`SpectrogramMesh.kt`) and the two
 * Android classes its textures are made with. A made-up song goes in at
 * the pace it would play, and the landscape is drawn and kept
 * (`build/shell-pictures/spectrogram-*.png`).
 */
class Spectrogram3DOnSkiaTest {

    private val rate = 48_000

    /** Something like music: a kick twice a second, a held chord that swells, and a line that climbs. */
    private fun song(n: Int, noise: Random): Float {
        val t = n / rate.toDouble()
        val beat = t % 0.5
        val kick = 0.8 * exp(-beat * 18.0) * sin(2.0 * PI * (55.0 + 90.0 * exp(-beat * 40.0)) * beat)
        val hat = if ((t + 0.25) % 0.5 < 0.03) 0.15 * (noise.nextFloat() * 2f - 1f) else 0.0
        val swell = 0.5 + 0.5 * sin(2.0 * PI * 0.25 * t)
        val chord = 0.12 * swell * (sin(2.0 * PI * 220.0 * t) + sin(2.0 * PI * 277.2 * t) + sin(2.0 * PI * 329.6 * t))
        val climb = 0.18 * sin(2.0 * PI * (400.0 + 900.0 * (t % 4.0)) * t)
        return (kick + hat.toDouble() + chord + climb).toFloat()
    }

    private fun draw(settings: Spectrogram3DSettings, seconds: Float, name: String): Image {
        val feed = SpectrogramFeed()
        val maker = SpectrogramMaker(feed)
        maker.configure(rate, settings.fftSize)
        val ring = FloatArray(SpectrogramRules.FFT_SIZE_MAX * 2)
        var write = 0
        var pushed = 0
        val noise = Random(7)
        val silence = FloatArray(SpectrogramRules.OUTPUT_BINS) { SpectrogramBands.SILENCE_DB }
        val scene = ImageComposeScene(960, 540, Density(1f), coroutineContext = SceneThread()) {
            Box(Modifier.fillMaxSize().background(Color(0xFF07080C))) {
                Spectrogram3DOverlay(
                    bins = { silence },
                    settings = settings,
                    color = Color(0xFF1F6FEB),
                    glow = Color(0xFFFFB454),
                    isPlaying = true,
                    modifier = Modifier.fillMaxSize(),
                    feed = feed,
                )
            }
        }
        try {
            val frames = (seconds * 60).toInt()
            var image: Image? = null
            for (frame in 0..frames) {
                // A sixtieth of a second of the song, then the frame that follows it.
                repeat(rate / 60) {
                    ring[write] = song(pushed++, noise)
                    write = (write + 1) % ring.size
                }
                if (feed.isWanted) maker.pass(ring, write, settings.overlapPct / 100f) else maker.forget()
                image = scene.render(frame * 16_666_667L)
            }
            val dir = File(System.getProperty("tryptify.pictures.dir") ?: "build/shell-pictures").apply { mkdirs() }
            File(dir, "$name.png").writeBytes(image!!.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            assertTrue("no spectrum reached the picture", feed.count > 0)
            return image
        } finally {
            scene.close()
        }
    }

    /** How many clearly different colours a picture has: a landscape has hundreds, a blank one. */
    private fun colours(image: Image): Int {
        val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image)
        val seen = HashSet<Int>()
        for (y in 0 until image.height step 3) for (x in 0 until image.width step 3) {
            // To 4 bits a channel: banding and dither are not colours.
            seen += bitmap.getColor(x, y) and 0x00F0F0F0
        }
        return seen.size
    }

    @Test
    fun `this Skia compiles the landscape's shader`() {
        val gpu = Spectrogram3DGpu.createOrNull()
        assertNull("the shader was refused: ${Spectrogram3DGpu.refusal}", Spectrogram3DGpu.refusal)
        assertNotNull(gpu)
    }

    @Test
    fun `a song becomes a landscape, lit by the shader`() {
        val image = draw(Spectrogram3DSettings(), seconds = 4f, name = "spectrogram-3d")
        val n = colours(image)
        assertTrue("the picture has $n colours: nothing was drawn", n > 60)
    }

    @Test
    fun `the plain way draws too, where a shader is refused or the quality is lowest`() {
        val image = draw(
            Spectrogram3DSettings(quality = Spectrogram3DSettings.MIN_QUALITY),
            seconds = 2.5f,
            name = "spectrogram-3d-plain",
        )
        val n = colours(image)
        assertTrue("the picture has $n colours: nothing was drawn", n > 30)
    }
}
