package tf.monochrome.android.domain.model

import kotlinx.serialization.Serializable

/**
 * One genre, as the app understands it.
 *
 * [bpm] of `0..0` is the deliberate "tempo says nothing useful here" marker —
 * free jazz, drone, most classical — not missing data. Readers must treat it as
 * "don't filter on tempo" rather than as a range.
 */
@Serializable
data class GenreNode(
    val id: String,
    val name: String,
    val family: String = "",
    val parents: List<String> = emptyList(),
    val aka: List<String> = emptyList(),
    val bpm: List<Int> = emptyList(),
    val era: List<Int?> = emptyList(),
    /** Arousal, 0..1 — how activating this is. */
    val energy: Float = 0.5f,
    /** Pleasantness, 0..1 — dark and tense at 0, bright and euphoric at 1. */
    val valence: Float = 0.5f,
    val moods: List<String> = emptyList(),
    /**
     * Baked map position, in layout units — absolute, not polar.
     *
     * The map is a dozen radial clusters, one per family, arranged so the
     * families that share the most genres end up adjacent and the fusions lean
     * into the gaps between them. That can't be expressed as an angle around a
     * single origin, so the build script emits coordinates and the renderer
     * only scales and centres them.
     */
    val x: Float = 0f,
    val y: Float = 0f,
    /** Depth in the parent forest, 0 at a root. One of the map's size weightings. */
    val ring: Int = 0,
    /**
     * How many distinct people have tagged this genre on Last.fm.
     *
     * Baked at build time, not fetched on device — the map has to be the same
     * map every launch. Null when the popularity pass has never covered this
     * genre, which the renderer treats as "fall back to depth" rather than as
     * zero: an unmeasured genre is not an unpopular one.
     */
    val reach: Int? = null,
    /** Sideways neighbours as `[id, weight]`; parent/child links are implicit. */
    val near: List<List<@Serializable(with = IdOrWeightSerializer::class) IdOrWeight>> = emptyList(),
) {
    val bpmLow: Int get() = bpm.getOrNull(0) ?: 0
    val bpmHigh: Int get() = bpm.getOrNull(1) ?: 0
    val hasTempo: Boolean get() = bpmLow > 0 && bpmHigh >= bpmLow

    /** Search terms for this genre, most specific first. */
    fun queries(): List<String> = (listOf(name) + aka).distinct()

    /** Sideways neighbours as `id to weight`, strongest first. */
    fun nearEdges(): List<Pair<String, Float>> = near.mapNotNull { entry ->
        val id = entry.getOrNull(0)?.asId() ?: return@mapNotNull null
        val weight = entry.getOrNull(1)?.asWeight() ?: return@mapNotNull null
        id to weight
    }
}

/**
 * A named listening context, and the genres that serve it.
 *
 * The weights are "how central is this genre to this mood" — the feed builder
 * takes from the top and works outward as the adventure knob rises, so the
 * ordering here is what a listener sees first.
 */
@Serializable
data class MoodProfile(
    val id: String,
    val label: String,
    val bpm: List<Int> = emptyList(),
    val energy: List<Float> = emptyList(),
    /**
     * Pleasantness window, 0..1.
     *
     * The field that separates moods energy alone cannot tell apart: Rage and
     * Euphoric are both pinned at the top of the arousal scale and are nothing
     * like each other, and Menacing is Hypnotic with the lights off.
     */
    val valence: List<Float> = emptyList(),
    val genres: List<List<@Serializable(with = IdOrWeightSerializer::class) IdOrWeight>> = emptyList(),
) {
    val energyLow: Float get() = energy.getOrNull(0) ?: 0f
    val energyHigh: Float get() = energy.getOrNull(1) ?: 1f
    val valenceLow: Float get() = valence.getOrNull(0) ?: 0f
    val valenceHigh: Float get() = valence.getOrNull(1) ?: 1f
}

@Serializable
data class GenreFamily(val id: String, val name: String)

/**
 * The bundled genre knowledge graph.
 *
 * Two structures the app didn't have before: a *vocabulary* (what counts as a
 * genre name, including every spelling a listener might type) and a *topology*
 * (what sits next to what, and how far away). Between them they turn "Late
 * night" from an opaque search string into a set of genres with tempo and
 * energy bounds, and turn "dnb" into drum & bass rather than a literal search
 * for the letters d-n-b.
 *
 * Built once from the asset and held for the process lifetime — it is ~80 KB of
 * JSON and entirely immutable, so there is nothing to invalidate.
 */
@Serializable
data class GenreGraphData(
    val version: Int = 1,
    val attribution: String = "",
    val families: List<GenreFamily> = emptyList(),
    val genres: List<GenreNode> = emptyList(),
    val moods: List<MoodProfile> = emptyList(),
)

