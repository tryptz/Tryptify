package tf.tryptify.desktop.shell

import androidx.compose.runtime.Composable
import tf.monochrome.android.ui.components.LocalGlassOverlayHost
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import tf.tryptify.desktop.player.IdlePlayer
import tf.tryptify.desktop.player.PlayerController
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable
import java.io.File

/**
 * The shell drawn to a picture, with no window: a window of exactly this
 * size at exactly this scale, whatever screen the build machine has.
 */
internal object ShellPictures {

    fun render(
        widthPx: Int,
        heightPx: Int,
        density: Float = 1f,
        language: String = "en",
        player: PlayerController = IdlePlayer(),
        prepare: (ShellState) -> Unit = {},
        /** More than the few a still page needs, for a picture of something that builds up over time. */
        frames: Int = 0,
        /** Something shown over the window by the window's own overlay: a menu, a dialog. */
        over: @Composable (ShellState) -> Unit = {},
    ): Image {
        val state = ShellState(player = player, fontFetch = tf.tryptify.desktop.pages.FontFixtures()::fetch)
        prepare(state)
        val scene = ImageComposeScene(widthPx, heightPx, Density(density), coroutineContext = SceneThread()) {
            CompositionLocalProvider(LocalStrings provides StringTable.load(language)) {
                TryptifyDesktopTheme(state.themeKey) {
                    OnScreen {
                        TryptifyShell(state)
                        CompositionLocalProvider(LocalGlassOverlayHost provides state.overlays) { over(state) }
                    }
                }
            }
        }
        try {
            // A few frames: the page's fade, the fonts.
            scene.render(0)
            scene.render(400_000_000)
            var image = scene.render(800_000_000)
            for (frame in 1..frames) image = scene.render(800_000_000 + frame * 33_333_333L)
            return image
        } finally {
            scene.close()
        }
    }

    fun save(image: Image, name: String): File {
        val dir = File(System.getProperty("tryptify.pictures.dir") ?: "build/shell-pictures").apply { mkdirs() }
        val file = File(dir, "$name.png")
        file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        return file
    }
}
