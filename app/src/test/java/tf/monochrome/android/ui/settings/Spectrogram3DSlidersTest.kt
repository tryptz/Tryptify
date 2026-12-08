package tf.monochrome.android.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tf.monochrome.android.domain.model.Spectrogram3DSettings

/**
 * Moving one slider on the 3D spectrogram's page keeps what the others were
 * moved to. Each slider saves the page's draft with its own value in it; a
 * slider that saved its value into the settings as they were when the page
 * opened undid every other slider moved since, and the picture started over
 * (the owner, 2026-12-08: "when editing fft size the whole thing reset",
 * "it does it with other slider too").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class Spectrogram3DSlidersTest {
    @get:Rule
    val compose = createComposeRule()

    private val sliders = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)

    @Test
    fun `a second slider keeps the first one's value`() {
        var saved by mutableStateOf(Spectrogram3DSettings.DEFAULT.copy(preview = false))
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Spectrogram3DSettingsSection(
                    settings = saved,
                    onChange = { saved = it },
                    liveBins = null,
                    showPreview = false,
                )
            }
        }
        val start = saved
        // The sliders in the page's order: Speed, FFT size, Overlap, ...
        val speed = compose.onAllNodes(sliders)[0]
        speed.performScrollTo()
        speed.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        val afterSpeed = saved
        assertNotEquals("the speed slider saved nothing", start.secondsAcross, afterSpeed.secondsAcross)

        val fft = compose.onAllNodes(sliders)[1]
        fft.performScrollTo()
        fft.performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertNotEquals("the FFT slider saved nothing", afterSpeed.fftSize, saved.fftSize)
        assertEquals("moving the FFT size undid the speed", afterSpeed.secondsAcross, saved.secondsAcross)

        val overlap = compose.onAllNodes(sliders)[2]
        overlap.performScrollTo()
        overlap.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals("moving the overlap undid the speed", afterSpeed.secondsAcross, saved.secondsAcross)
        assertNotEquals("moving the overlap undid the FFT size", afterSpeed.fftSize, saved.fftSize)
    }

    /**
     * As the Visualizer page has it: the page holds the draft (remembered on
     * the stored settings, beside the pinned preview), and a save comes back
     * later, through the store and its JSON, as PreferencesManager writes it.
     */
    @Test
    fun `on the visualizer page, a second slider keeps the first one's value`() {
        val json = Json { ignoreUnknownKeys = true }
        fun stored(s: Spectrogram3DSettings): Spectrogram3DSettings {
            val text = json.encodeToString(Spectrogram3DSettings.serializer(), s.clamped())
            val decoded = json.decodeFromString(Spectrogram3DSettings.serializer(), text)
            return Spectrogram3DSettings.fromSaved(text, decoded).clamped()
        }
        val store = MutableStateFlow(Spectrogram3DSettings.DEFAULT.copy(preview = false))
        compose.setContent {
            val scope = rememberCoroutineScope()
            val settings by store.collectAsState()
            val draft = remember(settings) { mutableStateOf(settings) }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Spectrogram3DSettingsSection(
                    settings = settings,
                    onChange = { s -> scope.launch { delay(40); store.value = stored(s) } },
                    liveBins = null,
                    draftState = draft,
                    showPreview = false,
                )
            }
        }
        val start = store.value
        val speed = compose.onAllNodes(sliders)[0]
        speed.performScrollTo()
        speed.performTouchInput { swipeLeft() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(200)
        compose.waitForIdle()
        val afterSpeed = store.value
        assertNotEquals("the speed slider saved nothing", start.secondsAcross, afterSpeed.secondsAcross)

        val fft = compose.onAllNodes(sliders)[1]
        fft.performScrollTo()
        fft.performTouchInput { swipeRight() }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(200)
        compose.waitForIdle()
        assertNotEquals("the FFT slider saved nothing", afterSpeed.fftSize, store.value.fftSize)
        assertEquals("moving the FFT size undid the speed", afterSpeed.secondsAcross, store.value.secondsAcross)
    }

    /** A tap on the track jumps the thumb there; it is how a stepped slider is mostly set. */
    @Test
    fun `a tap on a second slider keeps the first one's value`() {
        var saved by mutableStateOf(Spectrogram3DSettings.DEFAULT.copy(preview = false))
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Spectrogram3DSettingsSection(
                    settings = saved,
                    onChange = { saved = it },
                    liveBins = null,
                    showPreview = false,
                )
            }
        }
        val start = saved
        val speed = compose.onAllNodes(sliders)[0]
        speed.performScrollTo()
        speed.performTouchInput { click(percentOffset(0.1f, 0.5f)) }
        compose.waitForIdle()
        val afterSpeed = saved
        assertNotEquals("the tap on Speed saved nothing", start.secondsAcross, afterSpeed.secondsAcross)

        val fft = compose.onAllNodes(sliders)[1]
        fft.performScrollTo()
        fft.performTouchInput { click(percentOffset(0.95f, 0.5f)) }
        compose.waitForIdle()
        assertNotEquals("the tap on FFT size saved nothing", afterSpeed.fftSize, saved.fftSize)
        assertEquals("a tap on FFT size undid the speed", afterSpeed.secondsAcross, saved.secondsAcross)
    }
}
