package tf.monochrome.android.data.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.data.db.entity.SpotifyMatchState
import tf.monochrome.android.domain.model.Album
import tf.monochrome.android.domain.model.Artist
import tf.monochrome.android.domain.model.Track

/** The sync's decisions: dedupe, snapshot skipping, and what counts as the same recording. */
class SpotifySyncLogicTest {

    private fun song(
        id: String = "sp1",
        title: String = "Blue Monday",
        artist: String = "New Order",
        durationMs: Long = 449_000,
    ) = SpotifyTrackData(
        spotifyId = id,
        uri = "spotify:track:$id",
        title = title,
        artists = listOf(artist),
        artistIds = emptyList(),
        album = "Power, Corruption & Lies",
        albumId = null,
        durationMs = durationMs,
        explicit = false,
        isrc = null,
        imageUrl = null,
    )

    private fun candidate(
        id: Long,
        title: String = "Blue Monday",
        artist: String = "New Order",
        duration: Int = 449,
    ) = Track(
        id = id,
        title = title,
        duration = duration,
        artist = Artist(id = 1, name = artist),
        album = Album(id = 2, title = "Power, Corruption & Lies"),
    )

    @Test
    fun `dedupe keeps one row per Spotify track, first sighting, order kept`() {
        val tracks = listOf(song("a"), song("b"), song("a", title = "Again"), song("c"), song("b"))
        assertEquals(listOf("a", "b", "c"), SpotifySyncLogic.dedupe(tracks).map { it.spotifyId })
        assertEquals("Blue Monday", SpotifySyncLogic.dedupe(tracks).first().title)
    }

    @Test
    fun `an unchanged snapshot with stored items skips the items read`() {
        assertTrue(SpotifySyncLogic.shouldSkipPlaylist("snap1", "snap1", hasItems = true))
        assertFalse(SpotifySyncLogic.shouldSkipPlaylist("snap1", "snap2", hasItems = true))
        assertFalse(SpotifySyncLogic.shouldSkipPlaylist("snap1", "snap1", hasItems = false))
        assertFalse(SpotifySyncLogic.shouldSkipPlaylist(null, "snap1", hasItems = true))
        assertFalse(SpotifySyncLogic.shouldSkipPlaylist("snap1", null, hasItems = true))
        assertFalse(SpotifySyncLogic.shouldSkipPlaylist("", "", hasItems = true))
    }

    @Test
    fun `one clear twin is a match`() {
        val match = SpotifySyncLogic.match(song(), listOf(candidate(10), candidate(11, title = "True Faith")))
        assertEquals(SpotifyMatchState.ON_TRYPT, match.state)
        assertEquals(10L, match.track?.id)
    }

    @Test
    fun `edition wording does not break a match`() {
        val match = SpotifySyncLogic.match(
            song(title = "Blue Monday (Remastered 2015)"),
            listOf(candidate(10, title = "Blue Monday - 2015 Remaster")),
        )
        assertEquals(SpotifyMatchState.ON_TRYPT, match.state)
    }

    @Test
    fun `two equally clear twins are ambiguous, never a guess`() {
        val match = SpotifySyncLogic.match(song(), listOf(candidate(10), candidate(11)))
        assertEquals(SpotifyMatchState.AMBIGUOUS, match.state)
        assertNull(match.track)
    }

    @Test
    fun `a length that disagrees is ambiguous at best`() {
        val match = SpotifySyncLogic.match(song(), listOf(candidate(10, duration = 444)))
        assertEquals(SpotifyMatchState.AMBIGUOUS, match.state)
        assertNull(match.track)
    }

    @Test
    fun `a live version is not substituted for the studio recording`() {
        val match = SpotifySyncLogic.match(
            song(),
            listOf(candidate(10, title = "Blue Monday (Live)")),
        )
        assertEquals(SpotifyMatchState.NOT_ON_TRYPT, match.state)
        assertNull(match.track)
    }

