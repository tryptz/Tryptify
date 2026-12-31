package tf.monochrome.android.data.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Which service a saved song is from, on a phone that has never seen it. */
class TrackSourceTest {
    private fun of(cover: String?) = TrackSource.ofSaved(null, cover)

    // On a new install 130 liked songs of one account played other songs, or none (2026-12-31).
    @Test
    fun `a song saved without its service is known by its cover`() {
        assertEquals(TrackSource.QOBUZ, of("https://static.qobuz.com/images/covers/ab/cd/x_600.jpg"))
        assertEquals(TrackSource.DEEZER, of("https://cdn-images.dzcdn.net/images/cover/x/500x500.jpg"))
        assertEquals(TrackSource.RETIRED, of("https://is1-ssl.mzstatic.com/image/thumb/x/600x600.jpg"))
        assertEquals(TrackSource.YOUTUBE, of("https://i.ytimg.com/vi/x/hq720.jpg"))
        assertEquals(TrackSource.SOUNDCLOUD, of("https://i1.sndcdn.com/artworks-x-t500x500.jpg"))
        assertEquals(TrackSource.TIDAL, of("https://resources.tidal.com/images/a/b/640x640.jpg"))
        assertEquals(TrackSource.LOCAL, of("/data/user/0/tf.monotrypt.android/files/artwork/x.jpg"))
    }

    @Test
    fun `what the row says comes before its cover`() {
        assertEquals(TrackSource.DEEZER, TrackSource.ofSaved(TrackSource.DEEZER, "https://static.qobuz.com/x.jpg"))
        assertEquals(TrackSource.TIDAL, TrackSource.ofSaved(TrackSource.TIDAL, "https://static.qobuz.com/x.jpg"))
    }

    // A bare cover id is TIDAL's way, and TIDAL is what is left.
    @Test
    fun `nothing is made up when neither says`() {
        assertNull(of("0a1b2c3d-1111-2222-3333-444455556666"))
        assertNull(of(null))
        assertNull(of(""))
        assertNull(of("https://notqobuz.com/x.jpg"))
        assertNull(of("https://example.com/static.qobuz.com/x.jpg"))
        assertNull(TrackSource.ofSaved(" ", null))
    }
}
