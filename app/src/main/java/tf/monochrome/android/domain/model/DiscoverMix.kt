package tf.monochrome.android.domain.model

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.pow
import tf.monochrome.android.data.charts.normalizeForMatch

/** On-device profile. A start is never counted as a completion or a skip.
 * Counts decay with 2 and 35 day half-lives. Time-of-day matches wrap at midnight.
 * Each component saturates independently. Missing signals have zero weight.
 */
internal object DiscoverMix {
    enum class Mode { DAILY, EXPLORE, REPLAY }
    data class Play(val artist: String, val title: String, val time: Long)
    data class Taste(
        val artists: List<String> = emptyList(),
        val affinity: Map<String, Double> = emptyMap(),
        val last: Map<String, Long> = emptyMap(),
        val saved: Set<String> = emptySet(),
        val genres: List<String> = emptyList(),
        val now: Long = 0,
        val transitions: Map<Pair<String, String>, Double> = emptyMap(),
    )
    private const val DAY = 86400000.0
    private class Stats(val name: String) {
        var lasting = 0.0
        var recent = 0.0
        var clock = 0.0
        var saves = 0
        var follows = false
        fun score() = .31 * lasting / (3 + lasting) + .28 * recent / (2 + recent) +
            .12 * clock / (2 + clock) + .17 * saves / (1 + saves) + if (follows) .12 else 0.0
    }

    fun learn(
        plays: List<Play>, likes: List<Pair<String, String>>, follows: List<String>,
        genres: List<String>, now: Long, zone: ZoneId = ZoneId.systemDefault(),
    ): Taste {
        val stats = mutableMapOf<String, Stats>()
        val last = mutableMapOf<String, Long>()
        val saved = mutableSetOf<String>()
        fun artist(name: String): String {
            val id = normalizeForMatch(name)
            if (id.isNotBlank() && id != "unknown artist" && id != "various artists") {
                stats.getOrPut(id) { Stats(name.trim()) }
            }
            return id
        }
        fun hour(t: Long) = Instant.ofEpochMilli(t).atZone(zone).hour
        val current = hour(now)
        for (play in plays) {
            val id = artist(play.artist)
            val key = id + "|" + normalizeForMatch(play.title)
            last[key] = maxOf(last[key] ?: 0L, play.time)
            val age = ((now.toDouble() - play.time) / DAY).coerceAtLeast(0.0)
            val delta = abs(hour(play.time) - current)
            stats[id]?.apply {
                lasting += .5.pow(age / 35)
                recent += .5.pow(age / 2)
                if (minOf(delta, 24 - delta) <= 2) clock += .5.pow(age / 35)
            }
        }
        for ((name, title) in likes) {
            val id = artist(name)
            saved.add(id + "|" + normalizeForMatch(title))
            stats[id]?.let { it.saves++ }
        }
        for (name in follows) stats[artist(name)]?.follows = true
        val affinity = stats.mapValues { it.value.score() }
        val names = stats.keys.sortedWith(compareByDescending<String> { affinity[it] }.thenBy { it })
            .map { stats.getValue(it).name }
        // Ignore rapid skips and session breaks. Two recent transitions give half weight.
        val transitions = mutableMapOf<Pair<String, String>, Double>()
        plays.sortedBy { it.time }.zipWithNext { a, b ->
            if (b.time - a.time in 30_000L..900_000L) {
                val pair = ArtistIdentity.key(a.artist) to ArtistIdentity.key(b.artist)
                val age = ((now.toDouble() - b.time) / DAY).coerceAtLeast(0.0)
                if (pair.first != pair.second && pair.first.isNotBlank() && pair.second.isNotBlank()) {
                    transitions[pair] = (transitions[pair] ?: 0.0) + .5.pow(age / 35)
                }
            }
        }
        return Taste(names, affinity, last, saved, genres.distinct(), now,
            transitions.mapValues { (_, n) -> n / (n + 2.0) })
    }

    data class Pick(val track: UnifiedTrack, val reason: ShelfLine?)
    data class Decision(val id: String, val affinity: Double, val recent: Double, val score: Double, val rejection: String?)
    private data class Candidate(
        val pick: Pick, val artist: String, val album: String?, val origin: String,
        val key: String, val code: String?, val score: Decision,
    )

