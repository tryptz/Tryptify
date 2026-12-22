package tf.monochrome.android.domain.usecase

import kotlin.math.abs
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreNode

/** Evaluate each label independently. Scores order candidates within one artist,
 * never override chart order, prove membership by tempo, or represent probabilities.
 * Missing measurements contribute zero. Stable ties keep catalogue order. */
internal class GenreEvidence(private val graph: GenreGraph, private val target: GenreNode) {
    private val parents = graph.ancestors(target.id).mapTo(HashSet()) { it.id }
    private val neighbours = target.nearEdges().mapTo(HashSet()) { it.first }

    fun score(id: String?, label: String?, bpm: Float?, energy: Float?): Int? {
        val actual = id?.let { graph[it] } ?: label?.let { graph.resolve(it) }
        val match = when {
            actual == null -> 0 // Previously confirmed artist or chart required by the caller.
            actual.id == target.id -> 12
            graph.ancestors(actual.id).any { it.id == target.id } -> 9
            actual.id in parents -> 4
            actual.id in neighbours -> 2
            else -> return null // Sharing a family alone cannot put techno in psytrance.
        }
        val tempoFit = if (target.hasTempo && bpm != null && bpm in 40f..300f) {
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
