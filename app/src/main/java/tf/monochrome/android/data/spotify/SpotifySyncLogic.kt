package tf.monochrome.android.data.spotify

import tf.monochrome.android.data.db.entity.SpotifyMatchState
import tf.monochrome.android.domain.model.Album
import tf.monochrome.android.domain.model.Track
import kotlin.math.abs

/**
 * The sync's decisions, as plain functions: which tracks are the same
 * track, when a playlist can be skipped, and whether a catalogue candidate
 * is the same recording as a Spotify song. Kept apart from the service so
 * each rule is unit-tested without a network or a database.
 */
object SpotifySyncLogic {

    /** One row per Spotify track, first sighting wins, order kept. */
    fun dedupe(tracks: List<SpotifyTrackData>): List<SpotifyTrackData> =
        tracks.distinctBy { it.spotifyId }

    /**
     * A playlist whose snapshot Spotify has not moved needs no items read:
     * the rows already stored are its current contents. A missing snapshot
     * on either side always re-reads — skipping on a guess is how a sync
     * silently stops syncing.
     */
    fun shouldSkipPlaylist(storedSnapshot: String?, freshSnapshot: String?, hasItems: Boolean): Boolean =
        hasItems && !storedSnapshot.isNullOrBlank() && storedSnapshot == freshSnapshot

    /** What matching decided, and the catalogue track when it decided one. */
    data class Match(val state: String, val track: Track?)

    /**
     * Scores catalogue [candidates] against a Spotify song.
     *
     * Strong means the same recording beyond reasonable doubt: the title
     * matches (edition wording aside), an artist matches, and the length
     * agrees within two seconds. Exactly one strong candidate is a match.
     * Several strong candidates, or only weak ones (title and artist agree
     * but the length is off by more), is ambiguous — the song stays
     * unmatched and greyed rather than playing a guess. Nothing close is
     * not on TrypT.
     *
     * Live, remix, karaoke and sped-up versions are refused unless the
     * Spotify title asks for one: they are the substitutions a listener
     * hears immediately and blames on the sync.
     */
    fun match(song: SpotifyTrackData, candidates: List<Track>): Match {
        val wantedTitle = normalizeTitle(song.title)
        val wantedArtists = song.artists.map(::normalizeName).filter { it.isNotEmpty() }
        val wantedSeconds = (song.durationMs / 1000).toInt()
        // Version words are read off the raw titles: normalizeTitle strips
        // "(Live)" as edition wording, which would hide exactly the
        // substitution this check exists to refuse.
        if (wantedTitle.isBlank()) return Match(SpotifyMatchState.NOT_ON_TRYPT, null)
        val versionWords = versions(song.title)

        val strong = mutableListOf<Track>()
        var weak = false
        for (candidate in candidates) {
            val title = normalizeTitle(candidate.title)
            if (title != wantedTitle || versions(candidate.title) != versionWords) continue
            val candidateArtists = (listOfNotNull(candidate.artist?.name) +
                candidate.artists.map { it.name }).map(::normalizeName).filter { it.isNotBlank() }
            val artistAgrees = wantedArtists.any { it in candidateArtists }
            if (!artistAgrees) continue
            if (wantedSeconds <= 0) {
                // No duration to check against — a data-download song, where
                // Spotify gives title and artist and nothing else. Title
                // and artist agreeing is all there is; the strong/ambiguous
                // split below still refuses to guess between twins.
                strong += candidate
                continue
            }
            val lengthDiff = if (candidate.duration > 0) {
                abs(candidate.duration - wantedSeconds)
            } else {
                Int.MAX_VALUE
            }
            when {
                lengthDiff <= 2 -> strong += candidate
                lengthDiff <= 6 -> weak = true
            }
        }
        return when {
            strong.size == 1 -> Match(SpotifyMatchState.ON_TRYPT, strong.single())
            strong.size > 1 -> Match(SpotifyMatchState.AMBIGUOUS, null)
            weak -> Match(SpotifyMatchState.AMBIGUOUS, null)
            else -> Match(SpotifyMatchState.NOT_ON_TRYPT, null)
        }
    }

    /**
     * The catalogue's album for a Spotify one: its artist's, by the very same
     * title, or else by the title with its edition wording off. Never one
     * that only the search thought close.
     */
    fun matchAlbum(title: String, artists: String, candidates: List<Album>): Album? {
        val wantedArtists = artists.split(", ").map(::normalizeName).filter { it.isNotEmpty() }
        val wantedTitle = normalizeTitle(title)
        if (wantedTitle.isBlank()) return null
        val byArtist = candidates.filter { album ->
            (listOfNotNull(album.artist?.name) + album.artists.map { it.name })
                .any { normalizeName(it) in wantedArtists }
        }
        return byArtist.firstOrNull { normalizeName(it.title) == normalizeName(title) }
            ?: byArtist.firstOrNull { normalizeTitle(it.title) == wantedTitle && versions(it.title) == versions(title) }
    }

    private val VERSION_WORDS = listOf(
        "live", "remix", "karaoke", "sped up", "slowed", "instrumental",
        "acoustic", "demo", "cover", "tribute",
    )

    /**
     * A title with its edition wording taken off: "(Remastered 2011)",
     * "- Deluxe Edition", feat. credits and punctuation go, so the same
     * recording under two releases' names compares equal.
     */
    fun normalizeTitle(raw: String): String =
        raw.lowercase()
            .replace(Regex("\\(.*?\\)|\\[.*?]"), " ")
            .replace(Regex("\\b\\d{4}\\s+remaster(ed)?\\b"), " ")
            .replace(Regex("\\b(feat|ft|featuring)\\b.*$"), " ")
            .replace(
                Regex(
                    "\\b(remaster(ed)?|deluxe|expanded|anniversary|edition|version|mono|stereo|bonus|track|single|ep)\\b(\\s+\\d{2,4})?",
                ),
                " ",
            )
            .replace(Regex("""[^\p{L}\p{M}\p{N}]+"""), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    private fun versions(title: String): List<String> {
        val text = versionText(title)
        return VERSION_WORDS.filter { " $it " in text }
    }

    /** Raw title, lowercased with punctuation as spaces, brackets' contents kept. */
    private fun versionText(raw: String): String =
        " " + raw.lowercase().replace(Regex("""[^\p{L}\p{M}\p{N}]+"""), " ").trim() + " "

    fun normalizeName(raw: String): String =
        raw.lowercase()
            .replace(Regex("""[^\p{L}\p{M}\p{N}]+"""), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
}
