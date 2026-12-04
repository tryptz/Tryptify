package tf.monochrome.android.ui.components

import androidx.compose.runtime.Composable
import tf.tryptify.desktop.strings.str

// What the search bar says of its buttons to a screen reader. The bar
// (GlassSearchBar.kt, SearchOverlay.kt) is the phone's, shared; the phone's
// file of this name asks its string resources.

@Composable
internal fun closeSearchLabel(): String = str("action_close_search")

@Composable
internal fun clearSearchLabel(): String = str("action_clear")

@Composable
internal fun searchLabel(): String = str("tab_search")
