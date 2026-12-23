package tf.monochrome.android.domain.model

import java.text.Normalizer
import kotlin.math.ln
import kotlin.math.sqrt

internal data class AskIntent(val genre: GenreNode? = null, val mood: MoodProfile? = null, val second: GenreNode? = null)

// Strip only request framing. Keep artist credits, numbers and filters for the mix parser.
private val framing = Regex("""(?i)^(?:(?:play|some|find|show me|give me|joue|mets|du|de la|a|un|mix of|playlist of)\s+)+|\s+(?:mix|tonight|please|merci)$""")

internal fun GenreGraph.requestedGenre(text: String): GenreNode? =
    exactGenre(text) ?: exactGenre(text.trim().replace(framing, ""))

internal fun MusicRequest.route(graph: GenreGraph): AskIntent {
    if (artist != null || album || gems || title.isBlank()) return AskIntent()
    fun exact(text: String) = graph.exactGenre(text)
    val pair = topic.replace(Regex("""(?i)^mix\s+"""), "").split(Regex("""(?i)\s+(?:and|et|\+)\s+"""), limit = 2)
    if (pair.size == 2 && exact(topic) == null) {
        val left = exact(pair[0])
        val right = exact(pair[1])
        if (left != null && right != null && left != right) return AskIntent(genre = left, second = right)
    }
    val genre = exact(title) ?: exact(topic)
    if (genre != null) return AskIntent(genre = genre)
    val direct = graph.moods.firstOrNull { it.label.equals(title, true) || it.label.equals(topic, true) }
    if (direct != null) return AskIntent(mood = direct)
    val label = ActivityModel.predict(topic)
    return AskIntent(mood = graph.moods.firstOrNull { it.label == label })
}

/**
 * Lazy nearest-example classifier. Fit TF-IDF on short EN/FR activity descriptions.
 * Word features carry the decision, character trigrams help with inflections and
 * misspellings. Reject weak or ambiguous evidence and let catalogue search try.
 */
internal object ActivityModel {
    private val examples = mapOf(
        "Focus" to "study for exams|studying homework|coding session|deep work|concentrate focus|reading books|réviser examens|étudier devoirs|concentration travail|programmer|lire|lecture|lire tranquillement|bibliothèque",
        "Late night" to "night drive|midnight driving|late night|after dark|night ride|conduire nuit|route de nuit|après minuit|driving home 2am|midnight car|night highway",
        "Workout" to "gym lifting|workout training|running jogging|cardio sprint|run|going run|marathon|jog|gym session|exercise|weightlifting|entraînement sport|courir dehors|musculation gym|course à pied",
        "Party" to "dance party|dance floor|house party|club dancing|soirée danse|faire la fête|danser",
        "Chill" to "chill relax|relaxing|laid back|lazy sunday|détente|relaxer|tranquille",
        "Commute" to "morning commute|drive to work|road trip|train ride|driving home|trajet travail|prendre le métro|route vacances",
        "Wind down" to "wind down|unwind|after work|decompress|décompresser|fin de journée|décompresser boulot|relax after work",
        "Uplifting" to "cheer up|feel good|lift spirits|rough day cheer up|better day|happy mood|bonne humeur|remonter moral",
        "Sleep" to "fall asleep|bedtime|sleeping|nap|sleep|insomnia|dormir|endormir|sieste|sommeil",
        "Rage" to "angry rage|vent anger|furious|en colère|furieux",
        "Unhinged" to "total chaos|chaotic|unhinged|délire total",
        "Menacing" to "sinister threatening|menacing|menaçant|sinistre",
        "Dread" to "eerie tension|creepy|horror|angoisse|horreur",
        "Hypnotic" to "hypnotic loops|hypnosis|hypnotique|hypnose",
        "Euphoric" to "pure euphoria|euphoric festival|festival euphoria|euphoric|euphorie",
        "Feral" to "feral|primal energy|énergie sauvage",
        "Melancholy" to "sad songs|heartbreak|melancholy|nostalgia|feeling blue|triste|nostalgie|rupture amoureuse|dumped cry|cry|breakup",
        "Swagger" to "confidence boost|swagger|confiance en soi|hype up|hype interview|job interview",
        "Doom" to "apocalyptic|impending doom|apocalypse",
        "Dysphoric" to "dysphoria|dysphoric|dysphorie",
        "Blissed out" to "blissful|blissed out|floating away|extase",
    )
    private val stop = "a an the my in for of to me some i need want music something songs tracks playlist mix while when im on at during please can you help thats that le un une la pour ma du des de en je veux moi musique mon".split(" ").toSet()
    private val breaks = Regex("[^a-z0-9]+")
    private val accents = Regex("""\p{M}+""")
    private fun words(s: String) = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(accents, "").split(breaks).filter { it.isNotBlank() && it !in stop }.toSet()

    private fun features(words: Set<String>) = buildSet {
        for (word in words) {
            add(word)
            if (word.length >= 5) word.windowed(3).forEach { add("#$it") }
        }
    }
    private val samples = examples.flatMap { (label, phrases) -> phrases.split('|').map { label to features(words(it)) } }
    private val idf = samples.flatMap { it.second }.groupingBy { it }.eachCount().mapValues { (key, n) ->
        (1.0 + ln((samples.size + 1.0) / (n + 1))) * if (key.startsWith("#")) .38 else 1.0
    }
    private fun weight(key: String) = idf[key] ?: if (key.startsWith("#")) 1.5 else 4.0
    private fun norm(keys: Set<String>) = sqrt(keys.sumOf { weight(it) * weight(it) })
    private val norms = samples.map { norm(it.second) }

    private val context = Regex("""(?i)\b(?:for|music|songs|playlist|mix|while|help|hype|need|something|musique|pour|besoin)\b""")

    fun predict(text: String): String? {
        val tokens = words(text)
        if (tokens.any { it.matches(Regex("[1-4]am")) } && tokens.any { it.startsWith("driv") || it == "ride" }) return "Late night"
        if (tokens.isEmpty() || tokens.size > 16) return null
        val query = features(tokens)
        val length = norm(query)
        val scores = mutableMapOf<String, Double>()
        samples.forEachIndexed { i, (label, keys) ->
            val dot = keys.sumOf { if (it in query) weight(it) * weight(it) else 0.0 }
            val score = dot / (length * norms[i])
            if (score > (scores[label] ?: 0.0)) scores[label] = score
        }
        val best = scores.maxByOrNull { it.value } ?: return null
        val runner = scores.filterKeys { it != best.key }.values.maxOrNull() ?: 0.0
        // A bare multiword title needs stronger evidence than an activity request.
        val threshold = if (tokens.size > 1 && !context.containsMatchIn(text)) .80 else .43
        return best.key.takeIf { best.value >= threshold && best.value - runner >= .09 }
    }
}
