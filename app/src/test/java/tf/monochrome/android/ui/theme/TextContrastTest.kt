package tf.monochrome.android.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every text colour on every surface it is put on, in every theme there is and any there could be. */
class TextContrastTest {

    private fun check(name: String, s: ColorScheme, containers: Boolean = true) {
        fun seen(c: Color) = c.compositeOver(s.background)
        val layers = mapOf(
            "background" to s.background, "surface" to s.surface, "surfaceVariant" to s.surfaceVariant,
            "containerLow" to s.surfaceContainerLow, "container" to s.surfaceContainer, "containerHigh" to s.surfaceContainerHigh,
        )
        // A container can be the accent itself, on which the page's words are not used: it has its own.
        val raised = if (!containers) emptyMap() else mapOf(
            "containerHighest" to s.surfaceContainerHighest, "primaryContainer" to s.primaryContainer,
            "secondaryContainer" to s.secondaryContainer,
        )
        fun reads(what: String, ink: Color, on: Color, least: Double) {
            val ratio = contrastRatio(ink, seen(on))
            assertTrue("$name: $what is %.2f".format(ratio), ratio >= least - 0.02)
        }
        for ((ink, color) in mapOf("onSurface" to s.onSurface, "onSurfaceVariant" to s.onSurfaceVariant, "onBackground" to s.onBackground)) {
            for ((on, ground) in layers + raised) reads("$ink on $on", color, ground, 4.5)
        }
        for ((ink, color) in mapOf("primary" to s.primary, "secondary" to s.secondary, "tertiary" to s.tertiary, "error" to s.error)) {
            for ((on, ground) in layers) reads("$ink on $on", color, ground, 4.5)
            for ((on, ground) in raised) reads("$ink on $on", color, ground, 3.0)
        }
        reads("onPrimary", s.onPrimary, s.primary, 4.5)
        reads("onSecondary", s.onSecondary, s.secondary, 4.5)
        reads("onTertiary", s.onTertiary, s.tertiary, 4.5)
        reads("onError", s.onError, s.error, 4.5)
        reads("onPrimaryContainer", s.onPrimaryContainer, s.primaryContainer, 4.5)
        reads("onSecondaryContainer", s.onSecondaryContainer, s.secondaryContainer, 4.5)
        reads("onTertiaryContainer", s.onTertiaryContainer, s.tertiaryContainer, 4.5)
        reads("onErrorContainer", s.onErrorContainer, s.errorContainer, 4.5)
        reads("inverseOnSurface", s.inverseOnSurface, s.inverseSurface, 4.5)
    }

    @Test fun `every theme in the picker`() {
        for (name in themeDisplayNames.keys - "system" - MATERIAL_YOU_KEY) for (paper in Paper.entries) {
            check("$name/$paper", getColorScheme(name, paper))
        }
    }

    @Test fun `any two colours a listener or a cover can pick`() {
        val accents = (0 until 360 step 45).map { Color.hsl(it.toFloat(), 0.9f, 0.5f) } + listOf(Color.Black, Color.White, Color(0xFF7F7F7F))
        val grounds = listOf(Color.Black, Color(0xFF121212), Color(0xFF2E3440), Color(0xFF5A1020), Color(0xFFE8E0D0), Color.White)
        for (accent in accents) for (ground in grounds) check("$accent on $ground", customScheme(accent, ground), containers = false)
    }

    @Test fun `a colour that already reads is left as the theme has it`() {
        assertEquals(OceanPrimary, getColorScheme("ocean").primary)
        assertEquals(GoldPrimary, getColorScheme("gold").primary)
        assertEquals(MonoTextSecondary, getColorScheme("monochrome_dark").onSurfaceVariant)
    }

    @Test fun `faded text stops fading where it stops reading`() {
        // On black there is room to fade to what was asked for.
        assertEquals(0.7f, quietAlpha(Color.White, listOf(Color.Black), 0.7f), 0f)
        for (ground in listOf(DraculaSurface, NordSurface, Color(0xFF6A6A6A), Color(0xFFEFEFEF))) {
            val ink = if (relativeLuminance(ground) > 0.3) Color.Black else Color.White
            val alpha = quietAlpha(ink, listOf(ground), 0.3f)
            assertTrue(alpha > 0.3f)
            assertTrue(contrastRatio(ink.copy(alpha = alpha).compositeOver(ground), ground) >= 4.49)
        }
    }
}
