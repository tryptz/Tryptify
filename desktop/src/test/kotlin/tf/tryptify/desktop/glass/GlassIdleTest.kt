package tf.tryptify.desktop.glass

import tf.tryptify.desktop.shell.SceneThread
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.LinkArea
import tf.monochrome.android.domain.model.PlayerGlassSettings
import tf.monochrome.android.ui.player.LensActivity
import tf.tryptify.desktop.player.IdlePlayer
import tf.tryptify.desktop.shell.Section
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.TryptifyDesktopTheme
import tf.tryptify.desktop.shell.TryptifyShell
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.StringTable

/**
 * A window nobody is touching draws nothing.
 *
 * Here the glass has to be told when the page behind it was drawn again
 * (`LensPlatform.kt`), and the first way of doing that drew every pane every
 * frame for ever. The danger in the second is a circle: a pane draws, the
 * page is drawn again because of it, which tells the panes to draw. These
 * hold that it is not one.
 */
class GlassIdleTest {

    private fun scene(state: ShellState) = ImageComposeScene(1280, 720, Density(1f), coroutineContext = SceneThread()) {
        CompositionLocalProvider(LocalStrings provides StringTable.load("en")) {
            TryptifyDesktopTheme(state.themeKey) { TryptifyShell(state) }
        }
    }

    /** Frames 16 ms apart until the window asks for no more; how many it took. */
    private fun settle(scene: ImageComposeScene, from: Long, limit: Int = 200): Int {
        var time = from
        var frames = 0
        do {
            scene.render(time)
            time += 16_000_000L
            frames++
            // What a change told the panes reaches them between frames.
            Thread.sleep(2)
        } while (scene.hasInvalidations() && frames < limit)
        return frames
    }

    @Test
    fun `a still window stops drawing`() {
        val state = ShellState(player = IdlePlayer())
        // A glass that holds still: one with surface motion is drawn every frame because it moves.
        state.changeGlass(LinkArea.PANELS, PlayerGlassSettings.CLEAR)
        val scene = scene(state)
        try {
            val frames = settle(scene, 0)
            assertTrue("the window never came to rest ($frames frames)", frames < 200)
            assertFalse(scene.hasInvalidations())
            val counted = LensActivity.count
            // Drawn again with nothing changed: no pane draws, and the page is not drawn.
            scene.render(10_000_000_000L)
            scene.render(10_016_000_000L)
            assertEquals("a still window told its glass to draw", counted, LensActivity.count)
            assertFalse(scene.hasInvalidations())
        } finally {
            scene.close()
        }
    }

    @Test
    fun `the glass draws again when the page behind it changes, and stops again`() {
        val state = ShellState(player = IdlePlayer())
        state.changeGlass(LinkArea.PANELS, PlayerGlassSettings.CLEAR)
        val scene = scene(state)
        try {
            settle(scene, 0)
            val before = LensActivity.count
            state.nav.go(Section.Settings)
            val frames = settle(scene, 20_000_000_000L)
            assertTrue("the page changed and the glass was not told", LensActivity.count > before)
            assertTrue("the window never came to rest after the page changed ($frames frames)", frames < 200)
        } finally {
            scene.close()
        }
    }
}
