package tf.monochrome.android.domain.model

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** A station on the globe: the city its dot is, and whether the station itself said so. */
data class PlacedStation(val station: RadioStation, val cityId: String, val exact: Boolean)

/**
 * Finds the city on the globe a station belongs to.
 *
 * In order: the coordinates it is filed with, a city it names (its region or
 * location first, then its own name, then its tags), and failing those its
 * country's busiest city, marked as not exact so nothing says it is from there.
 * A station with neither place nor country has no city.
 */
class StationPlaces(private val data: WorldRadioData) {
    private val scale = data.scale.toDouble().takeIf { it > 0 } ?: 1.0
    private val byCountry = data.cities.groupBy { it.country.uppercase() }

    fun place(station: RadioStation): PlacedStation? {
        val code = station.countryCode.trim().uppercase()
        val here = if (code.isBlank()) data.cities else byCountry[code].orEmpty()
        if (here.isEmpty()) return null

        if (station.lat != null && station.lon != null && (station.lat != 0.0 || station.lon != 0.0)) {
            val nearest = here.minBy { distance(station.lat, station.lon, it.lat / scale, it.lon / scale) }
            if (distance(station.lat, station.lon, nearest.lat / scale, nearest.lon / scale) < NEAR) {
                return PlacedStation(station, nearest.id, exact = true)
            }
        }

        // With no country a name or a tag could mean any town on Earth: only what
        // the station gives as its location counts.
        val words = if (code.isBlank()) listOf(station.region) else listOf(station.region, station.name, station.tags)
        for (text in words) {
            val said = text.lowercase()
            if (said.isBlank()) continue
            here.filter { said.containsWord(it.name.lowercase()) || said.containsWord(it.ascii.lowercase()) }
                // Among several, the busiest is the one most likely meant.
                .maxByOrNull { it.stations }
                ?.let { return PlacedStation(station, it.id, exact = true) }
        }

        val home = code.ifBlank { station.hostCountry } ?: return null
        val busiest = byCountry[home]?.maxByOrNull { it.stations } ?: return null
        return PlacedStation(station, busiest.id, exact = false)
    }

    private companion object {
        /** Radians along the ground, about 150 km: further than that, a dot is not the station's city. */
        const val NEAR = 0.0235

        /** Great-circle distance, radians. */
        fun distance(lat: Double, lon: Double, toLat: Double, toLon: Double): Double {
            val a = Math.toRadians(lat)
            val b = Math.toRadians(toLat)
            val dLat = sin((b - a) / 2)
            val dLon = sin(Math.toRadians(toLon - lon) / 2)
            return 2 * asin(sqrt((dLat * dLat + cos(a) * cos(b) * dLon * dLon).coerceIn(0.0, 1.0)))
        }
    }
}

/** laut.fm is a German host and rarely says more; anyone else's silence is just silence. */
private val RadioStation.hostCountry: String?
    get() = "DE".takeIf { url.substringAfter("://").substringBefore('/').endsWith("laut.fm") }

/** Word-boundary rather than contains: "Ely" is a city, and "Barely Radio" is not from it. */
private fun String.containsWord(word: String): Boolean {
    if (word.isBlank()) return false
    var from = 0
    while (true) {
        val at = indexOf(word, from)
        if (at < 0) return false
        val after = at + word.length
        if ((at == 0 || !this[at - 1].isLetterOrDigit()) && (after >= length || !this[after].isLetterOrDigit())) return true
        from = at + 1
    }
}

/**
 * A city's own stations with the ones [placed] there among them, most votes
 * first and each stream once.
 */
fun withPlaced(own: List<RadioStation>, placed: List<PlacedStation>): List<RadioStation> =
    if (placed.isEmpty()) own else (own + placed.map { it.station }).strongestOncePerStream()
