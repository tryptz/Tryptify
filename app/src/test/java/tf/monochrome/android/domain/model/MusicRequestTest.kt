package tf.monochrome.android.domain.model

import org.junit.Assert.*
import org.junit.Test

class MusicRequestTest {
    private fun song(i: Int, name: String, artist: String = "DJ Satomi") = UnifiedTrack(
        id = "api_$i", title = name, durationSeconds = 180, artistName = artist,
        source = PlaybackSource.HiFiApi(i.toLong()), sourceType = SourceType.API,
    )
    private val artist = Artist(1, "DJ Satomi")
    private val album = Album(25, "Greatest Hits", artist)
    private val profile = DiscoverMix.Taste()

    @Test fun screenshotAlbumIntent() {
        val r = MusicRequest.parse("Hidden gem like dj Satomi greatest hit album")
        assertTrue(r.gems && r.album)
        assertEquals(5, r.count)
        assertEquals(album, r.albumMatch(listOf(album.copy(artist = Artist(2, "Queen")), album)))
        assertNull(r.albumMatch(listOf(album.copy(title = "Greatest Hits Live"))))
    }

    @Test fun albumPrefersUnheardAndThenLowerPopularity() {
        val r = MusicRequest.parse("Hidden gems from DJ Satomi’s Greatest Hits")
        assertEquals(album, r.albumMatch(listOf(album)))
        val a = song(1, "Waves")
        val b = song(2, "Lost In Space")
        val c = song(3, "Angels")
        val rows = listOf(a to 1, b to 5, c to 90)
        assertEquals(listOf(b,c,a), r.albumOrder(rows, profile.copy(saved = setOf(SwipeDeck.trackKey(a))), emptySet()))
    }

    @Test fun germanHardtekk() {
        val r = MusicRequest.parse("Fastest German hardtekk")
        assertEquals("hardtekk", r.topic)
        assertTrue(r.germanArtists)
        assertEquals(1, r.pace)
    }

    @Test fun hardtekkUsesLabelsWithoutChangingPlayback() {
        val r = MusicRequest.parse("Hardtekk that is slow")
        assertEquals("Hardtekk", r.topic)
        val slow = song(1, "A (148 BPM)")
        val fast = song(2, "B (160 BPM)")
        val other = song(3, "C")
        assertEquals(listOf(slow,other), r.byTempo(listOf(other,fast,slow), GenreNode("hardtekk","Hardtekk", bpm=listOf(145,160))))
    }

    @Test fun titleAndCreditBeatWrongFirstHit() {
        val r = MusicRequest.parse("Play Little Chance by DJ Satomi and similar songs")
        val right = song(3, "Little Chance")
        val wrong = song(1, "Little Chance", "Cover Band")
        assertEquals(right, r.match(listOf(wrong, song(2,"Little Chance (Live)"), right)))
        assertNull(r.match(listOf(wrong, song(4, "Little"))))
    }

    @Test fun exactSeedFirstWithRestrictions() {
        val r = MusicRequest.parse("Play Waves by DJ Satomi, no remixes, clean only")
        val seed = song(1, "Waves")
        val ok = song(3, "Good")
        assertEquals(seed, r.match(listOf(seed)))
        assertEquals(listOf(seed,ok), r.sequence(seed, listOf(seed, song(2,"Waves Remix"), ok,
            song(4,"Explicit").copy(explicit=true), song(5,"Hidden")), profile, setOf("api_5")))
    }

    @Test fun frenchAndShortlist() {
        val r = MusicRequest.parse("Joue 2 titres comme Waves par DJ Satomi")
        assertEquals("Waves DJ Satomi", r.query)
        assertEquals(2, r.count)
        assertNull(r.match(emptyList()))
    }

    @Test fun duplicateRecordingAcrossEditions() {
        val seen = RecordingSet()
        assertTrue(seen.add(song(1,"Lullabow").copy(isrc="ABC")))
        assertFalse(seen.add(song(2,"Lullabow")))
        assertFalse(seen.add(song(3,"Lullabow (Radio Edit)").copy(isrc="abc")))
    }
}
