package tf.monochrome.android.data.charts

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import tf.monochrome.android.BuildConfig
import tf.monochrome.android.domain.model.GenreNode
import javax.inject.Inject
import javax.inject.Singleton

/** A discovery sample, not a weekly chart. The map, its track list and playback use the same sample. */
data class GalaxyTracks(val entries: List<ChartEntry>, val source: String)

@Singleton
class GalaxyCatalog @Inject constructor(
    private val http: HttpClient,
    private val disk: DiscoveryCache,
) {
    private val flight = SingleFlight<String, GalaxyTracks?>()

    /** Null means no service answered. A valid empty result remains distinct and is never cached. */
    suspend fun tracks(node: GenreNode): GalaxyTracks? = flight.run(node.id) {
        withContext(Dispatchers.IO) {
            // A separate namespace keeps old tag charts out of the galaxy and vice versa.
            val key = "galaxy-v1/" + node.id
            val cached = disk.restore().tagCharts[key]
            val saved = cached?.value?.takeIf { it.isNotEmpty() }?.let {
                GalaxyTracks(it, if (it.first().recordingMbid != null) BRAINZ else DEEZER)
            }
            if (saved != null && cached != null && System.currentTimeMillis() - cached.at in 0 until DAY) {
                return@withContext saved
            }
            val names = node.queries().map { it.trim().lowercase() }.filter(String::isNotEmpty).distinct().take(3)
            val fresh = findGalaxyTracks(names, ::brainz, ::playlist)
            if (fresh != null && fresh.entries.isNotEmpty()) {
                disk.putTagChart(key, fresh.entries, System.currentTimeMillis())
                fresh
            } else saved ?: fresh
        }
    }

    private suspend fun get(url: String, vararg params: Pair<String, Any>): String {
        val answer = http.get(url) {
            header("User-Agent", "Tryptify/${BuildConfig.VERSION_NAME} ( https://github.com/tryptz/tryptify )")
            params.forEach { (key, value) -> parameter(key, value) }
        }
        check(answer.status.value in 200..299)
        return answer.bodyAsText()
    }

    private suspend fun brainz(tag: String): List<ChartEntry> {
        val ids = galaxyRecordingIds(get(
            "https://api.listenbrainz.org/1/lb-radio/tags",
            "tag" to tag, "pop_begin" to 0, "pop_end" to 100, "count" to 100,
        ))
        if (ids.isEmpty()) return emptyList()
        // One batch for the entire system, including credits and artwork. The response is keyed
        // by MBID and can omit recordings, so never zip its iteration order with the input.
        val body = get(
            "https://api.listenbrainz.org/1/metadata/recording/",
            "recording_mbids" to ids.joinToString(","), "inc" to "artist release",
        )
        return galaxyRecordings(ids, body)
    }

    private suspend fun playlist(tag: String): List<ChartEntry> {
        val result = get("https://api.deezer.com/search/playlist", "q" to tag, "limit" to 10)
        val id = galaxyPlaylistId(tag, result) ?: return emptyList()
        return galaxyPlaylistTracks(get("https://api.deezer.com/playlist/$id/tracks", "limit" to 100))
    }

    private companion object { const val DAY = 86_400_000L }
}

private const val BRAINZ = "ListenBrainz"
private const val DEEZER = "Deezer"

internal suspend fun findGalaxyTracks(
    names: List<String>,
    primary: suspend (String) -> List<ChartEntry>,
    fallback: suspend (String) -> List<ChartEntry>,
): GalaxyTracks? {
    var answer: GalaxyTracks? = null
    suspend fun ask(name: String, source: String, fetch: suspend (String) -> List<ChartEntry>): Boolean {
        val rows = try {
            withTimeoutOrNull(7_500L) { fetch(name) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return false
        if (answer == null || rows.size > answer!!.entries.size) answer = GalaxyTracks(rows, source)
        return true
    }
    // A failed host should not cost a timeout for every spelling. Only try aliases for sparse tags.
    withTimeoutOrNull(10_000L) {
        for (name in names) {
            if (!ask(name, BRAINZ, primary) || (answer?.entries?.size ?: 0) >= 10) break
        }
    }
    if (names.isNotEmpty() && (answer?.entries?.size ?: 0) < 10) ask(names.first(), DEEZER, fallback)
    return answer
}

private val uuid = Regex("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private fun JsonObject.text(key: String) =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
private fun JsonObject.obj(key: String) = get(key) as? JsonObject
private fun JsonObject.rows(key: String) = (get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

internal fun galaxyRecordingIds(body: String): List<String> {
    val data = chartsJson.parseToJsonElement(body) as JsonArray
    // LB Radio supplies tag evidence and a popularity percentile, not play counts.
    return data.filterIsInstance<JsonObject>()
        .sortedWith(compareByDescending<JsonObject> { it.text("tag_count")?.toIntOrNull() ?: 0 }
            .thenByDescending { it.text("percent")?.toFloatOrNull() ?: 0f })
        .mapNotNull { it.text("recording_mbid")?.takeIf(uuid::matches) }.distinct().take(100)
}

internal fun galaxyRecordings(ids: List<String>, body: String): List<ChartEntry> {
    val rows = chartsJson.parseToJsonElement(body) as JsonObject
    check("error" !in rows)
    return diversify(ids.mapNotNull { id ->
        val row = rows.obj(id) ?: return@mapNotNull null
        val artist = row.obj("artist") ?: return@mapNotNull null
        val single = artist.rows("artists").singleOrNull()
        val release = row.obj("release")
        ChartEntry(
            rank = 0,
            title = row.obj("recording")?.text("name") ?: return@mapNotNull null,
            artistName = artist.text("name") ?: return@mapNotNull null,
            recordingMbid = id,
            artworkUrl = coverArtUrl(release?.text("caa_release_mbid")?.takeIf(uuid::matches), release?.text("caa_id")?.toLongOrNull()),
            artistMbid = single?.text("artist_mbid")?.takeIf(uuid::matches),
            artistArea = single?.text("area"),
        )
    })
}

private fun deezerRows(body: String): List<JsonObject> {
    val rows = chartsJson.parseToJsonElement(body) as JsonObject
    check(rows["data"] is JsonArray && "error" !in rows)
    return rows.rows("data")
}

internal fun galaxyPlaylistId(tag: String, body: String): Long? {
    val name = normalizeForMatch(tag)
    if (name.isBlank()) return null
    return deezerRows(body).firstNotNullOfOrNull { row ->
        val title = normalizeForMatch(row.text("title").orEmpty())
        if ((" $title ").contains(" $name ") && (row.text("nb_tracks")?.toIntOrNull() ?: 0) > 0)
            row.text("id")?.toLongOrNull()?.takeIf { it > 0 }
        else null
    }
}

internal fun galaxyPlaylistTracks(body: String): List<ChartEntry> = diversify(
    deezerRows(body).mapNotNull { row ->
        ChartEntry(
            rank = 0,
            title = row.text("title") ?: return@mapNotNull null,
            artistName = row.obj("artist")?.text("name") ?: return@mapNotNull null,
            artworkUrl = row.obj("album")?.text("cover_medium")?.takeIf { it.startsWith("https://") },
        )
    },
)

private fun diversify(rows: List<ChartEntry>): List<ChartEntry> {
    val counts = mutableMapOf<String, Int>()
    return rows.distinctBy { it.matchKey }.filter {
        counts.merge(normalizeForMatch(it.artistName), 1, Int::plus)!! <= 4
    }.take(100).mapIndexed { i, entry -> entry.copy(rank = i + 1) }
}