/** A genre reachable from some starting point, with how strongly it relates. */
data class RelatedGenre(val node: GenreNode, val weight: Float, val hops: Int)

class GenreGraph(private val data: GenreGraphData, private val vocabulary: Map<String, String?>) {

    private val byId: Map<String, GenreNode> = data.genres.associateBy { it.id }

    /**
     * Every spelling that identifies a genre, folded to a comparison key.
     *
     * Built from names, ids and aliases. First writer wins, which is why the
     * dataset validator refuses duplicate aliases — otherwise which genre
     * "juke" meant would depend on list order.
     */
    private val aliasIndex: Map<String, String> = buildMap {
        for (node in data.genres) {
            for (label in listOf(node.name, node.id.replace('-', ' ')) + node.aka) {
                putIfAbsent(fold(label), node.id)
                putIfAbsent(tighten(label), node.id)
            }
        }
    }

    /** MusicBrainz names that aren't curated, mapped to their nearest curated node. */
    private val vocabularyIndex: Map<String, String> = buildMap {
        for ((name, target) in vocabulary) {
            if (target != null && target in byId) putIfAbsent(fold(name), target)
        }
    }

    // The search field needs original UTF-16 offsets. Folding the whole sentence first
    // loses them for punctuation, ampersands, and text before the genre.
    private val highlightNames by lazy {
        buildSet {
            addAll(aliasIndex.keys)
            addAll(vocabularyIndex.keys)
            // Keep full names such as "Chamber Music" even when fold drops "music".
            for (node in allGenres) for (name in node.queries()) {
                add(genreWord.findAll(name).joinToString(" ") { it.genreToken() })
            }
        }
    }

    private val highlightWordLimit by lazy { highlightNames.maxOfOrNull { name -> name.count { it == ' ' } + 1 } ?: 1 }

    /** Match whole words, taking the longest genre at each position, including aliases. */
    internal fun genreHighlights(text: String): List<IntRange> {
        if (text.isBlank()) return emptyList()
        val words = genreWord.findAll(text).toList()
        val tokens = words.map { it.genreToken() }
        return buildList {
            var start = 0
            while (start < words.size) {
                val phrase = StringBuilder()
                var end = -1
                for (i in start until minOf(words.size, start + highlightWordLimit)) {
                    if (i != start) phrase.append(' ')
                    phrase.append(tokens[i])
                    if (phrase.toString() in highlightNames) end = i
                }
                if (end < start) {
                    start++
                } else {
                    val first = words[start].range.first
                    val last = words[end].range.last
                    // Keep punctuation that belongs to the genre name itself (Oi!).
                    val bang = text.getOrNull(last + 1) == '!' &&
                        exactGenre(text.substring(first, last + 1))?.name?.endsWith('!') == true
                    add(first..(if (bang) last + 1 else last))
                    start = end + 1
                }
            }
        }
    }

    private fun MatchResult.genreToken(): String = if (value == "&") "and" else value.lowercase()

    private val moodsById: Map<String, MoodProfile> = data.moods.associateBy { it.id }

    val allGenres: List<GenreNode> get() = data.genres
    val moods: List<MoodProfile> get() = data.moods
    val attribution: String get() = data.attribution
    val size: Int get() = data.genres.size

    operator fun get(id: String): GenreNode? = byId[id]

    fun mood(id: String): MoodProfile? = moodsById[id]

    /**
     * Resolve free text to a genre.
     *
     * In descending confidence: an exact fold of a curated name or alias, the
     * same with spacing removed ("drumandbass"), a MusicBrainz name mapped to
     * its nearest curated node, then the longest curated name that is a
     * trailing word-run of the input — so "progressive psytrance" finds
     * psytrance and "uk hip hop" finds hip-hop. Returns null rather than
     * guessing: a wrong genre is worse than none, because everything
     * downstream treats a hit as fact.
     */
    fun resolve(text: String): GenreNode? {
        exactGenre(text)?.let { return it }
        val words = fold(text).split(' ')
        if (words.size > 1) {
            // Longest tail first: "drum and bass" must beat "bass".
            for (start in 1 until words.size) {
                val tail = words.subList(start, words.size).joinToString(" ")
                aliasIndex[tail]?.let { return byId[it] }
                vocabularyIndex[tail]?.let { return byId[it] }
            }
        }
        return null
    }

    /** Typeahead must not turn a song title or a filtered request ending in a genre into that genre. */
    internal fun exactGenre(text: String): GenreNode? {
        val folded = fold(text)
        if (folded.isEmpty()) return null

        aliasIndex[folded]?.let { return byId[it] }
        aliasIndex[tighten(text)]?.let { return byId[it] }
        vocabularyIndex[folded]?.let { return byId[it] }

        return null
    }

