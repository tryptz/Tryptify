package tf.monochrome.android.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import dev.chrisbanes.haze.HazeState

/**
 * The phone's tab bar: the shared [GlassTabBar] over the phone's [AppTab]s,
 * each drawn from its drawable and named from its string resource. The bar
 * itself is in `shared/`, so the Windows window draws the same glass over
 * its own sections; this is the half that knows Android's resources.
 */
@Composable
internal fun GlassTabBar(
    tabs: List<AppTab>,
    selected: AppTab?,
    onSelect: (AppTab) -> Unit,
    accent: Color,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    showLabels: Boolean = true,
) = GlassTabBar(
    tabs = tabs,
    selected = selected,
    onSelect = onSelect,
    glyph = { painterResource(it.glyph) },
    label = { stringResource(it.label) },
    accent = accent,
    hazeState = hazeState,
    modifier = modifier,
    showLabels = showLabels,
)
