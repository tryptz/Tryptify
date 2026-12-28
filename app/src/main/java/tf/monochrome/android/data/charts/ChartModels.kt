package tf.monochrome.android.data.charts

import kotlinx.serialization.Serializable
import java.text.Normalizer
import tf.monochrome.android.domain.model.UnifiedTrack

/**
 * A window over listening history.
 *
 * The [id]s are stable on purpose — they key the cache and the chart screen's
 * saved state, so renaming one quietly throws away every cached chart.
 *
 * [listenBrainzRange] is the wire value ListenBrainz wants for its sitewide
 * statistics. Every window here maps to a real range on that side.
 */
enum class ChartWindow(
    val id: String,
    val label: String,
    val listenBrainzRange: String,
) {
    SEVEN_DAYS("7d", "7 days", "week"),
    THIRTY_DAYS("30d", "30 days", "month"),
    SIX_MONTHS("6m", "6 months", "half_yearly"),
    ONE_YEAR("1y", "1 year", "year"),
    ALL_TIME("all", "All time", "all_time"),
    ;

    companion object {
        val DEFAULT = SEVEN_DAYS

        fun fromId(id: String?): ChartWindow = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

/**
 * One row of a genre chart.
 *
 * Serializable because a genre's songs outlive the process that fetched them — see
 * [tf.monochrome.android.data.charts.DiscoveryCache]. The two computed
 * properties below are derived from the fields and are not written out.
 */
@Serializable
data class ChartEntry(
    val rank: Int,
    val title: String,
    val artistName: String,
    /** Listens in the window. 0 when unknown. */
    val listenCount: Long = 0,
    val recordingMbid: String? = null,
    val artworkUrl: String? = null,
    val artistMbid: String? = null,
    val artistArea: String? = null,
) {
    /** What the catalogue search gets when this row has to become playable. */
    val matchQuery: String get() = "$artistName $title"

    /** Identity for dedup and cross-source joins — not for display. */
    val matchKey: String get() = "${normalizeForMatch(artistName)} ${normalizeForMatch(title)}"
}

/** A genre's chart for one window. */
data class GenreChart(
    val genreId: String,
    val genreName: String,
    val window: ChartWindow,
    val entries: List<ChartEntry> = emptyList(),
    /** Real window boundaries, in epoch seconds, when the source reports them. */
    val fromTs: Long? = null,
    val toTs: Long? = null,
) {
    val isEmpty: Boolean get() = entries.isEmpty()
}

/**
 * A genre shelf's raw material, kept split by where it came from.
 *
 * The two halves answer the same question with different evidence, and the
 * caller needs to know which is which, because a row on the discovery feed
 * always says how it knows. [charted] is the chart's own rows, matched into
 * the catalogue on both artist and title — the strongest evidence there is, and
 * the half most likely to come up short, because a row the catalogue does not
 * carry resolves to nothing rather than to something near it. [fromArtists] is
 * the catalogue's own most-played tracks for the artists that same chart names:
 * weaker per track, far cheaper per track, and it is what keeps a shelf full
 * instead of falling through to a search for the genre's name.
 */
data class GenrePool(
    val charted: List<UnifiedTrack> = emptyList(),
    val fromArtists: List<UnifiedTrack> = emptyList(),
    val recent: List<UnifiedTrack> = emptyList(),
    val recommended: List<UnifiedTrack> = emptyList(),
) {
    val isEmpty: Boolean get() = charted.isEmpty() && fromArtists.isEmpty() && recent.isEmpty() && recommended.isEmpty()
}

/**
 * Fold a name down to something two different services can agree on.
 *
 * Chart sources and the catalogue disagree constantly about punctuation, case,
 * feature credits and bracketed suffixes — "Sicko Mode (feat. Drake)" against
 * "SICKO MODE" against "Sicko Mode - Remastered". Stripping to bare
 * alphanumerics loses information but is the only thing that makes those three
 * collapse onto one row instead of three.
 *
 * Accents come off for the same reason and not as a nicety. Listens
 * carry whatever a client sent, so "Olafur Arnalds", "Ólafur Arnalds" and
 * "ÓLAFUR ARNALDS" all appear in one chart — and a fold that keeps the accent
 * reads them as three artists, which shows the same person three times in a row
 * and confirms none of them against a catalogue that spells it the other way.
 */
internal fun normalizeForMatch(raw: String): String {
    val withoutBrackets = raw
        .replace(Regex("\\([^)]*\\)"), " ")
        .replace(Regex("\\[[^]]*]"), " ")
        .substringBefore(" - ")
    val decomposed = Normalizer.normalize(withoutBrackets, Normalizer.Form.NFD)
    return buildString {
        for (ch in decomposed.lowercase()) {
            // Combining marks are dropped rather than turned into separators:
            // NFD splits "ó" into "o" plus an accent, and treating that accent
            // as punctuation would fold the name to "o lafur".
            if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
            if (ch.isLetterOrDigit()) append(ch) else if (isNotEmpty() && last() != ' ') append(' ')
        }
    }.trim()
}

/** Credited artist origin and catalogue size, when known. */
data class ArtistFacts(val area: String?, val releases: Int?)
