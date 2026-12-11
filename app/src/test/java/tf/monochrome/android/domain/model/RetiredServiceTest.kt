package tf.monochrome.android.domain.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test
import tf.monochrome.android.data.downloads.DownloadItem
import tf.monochrome.android.domain.usecase.toRetiredUnifiedTrack

/**
 * A service the app no longer has: what older builds saved for its songs
 * still reads, as a retired song (PlaybackSource.Retired), which plays only
 * from a download and is never handed to another catalogue under its number.
 * The names in the JSON below are the ones those builds wrote.
 */
class RetiredServiceTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `a saved queue entry for one of its songs still reads`() {
        val saved = """{"type":"AppleCached","appleId":1440857789,"preferredQuality":"HI_RES"}"""
        val source = json.decodeFromString(PlaybackSource.serializer(), saved)
        assertEquals(PlaybackSource.Retired(retiredId = 1440857789L), source)
        // And reads the same after it is written again.
        val again = json.encodeToString(PlaybackSource.serializer(), source)
        assertEquals(source, json.decodeFromString(PlaybackSource.serializer(), again))
    }

    @Test
    fun `its source type still reads`() {
        assertEquals(SourceType.RETIRED, json.decodeFromString(SourceType.serializer(), "\"APPLE\""))
    }

    @Test
    fun `a song of it keeps its own number, which its download is kept under`() {
        val track = Track(id = 1440857789L, title = "A song", duration = 200).toRetiredUnifiedTrack()
        assertEquals(PlaybackSource.Retired(retiredId = 1440857789L), track.source)
        assertEquals(SourceType.RETIRED, track.sourceType)
        assertEquals(1440857789L, track.legacyId)
    }

    @Test
    fun `a download queued for one of its songs is known as one`() {
        val saved = """{"trackId":1440857789,"appleId":1440857789,"title":"A song","artistName":"Someone"}"""
        assertEquals(1440857789L, json.decodeFromString(DownloadItem.serializer(), saved).retiredId)
        // One queued before the field existed, or for any other song, is not.
        val other = """{"trackId":77640617,"title":"Another","artistName":"Someone"}"""
        assertEquals(-1L, json.decodeFromString(DownloadItem.serializer(), other).retiredId)
    }
}
