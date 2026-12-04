package tf.tryptify.desktop.shell

import androidx.compose.ui.text.font.FontWeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.TypeDefaults
import tf.monochrome.android.domain.model.TypeRole

/** The window's type: the owner's table, in Orbitron, built by the phone's own code. */
class DesktopTypeTest {

    @Test
    fun `the table is the owner's, as their phone's Fonts page shows it`() {
        // Weights as the screenshot of 2026-12-04 lists them; every size and width the app's own.
        val weights = mapOf(
            TypeRole.DISPLAY_LARGE to 800, TypeRole.DISPLAY_MEDIUM to 400, TypeRole.DISPLAY_SMALL to 200,
            TypeRole.HEADLINE_LARGE to 900, TypeRole.HEADLINE_MEDIUM to 500, TypeRole.HEADLINE_SMALL to 100,
            TypeRole.TITLE_LARGE to 200, TypeRole.TITLE_MEDIUM to 600, TypeRole.TITLE_SMALL to 100,
            TypeRole.BODY_LARGE to 200, TypeRole.BODY_MEDIUM to 900, TypeRole.BODY_SMALL to 200,
            TypeRole.LABEL_LARGE to 700, TypeRole.LABEL_MEDIUM to 100,
        )
        for (role in TypeRole.entries) {
            val spec = FIRST_TYPOGRAPHY.resolved(role)
            assertEquals(role.name, weights[role] ?: TypeDefaults.of(role).weight, spec.weight)
            assertEquals(role.name, TypeDefaults.of(role).sizeSp, spec.sizeSp, 0f)
            assertEquals(role.name, 100, spec.widthPercent)
        }
    }

    @Test
    fun `the window draws it in Orbitron, at the weights the table asks for`() {
        val type = AppTypography
        assertEquals(OrbitronFamily, type.displayLarge.fontFamily)
        assertEquals(OrbitronFamily, type.labelSmall.fontFamily)
        assertEquals(FontWeight(800), type.displayLarge.fontWeight)
        assertEquals(FontWeight(900), type.bodyMedium.fontWeight)
        assertEquals(FontWeight(100), type.titleSmall.fontWeight)
        // At 100 % wide nothing is squeezed.
        assertEquals(null, type.bodyLarge.textGeometricTransform)
    }

    @Test
    fun `the font's six weights and its licence ship with the window`() {
        for (weight in 400..900 step 100) {
            val bytes = javaClass.classLoader.getResourceAsStream("desktop/font/orbitron_$weight.ttf")?.use { it.readBytes() }
            assertNotNull("orbitron_$weight.ttf", bytes)
            assertTrue("orbitron_$weight.ttf is not a font", bytes!!.size > 10_000 && bytes[0] == 0.toByte() && bytes[1] == 1.toByte())
        }
        val licence = javaClass.classLoader.getResourceAsStream("desktop/font/OFL.txt")!!.bufferedReader().readText()
        assertTrue(licence.startsWith("Copyright 2018 The Orbitron Project Authors"))
        assertTrue("SIL Open Font License, Version 1.1" in licence)
    }
}
