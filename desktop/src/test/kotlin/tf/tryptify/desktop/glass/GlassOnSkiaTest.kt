package tf.tryptify.desktop.glass

import tf.tryptify.desktop.shell.SceneThread
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.RuntimeEffect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.monochrome.android.performance.DeviceTier
import tf.monochrome.android.performance.LocalPerformanceProfile
import tf.monochrome.android.performance.PerformanceProfile
import tf.monochrome.android.ui.components.GlassPanel
import tf.monochrome.android.ui.components.GlassPill
import tf.monochrome.android.ui.navigation.LocalMiniPlayerGlass
import tf.monochrome.android.ui.player.LocalPlayerGlass
import java.io.File
import kotlin.math.abs

/**
 * The phone's glass, on this build's Skia.
 *
 * The glass is the phone's own files (`shared/`), written against Android's
 * shader classes, which this build stands in for
 * (`desktop/src/main/kotlin/android/graphics`). Two things can go wrong that
 * no compiler says: a shader the phone's Skia takes and this one refuses,
 * and a pane that draws as nothing, or as a flat slab. Both are looked for
 * here, and the pictures are kept (`build/shell-pictures/glass-*.png`).
 */
class GlassOnSkiaTest {

    /** Every shader source in the shared files, by the name of its constant. */
    private fun shaderSources(): Map<String, String> {
        val root = listOf(File("../shared/src/main/kotlin"), File("shared/src/main/kotlin")).first { it.isDirectory }
        val found = LinkedHashMap<String, String>()
        val constant = Regex("""const val ([A-Z0-9_]+) = ""${'"'}""")
        root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            val text = file.readText()
            val pkg = Regex("""^package ([\w.]+)""", RegexOption.MULTILINE).find(text)!!.groupValues[1]
            val constants = constant.findAll(text).toList()
            // Text constants that are no shader (a file's regular expressions) are not
            // looked at: such a file may have no top-level constant, and so no class.
            val shaders = constants.any { match ->
                val from = match.range.last + 1
                "main(" in text.substring(from, text.indexOf("\"\"\"", from).takeIf { it >= 0 } ?: text.length)
            }
            if (!shaders) return@forEach
            // A file's top-level constants are the static fields of its class.
            val owner = Class.forName("$pkg.${file.nameWithoutExtension}Kt")
            for (match in constants) {
                val name = match.groupValues[1]
                val field = owner.getDeclaredField(name).apply { isAccessible = true }
                val source = field.get(null) as String
                // A piece shared between shaders is not one itself.
                if ("main(" in source) found["${file.name}#$name"] = source
            }
        }
        return found
    }

    @Test
    fun `every glass shader compiles`() {
        val sources = shaderSources()
        assertTrue("found only ${sources.keys}", sources.size >= 4)
        val refused = sources.mapNotNull { (name, source) ->
            runCatching { RuntimeEffect.makeForShader(source).close() }.exceptionOrNull()?.let { "$name: ${it.message}" }
        }
        assertEquals("shaders this Skia refuses", emptyList<String>(), refused)
    }

    @Test
    fun `the glass says it is available`() {
        assertNotNull("the slab's shader", tf.monochrome.android.ui.player.liquidGlassShader)
        assertNotNull("the lyric anti-aliasing shader", tf.monochrome.android.ui.player.fxaaShader)
        assertTrue("the live lens's shader", tf.monochrome.android.ui.player.liveLensCompiles)
    }

    /** A page with something in it to see through glass: colour, edges, text. */
    @Composable
    private fun Page() {
        Box(
            Modifier.fillMaxSize().background(
                Brush.linearGradient(listOf(Color(0xFF1B2A6B), Color(0xFFB0306A), Color(0xFFE8A13A))),
            ),
        ) {
            Column(Modifier.fillMaxSize().padding(24.dp)) {
                repeat(9) { row ->
                    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.width(44.dp).height(32.dp).background(Color.White.copy(alpha = 0.85f)))
                        Text("  Row $row of the page behind the glass", color = Color.White)
                    }
                }
            }
        }
    }

    private fun draw(glass: PlayerGlassSettings?, frosted: Boolean = false): Image {
        val haze = HazeState()
        val scene = ImageComposeScene(640, 480, Density(1f), coroutineContext = SceneThread()) {
            MaterialTheme(colorScheme = darkColorScheme()) {
                CompositionLocalProvider(
                    LocalPerformanceProfile provides PerformanceProfile.forTier(DeviceTier.HIGH),
                    LocalMiniPlayerGlass provides (glass ?: PlayerGlassSettings.INITIAL),
                    LocalPlayerGlass provides (glass ?: PlayerGlassSettings.INITIAL),
                ) {
                    Box(Modifier.fillMaxSize()) {
                        // The page is the backdrop; the panes are its siblings,
                        // never drawn inside it (docs/ui-invariants.md).
                        Box(Modifier.fillMaxSize().hazeSource(haze)) { Page() }
                        if (glass != null) {
                            GlassPanel(
                                hazeState = haze,
                                glass = glass,
                                modifier = Modifier.align(Alignment.Center).width(420.dp),
                                avoidNavigationBar = false,
                                frosted = frosted,
                            ) {
                                Column(Modifier.padding(20.dp)) {
                                    Text("A pane of the phone's glass", color = Color.White)
                                    Box(Modifier.height(96.dp))
                                    GlassPill(onClick = {}, hazeState = haze) {
                                        Text("A pill", Modifier.padding(horizontal = 18.dp).align(Alignment.Center))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        try {
            scene.render(0)
            scene.render(100_000_000)
            scene.render(200_000_000)
            return scene.render(300_000_000)
        } finally {
            scene.close()
        }
    }

    private fun save(image: Image, name: String) {
        val dir = File(System.getProperty("tryptify.pictures.dir") ?: "build/shell-pictures").apply { mkdirs() }
        File(dir, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    }

    private fun Image.pixels(): IntArray {
        val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(this)
        return IntArray(width * height) { bitmap.getColor(it % width, it / width) }
    }

    private fun distance(a: Int, b: Int): Int =
        abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)) + abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)) +
            abs((a and 0xFF) - (b and 0xFF))

    @Test
    fun `a pane of glass shows the page through it`() {
        val bare = draw(null)
        save(bare, "glass-0-page")
        val page = bare.pixels()
        for ((name, glass, frosted) in listOf(
            Triple("float", PlayerGlassSettings.INITIAL, false),
            Triple("float-frosted", PlayerGlassSettings.INITIAL, true),
        )) {
            val image = draw(glass, frosted)
            save(image, "glass-1-$name")
            val shown = image.pixels()
            // The middle of the pane, clear of its rim and of its text.
            val inside = (200 until 300).flatMap { y -> (140 until 500 step 3).map { x -> y * 640 + x } }
            val changed = inside.count { distance(shown[it], page[it]) > 12 }
            assertTrue("$name: the pane drew nothing ($changed of ${inside.size} pixels differ)", changed > inside.size / 3)
            // Glass, not a slab: the page's colour still varies across it.
            val reds = inside.map { shown[it] shr 16 and 0xFF }
            assertTrue("$name: the pane is one flat colour", reds.max() - reds.min() > 20)
            // And the page outside the pane is untouched.
            val outside = (0 until 40).flatMap { y -> (0 until 640 step 5).map { x -> y * 640 + x } }
            assertEquals("$name: the page changed outside the pane", 0, outside.count { distance(shown[it], page[it]) > 6 })
        }
    }

    @Test
    fun `every preset draws`() {
        for ((name, settings) in PlayerGlassSettings.PRESETS) {
            val image = draw(settings.clamped())
            save(image, "glass-2-preset-${name.lowercase().replace(' ', '-')}")
        }
    }
}
