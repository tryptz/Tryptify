package tf.monochrome.android.data.api

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.appendPathSegments
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tf.monochrome.android.domain.model.RadioStation
import javax.inject.Inject
import javax.inject.Singleton

/**
 * laut.fm: a German host of listener-run stations, with an open API.
 *
 * Asked for its hard dance genres only, where it has more than anyone else.
 * radio-browser lists many of the same streams, so the two are merged by stream
 * (see `streamKey`), never shown side by side.
 */
@Singleton
class LautFmClient @Inject constructor(
    private val httpClient: HttpClient,
    private val json: Json,
) {
    /** The stations of one genre, best ranked first. Null when any page of it failed. */
    suspend fun stations(genre: String): List<RadioStation>? {
        val found = mutableListOf<LautFmStation>()
        var pages = 0
        do {
            val page = page(genre, offset = found.size) ?: return null
            found += page
        } while (page.size == PAGE_SIZE && ++pages < MAX_PAGES)
        return found.sortedBy { it.position }.mapNotNull { it.toDomain() }
    }

    private suspend fun page(genre: String, offset: Int): List<LautFmStation>? =
        withTimeoutOrNull(REQUEST_TIMEOUT_MS) {
            try {
                val response = httpClient.get("$BASE_URL/stations/genre") {
                    url { appendPathSegments(genre) }
                    header("User-Agent", USER_AGENT)
                    parameter("limit", PAGE_SIZE)
                    parameter("offset", offset)
                }
                if (!response.status.isSuccess()) return@withTimeoutOrNull null
                json.decodeFromString<LautFmPage>(response.bodyAsText()).items
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    private companion object {
        const val BASE_URL = "https://api.laut.fm"
        const val USER_AGENT = "Tryptify/1.0 ( https://github.com/tryptz/tryptify )"
        const val REQUEST_TIMEOUT_MS = 12_000L
        const val PAGE_SIZE = 100
        const val MAX_PAGES = 10
    }
}

@Serializable
internal data class LautFmPage(val items: List<LautFmStation> = emptyList())

@Serializable
internal data class LautFmStation(
    val name: String = "",
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("page_url") val pageUrl: String? = null,
    @SerialName("stream_url") val streamUrl: String = "",
    val genres: List<String> = emptyList(),
    /** Whatever its owner typed: a city, a country, or nothing. */
    val location: String? = null,
    val active: Boolean = false,
    /** Its place in laut.fm's own ranking: 1 is the most heard. */
    val position: Int = Int.MAX_VALUE,
    val images: Map<String, String?> = emptyMap(),
) {
    fun toDomain(): RadioStation? {
        if (!active || name.isBlank() || !streamUrl.startsWith("https://")) return null
        return RadioStation(
            uuid = LAUT_FM_ID_PREFIX + name,
            name = displayName?.takeIf { it.isNotBlank() } ?: name,
            url = streamUrl,
            homepage = pageUrl,
            favicon = images["station_640x640"]?.takeIf { it.startsWith("https://") },
            tags = genres.joinToString(","),
            // The API doesn't say; every stream sampled on 2026-12-31 was this.
            codec = "MP3",
            bitrate = 128,
            region = location.orEmpty(),
        )
    }
}

/** Marks a station radio-browser has no record of, so it is never told of a play. */
const val LAUT_FM_ID_PREFIX = "lautfm_"
