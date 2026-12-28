package tf.monochrome.android.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreGraphData
import tf.monochrome.android.domain.model.GenreVocabulary
import javax.inject.Inject
import javax.inject.Singleton

/**
 * An artist chosen for a genre, by their numbers on Deezer and TIDAL (0 where
 * none is known). [records] counts their albums, EPs and singles on Deezer.
 */
data class GenreArtist(val name: String, val deezerId: Long, val tidalId: Long, val records: Int)

/**
 * Loads the bundled genre knowledge graph.
 *
 * Follows [RecommendationSeedsRepository]'s shape deliberately — asset JSON,
 * `ignoreUnknownKeys`, `runCatching`, fail soft — because the failure mode has
 * to be "discovery gets no smarter" and never "the app won't start". Every
 * caller treats an empty graph as "I don't recognise this", which is the same
 * behaviour the app had before the graph existed.
 *
 * Parsed once, lazily, on first use: ~130 KB across the two assets, immutable
 * afterwards, so there is nothing to invalidate and no reason to reload.
 */
@Singleton
class GenreGraphRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    val graph: GenreGraph by lazy { load() }

    private val artists: Map<String, List<String>> by lazy {
        runCatching {
            val text = context.assets.open(ARTISTS_ASSET).bufferedReader().use { it.readText() }
            json.decodeFromString(MapSerializer(String.serializer(), ListSerializer(String.serializer())), text)
        }.getOrDefault(emptyMap())
    }

    /**
     * Up to a dozen artists chosen for the genre, one from each of its eras in
     * turn. Every genre on the map has at least two, so it has songs even when
     * no public service will say who plays it. The list is made in the
     * website's repository (`tools/genre_artists`) and shared with it.
     */
    fun artistsOf(genreId: String): List<String> = artists[genreId].orEmpty()

    private val decades: Map<String, List<Int>> by lazy {
        runCatching {
            val text = context.assets.open(DECADES_ASSET).bufferedReader().use { it.readText() }
            json.decodeFromString(MapSerializer(String.serializer(), ListSerializer(Int.serializer())), text)
        }.getOrDefault(emptyMap())
    }

    /** When each of [artistsOf] made their mark on the genre: 1980 for the 1980s, by name. */
    fun decadesOf(genreId: String): Map<String, Int> = artistsOf(genreId).zip(decades[genreId].orEmpty()).toMap()

    private val numbers: Map<String, List<Long>> by lazy {
        runCatching {
            val text = context.assets.open(NUMBERS_ASSET).bufferedReader().use { it.readText() }
            json.decodeFromString(MapSerializer(String.serializer(), ListSerializer(Long.serializer())), text)
        }.getOrDefault(emptyMap())
    }

    /** [artistsOf] with their numbers. The file holds three an artist, in the same order: Deezer's, TIDAL's, records. */
    fun numberedArtistsOf(genreId: String): List<GenreArtist> =
        artistsOf(genreId).zip(numbers[genreId].orEmpty().chunked(3)) { name, (deezer, tidal, records) ->
            GenreArtist(name, deezer, tidal, records.toInt())
        }

    /**
     * Resolve [graph] off the main thread, before anything asks for it there.
     *
     * The `by lazy` above parses ~280 KB of JSON on whichever thread arrives
     * first, and `SearchViewModel` arrives with a query in hand — so the first
     * search in a session paid for it. [GenreHistoryRepository]'s note excuses
     * this ("only defensible because search needs it during startup anyway"),
     * and that was true of the intent and not of the code: nothing warmed it.
     * This is what makes the excuse true.
     *
     * Idempotent and cheap after the first call — `lazy` has already published
     * its value, so this is a field read. Not a replacement for the blocking
     * path: anything that asks before the warm-up finishes still gets a correct
     * graph, just on its own thread, exactly as before.
     */
    suspend fun warm() {
        withContext(Dispatchers.IO) { graph }
    }

    private fun load(): GenreGraph {
        val data = runCatching {
            val text = context.assets.open(GRAPH_ASSET).bufferedReader().use { it.readText() }
            json.decodeFromString(GenreGraphData.serializer(), text)
        }.getOrNull()?.takeIf { it.genres.isNotEmpty() } ?: return GenreGraph.EMPTY

        // The vocabulary is optional: without it the graph still resolves every
        // curated name and alias, it just stops recognising the long tail of
        // MusicBrainz names that map onto them.
        val vocabulary = runCatching {
            val text = context.assets.open(VOCAB_ASSET).bufferedReader().use { it.readText() }
            json.decodeFromString(GenreVocabulary.serializer(), text).names
        }.getOrDefault(emptyMap())

        return GenreGraph(data, vocabulary)
    }

    private companion object {
        const val GRAPH_ASSET = "genre_graph.json"
        const val VOCAB_ASSET = "genre_vocabulary.json"
        const val ARTISTS_ASSET = "genre_artists.json"
        const val DECADES_ASSET = "genre_artist_decades.json"
        const val NUMBERS_ASSET = "genre_artist_ids.json"
    }
}
