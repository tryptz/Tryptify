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

    @Test fun artistMustBeAnActualCredit() {
        val r = MusicRequest.parse("Play Waves by DJ Satomi please!")
        assertNull(r.match(listOf(song(1, "Waves", "DJ Satomi Tribute"), song(2, "Waves", "Satomi DJ"))))
        val duet = song(3, "Waves", "Guest").copy(artistNames = listOf("Guest", "DJ Satomi"))
        assertEquals(duet, r.match(listOf(duet)))
        assertNull(MusicRequest.parse("Play the album Greatest Hits by DJ Satomi")
            .albumMatch(listOf(album.copy(artist = Artist(3, "DJ Satomi Tribute")))))
    }

    @Test fun oneTypoRequiresCreditAndExactWins() {
        val r = MusicRequest.parse("Play Littel Chance by DJ Satomi")
        val close = song(1, "Little Chance")
        val exact = song(2, "Littel Chance")
        assertEquals(close, r.match(listOf(close)))
        assertEquals(exact, r.match(listOf(close, exact)))
        assertNull(r.match(listOf(song(4, "Little Chance", "Other"))))
        assertNull(MusicRequest.parse("Littel Chance").match(listOf(close)))
        assertNull(MusicRequest.parse("Littel Chnace by DJ Satomi").match(listOf(close)))
    }

    @Test fun versionsCanBeInTheCreditSuffixOrSeparateMetadata() {
        val r = MusicRequest.parse("Play Waves by DJ Satomi (live)")
        val original = song(1, "Waves")
        val live = song(2, "Waves").copy(version = "Live")
        assertEquals(live, r.match(listOf(original, live)))
        assertNull(r.match(listOf(original)))
        assertFalse(MusicRequest.parse("Waves by DJ Satomi without remixes")
            .accepts(original.copy(version = "Club Remix")))
    }

    @Test fun requestedAlbumKeepsVersionsAndOrderBeyondTheMixDefault() {
        val r = MusicRequest.parse("Play the album Greatest Hits by DJ Satomi")
        val rows = (1..17).map { song(it, "Song $it") } +
            song(18, "Song 1 (Remix)") + song(19, "Song 1").copy(version = "Live")
        assertEquals(album, r.albumMatch(listOf(album)))
        assertEquals(rows, r.albumOrder((rows + rows.first()).map { it to null }, profile, emptySet()))
    }

    @Test fun longMixAndMoreExcludePreviousSongs() {
        val request = MusicRequest.parse("Give me 30 tracks like Waves by DJ Satomi")
        val seed = song(1, "Waves")
        val pool = (2..40).map { song(it, "Song $it") }
        val initial = request.sequence(seed, pool, profile, emptySet())
        assertEquals(30, initial.size)
        val more = MusicRequest.parse("more like this", request)
        val next = more.sequence(seed, pool, profile, initial.map { it.id }.toSet())
        assertEquals(10, next.size)
        assertTrue(initial.intersect(next.toSet()).isEmpty())
    }

    @Test fun refinementsKeepConstraintsButANewSubjectResetsThem() {
        val r = MusicRequest.parse("Play 7 tracks like slow German Hardtekk, clean only")
        val f = MusicRequest.parse("Faster than the last one", r)
        assertEquals(1, f.pace)
        assertEquals(7, f.count)
        assertTrue(f.clean && f.germanArtists)
        val next = MusicRequest.parse("Same but no remixes", f)
        assertTrue(next.clean && next.excludeRemix)
        assertEquals(-1, MusicRequest.parse("Plus lent", next).pace)
        assertEquals(MusicRequest.parse("Play Makina"), MusicRequest.parse("Play Makina", next))
        assertTrue(MusicRequest.parse("Faster than the last one").query.isBlank())
    }

    @Test fun explicitBpmDoesNotGuess() {
        val r = MusicRequest.parse("Hard trance above 150 BPM")
        assertEquals("Hard trance", r.topic)
        assertFalse(r.accepts(song(1, "150 BPM")))
        assertFalse(r.accepts(song(2, "Fastest")))
        assertTrue(r.accepts(song(3, "A").copy(version = "151bpm")))
        assertTrue(MusicRequest.parse("Hardstyle under 160 bpm").accepts(song(4, "A 159 BPM")))
        assertFalse(MusicRequest.parse("Hardstyle under 160 bpm").accepts(song(5, "A 160 BPM")))
    }

    @Test fun bilingualActivitiesAndTitles() {
        val graph = GenreGraph(GenreGraphData(
            genres = listOf("Gabber", "Hardtekk", "Makina").map { GenreNode(it.lowercase(), it) },
            moods = listOf("Late night", "Focus", "Sleep", "Workout").map { MoodProfile(it.lowercase(), it) },
        ), emptyMap())
        fun route(s: String) = MusicRequest.parse(s).route(graph)
        assertEquals("Late night", route("Music for a late night drive").mood?.label)
        assertEquals("Late night", route("Musique pour la route de nuit").mood?.label)
        assertEquals("Workout", route("Musique pour mon entraînement").mood?.label)
        assertEquals("Focus", route("Music while coding").mood?.label)
        assertEquals("Gabber", route("Gabber with aggressive kicks").genre?.name)
        assertEquals("Hardtekk", route("Fastest German Hardtekk").genre?.name)
        assertEquals("Makina", route("Play some Makina").genre?.name)
        for (title in listOf("Sleep Token", "The Night We Met", "Party Rock Anthem", "Focus by H.E.R.")) {
            assertEquals(AskIntent(), route(title))
        }
    }
}
