package tf.tryptify.desktop.pages

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import tf.monochrome.android.ui.components.SearchOverlay
import tf.tryptify.desktop.shell.LocalPageInsets
import tf.tryptify.desktop.shell.ScrollPage
import tf.tryptify.desktop.shell.Section
import tf.tryptify.desktop.shell.ShellLayout
import tf.tryptify.desktop.shell.ShellState
import tf.tryptify.desktop.shell.appIcon
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.str

/**
 * The page of the section the shell is on. [beside] is the room the
 * navigation and the side panel take to the left and right: a page keeps
 * clear of it, except the one that is the whole window's ([NowPlayingPage]).
 */
@Composable
fun PageHost(state: ShellState, layout: ShellLayout, modifier: Modifier = Modifier, beside: PaddingValues = PaddingValues()) {
    val frame = LocalPageInsets.current
    val direction = LocalLayoutDirection.current
    // A short fade, not a slide: the sections are not left and right of each
    // other on a desktop as the phone's pager has them.
    Crossfade(targetState = state.nav.current, animationSpec = tween(140), modifier = modifier) { section ->
        if (section == Section.NowPlaying) {
            NowPlayingPage(
                state,
                layout,
                PaddingValues(
                    start = beside.calculateStartPadding(direction),
                    end = beside.calculateEndPadding(direction),
                    top = frame.calculateTopPadding(),
                    bottom = frame.calculateBottomPadding(),
                ),
            )
        } else {
            Box(Modifier.fillMaxSize().padding(beside)) {
                when (section) {
                    Section.Settings -> SettingsPage(state, layout)
                    Section.Search -> SearchPage(state, layout)
                    Section.Library -> LibraryPage(state, layout)
                    else -> NotPortedPage(section, layout)
                }
            }
        }
    }
}

/**
 * A section whose screens have not been brought over. It says so, in the
 * listener's language, instead of showing an empty copy of the phone's.
 */
@Composable
fun NotPortedPage(section: Section, layout: ShellLayout) {
    ScrollPage(layout) {
        Spacer(Modifier.height(8.dp))
        NotPortedCard(section)
    }
}

@Composable
internal fun NotPortedCard(section: Section) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(scheme.surface, RoundedCornerShape(16.dp))
            .padding(24.dp)
            .testTag("not-ported"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (section.icon.isEmpty()) Icons.Rounded.Settings else appIcon(section.icon),
            contentDescription = null,
            tint = scheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.width(20.dp))
        Column {
            Text(str(K.NOT_PORTED_TITLE), style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
            Spacer(Modifier.height(4.dp))
            Text(str(K.NOT_PORTED_BODY), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
        }
    }
}

/**
 * Search: the phone's own bar, a pane of glass pinned under the header with
 * the page running beneath it, and it takes the keyboard (Ctrl+F from
 * anywhere). What it searches is not on Windows yet.
 */
@Composable
fun SearchPage(state: ShellState, layout: ShellLayout) {
    val field = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf("") }
    DisposableEffect(field) {
        state.searchField = field
        onDispose { if (state.searchField === field) state.searchField = null }
    }
    LaunchedEffect(state.searchFocusPending) {
        if (state.searchFocusPending) {
            state.searchFocusPending = false
            runCatching { field.requestFocus() }
        }
    }
    val frame = LocalPageInsets.current
    SearchOverlay(
        open = true,
        query = query,
        onQueryChange = { query = it },
        placeholder = str(K.SEARCH),
        // Part of the page, with nowhere to go: its button only clears.
        onClose = null,
        // The caret comes when it is asked for (Ctrl+F, the slash, a click),
        // not with the page: arriving by the sidebar is not a wish to type,
        // and Space would stop being play and pause.
        autoFocus = false,
        onSubmit = { focus.clearFocus() },
        modifier = Modifier.padding(top = frame.calculateTopPadding()),
        // The pane is the width of the column under it: the overlay and the
        // panel hold it 16 dp inside these bounds.
        barModifier = Modifier
            .padding(horizontal = (layout.pagePaddingDp - BAR_MARGIN_DP).coerceAtLeast(0).dp)
            .widthIn(max = (layout.readingWidthDp + 2 * BAR_MARGIN_DP).dp),
        fieldModifier = Modifier.focusRequester(field).testTag("search-field"),
    ) { underBar ->
        // The page starts under the bar and scrolls up behind it; the frame's
        // header is above the bar, so the bar's height is the whole top inset.
        CompositionLocalProvider(
            LocalPageInsets provides PaddingValues(top = underBar, bottom = frame.calculateBottomPadding()),
        ) {
            ScrollPage(layout) {
                NotPortedCard(Section.Search)
            }
        }
    }
}

/** What `SearchOverlay` (4 dp) and `GlassPanel` (12 dp) keep between a bar's bounds and its glass. */
private const val BAR_MARGIN_DP = 16
