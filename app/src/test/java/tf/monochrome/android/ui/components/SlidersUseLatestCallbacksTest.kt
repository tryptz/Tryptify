package tf.monochrome.android.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
    private val main = File("src/main/java")

    @Test
    fun `no file uses Material's slider directly`() {
        val files = main.walkTopDown().filter { it.extension == "kt" && it.name != "ValueSlider.kt" }.toList()
        // Run from another folder, the walk finds nothing and every file
        // "passes". The app has some nine hundred Kotlin files, and twenty
        // of them have a slider.
        assertTrue("only ${files.size} files under ${main.absolutePath}: run from the app module", files.size > 500)
        assertTrue(
            "no file with the app's slider was read",
            files.count { "import tf.monochrome.android.ui.components.Slider" in it.readText() } > 10,
        )
        val offenders = files.filter { usesMaterialSlider(it.readText()) }.map { it.path }
        assertEquals("use tf.monochrome.android.ui.components.Slider", emptyList<String>(), offenders)
    }

    @Test
    fun `Material's slider is found however it is imported`() {
        val named = "package a.b\n\nimport androidx.compose.material3.Slider\n\nfun f() { Slider(1f, {}) }\n"
        val qualified = "package a.b\n\nfun f() { androidx.compose.material3.Slider(1f, {}) }\n"
        val aliased = "package a.b\n\nimport androidx.compose.material3.Slider as M3Slider\n\nfun f() { M3Slider(1f, {}) }\n"
        val range = "package a.b\n\nimport androidx.compose.material3.RangeSlider\n\nfun f() { RangeSlider(0f..1f, {}) }\n"
        // Material's whole package, and a call the app's slider was not imported for.
        val wildcard = "package a.b\n\nimport androidx.compose.material3.*\n\nfun f() {\n    Slider(1f, {})\n}\n"
        for (source in listOf(named, qualified, aliased, range, wildcard)) assertTrue(source, usesMaterialSlider(source))
    }

    @Test
    fun `the app's slider is not taken for Material's`() {
        val app = "package a.b\n\nimport tf.monochrome.android.ui.components.Slider\n\nfun f() { Slider(1f, {}) }\n"
        // A named import wins over Material's whole package.
        val both = "package a.b\n\nimport androidx.compose.material3.*\nimport tf.monochrome.android.ui.components.Slider\n\nfun f() { Slider(1f, {}) }\n"
        // So does the file's own package.
        val beside = "package tf.monochrome.android.ui.components\n\nimport androidx.compose.material3.*\n\nfun f() { Slider(1f, {}) }\n"
        // Material's package with no slider in the file, and other sliders by name.
        val none = "package a.b\n\nimport androidx.compose.material3.*\n\nfun f() { Text(\"x\"); ValueSlider(1f, {}); SpectroSlider(); SliderDefaults.colors() }\n"
        val colors = "package a.b\n\nimport androidx.compose.material3.SliderDefaults\nimport androidx.compose.material3.SliderState\n\nfun f() { SliderDefaults.colors() }\n"
        for (source in listOf(app, both, beside, none, colors)) assertFalse(source, usesMaterialSlider(source))
    }

    /** Whether [source] calls Material's `Slider` or `RangeSlider` itself. */
    private fun usesMaterialSlider(source: String): Boolean {
        if (named.containsMatchIn(source) || qualified.containsMatchIn(source)) return true
        // With `material3.*` a bare `Slider(` is Material's, unless the app's
        // is imported by name or the file is in its package: both come first.
        return wildcard.containsMatchIn(source) &&
            bareCall.containsMatchIn(source) &&
            "import tf.monochrome.android.ui.components.Slider" !in source &&
            !ownPackage.containsMatchIn(source)
    }

    private val named = Regex("""^import androidx\.compose\.material3\.(Range)?Slider(\s+as\s+\w+)?\s*$""", RegexOption.MULTILINE)
    private val qualified = Regex("""androidx\.compose\.material3\.(Range)?Slider\(""")
    private val wildcard = Regex("""^import androidx\.compose\.material3\.\*\s*$""", RegexOption.MULTILINE)
    private val bareCall = Regex("""(?<![\w.])(Range)?Slider\(""")
    private val ownPackage = Regex("""^package tf\.monochrome\.android\.ui\.components\s*$""", RegexOption.MULTILINE)
}