    @Test
    fun `a live song can match a live candidate`() {
        val match = SpotifySyncLogic.match(
            song(title = "Blue Monday (Live)"),
            listOf(candidate(10, title = "Blue Monday (Live)")),
        )
        assertEquals(SpotifyMatchState.ON_TRYPT, match.state)
    }

    @Test
    fun `another artist's song of the same name is not a match`() {
        val match = SpotifySyncLogic.match(
            song(),
            listOf(candidate(10, artist = "Orgy", duration = 449)),
        )
        assertEquals(SpotifyMatchState.NOT_ON_TRYPT, match.state)
    }

    @Test
    fun `a song with no duration matches its one title and artist twin`() {
        // Data-download songs carry no duration; title + artist is all
        // there is, and one clear twin is enough.
        val match = SpotifySyncLogic.match(
            song(durationMs = 0),
            listOf(candidate(10), candidate(11, title = "True Faith")),
        )
        assertEquals(SpotifyMatchState.ON_TRYPT, match.state)
        assertEquals(10L, match.track?.id)
    }

    @Test
    fun `a song with no duration and two twins is ambiguous`() {
        val match = SpotifySyncLogic.match(
            song(durationMs = 0),
            listOf(candidate(10), candidate(11, duration = 200)),
        )
        assertEquals(SpotifyMatchState.AMBIGUOUS, match.state)
        assertNull(match.track)
    }

    @Test
    fun `no candidates is not on TrypT`() {
        val match = SpotifySyncLogic.match(song(), emptyList())
        assertEquals(SpotifyMatchState.NOT_ON_TRYPT, match.state)
        assertNull(match.track)
    }

    @Test
    fun `a requested remix never falls back to the original`() {
        assertNull(SpotifySyncLogic.match(song(title = "Blue Monday (Remix)"), listOf(candidate(1))).track)
    }

    @Test
    fun `a common prefix and a missing artist are insufficient`() {
        val others = listOf(candidate(1, title = "Blue Monday Morning"), candidate(2, artist = ""))
        assertEquals(SpotifyMatchState.NOT_ON_TRYPT, SpotifySyncLogic.match(song(), others).state)
    }

    @Test
    fun `non-Latin titles and artists keep their identity`() {
        val wanted = song(title = "夜空", artist = "月")
        val candidates = listOf(candidate(1, title = "青空", artist = "月"),
            candidate(2, title = "夜空", artist = "星"), candidate(3, title = "夜空", artist = "月"))
        assertEquals(3L, SpotifySyncLogic.match(wanted, candidates).track?.id)
    }

    private fun album(id: Long, title: String, artist: String) =
        Album(id = id, title = title, artist = Artist(id = 1, name = artist))

    @Test
    fun `a saved album opens its artist's album of that name`() {
        val candidates = listOf(
            album(1, "Minecraft - Volume Alpha (Piano Covers)", "Someone Else"),
            album(2, "Minecraft - Volume Beta", "C418"),
            album(3, "Minecraft - Volume Alpha", "C418"),
        )
        assertEquals(3L, SpotifySyncLogic.matchAlbum("Minecraft - Volume Alpha", "C418", candidates)?.id)
    }

    @Test
    fun `the very same title goes before another edition of it`() {
        val candidates = listOf(album(1, "Discovery (Deluxe Edition)", "Daft Punk"), album(2, "Discovery", "Daft Punk"))
        assertEquals(2L, SpotifySyncLogic.matchAlbum("Discovery", "Daft Punk", candidates)?.id)
        assertEquals(1L, SpotifySyncLogic.matchAlbum("Discovery", "Daft Punk", candidates.take(1))?.id)
    }

    @Test
    fun `an album is never a guess`() {
        assertNull(SpotifySyncLogic.matchAlbum("Alive", "Daft Punk", listOf(album(1, "Alive", "Pearl Jam"))))
        assertNull(SpotifySyncLogic.matchAlbum("Alive", "Daft Punk", listOf(album(1, "Alive (Live)", "Daft Punk"))))
        assertNull(SpotifySyncLogic.matchAlbum("Alive", "", listOf(album(1, "Alive", "Daft Punk"))))
    }
}
