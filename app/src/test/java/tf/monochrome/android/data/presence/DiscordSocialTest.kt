package tf.monochrome.android.data.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiscordSocialTest {

    private val clock = 1_800_000_000_000L
    private val badge = "https://raw.githubusercontent.com/x/badge.webp"

    private fun song(
        cover: String? = "https://resources.tidal.com/images/a/b/640x640.jpg",
        paused: Boolean = false,
        positionMs: Long = 96_000,
        durationMs: Long = 429_000,
        artist: String? = "Daft Punk",
        title: String = "Around the World",
    ) = DiscordPresence.NowPlaying(
        title = title,
        artist = artist,
        album = "Homework",
        artworkAsset = cover,
        artworkUrl = cover,
        positionMs = positionMs,
        durationMs = durationMs,
        paused = paused,
    )

    @Test
    fun `a playing song has its bar, cover, badge and button`() {
        val a = DiscordSocial.activityFor(song(), badge, clock)
        assertEquals("Around the World", a.details)
        assertEquals("Daft Punk", a.state)
        assertEquals("Homework", a.largeText)
        assertEquals("https://resources.tidal.com/images/a/b/640x640.jpg", a.largeImage)
        assertEquals(badge, a.smallImage)
        assertEquals("Playing", a.smallText)
        assertEquals(clock - 96_000, a.startMs)
        assertEquals(clock - 96_000 + 429_000, a.endMs)
        assertEquals(DiscordSocial.BUTTON_LABEL, a.buttonLabel)
        assertEquals(DiscordSocial.BUTTON_URL, a.buttonUrl)
    }

    @Test
    fun `paused has no bar and no badge, and says so`() {
        val a = DiscordSocial.activityFor(song(paused = true), badge, clock)
        assertEquals(0L, a.startMs)
        assertEquals(0L, a.endMs)
        assertNull(a.smallImage)
        assertEquals("Paused", a.smallText)
    }

    @Test
    fun `a file's own cover has no address Discord can fetch, and is left out`() {
        val a = DiscordSocial.activityFor(song(cover = "content://media/external/audio/albumart/7"), badge, clock)
        assertNull(a.largeImage)
    }

    @Test
    fun `a live station has no length, so no bar`() {
        val a = DiscordSocial.activityFor(song(durationMs = 0, positionMs = 0), badge, clock)
        assertEquals(0L, a.startMs)
        assertEquals(0L, a.endMs)
    }

    @Test
    fun `short and blank fields follow Discord's two-character rule`() {
        val a = DiscordSocial.activityFor(song(title = "4", artist = " "), null, clock)
        assertEquals("4 ", a.details)
        assertNull(a.state)
        assertNull(a.smallImage)
    }
}
