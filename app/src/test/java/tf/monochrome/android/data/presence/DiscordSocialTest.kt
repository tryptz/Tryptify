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

    @Test
    fun `the listener's Application ID wins over the built-in one`() {
        assertEquals(42L, DiscordSocial.applicationIdOf(" 42 ", "7"))
    }

    @Test
    fun `with none typed the built-in Application ID is used`() {
        assertEquals(7L, DiscordSocial.applicationIdOf("  ", "7"))
    }

    @Test
    fun `no Application ID anywhere is none`() {
        assertNull(DiscordSocial.applicationIdOf("", ""))
        assertNull(DiscordSocial.applicationIdOf("abc", "7"))
    }

    @Test
    fun `a song with a link gets a button that plays it`() {
        val url = "https://tryptify.com/listen/tidal/album/1/track/2?title=A"
        val a = DiscordSocial.activityFor(
            DiscordPresence.NowPlaying(
                title = "A", artist = "B", album = null, artworkAsset = null,
                songUrl = url, positionMs = 0, durationMs = 1000, paused = false,
            ),
            badgeUrl = null, clockMs = 10_000,
        )
        assertEquals(DiscordSocial.SONG_BUTTON_LABEL, a.buttonLabel)
        assertEquals(url, a.buttonUrl)
    }

    @Test
    fun `a song with no link gets the button to the website`() {
        val a = DiscordSocial.activityFor(
            DiscordPresence.NowPlaying(
                title = "A", artist = "B", album = null, artworkAsset = null,
                positionMs = 0, durationMs = 1000, paused = false,
            ),
            badgeUrl = null, clockMs = 10_000,
        )
        assertEquals(DiscordSocial.BUTTON_LABEL, a.buttonLabel)
        assertEquals(DiscordSocial.BUTTON_URL, a.buttonUrl)
    }

    @Test
    fun `a link too long for Discord loses its query, not the button`() {
        val path = "https://tryptify.com/listen/tidal/album/1/track/2"
        val long = path + "?title=" + "%E6%A1%9C".repeat(200)
        assertEquals(path, DiscordSocial.buttonUrlOf(long))
        assertNull(DiscordSocial.buttonUrlOf("http://tryptify.com/x"))
        assertNull(DiscordSocial.buttonUrlOf(null))
    }

    @Test
    fun `the only credential is a positive decimal application id`() {
        for (invalid in listOf("-5", "0", "+7", "abc", "1.2.3", "9".repeat(30))) {
            assertNull(DiscordSocial.applicationIdOf(invalid, "7"))
        }
        assertEquals(1526420694047653918L, DiscordSocial.applicationIdOf("", "1526420694047653918"))
    }
}
