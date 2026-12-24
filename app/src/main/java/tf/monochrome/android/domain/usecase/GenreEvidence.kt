package tf.monochrome.android.domain.usecase

import kotlin.math.abs
import tf.monochrome.android.data.charts.normalizeForMatch
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreNode
import tf.monochrome.android.domain.model.UnifiedTrack

/** Evaluate each label independently. Scores order candidates within one artist,
 * never override chart order, prove membership by tempo, or represent probabilities.
 * Missing measurements contribute zero. Stable ties keep catalogue order.
 *
 * [artists] were chosen for this genre by hand. A shop files a psytrance act
 * under Dance and a doom band under Rock, so their songs count whatever label
 * they carry, after the ones whose label agrees. */
internal class GenreEvidence(
    private val graph: GenreGraph,
    private val target: GenreNode,
    artists: List<String> = emptyList(),
) {
    private val chosen = artists.map(::normalizeForMatch).filterTo(HashSet()) { it.isNotEmpty() }

    fun chose(artist: String): Boolean = chosen.isNotEmpty() && normalizeForMatch(artist) in chosen

    fun accepts(track: UnifiedTrack): Boolean = score(track, null, null) != null

    fun score(track: UnifiedTrack, bpm: Float?, energy: Float?): Int? =
        score(track.genreId, track.genre, bpm, energy)
            ?: CHOSEN_ANYWAY.takeIf { chose(track.artistName) || track.artistNames.any(::chose) }

    private val parents = graph.ancestors(target.id).mapTo(HashSet()) { it.id }
    private val descendants = buildSet<String> {
        val pending = ArrayDeque<String>()
        pending.add(target.id)
        while (pending.isNotEmpty()) {
            for (child in graph.children(pending.removeFirst())) {
                if (add(child.id)) pending.add(child.id)
            }
        }
    }

    // Neighbours are useful for discovery, but only a genre or one of its
    // descendants can independently confirm an artist for the whole shelf.
    fun confirmsArtist(tag: String): Boolean = labels(tag).any { it == target.id || it in descendants }

    private fun labels(label: String?): List<String> {
        if (label.isNullOrBlank()) return emptyList()
        // Keep ampersands intact in R&B, Drum & Bass and other curated names.
        return delimiters.split(label).mapNotNull { graph.resolve(it)?.id }
    }

    fun accepts(id: String?, label: String?): Boolean = score(id, label, null, null) != null

    fun score(id: String?, label: String?, bpm: Float?, energy: Float?): Int? {
        val ids = labels(label) + listOfNotNull(id?.let { graph[it]?.id })
        val match = when {
            ids.isEmpty() -> 0 // Callers still require chart or artist evidence.
            target.id in ids -> 12
            ids.any { it in descendants } -> 9
            ids.all { it in parents } -> 4
            else -> return null // A broad parent cannot mask an unrelated specific style.
        }
        val tempoFit = if (target.hasTempo && bpm != null && bpm.isFinite() && bpm > 0f) {
            val range = target.bpmLow.toFloat()..target.bpmHigh.toFloat()
            when {
                bpm in range -> 2
                bpm * 2 in range || bpm / 2 in range -> 1
                else -> 0
            }
        } else 0
        val energyFit = if (energy != null && energy in 0f..1f && abs(energy - target.energy) <= .15f) 1 else 0
        return match + tempoFit + energyFit
    }
}

/** Below any song whose label says nothing against the genre. */
private const val CHOSEN_ANYWAY = -1

private val delimiters = Regex("""[,;/|•]""")
private val versionMarker = Regex("""(?i)\b(remix|mix|edit|rework|bootleg|live|acoustic|instrumental|dub|vip|sped up|slowed)\b""")
private val qualifiers = Regex("""\(([^()]*)\)|\[([^\[\]]*)\]|\s+[-–—]\s+(.+)$""")
private val separators = Regex("""[^\p{L}\p{N}]+""")

/** Preserve named versions discarded by the ordinary search fold. */
internal fun recordingVersion(title: String): String = qualifiers.findAll(title)
    .map { it.value.lowercase().replace(separators, " ").trim() }
    .filter { versionMarker.containsMatchIn(it) && it != "original mix" }
    .joinToString("|")

private val validIsrc = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")

internal fun recordingKey(id: String, isrc: String?): String {
    val code = isrc?.trim()?.uppercase()?.replace("-", "")
    return if (code != null && validIsrc.matches(code)) "isrc:$code" else id
}
