package tf.monochrome.android.domain.model

import java.text.Normalizer
import kotlin.math.ln
import tf.monochrome.android.data.charts.normalizeForMatch

/** Small fielded retrieval model. Fit inverse document frequencies to the current
 * catalogue response. An artist credit and a song title are separate evidence. */
internal data class MusicRequest(
    val title: String,
    val artist: String?,
    val count: Int,
    val clean: Boolean,
    val excludeRemix: Boolean,
    val discovery: Boolean,
    val album: Boolean,
    val gems: Boolean,
    val pace: Int,
) {
    val query = listOfNotNull(title, artist).joinToString(" ").trim().let {
        if (album) it.replace(Regex("""(?i)\bgreatest hit\b"""), "greatest hits").replace("’s ", " ").replace("'s ", " ")
        else it
    }
    fun accepts(t: UnifiedTrack): Boolean =
        (!clean || !t.explicit) && (!excludeRemix || !remix.containsMatchIn(t.title + " " + t.version.orEmpty()))

    // Only treat tempo words as qualifiers when the remainder is a real genre.
    val germanArtists = german.containsMatchIn(title)
    val topic = title.replace(slow, "").replace(fast, "").replace(german, "").trim()
    fun byTempo(songs: List<UnifiedTrack>, genre: GenreNode?): List<UnifiedTrack> {
        if (pace == 0 || genre == null) return songs
        val middle = (genre.bpmLow + genre.bpmHigh) / 2
        fun signal(song: UnifiedTrack): Int {
            val label = song.title + " " + song.version.orEmpty()
            val bpm = tempo.find(label)?.groupValues?.get(1)?.toIntOrNull()
            return when {
                bpm != null && genre.hasTempo -> bpm.compareTo(middle)
                slow.containsMatchIn(label) -> -1
                fast.containsMatchIn(label) -> 1
                else -> 0
            }
        }
        return songs.filter { signal(it) != -pace }.sortedWith(
            compareByDescending<UnifiedTrack> { signal(it) == pace }.thenByDescending {
                tempo.find(it.title + " " + it.version.orEmpty())?.groupValues?.get(1)?.toIntOrNull()?.times(pace)
            }
        )
    }

    fun albumMatch(albums: List<Album>): Album? {
        val wanted = words(query)
        return albums.filter { album ->
            val name = words(album.title)
            val credit = words(album.displayArtist)
            name.isNotEmpty() && name.all { it in wanted || it in editions } &&
                name.any { it in wanted } && wanted.all { it in name || it in credit } &&
                (artist == null || credit.containsAll(words(artist)))
        }.minByOrNull { (words(it.title) - wanted).size }
    }

    fun albumOrder(
        rows: List<Pair<UnifiedTrack, Int?>>, profile: DiscoverMix.Taste, blocked: Set<String>,
    ): List<UnifiedTrack> {
        val seen = RecordingSet()
        val eligible = rows.filter { (song, _) ->
            val key = SwipeDeck.trackKey(song)
            accepts(song) && key !in blocked && song.id !in blocked && seen.add(song) &&
                (!discovery || (key !in profile.saved && key !in profile.last))
        }
        val sorted = if (!gems) eligible else eligible.sortedWith(
            compareBy<Pair<UnifiedTrack, Int?>> {
                val key = SwipeDeck.trackKey(it.first)
                key in profile.saved || key in profile.last
            }.thenBy { it.second ?: Int.MAX_VALUE }
                .thenBy { profile.last[SwipeDeck.trackKey(it.first)] ?: 0L }
        )
        return sorted.take(count).map { it.first }
    }

    fun match(candidates: List<UnifiedTrack>): UnifiedTrack? {
        val documents = candidates.take(60).filter(::accepts).map { t ->
            Triple(t, words(t.title), words(t.artistName + " " + t.artistNames.joinToString(" ")))
        }
        val frequencies = (documents.flatMap { (_, name, credit) -> name + credit }).groupingBy { it }.eachCount()
        fun weight(word: String) = 1.0 + ln((documents.size + 1.0) / (1 + (frequencies[word] ?: 0)))
        val wanted = words(title)
        if (wanted.isEmpty()) return null
        val by = words(artist.orEmpty())
        val mass = wanted.sumOf(::weight)
        return documents.mapIndexedNotNull { index, (track, name, credit) ->
            if (!credit.containsAll(by)) return@mapIndexedNotNull null
            val overlap = wanted.intersect(if (by.isEmpty()) name + credit else name)
            val recall = overlap.sumOf(::weight) / mass
            val artistOnly = by.isEmpty() && wanted == words(track.artistName)
            if (!artistOnly && (recall < .82 || name.none { it in wanted })) return@mapIndexedNotNull null
            val extra = (name - wanted).size
            val variant = (name - wanted).any { it in variants }
            val score = recall * 5 + (if (wanted == name || artistOnly) 2.0 else 0.0) +
                (if (by.isNotEmpty() && by == words(track.artistName)) 1.0 else 0.0) -
                extra * .18 - (if (variant) 1.6 else 0.0) - index * .012
            track to score
        }.maxByOrNull { it.second }?.first
    }

    fun sequence(seed: UnifiedTrack, pool: List<UnifiedTrack>, profile: DiscoverMix.Taste, blocked: Set<String>): List<UnifiedTrack> {
        val seen = RecordingSet()
        seen.add(seed)
        val eligible = pool.filter { it.id !in blocked && accepts(it) && seen.add(it) }
        val songs = eligible.map { DiscoveryItem.TrackItem(it) }
        val ranked = DiscoverMix.select(
            listOf(DiscoveryShelf("request", query, items = songs)), emptyList(), profile,
            if (discovery) DiscoverMix.Mode.EXPLORE else DiscoverMix.Mode.DAILY,
            blocked, query.hashCode().toLong(),
        ).map { it.track }
        return listOf(seed) + ranked.take(count - 1)
    }

    companion object {
        private val german = Regex("""(?i)\b(?:german|deutsch|allemand)\b""")
        private val slow = Regex("""(?i)\b(?:(?:that is|but|qui est)\s+)?(?:slow|slower|slowest|slowed|downtempo|lent|lente)\b""")
        private val fast = Regex("""(?i)\b(?:(?:that is|but|qui est)\s+)?(?:fast|faster|fastest|rapid|sped up|rapide)\b""")
        private val tempo = Regex("""(?i)\b(\d{2,3})\s*bpm\b""")
        private val editions = setOf("deluxe", "remastered", "edition", "expanded")
        private val prefix = Regex("""(?i)^(?:(?:please|can you|could you|play|queue|find|put on|give me|make me|make|create|build|start with|starting with|i want to hear|joue|mets|trouve|fais-moi|écouter)\s+)+""")
        private val like = Regex("""(?i)^(?:(?:a|une|un|me)\s+)?(?:(?:playlist|mix|songs?|tracks?|titres?|morceaux?)\s+)?(?:like|similar to|based on|around|starting with|of|comme|autour de|de)\s+""")
        private val tail = Regex("""(?i)\s+(?:(?:and|then|with|plus|et|puis|\+)\s+)(?:more like (?:this|it)|(?:some )?(?:similar (?:songs|tracks)|recommendations|recommandations|titres similaires))\s*$""")
        private val size = Regex("""(?i)\b(\d{1,2})[ -](?:songs?|tracks?|titres?|morceaux?)\b""")
        private val remix = Regex("""(?i)\b(?:remix|bootleg|rework)\b""")
        private val variants = setOf("live","cover","remix","karaoke","tribute","instrumental","sped","slowed","acoustic")
        private val punctuation = Regex("""[^\p{L}\p{N}]+""")
        private val marks = Regex("""\p{M}+""")
        private fun words(text: String) = Normalizer.normalize(
            text.lowercase().replace("’s ", " ").replace("'s ", " ").replace(Regex("""\bgreatest hit\b"""), "greatest hits"), Normalizer.Form.NFD)
            .replace(marks, "").split(punctuation).filter(String::isNotBlank).toSet()

        fun parse(raw: String): MusicRequest {
            var q = raw.take(240).trim().trimEnd('.', '!', '?')
            val gems = Regex("""(?i)\b(hidden gems?|deep cuts?|lesser[- ]known songs?|pépites?)\b""")
            val deep = gems.containsMatchIn(q)
            val length = size.find(q)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 30) ?: if (deep) 5 else 15
            q = q.replace(size, " ").replace(Regex("""\s+"""), " ").trim()
            fun flag(pattern: String): Boolean {
                val regex = Regex("(?i)\\b(?:$pattern)\\b")
                if (!regex.containsMatchIn(q)) return false
                q = q.replace(regex, "").trim(' ', ',')
                return true
            }
            val clean = flag("no explicit(?: lyrics)?|clean only|sans paroles explicites")
            val original = flag("no remixes|sans remix")
            val fresh = flag("new to me|only new songs|découvertes seulement")
            val album = flag("album") || (deep && q.contains("greatest hit", ignoreCase = true))
            q = q.replace(gems, "").trim().replace(prefix, "").trim()
                .replace(Regex("""(?i)^(?:from|on|off|sur|dans|de)\s+"""), "")
                .replace(like, "").replace(tail, "").trim(' ', ',', '"', '“', '”')
            val split = q.split(Regex("""(?i)\s+(?:by|par)\s+"""), limit = 2)
            return MusicRequest(split.first().trim('"','”','“'), split.getOrNull(1), length, clean, original, fresh, album, deep,
                when {
                    slow.containsMatchIn(q) -> -1
                    fast.containsMatchIn(q) -> 1
                    else -> 0
                })
        }
    }
}

/** Reject duplicated recordings even when multiple releases use different IDs. */
internal class RecordingSet {
    private val ids = hashSetOf<String>()
    private val codes = hashSetOf<String>()
    private val names = hashSetOf<Pair<String, String>>()
    fun add(track: UnifiedTrack): Boolean {
        val name = normalizeForMatch(track.artistName) to normalizeForMatch(track.title)
        val code = track.isrc?.uppercase()?.takeIf { it.isNotBlank() }
        if (track.id in ids || code in codes || (name.second.isNotBlank() && name in names)) return false
        ids.add(track.id)
        if (code != null) codes.add(code)
        names.add(name)
        return true
    }
}
