package tf.monochrome.android.domain.usecase

import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.data.api.HifiPayload
import tf.monochrome.android.data.charts.SingleFlight
import tf.monochrome.android.data.charts.normalizeForMatch
import tf.monochrome.android.domain.model.ArtistDetail
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack

internal fun releaseDay(value: String?): LocalDate? = try {
    value?.take(10)?.let { LocalDate.parse(it) }
} catch (_: DateTimeParseException) {
    null
}

internal fun recentRelease(value: String?, today: LocalDate): Boolean =
    releaseDay(value)?.let { it in today.minusDays(90)..today } == true

/** Share TrypT-hifi artist searches with the existing top-track tier. No genre-name searches. */
internal class GenreCatalogue(private val gate: Semaphore) {
    private companion object {
        /** Enough songs of one artist's from the years asked for. */
        const val SONGS_FROM_YEARS = 4
    }

    data class Profile(val detail: ArtistDetail?, val hits: List<Track>)
    private val flight = SingleFlight<String, Profile>()
    private val profiles = LinkedHashMap<String, Pair<Long, Profile>>()
    private val extras = Semaphore(3)

    suspend fun profile(catalog: DiscoveryCatalog, name: String): Profile {
        val key = catalog.memoKey(normalizeForMatch(name))
        return flight.run(key) {
            val cached = synchronized(profiles) { profiles[key] }
            if (cached != null && System.currentTimeMillis() - cached.first in 0L until 600_000L) {
                return@run cached.second
            }
            val result = gate.withPermit {
                val hits = catalog.search(name, want = setOf(HifiPayload.Kind.TRACKS, HifiPayload.Kind.ARTISTS))
                    .getOrNull()
                val artist = hits?.artists?.firstOrNull { it.id > 0 && matchesArtistName(it.name, name) }
                val detail = artist?.let { catalog.artist(it.id).getOrNull() }
                Profile(detail, hits?.tracks.orEmpty().filter { matchesArtistName(it.displayArtist, name) })
            }
            if (result.detail != null) synchronized(profiles) {
                profiles[key] = System.currentTimeMillis() to result
                if (profiles.size > 48) profiles.remove(profiles.keys.first())
            }
            result
        }
    }

    suspend fun picks(
        catalog: DiscoveryCatalog, seeds: List<String>, verified: Set<String>,
        evidence: GenreEvidence, today: LocalDate = LocalDate.now(),
    ): Pair<List<UnifiedTrack>, List<UnifiedTrack>> = coroutineScope {
        val pages = seeds.take(2).map { name ->
            async { optional { listOf(name to profile(catalog, name)) } }
        }.flatMap { it.await() }
        fun eligible(track: Track): Boolean {
            val genre = track.album?.genre
            return track.id > 0 && track.title.isNotBlank() && track.displayArtist.isNotBlank() &&
                track.isUnavailable != true && releaseDay(track.album?.releaseDate)?.isAfter(today) != true &&
                (evidence.accepts(null, genre) || evidence.chose(track.displayArtist)) &&
                (normalizeForMatch(track.displayArtist) in verified ||
                    (genre != null && evidence.confirmsArtist(genre)))
        }
        fun convert(tracks: List<Track>): List<UnifiedTrack> {
            val kept = tracks.filter(::eligible).take(24)
            catalog.registerArtists(kept.flatMap { it.artists }.map { it.id })
            return kept.map(catalog::unified)
        }
        val releases = pages.flatMap { (name, page) ->
            val detail = page.detail ?: return@flatMap emptyList()
            (detail.singles + detail.eps + detail.albums).filter {
                recentRelease(it.releaseDate, today) &&
                    (evidence.accepts(null, it.genre) || evidence.chose(name)) &&
                    (it.displayArtist.isBlank() || matchesArtistName(it.displayArtist, name))
            }
        }
        val fresh = async {
            val latest = releases.maxByOrNull { it.releaseDate.orEmpty() }
            val album = if (latest == null) emptyList() else optional(900L) {
                extras.withPermit { catalog.albumTracks(latest).orEmpty() }
                    .map { if (it.album == null) it.copy(album = latest) else it }
            }
            val hits = pages.flatMap { (_, page) -> page.hits + page.detail?.topTracks.orEmpty() }
            convert((album + hits).filter { recentRelease(it.album?.releaseDate, today) }
                .sortedByDescending { it.album?.releaseDate })
        }
        val recommendations = async {
            val related = optional(900L) {
                val details = pages.mapNotNull { it.second.detail }
                val seed = details.flatMap { it.topTracks }.firstOrNull(::eligible)
                val similar = details.flatMap { it.similarArtists }.firstOrNull {
                    it.id > 0 && normalizeForMatch(it.name) in verified
                }
                extras.withPermit {
                    when {
                        catalog.service == ApiService.TIDAL && seed != null -> catalog.radio(seed.id)
                        similar != null -> catalog.artist(similar.id).getOrNull()?.topTracks.orEmpty()
                        else -> emptyList()
                    }
                }
            }
            // A catalogue without radio can still recommend deeper cuts by confirmed artists.
            val cuts = pages.map { (_, page) -> page.hits.filter(::eligible) }
            convert(related + roundRobin(cuts, 24))
        }
        fresh.await() to recommendations.await()
    }

