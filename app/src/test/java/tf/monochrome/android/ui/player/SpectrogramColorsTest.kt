package tf.monochrome.android.ui.player

import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.monochrome.android.domain.model.SpectrogramColors

/**
 * The 3D spectrogram's palettes (Settings › 3D spectrogram › Colours, the
 * owner's asking on 2026-12-05: "add color option just like wavecandy") and
 * its peaks up to 500%.
 */
class SpectrogramColorsTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `peaks go up to 500 percent and no further`() {
        assertEquals(5f, Spectrogram3DSettings(peakHeight = 5f).clamped().peakHeight, 0f)
        assertEquals(5f, Spectrogram3DSettings(peakHeight = 9f).clamped().peakHeight, 0f)
        assertEquals(Spectrogram3DSettings.MIN_PEAK, Spectrogram3DSettings(peakHeight = 0f).clamped().peakHeight, 0f)
    }

    @Test
    fun `the album's colours are the look as shipped`() {
        assertEquals(SpectrogramColors.ALBUM.key, Spectrogram3DSettings.DEFAULT.colors)
        assertNull(Spectrogram3DSettings.DEFAULT.gradient())
        assertNull(SpectrogramPalette.of(0xFF3050E0.toInt(), 0xFFFF3050.toInt(), null).ramp)
    }

    @Test
    fun `a look saved before palettes reads as the album's`() {
        val saved = """{"secondsAcross":4.0,"peakHeight":1.5,"look":2}"""
        val s = json.decodeFromString<Spectrogram3DSettings>(saved).clamped()
        assertEquals(SpectrogramColors.ALBUM.key, s.colors)
        assertEquals(1.5f, s.peakHeight, 0f)
    }

    @Test
    fun `a palette this build does not know is the album's, and the rest of the look is kept`() {
        val saved = """{"colors":"aurora","peakHeight":3.0,"look":2}"""
        val s = json.decodeFromString<Spectrogram3DSettings>(saved).clamped()
        assertEquals(SpectrogramColors.ALBUM.key, s.colors)
        assertEquals(3f, s.peakHeight, 0f)
    }

    @Test
    fun `a palette and a custom gradient survive a save`() {
        val s = Spectrogram3DSettings(colors = "custom", customColors = listOf(0x112233, 0x445566, 0x778899))
        val back = json.decodeFromString<Spectrogram3DSettings>(json.encodeToString(Spectrogram3DSettings.serializer(), s)).clamped()
        assertEquals("custom", back.colors)
        assertArrayEquals(intArrayOf(0x112233, 0x445566, 0x778899), back.gradient())
        assertArrayEquals(SpectrogramColors.HEAT.stops, Spectrogram3DSettings(colors = "heat").gradient())
    }

    @Test
    fun `a custom gradient holds two to five colours, without alpha`() {
        fun clamp(vararg c: Int) = Spectrogram3DSettings.customColorsClamped(c.toList())
        assertEquals(Spectrogram3DSettings.DEFAULT_CUSTOM_COLORS, clamp())
        assertEquals(listOf(0xABCDEF, 0xABCDEF), clamp(0xABCDEF))
        assertEquals(listOf(1, 2, 3, 4, 5), clamp(1, 2, 3, 4, 5, 6, 7))
        assertEquals(listOf(0x123456), clamp(0xFF123456.toInt()).distinct())
    }

    @Test
    fun `every preset's colours are opaque RGB and there are at least two`() {
        SpectrogramColors.entries.filter { it != SpectrogramColors.ALBUM && it != SpectrogramColors.CUSTOM }.forEach { p ->
            assert(p.stops.size >= 2) { "${p.key} has fewer than two colours" }
            p.stops.forEach { assertEquals(p.key, it, it and 0xFFFFFF) }
        }
    }

    @Test
    fun `the nine shader colours hold a gradient of two, three, five or nine exactly`() {
        for (stops in listOf(intArrayOf(0x000000, 0xFFFFFF), intArrayOf(0xFF0000, 0x00FF00, 0x0000FF),
            intArrayOf(0x000000, 0x404040, 0x808080, 0xC0C0C0, 0xFFFFFF),
            intArrayOf(0x000000, 0x200000, 0x402000, 0x604020, 0x806040, 0xA08060, 0xC0A080, 0xE0C0A0, 0xFFFFFF))) {
            val ramp = SpectrogramColors.ramp(stops)
            assertEquals(SpectrogramColors.RAMP_STOPS * 3, ramp.size)
            for (t in listOf(0f, 0.1f, 0.25f, 0.5f, 0.6f, 0.75f, 1f)) {
                val want = SpectrogramColors.at(stops, t)
                val got = FloatArray(3).also { SpectrogramPalette.rampAt(ramp, t, it) }
                for (c in 0 until 3) assertEquals("$t", want[c], got[c], 1e-4f)
            }
        }
    }

    /** A gradient of [n] colours no two alike, red, green and blue each running their own way. */
    private fun gradientOf(n: Int) = IntArray(n) { i ->
        val t = i * 255 / (n - 1)
        (t shl 16) or ((255 - t) shl 8) or ((t * 7) % 256)
    }

    @Test
    fun `a gradient of four, six, seven or eight colours is drawn as nine of it, and the swatch shows those nine`() {
        // The stops of such a gradient do not fall on the shader's nine
        // places: Custom's four, Fire's six, Heat's seven, Rainbow's eight.
        for (n in listOf(4, 6, 7, 8)) {
            val stops = gradientOf(n)
            val ramp = SpectrogramColors.ramp(stops)
            assertEquals(SpectrogramColors.RAMP_STOPS * 3, ramp.size)
            val got = FloatArray(3)
            for (k in 0 until SpectrogramColors.RAMP_STOPS) {
                // At each of the nine places: the gradient's own colour there.
                val t = k / (SpectrogramColors.RAMP_STOPS - 1f)
                val want = SpectrogramColors.at(stops, t)
                SpectrogramPalette.rampAt(ramp, t, got)
                for (c in 0 until 3) {
                    assertEquals("$n colours at $t", want[c], ramp[k * 3 + c], 1e-6f)
                    assertEquals("$n colours at $t", want[c], got[c], 1e-5f)
                }
            }
            // Its ends are the gradient's ends, whatever lies between.
            for (c in 0 until 3) {
                assertEquals(SpectrogramColors.at(stops, 0f)[c], ramp[c], 0f)
                assertEquals(SpectrogramColors.at(stops, 1f)[c], ramp[(SpectrogramColors.RAMP_STOPS - 1) * 3 + c], 0f)
            }
            // Between two of the nine it is drawn straight from one to the
            // other, which is what a swatch through the nine draws too.
            for (k in 0 until SpectrogramColors.RAMP_STOPS - 1) {
                SpectrogramPalette.rampAt(ramp, (k + 0.5f) / (SpectrogramColors.RAMP_STOPS - 1f), got)
                for (c in 0 until 3) assertEquals((ramp[k * 3 + c] + ramp[(k + 1) * 3 + c]) / 2f, got[c], 1e-5f)
            }
            // The Settings swatch is those nine colours, not the stops.
            val swatch = tf.monochrome.android.ui.settings.drawnColors(ramp)
            assertEquals(SpectrogramColors.RAMP_STOPS, swatch.size)
            swatch.forEachIndexed { k, colour ->
                assertEquals(ramp[k * 3], colour.red, 1f / 255)
                assertEquals(ramp[k * 3 + 1], colour.green, 1f / 255)
                assertEquals(ramp[k * 3 + 2], colour.blue, 1f / 255)
                assertEquals(1f, colour.alpha, 0f)
            }
        }
    }

    @Test
    fun `every preset is drawn by its own nine colours, worked out once`() {
        val counts = SpectrogramColors.entries
            .filter { it != SpectrogramColors.ALBUM && it != SpectrogramColors.CUSTOM }
            .map { it.stops.size }.toSet()
        // The presets as shipped do use the counts the test above is for.
        assertTrue("$counts", counts.containsAll(listOf(6, 7, 8)))
        for (p in SpectrogramColors.entries) {
            if (p == SpectrogramColors.ALBUM || p == SpectrogramColors.CUSTOM) continue
            assertArrayEquals(p.key, SpectrogramColors.ramp(p.stops), p.drawn, 0f)
            assertTrue(p.key, p.drawn === p.drawn)
            // And that is what the view draws for it.
            val palette = SpectrogramPalette.of(0xFF3050E0.toInt(), 0xFFFF3050.toInt(), Spectrogram3DSettings(colors = p.key).gradient())
            assertArrayEquals(p.key, p.drawn, palette.ramp, 0f)
        }
    }

    @Test
    fun `the palette is kept from frame to frame and made again only when its colours change`() {
        val cache = SpectrogramPaletteCache()
        val heat = Spectrogram3DSettings(colors = "heat")
        val first = cache.of(0xFF3050E0.toInt(), 0xFFFF3050.toInt(), heat)
        // The next frames, and a frame with a linked value in the look (a copy).
        assertTrue(first === cache.of(0xFF3050E0.toInt(), 0xFFFF3050.toInt(), heat))
        assertTrue(first === cache.of(0xFF3050E0.toInt(), 0xFFFF3050.toInt(), heat.copy(peakHeight = 3f, angleDeg = 40f)))
        assertArrayEquals(SpectrogramColors.HEAT.drawn, first.ramp, 0f)
        // Another palette, another album colour, another Custom colour: a new one each.
        val ice = cache.of(0xFF3050E0.toInt(), 0xFFFF3050.toInt(), heat.copy(colors = "ice"))
        assertTrue(ice !== first)
        assertArrayEquals(SpectrogramColors.ICE.drawn, ice.ramp, 0f)
        val album = cache.of(0xFF3050E0.toInt(), 0xFFFF3050.toInt(), Spectrogram3DSettings.DEFAULT)
        assertNull(album.ramp)
        val nextSong = cache.of(0xFF10C0A0.toInt(), 0xFFFF3050.toInt(), Spectrogram3DSettings.DEFAULT)
        assertTrue(nextSong !== album)
        assertTrue(nextSong === cache.of(0xFF10C0A0.toInt(), 0xFFFF3050.toInt(), Spectrogram3DSettings.DEFAULT))
        val custom = Spectrogram3DSettings(colors = "custom", customColors = listOf(0x112233, 0x445566))
        val mine = cache.of(0xFF10C0A0.toInt(), 0xFFFF3050.toInt(), custom)
        assertTrue(mine === cache.of(0xFF10C0A0.toInt(), 0xFFFF3050.toInt(), custom.copy(gloss = 0.1f)))
        val edited = cache.of(0xFF10C0A0.toInt(), 0xFFFF3050.toInt(), custom.copy(customColors = listOf(0x112233, 0x778899)))
        assertTrue(edited !== mine)
        assertArrayEquals(SpectrogramColors.ramp(intArrayOf(0x112233, 0x778899)), edited.ramp, 0f)
    }

    @Test
    fun `quiet is the gradient's first colour and loud its last`() {
        val ramp = SpectrogramColors.ramp(SpectrogramColors.HEAT.stops)
        val out = FloatArray(3)
        SpectrogramPalette.rampAt(ramp, -1f, out)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f), out, 1e-6f)
        SpectrogramPalette.rampAt(ramp, 2f, out)
        assertArrayEquals(floatArrayOf(1f, 1f, 1f), out, 1e-6f)
    }

    @Test
    fun `a palette gives the water its own floor and tops`() {
        val p = SpectrogramPalette.of(0xFF3050E0.toInt(), 0xFFFF3050.toInt(), SpectrogramColors.ICE.stops)
        assertNotNull(p.ramp)
        assertArrayEquals(SpectrogramColors.at(SpectrogramColors.ICE.stops, SpectrogramPalette.RAMP_FLOOR_AT), p.base, 1e-6f)
        assertArrayEquals(SpectrogramColors.at(SpectrogramColors.ICE.stops, SpectrogramPalette.RAMP_GLOW_AT), p.glow, 1e-6f)
    }

    @Test
    fun `the shader reads all nine palette colours`() {
        // Each declared, and each read where the palette is walked: a colour
        // declared and left out of the walk would be a band the water skips.
        val walk = SPECTROGRAM_3D_SHADER.substringAfter("float3 ramp(float t) {").substringBefore("return c;")
        for (i in 0 until SpectrogramColors.RAMP_STOPS) {
            assertTrue("uRamp$i is not declared", SPECTROGRAM_3D_SHADER.contains("uniform float3 uRamp$i;"))
            assertTrue("uRamp$i is not read", Regex("\\buRamp$i\\b").containsMatchIn(walk))
        }
        assertTrue(SPECTROGRAM_3D_SHADER.contains("uniform float uRampOn;"))
        // And the water is coloured by the walk only as far as the palette is on.
        assertTrue(SPECTROGRAM_3D_SHADER.contains("mix(body, rampCol * rampCol, uRampOn)"))
    }
}
