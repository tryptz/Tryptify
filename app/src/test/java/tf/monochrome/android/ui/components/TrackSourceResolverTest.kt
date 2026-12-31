package tf.monochrome.android.ui.components

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tf.monochrome.android.data.api.QobuzIdRegistry
import tf.monochrome.android.domain.model.AudioCodec
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.player.QueueManager
import tf.monochrome.android.player.UnifiedTrackRegistry

/** The tag on a row that knows its song only by a number (Recently played, the queue). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class TrackSourceResolverTest {
    private val unified = UnifiedTrackRegistry(QueueManager())
    private val registry = QobuzIdRegistry(ApplicationProvider.getApplicationContext<Context>())
    private val resolver = TrackSourceResolver(registry, unified)

    private fun played(id: Long, type: SourceType): SourceType {
        unified.put(
            id,
            UnifiedTrack(
                id = "song_$id", title = "Song", durationSeconds = 60, artistName = "Artist",
                source = PlaybackSource.LocalFile("/music/a.flac", AudioCodec.FLAC, 44_100), sourceType = type,
            ),
        )
        return resolver.of(Track(id = id, title = "Song"))
    }

    // A file played a moment ago stood in Recently played as TIDAL's.
    @Test
    fun `a song from no catalogue is tagged by its own record`() {
        val outside = listOf(
            SourceType.LOCAL, SourceType.SUBSONIC, SourceType.COLLECTION,
            SourceType.LIVE_RADIO, SourceType.YOUTUBE, SourceType.SOUNDCLOUD,
        )
        outside.forEachIndexed { i, type -> assertEquals(type, played(1_000L + i, type)) }
    }

    @Test
    fun `a saved file known only by its number is local`() {
        unified.markLocalHash(7)
        assertEquals(SourceType.LOCAL, resolver.of(Track(id = 7, title = "Song")))
    }

    @Test
    fun `a catalogue's song is still asked of the registries, and TIDAL is what is left`() {
        registry.registerTrack(20)
        assertEquals(SourceType.QOBUZ, resolver.of(Track(id = 20, title = "Song")))
        assertEquals(SourceType.API, resolver.of(Track(id = 21, title = "Song")))
        assertEquals(SourceType.API, played(22, SourceType.API))
    }
}
