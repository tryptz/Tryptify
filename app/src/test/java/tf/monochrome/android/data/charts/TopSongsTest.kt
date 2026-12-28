package tf.monochrome.android.data.charts

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.repository.GenreArtist
import tf.monochrome.android.domain.model.Artist
import tf.monochrome.android.domain.model.Track

/** The genre map's top songs: each artist's best known, from Deezer and TIDAL, as one list. */
class TopSongsTest {
    private val acdc = GenreArtist("AC/DC", deezerId = 115, tidalId = 9, records = 27)

    private fun heard(popularity: Int, artist: String, title: String, art: String? = null) =
        HeardSong(popularity.toDouble(), ChartEntry(0, title, artist, artworkUrl = art))

    @Test fun deezersAnswerIsTheArtistsOwnSongsWithTheirPopularity() {
        val songs = deezerTopSongs(acdc, """{"data":[
            {"title":"Highway to Hell","rank":978152,"artist":{"id":115,"name":"AC/DC"},"album":{"cover_medium":"https://x/1.jpg"}},
            {"title":"A guest spot","rank":999999,"artist":{"id":7,"name":"Somebody"}},
            {"title":"","rank":5,"artist":{"id":115}}]}""")
        assertEquals(listOf("Highway to Hell"), songs.map { it.entry.title })
        assertEquals(978152.0, songs.single().popularity, 0.0)
        assertEquals("https://x/1.jpg", songs.single().entry.artworkUrl)
    }

    @Test fun anArtistDeezerNoLongerHasIsAnAnswerAndARefusalIsNot() {
        assertTrue(deezerTopSongs(acdc, """{"error":{"type":"DataException","message":"no data","code":800}}""").isEmpty())
        val refused = runCatching { deezerTopSongs(acdc, """{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}""") }
        assertTrue(refused.isFailure)
    }

    @Test fun tidalsVersionsStayApartFromTheSong() {
        fun track(title: String, popularity: Int?, artist: Long = 9, version: String? = null) =
            Track(id = 1, title = title, duration = 200, artist = Artist(artist, "AC/DC"), popularity = popularity, version = version)
        val songs = tidalTopSongs(acdc, listOf(
            track("Thunderstruck", 80), track("Thunderstruck", 40, version = "Live"), track("Nobody counted", null), track("Not theirs", 90, artist = 3),
        ))
        assertEquals(listOf("Thunderstruck", "Thunderstruck (Live)"), songs.map { it.entry.title })
    }

    @Test fun bothServicesDecideTogetherOnOneScale() {
        val names = (1..6).map { "Artist $it" }
        // Six songs both have: Deezer in its hundred thousands, TIDAL in tens. The scale comes out at 10,000.
        val deezer = names.mapIndexed { i, a -> heard(900_000 - i * 100_000, a, "Shared") }
        val tidal = names.mapIndexed { i, a -> heard(90 - i * 10, a, "Shared") } + heard(85, "Only there", "Hit")
        val list = rankTogether(deezer, tidal)
        assertEquals(listOf("Artist 1", "Only there", "Artist 2"), list.take(3).map { it.artistName })
        assertEquals((1..7).toList(), list.map { it.rank })
        // Liked better on the other service, a song moves up.
        val moved = rankTogether(deezer + heard(300_000, "Seventh", "Song"), tidal + heard(99, "Seventh", "Song"))
        assertTrue(moved.indexOfFirst { it.artistName == "Seventh" } < moved.indexOfFirst { it.artistName == "Artist 4" })
    }

    @Test fun oneServiceIsEnoughAndNoArtistFillsTheList() {
        val list = rankTogether((1..9).map { heard(1000 - it, "Loud", "Song $it") } + heard(1, "Quiet", "One"), emptyList())
        assertEquals(listOf("Loud", "Loud", "Loud", "Loud", "Quiet"), list.map { it.artistName })
        assertEquals(listOf("Quiet"), rankTogether(emptyList(), listOf(heard(3, "Quiet", "One"))).map { it.artistName })
        // The same song in two editions is one, and the cover comes from whoever has it.
        val merged = rankTogether(listOf(heard(9, "Led Zeppelin", "Stairway to Heaven (Remaster)")), listOf(heard(7, "Led Zeppelin", "Stairway to Heaven", "https://x/2.jpg")))
        assertEquals("https://x/2.jpg", merged.single().artworkUrl)
    }

    @Test fun aServiceThatIsDownIsNotAskedAboutEveryArtist() = runBlocking {
        val asked = AtomicInteger()
        val said = askEach(List(24) { acdc }) { asked.incrementAndGet(); error("offline") }
        assertEquals(24, said.size)
        assertTrue(said.all { it == null })
        assertTrue("${asked.get()}", asked.get() < 24)
    }

    @Test fun whatWasSaidInTimeIsKept() = runBlocking {
        val said = askEach(listOf(acdc, acdc.copy(deezerId = 2)), waitMs = 200) {
            if (it.deezerId == 2L) awaitCancellation() else listOf(heard(1, "AC/DC", "T.N.T."))
        }
        assertEquals("T.N.T.", said[0]!!.single().entry.title)
        assertNull(said[1])
    }

    @Test(expected = CancellationException::class)
    fun leavingTheGenreStopsTheAsking() {
        runBlocking { askEach(listOf(acdc)) { throw CancellationException() } }
    }

    @Test fun everyArtistHasNumbersAndEveryGenreSomeoneToAskAbout() {
        fun read(name: String) = File("src/main/assets/$name").readText()
        val artists = Json.decodeFromString<Map<String, List<String>>>(read("genre_artists.json"))
        val numbers = Json.decodeFromString<Map<String, List<Long>>>(read("genre_artist_ids.json"))
        assertEquals(artists.keys, numbers.keys)
        val silent = artists.filter { (id, names) ->
            assertEquals(id, names.size * 3, numbers.getValue(id).size)
            numbers.getValue(id).chunked(3).none { (deezer, tidal) -> deezer > 0 || tidal > 0 }
        }
        assertTrue("${silent.size} genres have nobody to ask about: ${silent.keys.take(20)}", silent.size <= artists.size / 50)
    }
}