    /**
     * Genres within [maxHops] of [id], strongest first, excluding the start.
     *
     * Edges are traversed in three directions with different costs, because
     * they mean different things: a child is very close to its parent (a fan of
     * techno usually accepts hard techno), a parent is close to its child but
     * broader, and a sideways neighbour is as close as its authored weight
     * says. Weights multiply along a path, so two hops through weak edges ranks
     * below one hop through a strong one — which is exactly the behaviour the
     * adventure knob needs.
     */
    fun neighbours(id: String, maxHops: Int = 1, floor: Float = 0.15f): List<RelatedGenre> {
        val start = byId[id] ?: return emptyList()
        val best = HashMap<String, RelatedGenre>()
        var frontier = listOf(RelatedGenre(start, 1f, 0))

        repeat(maxHops.coerceAtLeast(0)) {
            val next = ArrayList<RelatedGenre>()
            for (current in frontier) {
                for ((neighbourId, edge) in edgesFrom(current.node)) {
                    val node = byId[neighbourId] ?: continue
                    if (node.id == start.id) continue
                    val weight = current.weight * edge
                    if (weight < floor) continue
                    val existing = best[node.id]
                    if (existing == null || existing.weight < weight) {
                        val related = RelatedGenre(node, weight, current.hops + 1)
                        best[node.id] = related
                        next.add(related)
                    }
                }
            }
            frontier = next
            if (frontier.isEmpty()) return@repeat
        }

        return best.values.sortedWith(compareByDescending<RelatedGenre> { it.weight }.thenBy { it.node.id })
    }

    /**
     * The genres a mood asks for, expanded outward by [maxHops].
     *
     * A mood's own list always outranks anything reached by walking, so
     * widening the search adds to the tail rather than reshuffling the head —
     * turning the knob up should show you more, not something else.
     */
    fun genresForMood(moodId: String, maxHops: Int = 0, limit: Int = 12): List<RelatedGenre> {
        val mood = moodsById[moodId] ?: return emptyList()
        val out = LinkedHashMap<String, RelatedGenre>()

        for (entry in mood.genres) {
            val gid = entry.getOrNull(0)?.asId() ?: continue
            val weight = entry.getOrNull(1)?.asWeight() ?: continue
            byId[gid]?.let { out[gid] = RelatedGenre(it, weight, 0) }
        }
        if (maxHops > 0) {
            for (seed in out.values.toList()) {
                for (related in neighbours(seed.node.id, maxHops)) {
                    val scaled = related.copy(weight = related.weight * seed.weight * 0.8f)
                    val existing = out[related.node.id]
                    if (existing == null) out[related.node.id] = scaled
                }
            }
        }
        return out.values.sortedWith(
            compareBy<RelatedGenre> { it.hops }.thenByDescending { it.weight }
        ).take(limit)
    }

    /**
     * The genres behind several moods at once, strongest first.
     *
     * Union, not intersection. Asking for "Workout + Chill" as an intersection
     * returns nothing, because no genre is authored as both — but a listener
     * combining them plainly means "draw on both", not "find me the music that
     * is somehow simultaneously each". So every mood contributes its genres and
     * a genre appearing in more than one **sums** its weights, which floats the
     * genres genuinely sitting in the overlap to the top without discarding the
     * ones that only belong to a single mood.
     *
     * Sorted by summed weight alone rather than by hops first, unlike the
     * single-mood case: with several moods in play the number of graph hops a
     * genre sits from any one of them says less than how many of them wanted it.
     *
     * [excluded] drops genres the listener has subtracted, before ranking.
     */
    fun genresForMoods(
        moodIds: List<String>,
        excluded: Set<String> = emptySet(),
        maxHops: Int = 0,
        limit: Int = 12,
    ): List<RelatedGenre> {
        if (moodIds.isEmpty()) return emptyList()
        if (moodIds.size == 1 && excluded.isEmpty()) {
            return genresForMood(moodIds.first(), maxHops, limit)
        }

        val summed = LinkedHashMap<String, Float>()
        val nodes = HashMap<String, GenreNode>()
        val nearest = HashMap<String, Int>()
        for (moodId in moodIds) {
            for (related in genresForMood(moodId, maxHops, limit = Int.MAX_VALUE)) {
                val id = related.node.id
                if (id in excluded) continue
                summed[id] = (summed[id] ?: 0f) + related.weight
                nodes[id] = related.node
                nearest[id] = minOf(nearest[id] ?: Int.MAX_VALUE, related.hops)
            }
        }
        return summed.entries
            .sortedByDescending { it.value }
            .mapNotNull { (id, weight) ->
                nodes[id]?.let { RelatedGenre(it, weight, nearest[id] ?: 0) }
            }
            .take(limit)
    }

