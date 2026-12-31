package tf.monochrome.android.domain.model

import kotlinx.serialization.Serializable

/**
 * A city on the globe, and how much radio comes out of it.
 *
 * A city is in this dataset only because live stations were found naming it at
 * build time (`tools/fetch_world_radio.py`). That is the whole claim a dot on the
 * globe makes: you can tune into something here. Cities nobody broadcasts from
 * are absent rather than drawn empty.
 *
 * [lat] and [lon] are stored as hundredths of a degree — see [WorldRadioData.scale]
 * — because at 0.01° the error is under a screen pixel at any zoom the globe
 * offers, and integers halve the asset.
 *
 * [stations] is the count measured at build time. It sizes the dot and nothing
 * else: what a listener actually gets is fetched live when they tap, because
 * stream URLs rot far faster than the app ships.
 */
@Serializable
data class RadioCity(
    val id: String = "",
    val name: String = "",
    /** ASCII spelling, for matching and for fonts that can't render the local one. */
    val ascii: String = "",
    /** ISO 3166-1 alpha-2. */
    val country: String = "",
    val lat: Int = 0,
    val lon: Int = 0,
    val population: Int = 0,
    val stations: Int = 0,
)

/**
 * A country the globe has radio in.
 *
 * Derived from the cities rather than shipped: the asset already knows which
 * country every broadcasting city is in, so a separate country list would be a
 * second thing to keep in step with it — and the counts here are the honest
 * ones, since they are the cities and stations the globe can actually show
 * rather than what some atlas says the country contains.
 */
data class RadioCountry(
    /** ISO 3166-1 alpha-2, as the cities record it. */
    val code: String = "",
    /** Display name in the device's language, falling back to the code. */
    val name: String = "",
    val cities: Int = 0,
    val stations: Int = 0,
)

/**
 * The bundled globe: where the land is, and where the radio is.
 *
 * [coastline] is Natural Earth's 110m coastline as flat `[lon, lat, lon, lat, …]`
 * runs at the same [scale] as the cities — one convention for the renderer, not
 * two. Flat arrays rather than a list of points because 5,127 two-element objects
 * is a great deal of JSON to describe a line.
 */
@Serializable
data class WorldRadioData(
    val version: Int = 1,
    val attribution: String = "",
    val license: String = "",
    /** Stored units per degree. 100 means coordinates are hundredths of a degree. */
    val scale: Int = 100,
    val coastline: List<List<Int>> = emptyList(),
    /**
     * Country borders, in the same flat form and at the same [scale].
     *
     * Natural Earth's 110m land boundaries — the same generalisation pass the
     * coastline comes from, so the two agree along a coast instead of
     * disagreeing by a pixel. Land only: no maritime lines.
     */
    val borders: List<List<Int>> = emptyList(),
    /**
     * Land as *closed rings*, for filling — Natural Earth's 110m land polygons.
     *
     * A separate layer from [coastline] rather than the same one reused, because
     * they are different kinds of geometry and only one of them can be filled.
     * The coastline is a set of strokes, and several of its runs are open:
     * Afro-Eurasia arrives as a single sweep cut at the antimeridian, so closing
     * it to fill would run a chord from West Africa to the Bering Strait. Every
     * ring here closes, and filling one is well defined.
     *
     * Holes ride alongside the rings that contain them and the renderer fills
     * even-odd, so an inland sea stays water without either side having to know
     * which ring is which.
     */
    val land: List<List<Int>> = emptyList(),
    val cities: List<RadioCity> = emptyList(),
)

/**
 * One live station, as radio-browser currently describes it.
 *
 * Fetched at play time, never bundled: a URL that worked when the release was cut
 * is not a URL that works today, and a station list in the APK would be a
 * promise the app can't keep.
 */
@Serializable
data class RadioStation(
    val uuid: String = "",
    val name: String = "",
    val url: String = "",
    val homepage: String? = null,
    val favicon: String? = null,
    val tags: String = "",
    val codec: String? = null,
    val bitrate: Int = 0,
    val votes: Int = 0,
    val isHls: Boolean = false,
    val countryCode: String = "",
    /** Where it is, in degrees, for the few stations filed with it. */
    val lat: Double? = null,
    val lon: Double? = null,
    /** What it gives as its region or location: a state, a city, or anything at all. */
    val region: String = "",
) {
    /**
     * Whether this station streams FLAC.
     *
     * The directory files nearly all of them under the container, "OGG", which
     * Vorbis and Opus share, so for those the station's own word is needed: its
     * name, tags or address saying FLAC or lossless. A name alone is not enough.
     * "FLAC Radio AAC+" is the AAC copy of a FLAC station, and "Flachgau FM" is
     * an MP3 one. The declared bitrate is no help: it says 128 or 6144 for
     * streams of the same kind.
     *
     * Checked against the streams themselves on 2026-12-31: of the Ogg stations
     * this accepts, 80 answered with a FLAC header and none with Vorbis or Opus.
     */
    val isLossless: Boolean
        get() = when (codec?.trim()?.uppercase()) {
            "FLAC" -> true
            "OGG" -> LOSSLESS_WORDS.any { word ->
                name.contains(word, ignoreCase = true) ||
                    tags.contains(word, ignoreCase = true) ||
                    url.contains(word, ignoreCase = true)
            }
            else -> false
        }

    /**
     * A short "AAC · 128k" for the row, or null when the station says nothing.
     * Only "FLAC" for a lossless one: see [isLossless] for its bitrate.
     */
    val qualityLabel: String?
        get() = if (isLossless) "FLAC" else listOfNull(
            codec?.takeIf { it.isNotBlank() && !it.equals("UNKNOWN", ignoreCase = true) },
            bitrate.takeIf { it > 0 }?.let { "${it}k" },
        ).takeIf { it.isNotEmpty() }?.joinToString(" · ")

    /** The first few tags, tidied, for the row's subtitle. */
    fun topTags(limit: Int = 3): List<String> =
        tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(limit)

    private fun listOfNull(vararg items: String?): List<String> = items.filterNotNull()

    private companion object {
        val LOSSLESS_WORDS = listOf("flac", "lossless")
    }
}

/** The lossless stations among [found], strongest first, each stream once. */
fun losslessStations(found: List<RadioStation>): List<RadioStation> =
    found.filter { it.isLossless }.strongestOncePerStream()

/**
 * Most votes first, each stream once.
 *
 * The directory lists popular streams several times over; the entry with the
 * most votes speaks for all of them.
 */
internal fun List<RadioStation>.strongestOncePerStream(): List<RadioStation> =
    sortedByDescending { it.votes }.distinctBy { it.streamKey }

/**
 * The stream itself, whichever way its address is written: http or https, with a
 * tracking query on the end, and for laut.fm by any of its hosts
 * (`stream.laut.fm/x` and `x.stream.laut.fm/x` are the same station).
 */
private val RadioStation.streamKey: String
    get() {
        val address = url.substringAfter("://").substringBefore('?').trimEnd('/').lowercase()
        val host = address.substringBefore('/').substringBefore(':')
        return if (host.endsWith("stream.laut.fm")) "laut.fm/" + address.substringAfterLast('/') else address
    }
