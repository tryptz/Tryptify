package tf.monochrome.android.domain.usecase

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.GenreNode
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.ui.discover.stepped

/** A genre in certain years: who is looked up, and which of their songs count. */
class GenreEraTest {
    private val decades = mapOf("venom" to 1980, "emperor" to 1990, "alcest" to 2000, "myrkur" to 2010, "spectral wound" to 2020)
    private val names = listOf("Venom", "Emperor", "Alcest", "Myrkur", "Spectral Wound", "Somebody")

    private fun song(artist: String, year: Int?, title: String = "Song", album: String? = null) = UnifiedTrack(
        "q:$artist$year", title, 200, artistName = artist, releaseYear = year, albumTitle = album,
        source = PlaybackSource.QobuzCached(1), sourceType = SourceType.QOBUZ,
    )

    @Test fun artistsOfTheYearsComeFirstAndNobodyFromAfterThem() {
        assertEquals(listOf("Venom", "Emperor", "Somebody"), GenreEra(1972..1997, decades).artists(names))
        // Venom was already there and may have gone on. Myrkur had not begun.
        assertEquals(listOf("Alcest", "Somebody", "Emperor", "Venom"), GenreEra(2001..2008, decades).artists(names))
    }

    @Test fun aSongIsOfTheYearItCameOut() {
        val era = GenreEra(1972..1997, decades)
        assertTrue(era.has(song("Emperor", 1994)))
        assertTrue(era.has(song("Emperor", 1972)) && era.has(song("Emperor", 1997)))
        assertFalse(era.has(song("Emperor", 2001)))
        assertFalse(era.has(song("Emperor", 1971)))
        // No year at all: the artist's own decade answers, and an unknown artist's is no answer.
        assertTrue(era.has(song("Emperor", null)))
        assertFalse(era.has(song("Myrkur", null)))
        assertFalse(era.has(song("Somebody", null)))
    }

    @Test fun aSongWithNoDateHasTheYearInItsCode() {
        val era = GenreEra(1972..1997, decades)
        assertTrue(era.has(song("Somebody", null).copy(isrc = "NO-ABC-94-00012")))
        assertFalse(era.has(song("Emperor", null).copy(isrc = "NOABC1700012")))
        // Its own date is the better one: a code can be given years later.
        assertTrue(era.has(song("Emperor", 1994).copy(isrc = "NOABC1700012")))
        assertEquals(1999, codeYear("USRC19900001"))
        assertEquals(2005, codeYear("USRC10500001"))
        for (bad in listOf(null, "", "unknown", "USRC1990001")) assertNull(codeYear(bad))
    }

    @Test fun aRemasterIsOfItsArtistsYears() {
        val era = GenreEra(1980..1997, decades)
        assertTrue(era.has(song("Venom", 2009, album = "Black Metal (Remastered)")))
        assertTrue(era.has(song("Venom", 2021, title = "Countess Bathory - 2021 Remaster")))
        assertFalse(era.has(song("Alcest", 2016, album = "Écailles de lune (Deluxe Edition)")))
        // Remastered in the years asked for, and recorded long before them.
        val late = GenreEra(2005..2015, decades)
        assertFalse(late.has(song("Venom", 2009, album = "Black Metal (Remastered)")))
        assertFalse(late.has(song("Venom", 2012, album = "Welcome to Hell (30th Anniversary Edition)")))
        // A new record in a deluxe edition is still a new record, and one of theirs from then counts.
        assertTrue(late.has(song("Alcest", 2010, album = "Écailles de lune (Deluxe Edition)")))
        assertTrue(late.has(song("Venom", 2011, album = "Fallen Angels")))
        // Remastered before the years asked for is not of them either.
        assertFalse(GenreEra(2010..2020, decades).has(song("Venom", 2002, title = "Song (Remastered)")))
    }

    @Test fun aGenreStartsWhenItDidAndRecordsWhenTheyDid() {
        fun node(vararg era: Int?) = GenreNode("g", "G", era = era.toList())
        assertEquals(1985..2026, node(1985, null).recordedYears(2026))
        assertEquals(1920..2026, node(1600, 1750).recordedYears(2026))
        assertEquals(1950..2026, node().recordedYears(2026))
    }

    @Test fun anyTwoYearsCanBePickedAndTheWholeOfAGenreIsNoChoice() {
        val house = 1984..2026
        assertEquals(1920..2026, yearsOfRecords(2026))
        assertNull((1984..2026).unlessAllOf(house))
        assertNull((1950..2026).unlessAllOf(house))
        assertEquals(1990..2026, (1990..2026).unlessAllOf(house))
        // From before it began: kept, since what led to it is what is asked for.
        assertEquals(1972..1997, (1972..1997).unlessAllOf(house))
        assertEquals(1960..1965, (1960..1965).unlessAllOf(house))
        for (from in 1920..2026 step 7) for (to in from..2026 step 5) {
            val picked = (from..to).unlessAllOf(house)
            assertTrue(picked == from..to || (from <= 1984 && to == 2026))
        }
    }

    @Test fun runningOutOfTimeKeepsWhatWasFound() = runBlocking {
        withTimeout(5_000) {
            // One artist that hangs, on the first page or on the second.
            val first = gatherInTime(150, pages = 2, enough = 9) { page, give ->
                give(page * 6 + 1, listOf("b$page")); give(page * 6, listOf("a$page")); awaitCancellation()
            }
            assertEquals(listOf(listOf("a0"), listOf("b0")), first)
            val second = gatherInTime(150, pages = 2, enough = 9) { page, give ->
                if (page == 1) awaitCancellation()
                give(0, listOf("a", "b"))
            }
            assertEquals(listOf(listOf("a", "b")), second)
        }
    }

    @Test fun enoughIsEnoughAndNoSongsIsNotNoAnswer() = runBlocking {
        val looked = mutableListOf<Int>()
        gatherInTime(5_000, pages = 2, enough = 2) { page, give -> looked += page; give(page, listOf(1, 2)) }
        assertEquals(listOf(0), looked)
        // Answered, with nothing from those years; and nobody answering at all.
        assertEquals(listOf(emptyList<Int>()), gatherInTime<Int>(5_000, pages = 1, enough = 2) { _, give -> give(0, emptyList()); give(1, null) })
        assertNull(gatherInTime<Int>(5_000, pages = 2, enough = 2) { _, give -> give(0, null) })
    }

    @Test fun aStepIsAYearAndNeverPastTheOtherEnd() {
        val all = yearsOfRecords(2026)
        assertEquals(1973..1997, (1972..1997).stepped(last = false, by = 1, all = all))
        assertEquals(1972..1996, (1972..1997).stepped(last = true, by = -1, all = all))
        assertEquals(1990..1990, (1990..1990).stepped(last = false, by = 1, all = all))
        assertEquals(1990..1990, (1990..1990).stepped(last = true, by = -1, all = all))
        assertEquals(1920..1930, (1920..1930).stepped(last = false, by = -1, all = all))
        assertEquals(2000..2026, (2000..2026).stepped(last = true, by = 1, all = all))
    }
}
