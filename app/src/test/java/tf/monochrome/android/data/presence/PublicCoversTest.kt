package tf.monochrome.android.data.presence

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicCoversTest {

    @Test
    fun `a song is looked up once, then remembered`() = runTest {
        var asked = 0
        val covers = PublicCovers({ _, _, _ -> asked++; "https://cover/a.jpg" })
        assertEquals("https://cover/a.jpg", covers.coverFor("Song", "Artist", 200_000))
        assertEquals("https://cover/a.jpg", covers.coverFor("Song", "Artist", 200_400))
        assertEquals(1, asked)
    }

    @Test
    fun `a song with no match is remembered as none`() = runTest {
        var asked = 0
        val covers = PublicCovers({ _, _, _ -> asked++; null })
        assertNull(covers.coverFor("Song", "Artist", 200_000))
        assertNull(covers.coverFor("Song", "Artist", 200_000))
        assertEquals(1, asked)
    }

    @Test
    fun `a lookup that ran out of time is tried again`() = runTest {
        var asked = 0
        val covers = PublicCovers({ _, _, _ -> asked++; delay(10_000); "https://late.jpg" }, timeoutMs = 1_000)
        assertNull(covers.coverFor("Song", "Artist", 200_000))
        assertNull(covers.coverFor("Song", "Artist", 200_000))
        assertEquals(2, asked)
    }

    @Test
    fun `a blank title is never looked up`() = runTest {
        var asked = 0
        val covers = PublicCovers({ _, _, _ -> asked++; "https://x.jpg" })
        assertNull(covers.coverFor(" ", "Artist", 1))
        assertEquals(0, asked)
    }

    @Test
    fun `only a public https cover goes as it is`() {
        assertFalse(DiscordSocial.needsPublicCover("https://resources.tidal.com/images/a/640x640.jpg"))
        assertTrue(DiscordSocial.needsPublicCover("/storage/emulated/0/Music/cover.jpg"))
        assertTrue(DiscordSocial.needsPublicCover("content://media/external/audio/albumart/3"))
        assertTrue(DiscordSocial.needsPublicCover("subsonic-cover://al-1"))
        assertTrue(DiscordSocial.needsPublicCover("http://example.com/a.jpg"))
        assertTrue(DiscordSocial.needsPublicCover(null))
    }
}
