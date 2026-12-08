package tf.monochrome.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Every slider is the app's [Slider] or [ValueSlider], which hand Material
 * the callbacks of their latest composition. Material 3 1.5's own slider
 * keeps the ones it was first composed with for a tap on its track, and a
 * tap then saved settings as they were when the page opened (the owner,
 * 2026-12-08: moving one slider reset the others).
 */
class SlidersUseLatestCallbacksTest {
    @Test
    fun `no file uses Material's slider directly`() {
        val direct = Regex("""import androidx\.compose\.material3\.Slider\s*$|androidx\.compose\.material3\.Slider\(""", RegexOption.MULTILINE)
        val offenders = File("src/main/java").walkTopDown()
            .filter { it.extension == "kt" && it.name != "ValueSlider.kt" }
            .filter { direct.containsMatchIn(it.readText()) }
            .map { it.path }
            .toList()
        assertEquals("use tf.monochrome.android.ui.components.Slider", emptyList<String>(), offenders)
    }
}
