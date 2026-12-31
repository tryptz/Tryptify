package tf.monochrome.android.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which stations may be called Hi-Fi. Every one here is a real directory entry. */
class LosslessStationsTest {

    private fun station(
        name: String,
        codec: String?,
        url: String = "https://example.org/live",
        tags: String = "",
        bitrate: Int = 0,
        votes: Int = 0,
    ) = RadioStation(uuid = name, name = name, url = url, tags = tags, codec = codec, bitrate = bitrate, votes = votes)

    @Test
    fun `an Ogg station that says FLAC anywhere is lossless`() {
        assertTrue(station("Radio Paradise Rock Mix FLAC", "OGG").isLossless)
        assertTrue(station("Magic radio", "OGG", tags = "1980s,flac").isLossless)
        assertTrue(station("KALX 90.7FM Berkeley", "OGG", url = "https://stream.kalx.berkeley.edu:8443/kalx.flac").isLossless)
        assertTrue(station("Żyrardio", "FLAC").isLossless)
    }

    @Test
    fun `Ogg by itself is Vorbis or Opus as often as not, whatever its bitrate`() {
        assertFalse(station("Dance Wave!", "OGG", bitrate = 160).isLossless)
        assertFalse(station("An Opus station", "OGG", bitrate = 1500).isLossless)
    }

    @Test
    fun `an MP3 or AAC station is not lossless for having flac in its name`() {
        assertFalse(station("1st Greek Jazz FLAC Radio AAC+", "AAC").isLossless)
        assertFalse(station("Flachgau FM", "MP3").isLossless)
        assertFalse(station("Qabayan Radio 94.3 FM (FLAC)", "AAC+").isLossless)
    }

    @Test
    fun `a lossless row says FLAC and leaves out the directory's bitrate`() {
        assertEquals("FLAC", station("Naim Jazz [flac]", "OGG", bitrate = 128).qualityLabel)
        assertEquals("MP3 · 128k", station("Flachgau FM", "MP3", bitrate = 128).qualityLabel)
    }

    @Test
    fun `one stream listed twice is shown once, by its best known entry`() {
        val found = listOf(
            station("bluesflac", "OGG", "http://streams.radiomast.io/radioblues-flac", votes = 15),
            station("RadioBlues-Flac", "OGG", "https://streams.radiomast.io/radioblues-flac?x=1", votes = 22),
            station("Flachgau FM", "MP3", votes = 99),
            station("Radio Paradise Rock Mix FLAC", "OGG", "https://stream.radioparadise.com/rock-flac", votes = 45),
        )
        assertEquals(
            listOf("Radio Paradise Rock Mix FLAC", "RadioBlues-Flac"),
            losslessStations(found).map { it.name },
        )
    }
}
