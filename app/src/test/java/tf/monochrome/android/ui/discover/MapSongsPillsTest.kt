package tf.monochrome.android.ui.discover

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tf.monochrome.android.R
import tf.monochrome.android.data.charts.MapSongs

/** The genre map's two lists: its top songs, and the mix to discover from. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // Real letters, or their widths are made up.
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w320dp-h640dp-xhdpi")
class MapSongsPillsTest {
    @get:Rule val rule = createComposeRule()

    private var songs by mutableStateOf(MapSongs.TOP)

    private fun show() = rule.setContent { MapSongsPills(songs, { songs = it }, Color.Cyan, Modifier.width(272.dp)) }

    @Test fun topSongsAreFirstAndDiscoverIsOneTapAway() {
        show()
        rule.onNodeWithText("Top songs").assertIsSelected()
        rule.onNodeWithText("Discover").assertIsNotSelected().performClick()
        assertEquals(MapSongs.DISCOVER, songs)
        rule.onNodeWithText("Discover").assertIsSelected()
    }

    /** A small phone with bigger text, in one language after another. */
    private fun bothNamesAreWhole() {
        RuntimeEnvironment.setFontScale(1.3f)
        show()
        val app = RuntimeEnvironment.getApplication()
        for (id in listOf(R.string.map_top_songs, R.string.tab_discover)) {
            val laid = mutableListOf<TextLayoutResult>()
            rule.onNodeWithText(app.getString(id), useUnmergedTree = true).assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(laid) }
// Not hasVisualOverflow: it is also true of a text narrower than it was allowed to be.
            assertFalse(app.getString(id), laid.single().isLineEllipsized(0))
        }
    }

    @Test fun english() = bothNamesAreWhole()
    @Test @Config(qualifiers = "+es") fun spanish() = bothNamesAreWhole()
    @Test @Config(qualifiers = "+fr") fun french() = bothNamesAreWhole()
    @Test @Config(qualifiers = "+tr") fun turkish() = bothNamesAreWhole()
    @Test @Config(qualifiers = "+it") fun italian() = bothNamesAreWhole()
    @Test @Config(qualifiers = "+de") fun german() = bothNamesAreWhole()
    @Test @Config(qualifiers = "+ja") fun japanese() = bothNamesAreWhole()
}
