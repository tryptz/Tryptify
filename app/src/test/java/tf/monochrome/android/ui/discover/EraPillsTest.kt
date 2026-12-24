package tf.monochrome.android.ui.discover

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The two pills a genre's years are picked with. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Real letters, or their widths are made up.
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
class EraPillsTest {
    @get:Rule val rule = createComposeRule()

    private var years by mutableStateOf<IntRange?>(null)
    private var bounds by mutableStateOf(1981..2026)

    private fun show(first: IntRange? = null, width: Int = 324) {
        years = first
        rule.setContent { EraPills(bounds, years, { years = it }, Modifier.width(width.dp)) }
    }

    private fun tap(text: String) = rule.onNodeWithText(text).performClick()
    private fun step(name: String) = rule.onNodeWithContentDescription(name).performClick()

    @Test fun aStepIsPickedAtOnceSoPlayRightAfterItPlaysIt() {
        show(1972..1997)
        rule.mainClock.autoAdvance = false
        tap("From 1972")
        rule.mainClock.advanceTimeBy(500)
        step("One year earlier")
        assertEquals(1971..1997, years)
        rule.mainClock.advanceTimeByFrame()
        step("One year earlier")
        assertEquals(1970..1997, years)
    }

    @Test fun allYearsRightAfterAStepStaysAllYears() {
        show(1972..1997)
        tap("To 1997")
        step("One year later")
        assertEquals(1972..1998, years)
        tap("All years")
        rule.mainClock.advanceTimeBy(3_000)
        assertNull(years)
        rule.onNodeWithText("From 1981").assertIsDisplayed()
    }

    @Test fun aYearFromBeforeTheGenreGoesAlongToTheNextOne() {
        show()
        tap("From 1981")
        step("One year earlier")
        assertEquals(1980..2026, years)
        // There is a way back from it, and the next genre has it too.
        rule.onNodeWithText("All years").assertIsDisplayed()
        bounds = 1910..2026
        rule.waitForIdle()
        rule.onNodeWithText("From 1980").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "tr-w320dp-h640dp-xhdpi")
    fun theWayBackIsWholeOnASmallPhone() {
        show(1972..1997, width = 264)
        val node = rule.onNodeWithText("Tüm yıllar", useUnmergedTree = true).assertIsDisplayed()
        val text = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(text) }
        // Not hasVisualOverflow: it is also true of a text narrower than it was allowed to be.
        val laid = text.single()
        assertTrue(laid.lineCount == 1 && laid.multiParagraph.intrinsics.maxIntrinsicWidth <= laid.size.width)
        assertTrue(node.getUnclippedBoundsInRoot().right <= 264.dp)
    }
}
