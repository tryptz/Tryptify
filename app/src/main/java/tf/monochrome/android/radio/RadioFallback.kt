package tf.monochrome.android.radio

import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import kotlin.random.Random

/**
 * What radio plays when its usual pick comes up empty, so the music goes on.
 * Pure, and pinned by `RadioFallbackTest`; [RadioQueueManager] asks in order:
 *
 * 1. songs not heard this session, related to the song playing;
 * 2. the same for other songs of the queue, one per artist ([otherSeeds]);
 * 3. songs already heard, from what the catalogue answered, but none of the
 *    last [KEEP_APART] ([freshOrRepeats]);
 * 4. songs on the phone ([phonePicks]), which need no connection.
 */
internal object RadioFallback {
    /** A song comes back only after this many others, where there are that many. */
    const val KEEP_APART = 50

    /**
     * The songs of [queue] too recent to repeat: its last [KEEP_APART], or half
     * of a shorter one, or a short queue would leave nothing to repeat.
     */
    fun recent(queue: List<Track>): List<Track> =
        queue.takeLast((queue.size / 2).coerceIn(1, KEEP_APART))

    /**
     * The first [count] of [ranked] not in [seen]; with none left, the first
     * not in [recent]. One recording once, by [key].
     */
    fun freshOrRepeats(
        ranked: List<Track>,
        seen: (Track) -> Boolean,
        recent: Set<String>,
        count: Int,
        key: (Track) -> String = { it.tasteKey() },
    ): List<Track> {
        val songs = ranked.distinctBy { it.id }.distinctBy(key)
        return songs.filterNot(seen).take(count)
            .ifEmpty { songs.filter { key(it) !in recent }.take(count) }
    }

    /**
     * Up to [count] songs of [queue], the latest up to [index] first, whose
     * artist is neither [current]'s nor another's of them.
     */
    fun otherSeeds(queue: List<Track>, index: Int, current: Track, count: Int): List<Track> =
        queue.take(index + 1).asReversed().asSequence()
            .filter { it.displayArtist.isNotBlank() }
            .filterNot { it.displayArtist.equals(current.displayArtist, ignoreCase = true) }
            .distinctBy { it.displayArtist.lowercase() }
            .take(count)
            .toList()

    /**
     * Up to [count] songs of the phone's own [songs] to follow [seed]: its
     * artist's first, then its genre's, then any, each in a random order.
     * Songs in [recent] only when there is nothing else, and never [seed]
     * itself unless it is the one song there is.
     */
    fun phonePicks(
        seed: Track,
        seedGenre: String?,
        songs: List<UnifiedTrack>,
        recent: Set<String>,
        count: Int,
        random: Random = Random.Default,
    ): List<UnifiedTrack> {
        val seedKey = seed.tasteKey()
        val all = songs.distinctBy { phoneKey(it) }
        val others = all.filter { phoneKey(it) != seedKey }
        val pool = others.filter { phoneKey(it) !in recent }.ifEmpty { others }.ifEmpty { all }
        val artist = seed.displayArtist.trim()
        fun nearness(song: UnifiedTrack): Int = when {
            artist.isNotEmpty() && song.artistName.trim().equals(artist, ignoreCase = true) -> 0
            !seedGenre.isNullOrBlank() && song.genre?.trim().equals(seedGenre.trim(), ignoreCase = true) -> 1
            else -> 2
        }
        // The sort is stable, so each group keeps its shuffled order.
        return pool.shuffled(random).sortedBy(::nearness).take(count)
    }

    /** [tasteKey] of a phone song, without building the [Track]. */
    private fun phoneKey(song: UnifiedTrack): String =
        "${song.artistName}|${song.title}".lowercase().filter { it.isLetterOrDigit() || it == '|' }
}
