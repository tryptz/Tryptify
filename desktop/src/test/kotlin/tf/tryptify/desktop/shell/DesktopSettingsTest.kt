package tf.tryptify.desktop.shell

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tf.monochrome.android.ui.theme.getColorScheme
import tf.tryptify.desktop.pages.AppVersion
import tf.tryptify.desktop.pages.desktopThemes
import java.io.File

/** What the shell remembers, and the phone's resources it reads as they are. */
class DesktopSettingsTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `what is set is there the next time the app starts`() {
        val file = File(folder.root, "sub/desktop.properties")
        DesktopSettings(file).apply {
            theme = "ocean"
            volume = 0.35f
            windowPlacement = SavedPlacement(DeskRect(10, 20, 1300, 800), maximized = true)
        }
        val again = DesktopSettings(file)
        assertEquals("ocean", again.theme)
        assertEquals(0.35f, again.volume, 0.0001f)
        assertEquals(SavedPlacement(DeskRect(10, 20, 1300, 800), true), again.windowPlacement)
        // Nothing left behind from the write.
        assertEquals(listOf("desktop.properties"), file.parentFile.list()!!.toList())
    }

    @Test
    fun `the queue and the spectrogram's look come back, the look as the phone stores it`() {
        val file = File(folder.root, "desktop.properties")
        val look = tf.monochrome.android.domain.model.Spectrogram3DSettings.DEFAULT.copy(secondsAcross = 2.5f, fftSize = 8192, bendDeg = 40f)
        DesktopSettings(file).apply {
            openFiles = listOf("C:\\Music\\a.flac", "D:\\ü\\b, c.mp3")
            openFileIndex = 1
            openFolder = "C:\\Music"
            spectrogram3d = look
        }
        val again = DesktopSettings(file)
        assertEquals(listOf("C:\\Music\\a.flac", "D:\\ü\\b, c.mp3"), again.openFiles)
        assertEquals(1, again.openFileIndex)
        assertEquals("C:\\Music", again.openFolder)
        assertEquals(look, again.spectrogram3d)
        // Out of range in the file (an older build's, a hand's): clamped on the way in, like the phone's.
        val wild = File(folder.root, "wild.properties")
        DesktopSettings(wild).spectrogram3d = look
        wild.writeText(wild.readText().replace("2.5", "9999"))
        val read = DesktopSettings(wild).spectrogram3d
        assertEquals(read.clamped(), read)
        assertTrue(read.secondsAcross < 100f)
        // Nothing saved: the phone's defaults, no files.
        val fresh = DesktopSettings.inMemory()
        assertEquals(tf.monochrome.android.domain.model.Spectrogram3DSettings.DEFAULT, fresh.spectrogram3d)
        assertEquals(emptyList<String>(), fresh.openFiles)
    }

    @Test
    fun `the lyrics' look starts as the phone's first look and is kept as the phone stores it`() {
        val fresh = DesktopSettings.inMemory()
        // Not the class's defaults: what a new install of the phone makes (PreferencesManager.lyricsFx).
        assertEquals(12f, fresh.lyricsFx.rotationDegrees, 0f)
        assertEquals(0.7f, fresh.lyricsFx.shadowDepth, 0f)
        assertEquals(0.8f, fresh.lyricsFx.bassReact, 0f)
        val file = File(folder.root, "lyrics.properties")
        val look = fresh.lyricsFx.copy(godRays = !fresh.lyricsFx.godRays, shadowDepth = 0.25f)
        DesktopSettings(file).lyricsFx = look
        assertEquals(look.clamped(), DesktopSettings(file).lyricsFx)
        assertTrue(file.readText().contains("lyrics_fx_json"))
    }

    @Test
    fun `a first start, a missing file and a broken one all give the defaults`() {
        for (settings in listOf(
            DesktopSettings(File(folder.root, "none.properties")),
            DesktopSettings(folder.newFile("broken.properties").apply { writeBytes(byteArrayOf(0, 1, 2, -1, 92, 117, 122)) }),
            DesktopSettings.inMemory(),
        )) {
            assertEquals(DEFAULT_THEME, settings.theme)
            assertEquals(1f, settings.volume, 0f)
            assertNull(settings.windowPlacement)
        }
    }

    @Test
    fun `a volume outside 0 to 1 is not kept as it is`() {
        val file = folder.newFile("v.properties")
        DesktopSettings(file).volume = 7f
        assertEquals(1f, DesktopSettings(file).volume, 0f)
        file.writeText("volume=-3\n")
        assertEquals(0f, DesktopSettings(file).volume, 0f)
        file.writeText("volume=loud\n")
        assertEquals(1f, DesktopSettings(file).volume, 0f)
    }

    @Test
    fun `settings kept in memory write nothing`() {
        val before = folder.root.list()!!.size
        DesktopSettings.inMemory().apply {
            theme = "nord"
            windowPlacement = null
        }
        assertEquals(before, folder.root.list()!!.size)
    }

    // The phone's own files, read from the phone's folders.

    @Test
    fun `the phone's icons load as they are`() {
        val names = Section.entries.map { it.icon }.filter { it.isNotEmpty() } +
            listOf("ic_glass_play", "ic_glass_pause", "ic_glass_skip_next", "ic_glass_skip_previous")
        for (name in names) {
            val icon = AppIcons.load(name, Density(1f))
            assertTrue("$name is empty", icon.viewportWidth > 0f && icon.viewportHeight > 0f)
        }
    }

    @Test
    fun `the phone's typeface is in the build, every weight`() {
        for (weight in listOf("light", "regular", "medium", "semibold", "bold")) {
            val font = javaClass.getResourceAsStream("/font/inter_$weight.ttf")
            assertNotNull("font/inter_$weight.ttf is not in the build", font)
            font!!.use { assertTrue(it.readBytes().size > 50_000) }
        }
    }

    @Test
    fun `the window's icon and the version are in the build`() {
        assertNotNull(javaClass.getResourceAsStream("/desktop/icon.png"))
        // The Windows app carries the Android app's version, read from its build file.
        val appBuild = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "app/build.gradle.kts") }.first { it.isFile }
        val versionName = Regex("""versionName\s*=\s*"([^"]+)"""").find(appBuild.readText())!!.groupValues[1]
        assertEquals(versionName, AppVersion.name)
    }

    @Test
    fun `every theme offered is one of the phone's, and no two are the same`() {
        assertTrue(desktopThemes.size >= 20)
        assertTrue(desktopThemes.any { it.first == DEFAULT_THEME })
        val schemes = desktopThemes.associate { (key, _) -> key to getColorScheme(key) }
        val looks = schemes.mapValues { (_, s) -> listOf(s.background, s.surface, s.primary, s.onSurface) }
        assertEquals("two themes look the same", looks.size, looks.values.toSet().size)
        // What the phone falls back to for a key it does not know is not offered under another name.
        assertNotEquals(looks.getValue("ocean"), looks.getValue(DEFAULT_THEME))
        // Text on its background can be read in every one of them.
        for ((key, s) in schemes) {
            val contrast = contrast(s.onBackground.luminanceOf(), s.background.luminanceOf())
            assertTrue("$key: text on its background is $contrast to 1", contrast >= 4.5f)
        }
    }

    private fun androidx.compose.ui.graphics.Color.luminanceOf(): Float {
        fun channel(c: Float) = if (c <= 0.03928f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
        return 0.2126f * channel(red) + 0.7152f * channel(green) + 0.0722f * channel(blue)
    }

    private fun contrast(a: Float, b: Float): Float = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)
}