    /**
     * An artist's songs from the years of [era]: their best known ones from
     * then, and when that is not many, songs of the records they made then.
     * Null when the catalogue had nothing at all to say about them, which is
     * also what one that cannot be reached says.
     */
    suspend fun fromYears(catalog: DiscoveryCatalog, name: String, era: GenreEra): List<UnifiedTrack>? {
        val page = profile(catalog, name)
        if (page.detail == null && page.hits.isEmpty()) return null
        fun playable(tracks: List<Track>) = tracks.filter {
            it.id > 0 && it.isUnavailable != true && it.title.isNotBlank() && matchesArtistName(it.displayArtist, name)
        }
        fun convert(tracks: List<Track>) = playable(tracks).map(catalog::unified).filter(era::has)
        // What nothing dates is only a guess, for when there is nothing better.
        val (known, undated) = convert(page.detail?.topTracks.orEmpty() + page.hits).partition { yearOf(it) != null }
        if (known.size >= SONGS_FROM_YEARS) return known
        val all = page.detail?.let { it.albums + it.eps + it.singles }.orEmpty()
            .filter { it.displayArtist.isBlank() || matchesArtistName(it.displayArtist, name) }
            .distinctBy { normalizeForMatch(it.title) }
        val records = all.filter { releaseDay(it.releaseDate)?.year in era.years }
        // Two of them, from different ends of the list: early and late. A list
        // without a date on it is sampled instead, and its songs say when.
        val from = if (all.any { it.releaseDate != null }) listOfNotNull(records.firstOrNull(), records.getOrNull(records.size / 2))
        else listOfNotNull(all.firstOrNull(), all.getOrNull(all.size / 2), all.lastOrNull())
        val found = from.distinctBy { it.id }.flatMap { album ->
            optional { extras.withPermit { catalog.albumTracks(album).orEmpty() } }
                .map { if (it.album?.releaseDate == null) it.copy(album = album) else it }
                .let(::convert).take(SONGS_FROM_YEARS)
        }
        catalog.registerArtists(page.hits.flatMap { it.artists }.map { it.id })
        return (known + found).ifEmpty { undated }
    }

    private suspend fun <T> optional(timeout: Long = 2_500L, block: suspend () -> List<T>): List<T> = try {
        withTimeoutOrNull(timeout) { block() }.orEmpty()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        emptyList()
    }
}

/** Prefer a new release and a recommendation near the front. Keep each band's order,
 * pass over repeats and relax the two-per-artist cap only to fill otherwise empty slots. */
internal fun <T> genreRow(
    chart: List<T>, artists: List<T>, recent: List<T>, recommended: List<T>,
    limit: Int, key: (T) -> String, artist: (T) -> String,
): List<T> {
    if (limit <= 0) return emptyList()
    val ordered = roundRobin(listOf(chart, recent, recommended, artists), Int.MAX_VALUE)
        .distinctBy(key)
    val counts = mutableMapOf<String, Int>()
    val (first, rest) = ordered.partition { item ->
        val name = normalizeForMatch(artist(item))
        val count = counts.getOrDefault(name, 0)
        counts[name] = count + 1
        count < 2
    }
    return (first + rest).take(limit)
}
