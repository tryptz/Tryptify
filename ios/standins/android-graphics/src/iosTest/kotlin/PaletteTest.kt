import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PaletteTest {
    private fun picture(width: Int, height: Int, colour: (Int, Int) -> Int): Bitmap =
        Bitmap.createBitmap(IntArray(width * height) { colour(it % width, it / width) }, width, height, Bitmap.Config.ARGB_8888)

    @Test
    fun fewColoursAreGivenAsTheyAreInFiveBits() {
        val palette = Palette.from(picture(10, 10) { x, _ -> if (x < 7) 0xFF2060F0.toInt() else 0xFFF02040.toInt() }).generate()
        assertEquals(listOf(70, 30), palette.swatches.map { it.population })
        assertEquals(0xFF2060F0.toInt(), palette.dominantSwatch?.rgb)
        assertEquals(0xFFF02040.toInt(), palette.swatches[1].rgb)
    }

    @Test
    fun blackWhiteAndSkinAreLeftOut() {
        val palette = Palette.from(
            picture(9, 1) { x, _ -> listOf(Color.BLACK, Color.WHITE, 0xFFC09070.toInt())[x / 3] },
        ).generate()
        assertTrue(palette.swatches.isEmpty())
        assertNull(palette.dominantSwatch)
        assertNull(palette.vibrantSwatch)
        assertEquals(7, palette.getVibrantColor(7))
    }

    @Test
    fun neverMoreColoursThanAsked() {
        val palette = Palette.from(picture(64, 64) { x, y -> Color.rgb(x * 4, y * 4, (x + y) * 2) }).maximumColorCount(24).generate()
        assertTrue(palette.swatches.size in 2..24, "${palette.swatches.size}")
        assertTrue(palette.swatches.sumOf { it.population } <= 64 * 64)
    }

    @Test
    fun aColourTakenByOneTargetIsNotGivenToTheNext() {
        // One vibrant colour in the middle of the scale, one light: each has its own target.
        val palette = Palette.from(picture(10, 2) { x, _ -> if (x < 5) 0xFF1070E0.toInt() else 0xFF80C0F8.toInt() }).generate()
        val vibrant = assertNotNull(palette.vibrantSwatch)
        val light = assertNotNull(palette.lightVibrantSwatch)
        assertEquals(0xFF1070E0.toInt(), vibrant.rgb)
        assertTrue(light.rgb != vibrant.rgb)
    }

    @Test
    fun textColoursAreReadable() {
        val dark = Palette.Swatch(0xFF202020.toInt(), 1)
        assertEquals(0xFFFFFF, dark.bodyTextColor and 0xFFFFFF)
        assertTrue(ColorUtils.calculateContrast(dark.bodyTextColor, dark.rgb) >= 4.5)
        val light = Palette.Swatch(0xFFE0E0E0.toInt(), 1)
        assertEquals(0, light.bodyTextColor and 0xFFFFFF)
        assertTrue(ColorUtils.calculateContrast(light.titleTextColor, light.rgb) >= 3.0)
    }

    @Test
    fun colourSums() {
        assertEquals(21.0, ColorUtils.calculateContrast(Color.WHITE, Color.BLACK), 1e-9)
        assertEquals(1.0, ColorUtils.calculateLuminance(Color.WHITE), 1e-9)
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(0xFF336699.toInt(), hsl)
        assertEquals(210f, hsl[0], 0.01f)
        assertEquals(0.5f, hsl[1], 0.001f)
        assertEquals(0.4f, hsl[2], 0.001f)
        assertEquals(0xFF336699.toInt(), ColorUtils.HSLToColor(hsl))
        assertEquals(0xFF7F7F7F.toInt(), ColorUtils.blendARGB(Color.BLACK, Color.WHITE, 0.5f))
        assertEquals(0xFF7F7F7F.toInt(), ColorUtils.compositeColors(0x80000000.toInt(), Color.WHITE))
    }
}
