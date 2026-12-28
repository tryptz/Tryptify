package tf.monochrome.android.data.charts

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import tf.monochrome.android.BuildConfig
import tf.monochrome.android.data.api.HiFiApiClient
import tf.monochrome.android.data.api.InstanceManager
import tf.monochrome.android.data.repository.GenreArtist
import tf.monochrome.android.domain.model.GenreNode
import tf.monochrome.android.domain.model.Track
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** A genre's songs for the map. The map, its track list and playback use the same ones. */
@Serializable
data class GalaxyTracks(val entries: List<ChartEntry>, val source: String)

/** Which songs those are. */
enum class MapSongs {
    /** The genre's own artists' most played songs, the most played first. */
    TOP,

    /** Songs people tagged with the genre: a random hundred, others each day. */
    DISCOVER,
}

@Singleton
class GalaxyCatalog @Inject constructor(
    private val http: HttpClient,
    private val disk: DiscoveryCache,
    private val servers: InstanceManager,
    private val tidal: HiFiApiClient,
) {
    private val flight = SingleFlight<String, GalaxyTracks?>()
    private val topFlight = SingleFlight<String, GalaxyTracks?>()

    /**
     * The most played songs of the genre's own [artists], by how popular they
     * are on Deezer and on TIDAL. Those two have a number that sets one
     * artist's song against another's; Qobuz has none. Deezer's is public.
     * TIDAL's comes through the listener's server when there is one, by the
     * artist's number: that is no search, and searches are what TIDAL rations
     * ([tf.monochrome.android.data.api.SearchGate]). Null when neither answered.
     */
    suspend fun top(node: GenreNode, artists: List<GenreArtist>): GalaxyTracks? = topFlight.run(node.id) {
        withContext(Dispatchers.IO) {
            val cached = disk.restore().topSongs[node.id]
            val saved = cached?.value?.takeIf { it.entries.isNotEmpty() }
            if (saved != null && System.currentTimeMillis() - cached.at in 0 until WEEK) return@withContext saved
            val known = artists.filter { it.deezerId > 0 || it.tidalId > 0 }.take(TOP_ARTISTS)
            val (deezer, tidals) = coroutineScope {
                val first = async {
                    askEach(known.filter { it.deezerId > 0 }) { deezerTopSongs(it, get("https://api.deezer.com/artist/${it.deezerId}/top", "limit" to 25)) }
                }
                val second = async {
                    if (servers.tidalInstanceOrNull() == null) emptyList()
                    else askEach(known.filter { it.tidalId > 0 }) { tidalTopSongs(it, tidal.getArtistTopTracks(it.tidalId)) }
                }
                first.await() to second.await()
            }
            val answers = deezer + tidals
            if (answers.isNotEmpty() && answers.all { it == null }) return@withContext saved
            // December has Rudolph at the top of Motown. Only a genre of such songs is given them.
            val carols = node.id in CHRISTMAS_GENRES
            fun songs(said: List<List<HeardSong>?>) = said.filterNotNull().flatten().filter { carols || !it.ofChristmas }
            val heardOnTidal = songs(tidals)
            val (guests, own) = songs(deezer).partition { it.guest }
            val ranked = rankTogether(own, heardOnTidal)
            val fresh = GalaxyTracks(
                // A composer's music is under whoever plays it: ars antiqua had nothing without those.
                if (ranked.size >= FEW_SONGS) ranked else diversify(ranked + rankTogether(guests, emptyList())),
                if (heardOnTidal.isEmpty()) DEEZER else "$DEEZER · TIDAL",
            )
            if (fresh.entries.isEmpty()) return@withContext saved ?: fresh
            // Steady for a week. One with artists missing is asked for again sooner.
            val keep = if (deezer.any { it == null }) TEN_MINUTES else if (tidals.any { it == null }) DAY else WEEK
            disk.putTopSongs(node.id, fresh, System.currentTimeMillis() - WEEK + keep)
            fresh
        }
    }

    /** Null means no service answered. A valid empty result remains distinct and is never cached. */
    suspend fun tracks(node: GenreNode): GalaxyTracks? = flight.run(node.id) {
        withContext(Dispatchers.IO) {
            val cached = disk.restore().genreSongs[node.id]
            val saved = cached?.value?.takeIf { it.isNotEmpty() }?.let {
                GalaxyTracks(it, if (it.first().recordingMbid != null) BRAINZ else DEEZER)
            }
            if (saved != null && cached != null && System.currentTimeMillis() - cached.at in 0 until DAY) {
                return@withContext saved
            }
            val names = node.queries().map { it.trim().lowercase() }.filter(String::isNotEmpty).distinct().take(3)
            val fresh = findGalaxyTracks(names, ::brainz, ::playlist)
            if (fresh != null && fresh.entries.isNotEmpty()) {
                disk.putGenreSongs(node.id, fresh.entries, System.currentTimeMillis())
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

    private companion object {
        const val DAY = 86_400_000L
        const val WEEK = 7 * DAY
        const val TEN_MINUTES = 600_000L
    }
}

private const val BRAINZ = "ListenBrainz"
private const val DEEZER = "Deezer"

/** Most artists asked about for one genre, and how many at once: Deezer allows fifty calls in five seconds. */
private const val TOP_ARTISTS = 24
private const val TOP_AT_ONCE = 6

/** Fewer songs than this is a thin list, and is added to. */
internal const val FEW_SONGS = 10

/** A thin or missing list with [more] of the same genre's artists after it, from [source]. */
internal fun GalaxyTracks?.filledWith(more: List<ChartEntry>, source: String): GalaxyTracks? {
    val own = this?.entries.orEmpty()
    val all = (own + more).distinctBy { it.matchKey }
    if (all.size == own.size) return this
    return GalaxyTracks(
        all.mapIndexed { i, entry -> entry.copy(rank = i + 1) },
        listOfNotNull(this?.source?.takeIf { own.isNotEmpty() }, source).distinct().joinToString(" · "),
    )
}

/** How long one service may take over all of them. What it had said by then is used. */
private const val TOP_WAIT_MS = 6_000L

/**
 * An artist's song as one service has it, with that service's own number for
 * how popular it is. [credit] is the artist as Deezer writes them, where that
 * is not only another way to write the same letters: "Fujii Kaze" for 藤井風, by
 * which the other services know the song too. [guest] is a song the artist is on
 * but not first on.
 */
internal data class HeardSong(
    val popularity: Double,
    val entry: ChartEntry,
    val ofChristmas: Boolean = false,
    val credit: String? = null,
    val guest: Boolean = false,
)

/** The genres that are Christmas songs. */
internal val CHRISTMAS_GENRES = setOf("christmas-music", "villancico", "colinda", "parang", "gaita-zuliana")

private val christmas = Regex(
    "christmas|x-?mas|santa (claus|baby)|rudolph|frosty|jingle|silent night|holy night|silver bells|sleigh|let it snow|" +
        "winter wonderland|midnight clear|drummer boy|deck the hall|mistletoe|\\bno[eë]l\\b|navidad|navideñ|villancico|aguinaldo|" +
        "weihnacht|stille nacht|\\bnatale?\\b|kolęd|рождеств|クリスマス|圣诞|聖誕",
)

/** Whether a song, by its title or its record's, is a Christmas song. "Merry Christmas Mr. Lawrence" is a film's. */
internal fun ofChristmas(text: String): Boolean = text.lowercase().let { "lawrence" !in it && christmas.containsMatchIn(it) }

/** What a service says of each of [artists], in order: null for one it did not answer about. */
internal suspend fun askEach(
    artists: List<GenreArtist>,
    waitMs: Long = TOP_WAIT_MS,
    ask: suspend (GenreArtist) -> List<HeardSong>,
): List<List<HeardSong>?> {
    val found = java.util.concurrent.atomic.AtomicReferenceArray<List<HeardSong>?>(artists.size)
    val answered = AtomicInteger()
    val failed = AtomicInteger()
    withTimeoutOrNull(waitMs) {
        artists.indices.toList().mapConcurrent(TOP_AT_ONCE) { i ->
            // Down is down: not one more try for every artist.
            if (answered.get() == 0 && failed.get() >= TOP_AT_ONCE) return@mapConcurrent
            try {
                found.set(i, ask(artists[i]))
                answered.incrementAndGet()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed.incrementAndGet()
            }
        }
    }
    return artists.indices.map(found::get)
}

/**
 * [artist]'s songs in Deezer's answer. One they only appear on is another
 * artist's, and under that name: a [HeardSong.guest].
 */
internal fun deezerTopSongs(artist: GenreArtist, body: String): List<HeardSong> {
    // "No data": an artist it no longer has. An answer, not a failure.
    if ((chartsJson.parseToJsonElement(body) as JsonObject).obj("error")?.text("code") == "800") return emptyList()
    return deezerRows(body).mapNotNull { row ->
        val title = row.text("title") ?: return@mapNotNull null
        val lead = row.obj("artist") ?: return@mapNotNull null
        val leadName = lead.text("name") ?: return@mapNotNull null
        val guest = lead.text("id")?.toLongOrNull() != artist.deezerId
        val album = row.obj("album")
        val art = album?.text("cover_medium")?.takeIf { it.startsWith("https://") }
        HeardSong(
            row.text("rank")?.toDoubleOrNull() ?: 0.0,
            ChartEntry(0, title, if (guest) leadName else artist.name, artworkUrl = art),
            ofChristmas = ofChristmas("$title ${album?.text("title").orEmpty()}"),
            credit = leadName.takeIf { !guest && normalizeForMatch(it) != normalizeForMatch(artist.name) },
            guest = guest,
        )
    }
}

/** The same from TIDAL, which keeps "Live" and "Remix" beside the title rather than in it. */
internal fun tidalTopSongs(artist: GenreArtist, tracks: List<Track>): List<HeardSong> = tracks.mapNotNull { track ->
    val popularity = track.popularity?.takeIf { it > 0 } ?: return@mapNotNull null
    val leads = (track.artist ?: track.artists.firstOrNull())?.id == artist.tidalId
    if (!leads || track.title.isBlank() || track.isUnavailable == true) return@mapNotNull null
    val title = track.version?.takeIf { it.isNotBlank() && it !in track.title }?.let { "${track.title} ($it)" } ?: track.title
    HeardSong(
        popularity.toDouble(),
        ChartEntry(0, title, artist.name, artworkUrl = track.coverUrl),
        ofChristmas = ofChristmas("$title ${track.album?.title.orEmpty()}"),
    )
}

/** TIDAL counts to a hundred and Deezer to a million: this, until the songs both have say better. */
private const val TIDAL_TO_DEEZER = 10_000.0
private const val ENOUGH_IN_COMMON = 5

/**
 * One list from both, the most popular first: a song's place is the average of
 * what the services that have it say, on one scale, set by the songs they have
 * in common. One that only one of them has is judged on that.
 */
internal fun rankTogether(deezer: List<HeardSong>, tidal: List<HeardSong>): List<ChartEntry> {
    fun best(songs: List<HeardSong>) = songs.sortedByDescending { it.popularity }.distinctBy { it.entry.matchKey }.associateBy { it.entry.matchKey }
    val here = best(deezer)
    val there = best(tidal)
    val both = here.keys.filter { it in there }
    val scale = if (both.size < ENOUGH_IN_COMMON) TIDAL_TO_DEEZER
    else both.sumOf { here.getValue(it).popularity } / both.sumOf { there.getValue(it).popularity }
    val ranked = (here.keys + there.keys).map { key ->
        val a = here[key]
        val b = there[key]
        val said = listOfNotNull(a?.popularity, b?.let { it.popularity * scale })
        val entry = a?.entry?.let { if (it.artworkUrl == null) it.copy(artworkUrl = b?.entry?.artworkUrl) else it } ?: b!!.entry
        said.average() to entry
    }
    val credits = deezer.mapNotNull { song -> song.credit?.let { song.entry.artistName to it } }.toMap()
    return diversify(ranked.sortedByDescending { it.first }.map { (_, entry) -> credits[entry.artistName]?.let { entry.copy(artistName = it) } ?: entry })
}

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
