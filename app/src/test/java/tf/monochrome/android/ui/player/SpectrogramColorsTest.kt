package tf.monochrome.android.ui.player

import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            intArrayOf(0x000000, 0x404040, 0x808080, 0xC0C0C0, 0xFFFFFF))) {
            val ramp = SpectrogramColors.ramp(stops)
            assertEquals(SpectrogramColors.RAMP_STOPS * 3, ramp.size)
            for (t in listOf(0f, 0.1f, 0.25f, 0.5f, 0.6f, 0.75f, 1f)) {
                val want = SpectrogramColors.at(stops, t)
                val got = FloatArray(3).also { SpectrogramPalette.rampAt(ramp, t, it) }
                for (c in 0 until 3) assertEquals("$t", want[c], got[c], 1e-4f)
            }
        }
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
        for (i in 0 until SpectrogramColors.RAMP_STOPS) {
            assert(SPECTROGRAM_3D_SHADER.contains("uniform float3 uRamp$i;")) { "uRamp$i is not declared" }
        }
        assert(SPECTROGRAM_3D_SHADER.contains("uniform float uRampOn;"))
    }
}
