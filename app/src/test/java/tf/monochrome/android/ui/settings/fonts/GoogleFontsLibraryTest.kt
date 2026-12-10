package tf.monochrome.android.ui.settings.fonts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.fonts.ImportedFont
import java.io.File

/**
 * Google Fonts knows a family the library already has ([importedFamily]), and
 * keeps only so many previews read ([recentPreviews]).
 */
class GoogleFontsLibraryTest {

    private fun font(name: String, family: String = name, usable: Boolean = true, cuts: Int = 1) = ImportedFont(
        file = File("/fonts/$name.ttf"),
        name = name,
        usable = usable,
        files = (1..cuts).map { File("/fonts/$name-$it.ttf") },
        family = family,
    )

    @Test
    fun `a family whose one cut is not Regular is found by its family`() {
        // As the library lists them: the name carries the style, the family
        // does not. Found by the listed name alone, these never were.
        val library = listOf(
            font("Buda Light", family = "Buda"),
            font("UnifrakturCook Bold", family = "UnifrakturCook"),
            font("Molle Italic", family = "Molle"),
        )
        assertEquals("Buda Light", importedFamily(library, "Buda")?.name)
        assertEquals("UnifrakturCook Bold", importedFamily(library, "UnifrakturCook")?.name)
        assertEquals("Molle Italic", importedFamily(library, "molle")?.name)
        assertNull(importedFamily(library, "Roboto"))
        assertNull("another family that starts the same", importedFamily(library, "Buda Display"))
    }

    @Test
    fun `a family of many cuts, and one named with dashes or other case, is found`() {
        val library = listOf(
            font("Roboto", cuts = 12),
            font("Noto Sans JP", family = "Noto Sans JP", cuts = 9),
            font("IBM Plex Sans", family = "IBM-Plex  Sans"),
        )
        assertEquals("Roboto", importedFamily(library, "Roboto")?.name)
        assertEquals("Noto Sans JP", importedFamily(library, "noto sans jp")?.name)
        assertEquals("IBM Plex Sans", importedFamily(library, "IBM Plex Sans")?.name)
        assertNull(importedFamily(library, "Noto Sans"))
    }

    @Test
    fun `a file that cannot be read as a font is never the family`() {
        val library = listOf(font("Lobster", usable = false), font("Lobster Two", family = "Lobster Two"))
        assertNull(importedFamily(library, "Lobster"))
        assertEquals("Lobster Two", importedFamily(library, "Lobster Two")?.name)
    }

    @Test
    fun `a font listed with no family of its own is found by its name`() {
        // ImportedFont's family is its name unless the library says otherwise.
        val plain = ImportedFont(File("/fonts/Abel.ttf"), "Abel", usable = true)
        assertEquals("Abel", importedFamily(listOf(plain), "abel")?.name)
    }

    @Test
    fun `only the previews most lately shown are kept`() {
        val kept = recentPreviews<Int>(3)
        kept["a"] = 1
        kept["b"] = 2
        kept["c"] = 3
        // A row drawn again counts as shown: it outlasts ones read after it.
        assertEquals(1, kept["a"])
        kept["d"] = 4
        assertEquals(setOf("a", "c", "d"), kept.keys)
        kept["e"] = 5
        kept["f"] = 6
        assertEquals(3, kept.size)
        assertNull(kept["a"])
        assertTrue("f" in kept)
    }
}
