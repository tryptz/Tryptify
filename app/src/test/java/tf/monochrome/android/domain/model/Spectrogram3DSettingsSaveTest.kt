package tf.monochrome.android.domain.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * A look saved by this build reads back as itself. PreferencesManager writes
 * and reads it with this Json; a save the reader took for an older look
 * would come back as the look as shipped, every slider reset.
 */
class Spectrogram3DSettingsSaveTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun roundTrip(s: Spectrogram3DSettings): Spectrogram3DSettings {
        val saved = json.encodeToString(Spectrogram3DSettings.serializer(), s.clamped())
        assertFalse("saved without its look: $saved", Spectrogram3DSettings.savedForAnOlderLook(saved))
        val decoded = json.decodeFromString(Spectrogram3DSettings.serializer(), saved)
        return Spectrogram3DSettings.fromSaved(saved, decoded).clamped()
    }

    @Test
    fun `every FFT size is kept, with everything else`() {
        val edited = Spectrogram3DSettings.DEFAULT.copy(secondsAcross = 4f, overlapPct = 96f, rangeDb = 23f)
        for (size in Spectrogram3DSettings.FFT_SIZES) {
            val s = edited.copy(fftSize = size).clamped()
            assertEquals(s, roundTrip(s))
        }
    }

    @Test
    fun `the look as shipped is kept`() {
        assertEquals(Spectrogram3DSettings.DEFAULT.clamped(), roundTrip(Spectrogram3DSettings.DEFAULT))
    }
}