    /** Parent chain to a family root, nearest first. Empty when [id] is unknown. */
    fun ancestors(id: String): List<GenreNode> {
        val out = ArrayList<GenreNode>()
        val seen = HashSet<String>()
        var frontier = byId[id]?.parents.orEmpty()
        while (frontier.isNotEmpty()) {
            val next = ArrayList<String>()
            for (pid in frontier) {
                if (!seen.add(pid)) continue
                val node = byId[pid] ?: continue
                out.add(node)
                next.addAll(node.parents)
            }
            frontier = next
        }
        return out
    }

    private fun edgesFrom(node: GenreNode): List<Pair<String, Float>> = buildList {
        for (entry in node.near) {
            val id = entry.getOrNull(0)?.asId() ?: continue
            val weight = entry.getOrNull(1)?.asWeight() ?: continue
            add(id to weight)
        }
        // A parent is broader than its child, so stepping up loses a little
        // more than stepping down does.
        for (parent in node.parents) add(parent to PARENT_EDGE)
        for (child in childrenOf(node.id)) add(child to CHILD_EDGE)
    }

    private val childIndex: Map<String, List<String>> by lazy {
        buildMap<String, MutableList<String>> {
            for (node in data.genres) {
                for (parent in node.parents) getOrPut(parent) { ArrayList() }.add(node.id)
            }
        }
    }

    private fun childrenOf(id: String): List<String> = childIndex[id].orEmpty()

    /** Direct descendants of [id], for the map's collapse/expand. */
    fun children(id: String): List<GenreNode> =
        childIndex[id].orEmpty().mapNotNull { byId[it] }.sortedBy { it.name }

    /** Family roots — the genres with no parent. */
    val roots: List<GenreNode> by lazy {
        data.genres.filter { it.parents.isEmpty() }.sortedBy { it.name }
    }

    fun family(id: String): GenreFamily? = data.families.firstOrNull { it.id == id }

    companion object {
        private const val PARENT_EDGE = 0.75f
        private const val CHILD_EDGE = 0.85f

        val EMPTY = GenreGraph(GenreGraphData(), emptyMap())

        /**
         * Comparison key: lowercase, `&` spelled out, punctuation collapsed.
         *
         * `&` becomes "and" before punctuation is stripped so "d&b", "d and b"
         * and "drum & bass" all reduce consistently.
         */
        fun fold(text: String): String = text
            .lowercase()
            .replace("&", " and ")
            .map { if (it.isLetterOrDigit()) it else ' ' }
            .joinToString("")
            .split(' ')
            .filter { it.isNotBlank() && it !in STOPWORDS }
            .joinToString(" ")

        /** As [fold], with spacing removed — matches "drumandbass" to "drum and bass". */
        fun tighten(text: String): String = fold(text).replace(" ", "")

        private val genreWord = Regex("""[\p{L}\p{M}\p{N}]+|&""")
        private val STOPWORDS = setOf("music", "style", "styles", "genre")
    }
}

/**
 * Union type for the `[id, weight]` pairs in the asset.
 *
 * The dataset stores heterogeneous JSON arrays because a pair reads far better
 * than `{"id":…,"weight":…}` repeated four thousand times; this is the smallest
 * thing that lets kotlinx decode them without inventing a wrapper object per
 * edge.
 */
@Serializable(with = IdOrWeightSerializer::class)
data class IdOrWeight(val text: String? = null, val number: Float? = null) {
    fun asId(): String? = text
    fun asWeight(): Float? = number ?: text?.toFloatOrNull()
}

object IdOrWeightSerializer : kotlinx.serialization.KSerializer<IdOrWeight> {
    override val descriptor = kotlinx.serialization.descriptors.PrimitiveSerialDescriptor(
        "IdOrWeight", kotlinx.serialization.descriptors.PrimitiveKind.STRING
    )

    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): IdOrWeight {
        val input = decoder as? kotlinx.serialization.json.JsonDecoder
            ?: return IdOrWeight(text = decoder.decodeString())
        val element = input.decodeJsonElement()
        val primitive = element as? kotlinx.serialization.json.JsonPrimitive
            ?: return IdOrWeight()
        return if (primitive.isString) IdOrWeight(text = primitive.content)
        else IdOrWeight(number = primitive.content.toFloatOrNull())
    }

    override fun serialize(
        encoder: kotlinx.serialization.encoding.Encoder,
        value: IdOrWeight,
    ) {
        value.text?.let { encoder.encodeString(it) } ?: encoder.encodeFloat(value.number ?: 0f)
    }
}

@Serializable
data class GenreVocabulary(
    val version: Int = 1,
    val attribution: String = "",
    val names: Map<String, String?> = emptyMap(),
)
