package tf.monochrome.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import tf.monochrome.android.R

// What the search bar says of its buttons to a screen reader. The bar
// (GlassSearchBar.kt, SearchOverlay.kt) is shared with the Windows build,
// which has a file of this name that reads the same strings its own way.

@Composable
internal fun closeSearchLabel(): String = stringResource(R.string.action_close_search)

@Composable
internal fun clearSearchLabel(): String = stringResource(R.string.action_clear)

@Composable
internal fun searchLabel(): String = stringResource(R.string.tab_search)
