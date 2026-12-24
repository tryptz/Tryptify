package tf.monochrome.android.domain.usecase

import java.util.concurrent.ConcurrentSkipListMap
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.data.charts.normalizeForMatch
import tf.monochrome.android.domain.model.GenreNode
import tf.monochrome.android.domain.model.UnifiedTrack

/** Every year there is to pick: since records were made, to [now]. */
internal fun yearsOfRecords(now: Int): IntRange = FIRST_RECORDS..now

/** The years a genre has records from: its start, or the start of records, to [now]. */
internal fun GenreNode.recordedYears(now: Int): IntRange =
    (era.getOrNull(0) ?: 1950).coerceIn(FIRST_RECORDS, now - 1)..now

/**
 * These years as a choice about a genre with records from [bounds]: null when
 * they leave nothing of it out. Years from before it began are kept as asked
 * for: a start date is an opinion, and the records that led to one are often
 * what somebody is looking for.
 */
internal fun IntRange.unlessAllOf(bounds: IntRange): IntRange? =
    takeUnless { first <= bounds.first && last >= bounds.last }

/**
 * A genre in the years a listener picked, given when each of its artists made
 * their mark on it ([decades], by normalised name; 1980 for the 1980s).
 *
 * A song is of its release year, as the catalogue has it, or else of the year
 * in its recording code: not every service dates the songs of a search. A
 * remaster has the year it was remastered: there the artist's own decade
 * answers instead, or the 1970s would be missing every record that was looked
 * after.
 */
internal class GenreEra(val years: IntRange, private val decades: Map<String, Int>) {

    private fun decade(artist: String): Int? = decades[normalizeForMatch(artist)]
    private fun inYears(decade: Int): Boolean = decade <= years.last && decade + 9 >= years.first

    /**
     * Who to look up, the ones of these years first, then the ones who were
     * already there and may have gone on. Nobody who came after them.
     */
    fun artists(names: List<String>): List<String> {
        val possible = names.filter { (decade(it) ?: years.first) <= years.last }
        val (now, before) = possible.partition { decade(it)?.let(::inYears) ?: true }
        return now + before.sortedByDescending { decade(it) }
    }

    fun has(track: UnifiedTrack): Boolean {
        val name = listOfNotNull(track.title, track.version, track.albumTitle).joinToString(" ")
        val made = decade(track.artistName)
        // Asked first: a 1982 song remastered in 2009 is no song of 2005 to 2015.
        if (made != null && remade.containsMatchIn(name)) return inYears(made)
        val year = yearOf(track) ?: return made?.let(::inYears) == true
        if (year in years) return true
        // New records come in these too, so they only explain a year that is late.
        return year > years.last && larger.containsMatchIn(name) && made?.let(::inYears) == true
    }
}

/** The year a song says it is from, or null when nothing on it does. */
internal fun yearOf(track: UnifiedTrack): Int? = track.releaseYear ?: codeYear(track.isrc)

/** The year in a recording code (ISRC): two digits, and there were none before 1986 or for what was older then. */
internal fun codeYear(isrc: String?): Int? {
    val code = isrc?.trim()?.uppercase()?.replace("-", "") ?: return null
    if (!recordingCode.matches(code)) return null
    val yy = code.substring(5, 7).toInt()
    return if (yy >= 40) 1900 + yy else 2000 + yy
}

private val recordingCode = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")
private const val FIRST_RECORDS = 1920
private val remade = Regex("""(?i)\b(re-?master(ed)?|re-?issued?|anniversary)\b""")
private val larger = Regex("""(?i)\b(deluxe|expanded)\b""")

/**
 * Looks page after page, up to [pages] of them, until there are [enough] things
 * or [ms] have gone by, and returns what was found by then: running out of time
 * costs what is still on its way, not what has come. [look] gives each finding
 * with its place, which is the order they come back in, and null for a place
 * nobody answered for. Null when nobody answered at all.
 */
internal suspend fun <T> gatherInTime(
    ms: Long, pages: Int, enough: Int,
    look: suspend (page: Int, give: (Int, List<T>?) -> Unit) -> Unit,
): List<List<T>>? {
    val found = ConcurrentSkipListMap<Int, List<T>>()
    withTimeoutOrNull(ms) {
        for (page in 0 until pages) {
            look(page) { place, things -> if (things != null) found[place] = things }
            if (found.values.sumOf { it.size } >= enough) break
        }
    }
    return found.values.toList().takeIf { it.isNotEmpty() }
}
