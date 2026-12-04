package tf.monochrome.android.data.fonts

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

/**
 * A font with no small letters gets them as its capitals, and nothing else
 * of it changes. The fixture is the app's own Inter, and Inter with its
 * small letters taken out of its map: the shape of the display fonts this
 * is for (both test suites run from a module folder, so the path is the
 * same for each).
 */
class CapitalsOnlyTest {

    private val inter = File("../app/src/main/res/font/inter_regular.ttf").readBytes()
    private val interMap = CapitalsOnly.readCmap(inter)!!

    /** Inter as a capitals-only font: every small letter gone from its map. */
    private val capitals: ByteArray = CapitalsOnly.replaceTable(
        inter,
        "cmap",
        CapitalsOnly.writeCmap(interMap.filterKeys { !Character.isLowerCase(it) }),
    )!!

    @Test
    fun `a font with its small letters is never touched`() {
        assertFalse(CapitalsOnly.isCapitalsOnly(inter))
        assertNull(CapitalsOnly.withLowercaseAsCapitals(inter))
    }

    @Test
    fun `a font without them is capitals-only`() {
        assertTrue(CapitalsOnly.isCapitalsOnly(capitals))
    }

    @Test
    fun `a font with neither is not`() {
        // A symbol font: no letters at all.
        val symbols = CapitalsOnly.replaceTable(inter, "cmap", CapitalsOnly.writeCmap(interMap.filterKeys { it < 0x41 }))!!
        assertFalse(CapitalsOnly.isCapitalsOnly(symbols))
        assertNull(CapitalsOnly.withLowercaseAsCapitals(symbols))
    }

    @Test
    fun `each small letter is drawn with its capital`() {
        val fixed = CapitalsOnly.withLowercaseAsCapitals(capitals)!!
        val map = CapitalsOnly.readCmap(fixed)!!
        for (c in 'a'..'z') assertEquals("$c", interMap[c.uppercaseChar().code], map[c.code])
        // Accented and Latin Extended ones too, where the font has the capital.
        assertEquals(interMap['É'.code], map['é'.code])
        assertEquals(interMap['Ş'.code], map['ş'.code])
        assertEquals(interMap['Ğ'.code], map['ğ'.code])
        // Turkish dotless i is a small I.
        assertEquals(interMap['I'.code], map['ı'.code])
        // Every character it had is still where it was.
        for ((c, g) in interMap) if (!Character.isLowerCase(c)) assertEquals("U+%04X".format(c), g, map[c])
        assertFalse(CapitalsOnly.isCapitalsOnly(map))
    }

    @Test
    fun `nothing but the map changes`() {
        val fixed = CapitalsOnly.withLowercaseAsCapitals(capitals)!!
        for (tag in listOf("glyf", "loca", "hmtx", "name", "OS/2", "post")) {
            val before = table(inter, tag) ?: continue
            assertArrayEquals(tag, before, table(fixed, tag))
        }
        assertNull("a signature no longer signs it", table(fixed, "DSIG"))
    }

    @Test
    fun `the file's checksums are made again`() {
        val fixed = CapitalsOnly.withLowercaseAsCapitals(capitals)!!
        val b = ByteBuffer.wrap(fixed)
        val count = b.getShort(4).toInt()
        for (i in 0 until count) {
            val at = 12 + i * 16
            val tag = String(fixed, at, 4, Charsets.ISO_8859_1)
            var body = fixed.copyOfRange(b.getInt(at + 8), b.getInt(at + 8) + b.getInt(at + 12))
            if (tag == "head") body = body.copyOf().also { ByteBuffer.wrap(it).putInt(8, 0) }
            assertEquals(tag, sum(body), b.getInt(at + 4))
            assertEquals("$tag starts on four bytes", 0, b.getInt(at + 8) % 4)
        }
        // The whole file sums to the magic number the format asks for.
        assertEquals(0xB1B0AFBA.toInt(), sum(fixed))
    }

    @Test
    fun `a map reads back as it was written, past the first plane too`() {
        val map = mapOf(0x41 to 3, 0x42 to 4, 0x43 to 5, 0x61 to 3, 0xE9 to 9, 0xFFFD to 7, 0x1F600 to 11, 0x1F601 to 12)
        val font = CapitalsOnly.replaceTable(inter, "cmap", CapitalsOnly.writeCmap(map))!!
        assertEquals(map, CapitalsOnly.readCmap(font))
    }

    @Test
    fun `what is not a font is left alone`() {
        assertNull(CapitalsOnly.readCmap(ByteArray(64)))
        assertNull(CapitalsOnly.withLowercaseAsCapitals("<html>not a font</html>".toByteArray()))
        // A collection: one file, several fonts.
        val collection = inter.copyOf().also { ByteBuffer.wrap(it).putInt(0, 0x74746366) }
        assertNull(CapitalsOnly.withLowercaseAsCapitals(collection))
        // A table that claims to run past the end of the file.
        val broken = inter.copyOf(inter.size / 2)
        assertFalse(CapitalsOnly.isCapitalsOnly(broken))
    }

    private fun table(font: ByteArray, tag: String): ByteArray? {
        val b = ByteBuffer.wrap(font)
        for (i in 0 until b.getShort(4).toInt()) {
            val at = 12 + i * 16
            if (String(font, at, 4, Charsets.ISO_8859_1) == tag) {
                return font.copyOfRange(b.getInt(at + 8), b.getInt(at + 8) + b.getInt(at + 12))
            }
        }
        return null
    }

    private fun sum(data: ByteArray): Int {
        val padded = data.copyOf((data.size + 3) and 3.inv())
        val b = ByteBuffer.wrap(padded)
        var s = 0
        for (i in padded.indices step 4) s += b.getInt(i)
        return s
    }
}
