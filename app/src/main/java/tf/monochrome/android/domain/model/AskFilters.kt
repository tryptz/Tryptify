package tf.monochrome.android.domain.model

/** Missing evidence excludes a hard constraint. Energy and kick are soft preferences. */
internal data class AskFilters(
    val years: IntRange? = null,
    val underSeconds: Int? = null,
    val excluded: String? = null,
    val onlyArtist: String? = null,
    val studio: Boolean = false,
    val instrumental: Boolean = false,
    val kick: Boolean = false,
    val energy: Int = 0,
    val unavailable: Boolean = false,
) {
    fun accepts(t: UnifiedTrack): Boolean {
        if (years != null && t.releaseYear?.let { it in years } != true) return false
        if (underSeconds != null && t.durationSeconds !in 1 until underSeconds) return false
        fun credited(name: String) = ArtistIdentity.credits(t.artistName, name) ||
            t.artistNames.any { ArtistIdentity.credits(it, name) }
        if (excluded != null && credited(excluded) || onlyArtist != null && !credited(onlyArtist)) return false
        val text = t.title + " " + t.version.orEmpty()
        return (!studio || !live.containsMatchIn(text)) && (!instrumental || instruments.containsMatchIn(text))
    }

    fun refine(f: AskFilters) = copy(
        studio = f.studio || studio, kick = f.kick || kick, years = f.years ?: years,
        underSeconds = f.underSeconds ?: underSeconds, excluded = f.excluded ?: excluded,
        energy = f.energy.takeIf { it != 0 } ?: energy, instrumental = instrumental || f.instrumental,
    )

    companion object {
        private val live = Regex("""(?i)\blive\b""")
        private val instruments = Regex("""(?i)\binstrumental\b""")
        private val year = Regex("""(?i)(?:^|\s)(?:from |in |the )?['’]?((?:19|20)\d{2}|\d0(?=s\b))(s?)\b""")
        private val runtime = Regex("""(?i)\b(?:under|shorter than|less than|moins de) (\d{1,2}) (?:minutes?|mins?)\b""")
        private val without = Regex("""(?i)\s+(?:but no|except|excluding|skip|sans l['’]artiste)\s+([^,]+)$""")
        private val unsupported = listOf(
            """song that goes|song with the lyrics|lyrics go|chanson qui fait""",
            """last (?:song|track) I (?:played|listened to)|what did I listen to""",
            """\d+[- ](?:minute|hour|min)s?\b.*\b(?:mix|playlist|set)""",
            """downloaded|local files|offline only|on my phone|from my phone""",
            """current weather|weather (?:outside|right now|here)""",
        ).map { Regex("""(?i)\b(?:$it)\b""") }
        private val numbers = "one two three four five six seven eight nine ten un deux trois quatre cinq six sept huit neuf dix"
            .split(" ").mapIndexed { i, word -> word to (i % 10 + 1) }.toMap()
        private val number = Regex("""(?i)\b(${numbers.keys.joinToString("|")})(?=\s+(?:songs?|tracks?|hidden gems?|titres?|morceaux?)\b)""")
        private val only = Regex("""(?i)^(?:play |give me )?(?:(\d+) )?(?:songs?|tracks?) by (.+?)(?:,? (?:nobody else|only))?$""")
        private val single = Regex("""(?i)^just play (.+?)(?:,? nothing else)?$""")
        private val edition = Regex("""(?i)^(?:play |give me )?(?:the )?(live|acoustic|instrumental) version of (.+?)( by .+)?$""")
        private val span = Regex("""(?i)\b(?:between )?(\d{2,3})\s*(?:-|–|to|and)\s*(\d{2,3})\s*bpm\b""")
        private val kicks = Regex("""(?i)\b(?:with |avec )?(?:aggressive|heavy|hard|punchy|big|gros|puissants?) kicks?\b""")
        private val high = Regex("""(?i)\b(?:high[- ]energy|energetic|for (?:my |a )?workout)\b""")
        private val low = Regex("""(?i)\b(?:low[- ]energy|mellow)\b""")
        private val studioOnly = Regex("""(?i)\b(?:no live(?: versions?)?|studio only|without live versions?)\b""")
        private val instrumentalOnly = Regex("""(?i)^(?:play )?instrumental (.+) only$""")
        private val filler = Regex("""(?i)^(?:actually,?\s+)?(?:switch to|show me|quiero escuchar|ponme|mets-moi|fais-moi une playlist de|make me a playlist of|make it just)\s+""")
        private val countGenre = Regex("""(?i)^(?:play |give me )?(\d{1,2}) (.+?) (tracks|songs)$""")

        fun read(raw: String): ParsedAsk {
            var q = raw.replace(number) { numbers.getValue(it.value.lowercase()).toString() }
            if (unsupported.any { it.containsMatchIn(q) }) return ParsedAsk("", AskFilters(unavailable = true))
            val french = q.startsWith("mets", true) || q.startsWith("joue", true)
            q = q.replace(filler, "").replace(Regex("""(?i)\s+stp$"""), "")
            if (french && !q.contains(Regex("""(?i)\b(?:comme|playlist|morceaux|titres)\b"""))) {
                q = q.replaceFirst(Regex("""(?i)\s+de\s+"""), " par ")
            }
            q = q.replace(countGenre) { "${it.groupValues[1]} ${it.groupValues[3]} like ${it.groupValues[2]}" }
            val artist = only.matchEntire(q)?.let {
                q = "${it.groupValues[1]} tracks like ${it.groupValues[2]}".trim()
                it.groupValues[2]
            }
            val one = single.matchEntire(q)
            if (one != null) q = one.groupValues[1]
            q = q.replace(edition) { "${it.groupValues[2]} (${it.groupValues[1]})${it.groupValues[3]}" }
            val tempo = span.find(q)?.let { it.groupValues[1].toInt()..it.groupValues[2].toInt() }
            q = q.replace(span, "")
            val runtimeMatch = runtime.find(q)
            q = q.replace(runtime, "")
            val studio = studioOnly.containsMatchIn(q)
            q = q.replace(studioOnly, "")
            val exclude = without.find(q)?.groupValues?.get(1)?.takeUnless { it.startsWith("remix", true) }
            if (exclude != null) q = q.replace(without, "")
            val instrument = instrumentalOnly.matchEntire(q)
            if (instrument != null) q = instrument.groupValues[1]
            val date = year.find(q)?.takeIf { !q.contains(" by ", true) && q.trim() != it.value.trim() &&
                (it.groupValues[2].isNotEmpty() || it.value.trim().startsWith("from ", true) ||
                    it.value.trim().startsWith("in ", true)) }
            val years = date?.let {
                val n = it.groupValues[1].toInt()
                val start = if (n < 100) n + (if (n >= 30) 1900 else 2000) else n
                start..(start + if (it.groupValues[2].isEmpty()) 0 else 9)
            }
            if (date != null) q = q.removeRange(date.range)
            val kick = kicks.containsMatchIn(q)
            val energy = when {
                high.containsMatchIn(q) -> 1
                low.containsMatchIn(q) -> -1
                else -> 0
            }
            if (!q.contains(" by ", true)) {
                val rest = q.replace(kicks, "").replace(high, "").replace(low, "").trim(' ', ',')
                if (rest.isNotEmpty()) q = rest
            }
            if (date != null || runtimeMatch != null) q = q.trim().replace(Regex("""(?i)\s+(?:songs|tracks)$"""), "")
            q = q.replace(Regex("""(?i)^play clean (.+?)(?: for (?:the )?kids)?$""")) { "${it.groupValues[1]} clean only" }
                .replace(Regex("""(?i)\bI haven['’]t heard (?:before|yet)\b"""), "new to me")
                .replace(Regex("""(?i)^(\d+) (hidden gems?|deep cuts?)\b""")) { "${it.groupValues[1]} tracks ${it.groupValues[2]}" }
            return ParsedAsk(q.trim(' ', ','), AskFilters(years, runtimeMatch?.groupValues?.get(1)?.toInt()?.times(60),
                exclude, artist, studio, instrument != null, kick, energy), one != null, tempo)
        }
    }
}

internal data class ParsedAsk(val text: String, val filters: AskFilters, val single: Boolean = false, val bpm: IntRange? = null)