    /** Only actual shelf tracks and fully routed history. Deck skips and mode exclusions
     * are hard constraints. Prefer high affinity, genre, source rank, saves and discoveries.
     * Penalize recent plays, repeated artists, albums and shelves. Seeded daily variation,
     * then id for ties. A sparse mix can repeat an artist but never a recording. */
    fun select(
        shelves: List<DiscoveryShelf>, history: List<UnifiedTrack>, taste: Taste, mode: Mode,
        blocked: Set<String>, seed: Long, trace: ((Decision) -> Unit)? = null, limit: Int = 24,
        request: MusicRequest? = null, anchor: UnifiedTrack? = null,
    ): List<Pick> {
        val pool = mutableListOf<Candidate>()
        val identities = mutableMapOf<Pair<SourceType, Long>, String>()
        val seedSound = anchor?.let { request?.sounds?.get(it.id) }
        val replayKeys = history.mapTo(hashSetOf()) { SwipeDeck.trackKey(it) }
        fun add(t: UnifiedTrack, reason: ShelfLine?, origin: String, index: Int) {
            val key = SwipeDeck.trackKey(t)
            val name = ArtistIdentity.key(t.artistName).ifBlank { t.id }
            val artist = ArtistIdentity.providerKey(t)?.let { identities.getOrPut(it) { name } } ?: name
            val last = taste.last[key]
            val recent = if (last == null) 0.0 else .5.pow(((taste.now.toDouble() - last) / DAY).coerceAtLeast(0.0) / 1.5)
            val known = origin == "favorites" || key in replayKeys || last != null || key in taste.saved
            val reject = when {
                t.id.isBlank() || t.title.isBlank() -> "missing"
                t.sourceType == SourceType.RETIRED || t.sourceType == SourceType.LIVE_RADIO -> "unavailable"
                key in blocked || t.id in blocked -> "hidden"
                mode == Mode.EXPLORE && known -> "known"
                mode == Mode.REPLAY && !known -> "unfamiliar"
                else -> null
            }
            val affinity = taste.affinity[key.substringBefore('|')] ?: taste.affinity[artist] ?: 0.0
            // Each measured preference contributes at most 1.3. Unknown evidence adds zero.
            val sound = request?.sounds?.get(t.id)
            val acoustic = if (sound == null) 0.0 else {
                val energy = when (request.filters.energy) {
                    1 -> sound.energy.toDouble()
                    -1 -> 1.0 - sound.energy
                    else -> 0.0
                }
                1.3 * (seedSound?.similarity(sound) ?: 0f) +
                    (if (request.filters.kick) 1.25 * sound.kick else 0.0) + 1.1 * energy
            }
            // Daily variation should not drown out an explicit sound request.
            val prior = .65 / (1 + index / 6.0) +
                .55 * kotlin.random.Random(seed xor t.id.hashCode().toLong()).nextDouble()
            val weight = when {
                request == null -> 1.0
                request.filters.kick || request.filters.energy != 0 -> .15
                seedSound != null -> .4
                else -> 1.0
            }
            val score = acoustic + 3 * affinity + (if (t.genreId in taste.genres) .85 else 0.0) +
                weight * prior +
                (if (key in taste.saved) .55 else if (!known) 1.0 else 0.0) - 3.2 * recent
            val decision = Decision(t.id, affinity, recent, score, reject)
            if (reject != null) {
                trace?.invoke(decision)
                return
            }
            val album = t.albumTitle?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { "$artist|$it" }
            pool.add(Candidate(Pick(t, reason), artist, album, origin,
                if (key.startsWith('|') || key.endsWith('|')) t.id else artist + "|" + key.substringAfter('|'),
                t.isrc?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }, decision))
        }
        for (shelf in shelves.take(16)) shelf.items.take(40).forEachIndexed { i, item ->
            if (item is DiscoveryItem.TrackItem) add(item.track, shelf.titleLine, shelf.id, i)
        }
        history.take(80).forEachIndexed { i, track -> add(track, null, "history", i) }
        val ids = hashSetOf<Long>()
        val songs = hashSetOf<String>()
        val codes = hashSetOf<String>()
        pool.sortWith(compareByDescending<Candidate> { it.score.score }.thenBy { it.score.id })
        pool.removeAll { c ->
            val id = c.pick.track.legacyId
            if (id in ids || c.key in songs || c.code in codes) {
                trace?.invoke(c.score.copy(rejection = "duplicate"))
                true
            } else {
                ids.add(id)
                songs.add(c.key)
                c.code?.let(codes::add)
                false
            }
        }
        val used = mutableMapOf<String, Int>()
        val albums = mutableMapOf<String, Int>()
        val sources = mutableMapOf<String, Int>()
        val output = mutableListOf<Pick>()
        var previous = anchor?.let { ArtistIdentity.key(it.artistName) }
        var previousSound = seedSound
        while (pool.isNotEmpty() && output.size < limit) {
            // Allow one strong same-artist neighbour immediately after a
            // measured seed. Then resume spacing artists throughout the mix.
            val separate = (output.isNotEmpty() || seedSound == null) && pool.any { it.artist != previous }
            fun adjusted(c: Candidate): Double {
                if (separate && previous == c.artist) return Double.NEGATIVE_INFINITY
                val transition = previous?.let { taste.transitions[it to c.artist] } ?: 0.0
                val nextSound = request?.sounds?.get(c.pick.track.id)
                val continuity = if (nextSound == null || output.isEmpty()) 0f else previousSound?.similarity(nextSound) ?: 0f
                return c.score.score + .8 * transition + .45 * continuity - 1.35 * (used[c.artist] ?: 0) -
                    .8 * (albums[c.album] ?: 0) - .32 * (sources[c.origin] ?: 0)
            }
            val best = pool.maxBy { adjusted(it) }
            trace?.invoke(best.score.copy(score = adjusted(best)))
            output.add(best.pick)
            pool.remove(best)
            previous = best.artist
            previousSound = request?.sounds?.get(best.pick.track.id)
            used[best.artist] = (used[best.artist] ?: 0) + 1
            best.album?.let { albums[it] = (albums[it] ?: 0) + 1 }
            sources[best.origin] = (sources[best.origin] ?: 0) + 1
        }
        return output
    }
}
