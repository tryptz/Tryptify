package tf.monochrome.android.ui.settings.fonts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tf.monochrome.android.ui.theme.BundledFonts

/**
 * Google Fonts knows the families that ship with the app, so it previews
 * them instead of downloading a copy (the owner's Fonts page of 2026-12-04
 * had ten such copies).
 */
class BuiltInFontKeyTest {

    @Test
    fun `Inter, the default, is the default's key`() {
        assertEquals(DEFAULT_FONT_KEY, builtInKeyFor("Inter"))
        assertEquals(DEFAULT_FONT_KEY, builtInKeyFor("inter"))
    }

    @Test
    fun `every font that ships is found by its Google family name`() {
        BundledFonts.ALL.forEach { font ->
            assertEquals(font.displayName, BundledFonts.idOf(font), builtInKeyFor(font.displayName))
            assertEquals(BundledFonts.idOf(font), builtInKeyFor(font.displayName.uppercase()))
        }
    }

    @Test
    fun `a family that does not ship is not built in`() {
        assertNull(builtInKeyFor("Roboto"))
        assertNull(builtInKeyFor("Inter Tight"))
    }
}
