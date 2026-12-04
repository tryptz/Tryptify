package tf.tryptify.desktop.shell

import tf.monochrome.android.domain.model.LyricsFxSettings
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.tryptify.desktop.pages.SettingsCategory
import tf.tryptify.desktop.player.NowPlaying
import tf.tryptify.desktop.player.PlayerController

/**
 * Draws the shell at the sizes that matter and keeps the pictures
 * (`desktop/build/shell-pictures/`), to be looked at: no test can say a
 * layout looks right. What it can say is that each one drew at all.
 */
class ShellPicturesTest {

    private class Playing : PlayerController {
        override val nowPlaying = NowPlaying("To the Moon and Back", "Savage Garden", 341_000)
        override val playing = true
        override val positionMillis = 127_000L
        override val volume = 0.7f
        override val muted = false
        override fun playPause() = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun seekBy(millis: Long) = Unit
        override fun seekTo(fraction: Float) = Unit
        override fun changeVolume(volume: Float) = Unit
        override fun toggleMute() = Unit
    }

    private fun picture(name: String, w: Int, h: Int, density: Float = 1f, language: String = "en", playing: Boolean = false, prepare: (ShellState) -> Unit = {}) {
        val image = if (playing) {
            ShellPictures.render(w, h, density, language, Playing(), prepare)
        } else {
            ShellPictures.render(w, h, density, language, prepare = prepare)
        }
        val file = ShellPictures.save(image, name)
        assertTrue("$name is empty", file.length() > 5_000)
    }

    @Test
    fun `every page, wide and phone-wide`() {
        // Every section and every settings page, at a laptop's 16:9 and at a
        // phone's width, a song playing: `pages-<width>-<page>`.
        for ((w, h) in listOf(1280 to 720, 480 to 800)) {
            for (section in Section.entries.filter { it != Section.Settings }) {
                picture("pages-$w-${section.name.lowercase()}", w, h, playing = true) { it.nav.go(section) }
            }
            for (category in SettingsCategory.entries) {
                picture("pages-$w-settings-${category.name.lowercase()}", w, h, playing = true) {
                    it.nav.go(Section.Settings)
                    it.settingsCategory = category
                }
            }
        }
    }

    @Test
    fun `the wide window, 16 to 9`() {
        picture("1280x720-home", 1280, 720)
        picture("1280x720-themes", 1280, 720, playing = true) { it.nav.go(Section.Settings) }
        picture("1280x720-shortcuts", 1280, 720) {
            it.nav.go(Section.Settings)
            it.settingsCategory = SettingsCategory.Shortcuts
        }
        picture("1280x720-input", 1280, 720) {
            it.nav.go(Section.Settings)
            it.settingsCategory = SettingsCategory.Input
        }
        picture("1280x720-search", 1280, 720, playing = true) { it.nav.go(Section.Search) }
    }

    @Test
    fun `full HD, and full HD at 150 percent`() {
        picture("1920x1080-themes", 1920, 1080, playing = true) { it.nav.go(Section.Settings) }
        picture("1920x1080-themes-panel", 1920, 1080, playing = true) {
            it.nav.go(Section.Settings)
            it.panelOpen = true
        }
        picture("1920x1080-at-150-themes", 1920, 1080, density = 1.5f, playing = true) { it.nav.go(Section.Settings) }
    }

    @Test
    fun `the 3D spectrogram's settings, with its preview`() {
        // Plain surfaces: this is about the tab, and each frame of the glass costs a tenth of a second here.
        val image = ShellPictures.render(1280, 720, player = Playing(), frames = 90, prepare = {
            it.chooseRemoveGlass(true)
            it.nav.go(Section.Settings)
            it.settingsCategory = SettingsCategory.Visuals
            it.visualsTab = 2
        })
        assertTrue(ShellPictures.save(image, "1280x720-spectrogram-settings").length() > 5_000)
    }

    @Test
    fun `the lyrics' settings, with the lyric view as its preview`() {
        // Plain surfaces, as the spectrogram's tab is drawn: this is about the tab. With them the god rays are off;
        // the lyric view with its rays has a picture of its own (LyricSceneTest).
        val image = ShellPictures.render(1280, 720, player = Playing(), frames = 100, prepare = {
            it.chooseRemoveGlass(true)
            it.nav.go(Section.Settings)
            it.settingsCategory = SettingsCategory.Visuals
            it.visualsTab = 3
            // A theme with the god rays on, so the preview shows the light.
            it.changeLyricsFx(LyricsFxSettings.PRESETS.first { p -> p.first == "Sunburst" }.second, keep = false)
        })
        assertTrue(ShellPictures.save(image, "1280x720-lyrics-settings").length() > 5_000)
    }

    @Test
    fun `MilkDrop's settings`() {
        // With the frame's glass: the tab has no preview to make a picture slow.
        picture("1280x720-milkdrop-settings", 1280, 720, playing = true) {
            it.nav.go(Section.Settings)
            it.settingsCategory = SettingsCategory.Visuals
            it.visualsTab = 4
        }
    }

    @Test
    fun `the glass and its settings`() {
        picture("1920x1080-visuals", 1920, 1080, playing = true) {
            it.nav.go(Section.Settings)
            it.settingsCategory = SettingsCategory.Visuals
            it.panelOpen = true
        }
        picture("1280x720-visuals-prism", 1280, 720, playing = true) {
            it.nav.go(Section.Settings)
            it.settingsCategory = SettingsCategory.Visuals
            val prism = tf.monochrome.android.domain.model.PlayerGlassSettings.PRESETS.first { (name, _) -> name == "Prism" }.second
            it.changeGlass(tf.monochrome.android.domain.model.LinkArea.PANELS, prism)
        }
        picture("1280x720-no-glass", 1280, 720, playing = true) {
            it.nav.go(Section.Settings)
            it.chooseRemoveGlass(true)
        }
    }

    @Test
    fun `a row's menu, in the window's glass`() {
        val image = ShellPictures.render(
            1280, 720, player = Playing(), frames = 12,
            over = {
                GlassMenu(
                    listOf(MenuEntry("Play") { }, MenuEntry("Play next") { }, MenuEntry("Add to queue") { }, MenuEntry("Go to album", enabled = false) { }),
                    androidx.compose.ui.unit.IntOffset(520, 150),
                ) { }
            },
        )
        val file = ShellPictures.save(image, "1280x720-menu")
        assertTrue("the menu's picture is empty", file.length() > 5_000)
    }

    @Test
    fun `medium and narrow windows`() {
        picture("960x720-themes", 960, 720, playing = true) { it.nav.go(Section.Settings) }
        picture("480x800-home", 480, 800, playing = true)
        picture("480x800-themes", 480, 800) { it.nav.go(Section.Settings) }
        picture("1280x480-short", 1280, 480, playing = true)
    }

    @Test
    fun `another theme and another language`() {
        picture("1280x720-ocean-de", 1280, 720, language = "de", playing = true) {
            it.chooseTheme("ocean")
            it.nav.go(Section.Settings)
            it.settingsCategory = SettingsCategory.Shortcuts
        }
        picture("1280x720-light-ja", 1280, 720, language = "ja", playing = true) {
            it.chooseTheme("monochrome_light")
            it.nav.go(Section.Home)
        }
    }
}
