package tf.monochrome.android.domain.model

/** Styles that are hard dance whatever else a station plays. Squeezed: see [squeeze]. */
private val HARD_STYLES = listOf(
    "hardstyle", "rawstyle", "gabber", "gabba", "frenchcore", "uptempo", "harddance",
    "hardtrance", "jumpstyle", "speedcore", "terrorcore", "hardhouse", "hardtekk",
    "schranz", "makina", "happyhardcore", "ukhardcore", "earlyhardcore",
    "industrialhardcore", "hardcoretechno",
)

/** Too vague as one tag among others, clear enough as a station's own name. */
private val HARD_NAMES = HARD_STYLES - "uptempo" + listOf("hardtechno", "qdance", "mastersofhardcore")

/** Beside one of these, "hardcore" is the guitar kind, or rap. */
private val OTHER_HARDCORE = Regex(
    """\b(punk|metal|rock|ska\b|oi\b|emo|hip.?hop|rap\b|horrorcore|grind|deathcore|screamo|post.?hardcore)""",
    RegexOption.IGNORE_CASE,
)

/** More tags than this is a list of everything, and the name is usually another. */
private const val MAX_TAGS = 12

/** "Hard-Style", "hard style" and "Hardstyle" are one word here. */
private fun squeeze(text: String): String = text.lowercase().filter { it.isLetterOrDigit() }

/**
 * Whether a station plays hard dance: hardstyle, hardcore, gabber, frenchcore
 * and their kin.
 *
 * Its name says so, or at least a third of its tags do. One tag is not enough:
 * chart stations carry fifty, "hardstyle" among them, and a hobby station lists
 * it between rock and schlager.
 */
val RadioStation.isHardDance: Boolean
    get() {
        val listed = tags.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (listed.size > MAX_TAGS) return false

        val plainHardcore = !OTHER_HARDCORE.containsMatchIn(name) && !OTHER_HARDCORE.containsMatchIn(tags)
        val title = squeeze(name)
        if (HARD_NAMES.any { it in title } || (plainHardcore && "hardcore" in title)) return true

        val hard = listed.count { tag ->
            val style = squeeze(tag)
            HARD_STYLES.any { it in style } || style == "tekk" || (plainHardcore && "hardcore" in style)
        }
        return hard > 0 && hard * 3 >= listed.size
    }

/** The hard dance stations among [found], strongest first, each stream once. */
fun hardDanceStations(found: List<RadioStation>): List<RadioStation> =
    found.filter { it.isHardDance }.strongestOncePerStream()
