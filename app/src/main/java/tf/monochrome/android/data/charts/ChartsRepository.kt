package tf.monochrome.android.data.charts

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fetch-and-cache in front of [ChartsClient].
 *
 * The caching here is what makes per-genre charts affordable at all. A sitewide
 * pull is a thousand rows and is *the same thousand rows for every genre* — the
 * genre filter runs locally afterwards — so one fetch per window serves all 355
 * genres on the map. Without that, walking the map would be a network round trip
 * per node.
 *
 * Genre→artist sets are cached far longer than the charts themselves: which
 * artists count as hard techno moves on the timescale of a scene, not a week.
 *
 * Two things make the cache actually deliver that. Everything but the sitewide
 * pull survives the process in [DiscoveryCache], because a week-long TTL that
 * dies when the app is swapped out is a TTL of one session — and the artist
 * sets in particular are a MusicBrainz page walk paced at a request a second,
 * which is not a price to pay twice. And every fetch is single-flighted, because
 * check-then-fetch is only a cache in sequence: six shelves starting at the same
 * moment all look, all find nothing, and all issue the same request.
 */
@Singleton
class ChartsRepository @Inject constructor(
    private val client: ChartsClient,
    private val disk: DiscoveryCache,
) {
    private val mutex = Mutex()
    private val sitewide = mutableMapOf<ChartWindow, Cached<SitewideChart>>()
    // The artist sets and the artist facts below were checked
    // for age on read and never let go of, so every genre and artist the map
    // was walked through stayed for the life of the process. Now an expired
    // answer goes as the next one of its kind is written, and past a ceiling
    // the least recently used goes too; either way it is only fetched again
    // if asked for.
    private val artistSets = leastRecentlyUsed<Set<String>>(MAX_GENRE_ENTRIES)

    private val sitewideFlight = SingleFlight<ChartWindow, SitewideChart>()
    private val artistSetFlight = SingleFlight<String, Set<String>>()
    private val artistFacts = leastRecentlyUsed<ArtistFacts>(MAX_ARTIST_FACTS)
    private val artistFactFlight = SingleFlight<String, ArtistFacts?>()

    /** MusicBrainz asks for a request a second at most; the catalogue counts queue for it. */
    private val musicBrainzPace = Mutex()
    private var lastMusicBrainzAt = 0L

    /** Whether last session's answers have been folded in yet. */
    private val restoreMutex = Mutex()

    @Volatile
    private var restored = false

    companion object {
        /** The seven-day window genuinely moves day to day; the longer ones do not. */
        private const val TTL_SHORT_WINDOW_MS = 6L * 60 * 60 * 1000
        private const val TTL_LONG_WINDOW_MS = 24L * 60 * 60 * 1000
        private const val TTL_ARTIST_SET_MS = 7L * 24 * 60 * 60 * 1000
        private const val TTL_ARTIST_FACTS_MS = 30L * 24 * 60 * 60 * 1000

        /**
         * Ceiling on how many of a genre's artists to collect, per spelling.
         * Three pages covers every genre in the graph with room to spare, and
         * bounds a cold fetch to a few paced requests rather than dozens.
         */
        private const val MAX_ARTISTS_PER_NAME = 300

        /**
         * Most genres' artist sets held at once, which is a long session's
         * exploring.
         */
        private const val MAX_GENRE_ENTRIES = 200

        /** Most artists' facts held at once. */
        private const val MAX_ARTIST_FACTS = 200
    }

    private class Cached<T>(val value: T, val at: Long = System.currentTimeMillis()) {
        fun fresh(ttlMs: Long) = System.currentTimeMillis() - at < ttlMs
    }

    /** Access-ordered, so used only under [mutex]: a read reorders it. */
    private fun <T> leastRecentlyUsed(max: Int): LinkedHashMap<String, Cached<T>> =
        object : LinkedHashMap<String, Cached<T>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cached<T>>?): Boolean =
                size > max
        }

    /** Drops what [ttlMs] has expired. Under [mutex]. */
    private fun <T> MutableMap<String, Cached<T>>.dropExpired(ttlMs: Long) {
        values.removeAll { !it.fresh(ttlMs) }
    }

    /**
     * Fold what was on disk into the in-memory maps, once per process.
     *
     * Restored rather than read through: the memory maps stay the authority for
     * the session, so nothing on a request path ever touches the filesystem
     * after this. Stamps are carried across as they were written, so a set
     * saved six days ago expires a day from now rather than a week from
     * now — a cache that resets its own TTL on load never expires.
     */
    private suspend fun restore() {
        if (restored) return
        restoreMutex.withLock {
            if (restored) return
            val snapshot = disk.restore()
            // Expired answers are left behind: every read would refuse them.
            mutex.withLock {
                snapshot.artistSets.forEach { (id, held) ->
                    val cached = Cached(held.value, held.at)
                    if (id !in artistSets && cached.fresh(TTL_ARTIST_SET_MS)) artistSets[id] = cached
                }
            }
            restored = true
        }
    }

    /** The global windowed chart, shared by every genre asking for this window. */
    suspend fun sitewide(window: ChartWindow): SitewideChart {
        val ttl = if (window == ChartWindow.SEVEN_DAYS) TTL_SHORT_WINDOW_MS else TTL_LONG_WINDOW_MS
        mutex.withLock { sitewide[window]?.takeIf { it.fresh(ttl) } }?.let { return it.value }

        return sitewideFlight.run(window) {
            // Re-checked inside the flight: a caller that queued behind another
            // one is asking a question that has just been answered.
            mutex.withLock { sitewide[window]?.takeIf { it.fresh(ttl) } }?.let { return@run it.value }

            val fetched = client.sitewideRecordings(window)
            // An empty result is not cached: it usually means the service was
            // briefly unreachable, and pinning that for six hours would turn a blip
            // into an outage for the rest of the session.
            //
            // Not persisted either. It is a thousand rows, the same for every
            // genre, so it would be most of the file in exchange for one
            // request a session.
            if (fetched.entries.isNotEmpty()) {
                mutex.withLock { sitewide[window] = Cached(fetched) }
            }
            fetched
        }
    }

    /**
     * The set of artists belonging to a genre, normalised for matching.
     *
     * [names] is the genre's own name followed by its aliases. The primary
     * spelling is paged out in full first; an alias is only tried if that found
     * nothing at all, because taggers are inconsistent about which spelling they
     * reach for but rarely split a scene evenly between two of them.
     */
    suspend fun artistsFor(genreId: String, names: List<String>): Set<String> {
        restore()
        cachedArtistSet(genreId)?.let { return it }

        return artistSetFlight.run(genreId) {
            cachedArtistSet(genreId)?.let { return@run it }

            val union = mutableSetOf<String>()
            var requests = 0
            for (name in names.take(3)) {
                // Page through the primary spelling before trying an alias. A genre
                // of any size has more than one page of artists — hard techno has
                // ~167 — and a set that stops at 100 leaves real artists looking
                // unconfirmed, which is the failure this set exists to prevent.
                var offset = 0
                while (offset < MAX_ARTISTS_PER_NAME) {
                    if (requests++ > 0) delay(ChartsClient.MUSICBRAINZ_PACE_MS)
                    val page = client.artistsForTag(name, offset = offset)
                    union += page.map { normalizeForMatch(it) }
                    // A short page is the last page; asking for the next one would
                    // spend a second of someone's time to be told the same thing.
                    if (page.size < ChartsClient.MUSICBRAINZ_PAGE) break
                    offset += ChartsClient.MUSICBRAINZ_PAGE
                }
                // Aliases are only worth the round trip when the primary name found
                // nothing — MusicBrainz taggers are inconsistent about which
                // spelling they reach for, but they rarely split a scene evenly.
                if (union.isNotEmpty()) break
            }
            if (union.isNotEmpty()) {
                val held = Cached(union.toSet())
                mutex.withLock {
                    artistSets.dropExpired(TTL_ARTIST_SET_MS)
                    artistSets[genreId] = held
                }
                disk.putArtistSet(genreId, held.value, held.at)
            }
            union
        }
    }

    private suspend fun cachedArtistSet(genreId: String): Set<String>? =
        mutex.withLock { artistSets[genreId]?.takeIf { it.fresh(TTL_ARTIST_SET_MS) }?.value }

    /**
     * The genre's artist set if it is already in hand, and null if fetching it
     * would cost a request.
     *
     * A discovery shelf wants this set to push loosely-tagged pop acts down its
     * row, but it wants it for free. Fetching it costs a MusicBrainz page walk
     * paced at a request a second, which is most of a shelf's budget spent on
     * *reordering* — so a shelf asks this instead, gets the set once anything
     * else has paid for it (a genre chart opened, an earlier shelf in the same
     * session, or the same shelf yesterday), and goes without until then. Never
     * a network call, so it is safe to call on any path that is racing a clock.
     */
    suspend fun artistsForIfCached(genreId: String): Set<String>? {
        restore()
        return cachedArtistSet(genreId)
    }

    /** The credited artist's actual MusicBrainz id, never a name search for a namesake. */
    suspend fun artistFacts(entry: ChartEntry): ArtistFacts? {
        val key = entry.artistMbid ?: return entry.artistArea?.let { ArtistFacts(area = it, releases = null) }
        mutex.withLock { artistFacts[key]?.takeIf { it.fresh(TTL_ARTIST_FACTS_MS) }?.value }?.let { return it }
        return artistFactFlight.run(key) {
            val releases = musicBrainzPace.withLock {
                val wait = lastMusicBrainzAt + ChartsClient.MUSICBRAINZ_PACE_MS - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                try {
                    client.releaseGroupCount(key)
                } finally {
                    lastMusicBrainzAt = System.currentTimeMillis()
                }
            }
            val facts = ArtistFacts(area = entry.artistArea, releases = releases)
            if (facts.area != null || facts.releases != null) {
                mutex.withLock {
                    artistFacts.dropExpired(TTL_ARTIST_FACTS_MS)
                    artistFacts[key] = Cached(facts)
                }
            }
            facts
        }
    }

    /** Drop everything, so a pull-to-refresh actually refetches. */
    suspend fun invalidate() {
        mutex.withLock {
            sitewide.clear()
            artistSets.clear()
        }
        // The point of a refresh is to go back to the sources. Leaving the file
        // behind would have the next cold start restore exactly what the user
        // just asked to be rid of.
        disk.clear()
        restoreMutex.withLock { restored = true }
    }
}
