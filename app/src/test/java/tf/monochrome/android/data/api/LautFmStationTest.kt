package tf.monochrome.android.data.api

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.isHardDance

/** laut.fm's reply, cut down from a real one (2026-12-31). */
class LautFmStationTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val reply = """
        {"total": 2, "offset": 0, "limit": 100, "next_offset": null, "items": [
          {"name": "djdenmay", "display_name": "DJdenmay", "spoken_name": null,
           "page_url": "https://laut.fm/djdenmay",
           "stream_url": "https://djdenmay.stream.laut.fm/djdenmay",
           "lat": null, "genres": ["Hardstyle", "Early Hardstyle", "Euphoric"],
           "active": true, "position": 78,
           "images": {"station": "https://assets.laut.fm/a", "station_640x640": "https://assets.laut.fm/a?t=_640x640"}},
          {"name": "gone", "stream_url": "https://gone.stream.laut.fm/gone", "active": false}
        ]}
    """

    @Test
    fun `a station is read whole, and one off air is left out`() {
        val (playing, gone) = json.decodeFromString<LautFmPage>(reply).items.map { it.toDomain() }
        assertNull(gone)
        checkNotNull(playing)
        assertEquals("lautfm_djdenmay", playing.uuid)
        assertEquals("DJdenmay", playing.name)
        assertEquals("https://djdenmay.stream.laut.fm/djdenmay", playing.url)
        assertEquals("https://assets.laut.fm/a?t=_640x640", playing.favicon)
        assertEquals("MP3 · 128k", playing.qualityLabel)
        assertTrue(playing.isHardDance)
    }
}
