// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Test
import tf.monochrome.android.audio.transcribe.SongAudio.Companion.wayOf
import tf.monochrome.android.audio.transcribe.SongAudio.Companion.Way

/** How the lyrics AI gets at a song: read where it lies, fetched, or not at all. */
class SongAudioTest {
    @Test
    fun `files on the phone are read where they are`() {
        assertEquals(Way.LOCAL, wayOf("file:///storage/emulated/0/Music/a.flac", null))
        assertEquals(Way.LOCAL, wayOf("content://media/external/audio/media/12", "audio/flac"))
        assertEquals(Way.LOCAL, wayOf("FILE:///x.mp3", null))
    }

    @Test
    fun `streams are fetched as the player fetches them`() {
        assertEquals(Way.STREAM, wayOf("https://example.com/song.flac", null))
        assertEquals(Way.STREAM, wayOf("http://192.168.1.5/rest/stream?id=1", null))
        // The Qobuz and Deezer caches' own schemes go through the same data sources.
        assertEquals(Way.STREAM, wayOf("qobuz://12345", null))
        assertEquals(Way.STREAM, wayOf("deezer://678", null))
    }

    @Test
    fun `a manifest or a song in the address cannot be read whole`() {
        assertEquals(Way.NOT_READABLE, wayOf("data:application/dash+xml;base64,AAAA", MimeTypes.APPLICATION_MPD))
        assertEquals(Way.NOT_READABLE, wayOf("https://example.com/manifest.mpd", MimeTypes.APPLICATION_MPD))
        assertEquals(Way.NOT_READABLE, wayOf("data:audio/mp4;base64,AAAA", null))
    }

    @Test
    fun `nothing to play is not found`() {
        assertEquals(Way.NOT_FOUND, wayOf(null, null))
        assertEquals(Way.NOT_FOUND, wayOf("", null))
        assertEquals(Way.NOT_FOUND, wayOf("just-a-name.mp3", null))
    }
}
