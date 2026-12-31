package tf.monochrome.android.domain.model

import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which dot on the real globe a station goes to. */
class StationPlacesTest {

    private val data = Json { ignoreUnknownKeys = true }
        .decodeFromString<WorldRadioData>(File("src/main/assets/world_radio.json").readText())
    private val places = StationPlaces(data)

    private fun station(
        name: String, country: String = "", region: String = "", tags: String = "",
        lat: Double? = null, lon: Double? = null, url: String = "https://example.org/$name", votes: Int = 0,
    ) = RadioStation(uuid = name, name = name, url = url, tags = tags, countryCode = country, region = region, lat = lat, lon = lon, votes = votes)

    private fun at(s: RadioStation): Pair<String, Boolean>? =
        places.place(s)?.let { p -> data.cities.single { it.id == p.cityId }.name to p.exact }

    @Test
    fun `coordinates win, then what it gives as its place, then its name`() {
        assertEquals("Hamburg" to true, at(station("Radio Berlin", "DE", lat = 53.55, lon = 10.0)))
        assertEquals("Hamburg" to true, at(station("Top 100 Berlin", "DE", region = "Hamburg")))
        assertEquals("Amsterdam" to true, at(station("Amsterdam Hardcore", "NL")))
    }

    @Test
    fun `one that says only its country goes to the busiest city, and is marked`() {
        assertEquals("Berlin" to false, at(station("Hardstyle", "DE", region = "Bayern")))
        // Filed at zero, zero, or out at sea: that is no place at all.
        assertEquals("Berlin" to false, at(station("Hardstyle", "DE", lat = 0.0, lon = 0.0)))
        assertEquals("Berlin" to false, at(station("Hardstyle", "DE", lat = 40.0, lon = -40.0)))
    }

    @Test
    fun `with no country only its own word for where it is counts`() {
        assertEquals("Essen" to true, at(station("x", region = "Essen", url = "https://x.stream.laut.fm/x")))
        assertEquals("Berlin" to false, at(station("Radio Paris", url = "https://x.stream.laut.fm/x")))
        assertNull(at(station("Radio Paris")))
        assertNull(at(station("Nowhere", "ZZ")))
    }

    @Test
    fun `a city's list has each stream once, strongest first`() {
        val own = listOf(station("a", votes = 9), station("b", votes = 2))
        val extra = listOf(
            PlacedStation(station("c", votes = 5), "x", true),
            PlacedStation(station("again", votes = 1, url = "http://example.org/a"), "x", true),
        )
        assertEquals(listOf("a", "c", "b"), withPlaced(own, extra).map { it.name })
        assertEquals(own, withPlaced(own, emptyList()))
    }
}
