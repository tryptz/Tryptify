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
    val bpmRange: IntRange? = null,
    val refinement: Boolean = false,
    val more: Boolean = false,
    val fullAlbum: Boolean = false,
    val filters: AskFilters = AskFilters(),
    val sounds: Map<String, tf.monochrome.android.audio.tempo.TrackSound> = emptyMap(),
) {
    val query = listOfNotNull(title, artist).joinToString(" ").trim().let {
        if (album) it.replace(Regex("""(?i)\bgreatest hit\b"""), "greatest hits").replace("’s ", " ").replace("'s ", " ")
        else it
    }
    fun accepts(t: UnifiedTrack): Boolean =
        filters.accepts(t) && (bpmRange == null || bpm(t)?.let { it in bpmRange } == true) &&
            (!clean || !t.explicit) && (!excludeRemix || !remix.containsMatchIn(t.title + " " + t.version.orEmpty()))

    fun bpm(t: UnifiedTrack) = sounds[t.id]?.bpm?.let { kotlin.math.round(it).toInt() } ?: tempo.find(t.title + " " + t.version.orEmpty())
        ?.groupValues?.get(1)?.toIntOrNull()

    // Only treat tempo words as qualifiers when the remainder is a real genre.
    val germanArtists = german.containsMatchIn(title)
    val topic = title.replace(slow, "").replace(fast, "").replace(german, "").replace(texture, "").replace(Regex("""\s+"""), " ").trim()
    fun byTempo(songs: List<UnifiedTrack>, genre: GenreNode?): List<UnifiedTrack> {
        if (pace == 0) return songs
        if (bpmRange != null) return songs.sortedByDescending { bpm(it)?.times(pace) }
        val middle = genre?.takeIf { it.hasTempo }?.let { (it.bpmLow + it.bpmHigh) / 2 }
        fun signal(song: UnifiedTrack): Int {
            val label = song.title + " " + song.version.orEmpty()
            val bpm = bpm(song)
            return when {
                bpm != null && middle != null -> bpm.compareTo(middle)
                bpm != null -> pace
                slow.containsMatchIn(label) -> -1
                fast.containsMatchIn(label) -> 1
                else -> 0
            }
        }
        return songs.filter { signal(it) != -pace }.sortedWith(
            compareByDescending<UnifiedTrack> { signal(it) == pace }.thenByDescending {
                bpm(it)?.times(pace)
            }
        )
    }

    fun albumMatch(albums: List<Album>): Album? {
        val wanted = words(query)
        return albums.filter { album ->
            val name = words(album.title)
            val credits = (album.artists.map { it.name } + listOfNotNull(album.artist?.name, album.displayArtist))
            val remaining = wanted - name
            name.isNotEmpty() && name.all { it in wanted || it in editions } &&
                name.any { it in wanted } && when {
                    artist != null -> credits.any { sameCredit(it, artist) } && words(title).all { it in name }
                    else -> remaining.isEmpty() || credits.any { words(it) - name == remaining }
                }
        }.minByOrNull { (words(it.title) - wanted).size }
    }

    fun albumOrder(
        rows: List<Pair<UnifiedTrack, Int?>>, profile: DiscoverMix.Taste, blocked: Set<String>,
    ): List<UnifiedTrack> {
        val seen = RecordingSet(preserveVersions = album)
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
        return sorted.take(if (fullAlbum) sorted.size else count).map { it.first }
    }

    fun match(candidates: List<UnifiedTrack>): UnifiedTrack? {
        val documents = candidates.take(60).filter(::accepts).map { t ->
            Triple(t, words(t.title + " " + t.version.orEmpty()), words(t.artistName + " " + t.artistNames.joinToString(" ")))
        }
        val frequencies = (documents.flatMap { (_, name, credit) -> name + credit }).groupingBy { it }.eachCount()
        fun weight(word: String) = 1.0 + ln((documents.size + 1.0) / (1 + (frequencies[word] ?: 0)))
        val wanted = words(title)
        if (wanted.isEmpty()) return null
        val by = words(artist.orEmpty())
        val mass = wanted.sumOf(::weight)
        return documents.mapIndexedNotNull { index, (track, name, credit) ->
            if (artist != null && !sameCredit(track.artistName, artist) &&
                track.artistNames.none { sameCredit(it, artist) }) return@mapIndexedNotNull null
            if (!(wanted intersect variants).all { it in name }) return@mapIndexedNotNull null
            val overlap = wanted.intersect(if (by.isEmpty()) name + credit else name)
            val plain = if (track.version.isNullOrBlank()) name else words(track.title)
            val typo = artist != null && wanted.size == plain.size && (wanted - plain).size == 1 &&
                oneEdit((wanted - plain).single(), (plain - wanted).single())
            val recall = if (typo) .91 else overlap.sumOf(::weight) / mass
            val artistOnly = by.isEmpty() && sameCredit(track.artistName, title)
            if (!artistOnly && !typo && (recall < .82 || name.none { it in wanted })) return@mapIndexedNotNull null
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
        val eligible = pool.filter {
            it.id !in blocked && SwipeDeck.trackKey(it) !in blocked && accepts(it) && seen.add(it)
        }
        val songs = eligible.map { DiscoveryItem.TrackItem(it) }
        val ranked = DiscoverMix.select(
            songs.chunked(40).map { DiscoveryShelf("request", query, items = it) }, emptyList(), profile,
            if (discovery) DiscoverMix.Mode.EXPLORE else DiscoverMix.Mode.DAILY,
            blocked, query.hashCode().toLong(), limit = count, request = this, anchor = seed,
        ).map { it.track }
        val ordered = if (refinement) byTempo(ranked, null) else ranked
        return if (more) ordered else listOf(seed) + ordered.take(count - 1)
    }

    companion object {
        private val texture = Regex("""(?i)\s+(?:with|avec)\s+(?:aggressive|heavy|hard|punchy|big|gros|puissants?)\s+(?:kicks?|bass|basses?)$""")
        private val german = Regex("""(?i)\b(?:german|deutsch|allemand)\b""")
        private val slow = Regex("""(?i)\b(?:(?:that is|but|qui est)\s+)?(?:slow|slower|slowest|slowed|downtempo|plus lent|plus lente|lent|lente)\b""")
        private val fast = Regex("""(?i)\b(?:(?:that is|but|qui est)\s+)?(?:plus rapide|fast|faster|fastest|rapid|sped up|rapide)\b""")
        private val tempo = Regex("""(?i)\b(\d{2,3})\s*bpm\b""")
        private val editions = setOf("deluxe", "remastered", "edition", "expanded")
        private val prefix = Regex("""(?i)^(?:(?:please|some|can you|could you|play|queue|find|put on|give me|make me|make|create|build|start with|starting with|i want to hear|joue|mets|trouve|fais-moi|écouter)\s+)+""")
        private val like = Regex("""(?i)^(?:(?:a|une|un|me)\s+)?(?:(?:playlist|mix|songs?|tracks?|titres?|morceaux?)\s+)?(?:like|similar to|based on|around|starting with|of|comme|autour de|de)\s+""")
        private val tail = Regex("""(?i)\s+(?:(?:and|then|with|plus|et|puis|\+)\s+)(?:more like (?:this|it)|(?:some )?(?:similar (?:songs|tracks)|recommendations|recommandations|titres similaires))\s*$""")
        private val size = Regex("""(?i)\b(\d{1,2})[ -](?:songs?|tracks?|titres?|morceaux?)\b""")
        private val remix = Regex("""(?i)\b(?:remix|bootleg|rework)\b""")
        private val variants = setOf("live","cover","remix","karaoke","tribute","instrumental","sped","slowed","acoustic")
        private val punctuation = Regex("""[^\p{L}\p{N}]+""")
        private val marks = Regex("""\p{M}+""")
        private fun oneEdit(a: String, b: String): Boolean {
            if (minOf(a.length, b.length) < 5 || kotlin.math.abs(a.length - b.length) > 1) return false
            val i = a.commonPrefixWith(b).length
            return when {
                a.length > b.length -> a.removeRange(i, i + 1) == b
                b.length > a.length -> b.removeRange(i, i + 1) == a
                else -> a.drop(i + 1) == b.drop(i + 1) ||
                    (a.getOrNull(i + 1) == b[i] && b.getOrNull(i + 1) == a[i] && a.drop(i + 2) == b.drop(i + 2))
            }
        }

        private val greatestHit = Regex("""(?i)\bgreatest hit\b""")
        fun sameCredit(a: String, b: String) = ArtistIdentity.credits(a, b)
        private fun words(text: String) = tokens(text.replace("’s ", " ").replace("'s ", " ")
            .replace(greatestHit, "greatest hits")).toSet()
        private fun tokens(text: String) = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(marks, "").split(punctuation).filter(String::isNotBlank)

        private val bounds = Regex("""(?i)(?:(above|over|below|under|at least|at most|plus de|moins de|[<>])\s*)?(\d{2,3})\s*bpm\b""")
        private val politeness = Regex("""(?i)[ ,]*(?:please|pls|merci|svp|s['’]il (?:te|vous) pla[iî]t)$""")
        private val edition = Regex("""(?i)\s*\((live|acoustic|remix|instrumental)\)$""")
        private val follow = Regex("""(?i)(?:same(?: thing)?|more(?: like (?:it|this|that))?|again|another batch|encore|pareil|la même chose)?[ ,]*(?:(?:but|mais|make it|make that|a bit|even|un peu)\s+)*(?:faster|slower|plus rapide|plus lent|plus lente)?(?: than (?:the )?last one)?""")

        fun parse(raw: String, previous: MusicRequest? = null): MusicRequest {
            val parsed = AskFilters.read(raw.take(240).trim().trimEnd('.', '!', '?').replace(politeness, "").trim())
            var q = parsed.text
            val gems = Regex("""(?i)\b(hidden gems?|deep cuts?|lesser[- ]known songs?|pépites?)\b""")
            val deep = gems.containsMatchIn(q)
            val requested = if (parsed.single) 1 else size.find(q)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 30)
            val range = parsed.bpm ?: bounds.find(q)?.let {
                val bpm = it.groupValues[2].toInt()
                when (it.groupValues[1].lowercase()) {
                    "above", "over", "plus de", ">" -> bpm + 1..Int.MAX_VALUE
                    "below", "under", "moins de", "<" -> 0 until bpm
                    "at least" -> bpm..Int.MAX_VALUE
                    "at most" -> 0..bpm
                    else -> bpm..bpm
                }
            }
            q = q.replace(size, " ").replace(bounds, " ").trim()
            fun flag(pattern: String): Boolean {
                val regex = Regex("(?i)\\b(?:$pattern)\\b")
                if (!regex.containsMatchIn(q)) return false
                q = q.replace(regex, "").trim(' ', ',')
                return true
            }
            val clean = flag("no explicit(?: lyrics)?|clean only|sans paroles explicites|without explicit lyrics")
            val original = flag("(?:no|without|sans) remix(?:es)?|originals only")
            val fresh = flag("new to me|only new songs|découvertes seulement")
            val album = flag("(?:the |l['’])?album") || (deep && q.contains("greatest hit", ignoreCase = true))
            q = q.replace(gems, "").replace(Regex("""\s+"""), " ").trim().replace(prefix, "").trim()
                .replace(Regex("""(?i)^(?:from|on|off|sur|dans|de)\s+"""), "")
                .replace(like, "").replace(tail, "").trim(' ', ',', '"', '“', '”')
            val pace = when {
                range?.last == Int.MAX_VALUE -> 1
                range?.first == 0 -> -1
                slow.containsMatchIn(q) -> -1
                fast.containsMatchIn(q) -> 1
                else -> 0
            }
            val modifier = parsed.filters != AskFilters() || clean || original || fresh || range != null || requested != null
            if (modifier) q = q.replace(Regex("""(?i)\b(?:but|mais|make it|make that)$"""), "").trim()
            if (!parsed.filters.unavailable && !album && !deep && follow.matches(q)) {
                if (previous != null && (q.isNotBlank() || modifier)) {
                    return previous.copy(filters = previous.filters.refine(parsed.filters), count = requested ?: previous.count, clean = clean || previous.clean,
                        excludeRemix = original || previous.excludeRemix, discovery = fresh || previous.discovery,
                        pace = if (pace != 0 || range != null) pace else previous.pace,
                        bpmRange = range ?: previous.bpmRange, refinement = true,
                        fullAlbum = previous.fullAlbum && requested == null,
                        more = q.startsWith("more", true) || q.equals("encore", true) || q.equals("another batch", true))
                }
                q = ""
            }
            val split = q.split(Regex("""(?i)\s+(?:by|par)\s+"""), limit = 2)
            val credit = split.getOrNull(1)
            val version = credit?.let { edition.find(it)?.groupValues?.get(1) }
            val title = listOfNotNull(split.first().trim('"','”','“'), version).joinToString(" ")
            return MusicRequest(title, credit?.replace(edition, "")?.trim(), requested ?: if (deep) 5 else 15,
                clean, original, fresh, album, deep, pace, range, fullAlbum = album && !deep && requested == null, filters = parsed.filters)
        }
    }
}

/** Reject duplicated recordings even when multiple releases use different IDs. */
internal class RecordingSet(private val preserveVersions: Boolean = false) {
    private val ids = hashSetOf<String>()
    private val codes = hashSetOf<String>()
    private val names = hashSetOf<Pair<String, String>>()
    fun add(track: UnifiedTrack): Boolean {
        val name = ArtistIdentity.key(track.artistName) to if (preserveVersions)
            (track.title + " " + track.version.orEmpty()).lowercase().trim() else normalizeForMatch(track.title)
        val code = track.isrc?.uppercase()?.takeIf { it.isNotBlank() }
        if (track.id in ids || code in codes || (name.second.isNotBlank() && name in names)) return false
        ids.add(track.id)
        if (code != null) codes.add(code)
        names.add(name)
        return true
    }
}
