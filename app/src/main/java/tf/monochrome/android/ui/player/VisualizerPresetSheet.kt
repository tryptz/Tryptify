package tf.monochrome.android.ui.player

import tf.monochrome.android.ui.theme.quiet
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Cyclone
import androidx.compose.material.icons.filled.Flare
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Waves
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.hazeSource
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.foundation.lazy.rememberLazyListState
import dev.chrisbanes.haze.rememberHazeState
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.ui.components.GlassPanel
import tf.monochrome.android.ui.components.GlassSearchBar
import tf.monochrome.android.ui.components.glassSqueeze
import tf.monochrome.android.ui.components.rememberGlassPress
import tf.monochrome.android.ui.navigation.LocalMiniPlayerGlass
import tf.monochrome.android.ui.theme.MonoDimens
import tf.monochrome.android.visualizer.VisualizerPresetIndex
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import tf.monochrome.android.R

/**
 * Where the browser is looking. A path, not a filter, so Back walks it.
 */
private sealed interface PresetScope {
    /** The list of categories, or of authors, depending on the axis. */
    data object Roots : PresetScope
    data class Category(val facet: VisualizerPresetIndex.Facet) : PresetScope
    data class Sub(
        val category: VisualizerPresetIndex.Facet,
        val facet: VisualizerPresetIndex.Facet,
    ) : PresetScope
    data class Author(val facet: VisualizerPresetIndex.Facet) : PresetScope
    data object Favorites : PresetScope
}

private enum class BrowseAxis(@androidx.annotation.StringRes val label: Int) {
    Category(R.string.browse_by_category),
    Author(R.string.browse_by_author),
}

/**
 * The preset browser, drawn in the player's own window.
 *
 * It was a ModalBottomSheet, which is a separate window, and that is why it
 * could never be glass: the player it wanted to frost was captured into the
 * window underneath, and haze cannot sample another window's layer. Handed to
 * [MainPlayerScreen]'s `overlay` slot it is a sibling of the player's haze
 * source, which is the one place a pane can actually blur this screen. The
 * speed panel goes the same way and for the same reason.
 *
 * ## Nine thousand seven hundred and ninety-five
 *
 * That is how many presets ship, and for a long time the answer to finding one
 * was a search box and a single row of chips holding every folder name in the
 * pack -- all one hundred and ninety-four of them, alphabetically, so "Aurora"
 * sat beside "Automata" with nothing to say that one is a kind of Reaction and
 * the other a kind of Fractal. Everything was reachable and nothing was
 * findable, which is a filing cabinet with no drawers.
 *
 * [VisualizerPresetIndex] reads the structure that was already in the data:
 * eleven categories over a hundred and eighty-three subcategories, and four
 * hundred and seventy-nine authors parsed out of the file names. This walks it.
 * Search still cuts across everything, because when you know the name you do
 * not want to navigate to it.
 */
@Composable
fun BoxScope.VisualizerPresetPanel(
    visible: Boolean,
    presets: List<VisualizerPreset>,
    selectedPresetId: String?,
    favoritePresetIds: Set<String> = emptySet(),
    /** Presets that crash the visualizer: shown, marked, and not selectable. */
    flaggedPresetIds: Set<String> = emptySet(),
    /** The preset, and whether it was tapped in the favourites list, not found by a search. */
    onPresetSelected: (VisualizerPreset, Boolean) -> Unit,
    onToggleFavorite: (String) -> Unit = {},
    /** The header's gear; null hides it, for a browser already inside Settings. */
    onSettingsClick: (() -> Unit)?,
    onDismiss: () -> Unit,
    /**
     * What the sheet frosts. The player's source by default; a screen that
     * hosts the browser elsewhere passes its own, from a source this panel is a
     * sibling of — never one it is drawn inside (see docs/ui-invariants.md).
     */
    hazeState: dev.chrisbanes.haze.HazeState? = LocalPlayerHaze.current,
    title: String = stringResource(R.string.visualizer_presets_title),
    /**
     * A row above everything for "no preset chosen", for a setting where null
     * means something — Settings' default preset, where it means "let the app
     * pick". Selected while [selectedPresetId] is null.
     */
    autoOption: PresetAutoOption? = null,
) {
    var query by remember { mutableStateOf("") }
    var axis by remember { mutableStateOf(BrowseAxis.Category) }
    var scope by remember { mutableStateOf<PresetScope>(PresetScope.Roots) }

    val listState = rememberLazyListState()
    // How far down each level was left, so coming back up lands on the drawer
    // just closed and not at the top of four hundred authors.
    val places = remember { HashMap<PresetScope, Pair<Int, Int>>() }
    fun open(next: PresetScope) {
        places[scope] = listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        places.remove(next)
        scope = next
    }
    fun up() {
        scope = when (val s = scope) {
            is PresetScope.Sub -> PresetScope.Category(s.category)
            else -> PresetScope.Roots
        }
    }

    // Back walks the path before it closes the panel: a listener four hundred
    // authors deep expects it to come up a level, not to throw the whole
    // browser away.
    BackHandler(enabled = visible) {
        when {
            query.isNotBlank() -> query = ""
            scope != PresetScope.Roots -> up()
            else -> onDismiss()
        }
    }

    // The panel stays composed while hidden so it can animate out, so the
    // browser has to be put back deliberately. On the way IN rather than out:
    // resetting on exit repopulates the list under the slide, which reads as
    // the panel changing its mind on the way down.
    LaunchedEffect(visible) {
        if (visible) {
            query = ""
            scope = PresetScope.Roots
            places.clear()
            listState.scrollToItem(0)
        }
    }

    // Indexing nine thousand names is not free, so it is keyed on the library
    // rather than redone whenever a favourite is toggled or a chip is tapped.
    //
    // And it waits for the browser to be opened at least once. This panel is
    // composed unconditionally -- it has to be, so it can animate out -- so an
    // eager build ran the moment the library loaded, which is when the player
    // screen opens. Walking nine thousand seven hundred names through indexOf,
    // substring, a Regex split and three map insertions apiece, then sorting
    // three facet lists, on the composition thread, while the now-playing
    // screen animates in, for a listener who may never touch the preset
    // browser. `everShown` only ever goes true, so the index is built once and
    // is not thrown away when the panel closes.
    var everShown by remember { mutableStateOf(false) }
    LaunchedEffect(visible) { if (visible) everShown = true }
    val index = remember(presets, everShown) {
        VisualizerPresetIndex.build(if (everShown) presets else emptyList())
    }

    val searching = query.isNotBlank()

    // Keyed on the favourites only where they are consulted. Otherwise one
    // heart tap produced a new Set, invalidated this, and re-filtered all nine
    // thousand seven hundred while the listener was standing in a Category, an
    // Author or a search result -- none of which read it.
    val favoritesKey = favoritePresetIds.takeIf { scope is PresetScope.Favorites }
    val visiblePresets = remember(index, scope, query, favoritesKey) {
        when {
            // Search ignores where you are standing. Knowing the name is the
            // one case where navigating to it is a waste of time.
            searching -> index.presets.filter { it.displayName.contains(query, ignoreCase = true) }
            scope is PresetScope.Favorites -> index.presets.filter { it.id in favoritePresetIds }
            scope is PresetScope.Sub -> index.presets.filter {
                it.tags.getOrNull(0)?.id == (scope as PresetScope.Sub).category.id &&
                    it.tags.getOrNull(1)?.id == (scope as PresetScope.Sub).facet.id
            }
            scope is PresetScope.Author -> index.presets.filter {
                (scope as PresetScope.Author).facet.id in index.authorsOf(it)
            }
            else -> emptyList()
        }
    }

    // One list is reused for every level, so each is told where to start:
    // where it was left, else at the preset showing, else its top. Without
    // this a category opened from halfway down landed halfway down itself.
    LaunchedEffect(scope, axis, searching) {
        val left = places[scope]
        val showing = visiblePresets.indexOfFirst { it.id == selectedPresetId }
        when {
            searching -> listState.scrollToItem(0)
            left != null -> listState.scrollToItem(left.first, left.second)
            showing > 0 -> listState.scrollToItem(showing)
            else -> listState.scrollToItem(0)
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier.matchParentSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = stringResource(R.string.action_dismiss),
                    onClick = onDismiss,
                ),
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = Modifier.align(Alignment.BottomCenter),
    ) {
        GlassPanel(
            hazeState = hazeState,
            glass = LocalMiniPlayerGlass.current,
            modifier = Modifier.fillMaxHeight(0.88f),
            avoidNavigationBar = false,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                PresetBrowserHeader(
                    rootTitle = title,
                    index = index,
                    scope = scope,
                    searching = searching,
                    matches = visiblePresets.size,
                    onUp = ::up,
                    onSettingsClick = onSettingsClick?.let { open ->
                        {
                            onDismiss()
                            open()
                        }
                    },
                )

                Box(modifier = Modifier.fillMaxSize()) {
                    var searchBarHeight by remember { mutableStateOf(0.dp) }
                    val density = LocalDensity.current

                    // Scoped to this panel rather than the player's source. The
                    // bar is drawn inside that layer, so handing it over would
                    // have it sampling a picture it is part of -- haze has
                    // nothing valid to give and paints its base colour instead.
                    val haze = rememberHazeState()

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(haze),
                        // The bar's height reaches the list as contentPadding,
                        // not as padding on the list or a Spacer: rows start
                        // below the glass while staying free to travel up
                        // behind it.
                        contentPadding = PaddingValues(
                            start = 16.dp,
                            end = 16.dp,
                            top = searchBarHeight + 8.dp,
                            bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                        ),
                        verticalArrangement = Arrangement.spacedBy(ROW_GAP),
                    ) {
                        if (!searching && scope == PresetScope.Roots) {
                            if (autoOption != null) {
                                item(key = "auto") {
                                    PresetAutoRow(
                                        option = autoOption,
                                        selected = selectedPresetId == null,
                                        onClick = {
                                            autoOption.onSelect()
                                            onDismiss()
                                        },
                                    )
                                }
                            }
                            val current = selectedPresetId?.let { id -> index.presets.firstOrNull { it.id == id } }
                            if (current != null) {
                                item(key = "current") {
                                    CurrentPresetCard(
                                        title = index.titleOf(current),
                                        where = subtitleFor(index, current, PresetScope.Roots),
                                        // Straight to its drawer, so its
                                        // neighbours are one glance away.
                                        onClick = {
                                            val category = current.tags.getOrNull(0)
                                                ?.let { tag -> index.categories.firstOrNull { it.id == tag.id } }
                                            val sub = current.tags.getOrNull(1)?.let { tag ->
                                                category?.let { c -> index.subcategoriesOf(c.id).firstOrNull { it.id == tag.id } }
                                            }
                                            val group = when {
                                                category != null && sub != null -> PresetScope.Sub(category, sub)
                                                category != null -> PresetScope.Category(category)
                                                else -> null
                                            }
                                            if (group != null) open(group)
                                        },
                                    )
                                }
                            }
                            item {
                                FacetRow(
                                    label = stringResource(R.string.favourites),
                                    count = favoritePresetIds.size,
                                    icon = Icons.Default.Favorite,
                                    onClick = { open(PresetScope.Favorites) },
                                    modifier = Modifier.padding(bottom = GROUP_GAP),
                                )
                            }
                            val roots = when (axis) {
                                BrowseAxis.Category -> index.categories
                                BrowseAxis.Author -> index.authors
                            }
                            itemsIndexed(roots, key = { _, it -> "${axis.name}_${it.id}" }) { i, facet ->
                                FacetRow(
                                    label = facet.label,
                                    count = facet.count,
                                    icon = if (axis == BrowseAxis.Category) categoryIcon(facet.label) else null,
                                    shape = groupedShape(i, roots.size),
                                    onClick = {
                                        open(
                                            when (axis) {
                                                BrowseAxis.Category -> PresetScope.Category(facet)
                                                BrowseAxis.Author -> PresetScope.Author(facet)
                                            },
                                        )
                                    },
                                )
                            }
                        } else if (!searching && scope is PresetScope.Category) {
                            val category = (scope as PresetScope.Category).facet
                            val groups = index.subcategoriesOf(category.id)
                            itemsIndexed(groups, key = { _, it -> "sub_${it.id}" }) { i, facet ->
                                FacetRow(
                                    label = facet.label,
                                    count = facet.count,
                                    shape = groupedShape(i, groups.size),
                                    onClick = { open(PresetScope.Sub(category, facet)) },
                                )
                            }
                        } else {
                            if (visiblePresets.isEmpty()) {
                                item(key = "empty") {
                                    EmptyPresetList(
                                        when {
                                            searching -> stringResource(R.string.presets_no_match, query.trim(), index.presets.size)
                                            scope is PresetScope.Favorites ->
                                                stringResource(R.string.favourites_empty)
                                            else -> stringResource(R.string.nothing_here)
                                        },
                                    )
                                }
                            }
                            itemsIndexed(visiblePresets, key = { _, it -> it.id }) { i, preset ->
                                val flagged = preset.id in flaggedPresetIds
                                VisualizerPresetRow(
                                    preset = preset,
                                    title = index.titleOf(preset),
                                    subtitle = if (flagged) {
                                        stringResource(R.string.preset_flagged_crashes)
                                    } else {
                                        subtitleFor(index, preset, scope)
                                    },
                                    selected = preset.id == selectedPresetId,
                                    isFavorite = preset.id in favoritePresetIds,
                                    flagged = flagged,
                                    shape = groupedShape(i, visiblePresets.size),
                                    onClick = {
                                        // Not loaded, and the sheet stays open:
                                        // closing it would read as "it worked".
                                        if (!flagged) {
                                            onPresetSelected(preset, !searching && scope is PresetScope.Favorites)
                                            onDismiss()
                                        }
                                    },
                                    onToggleFavorite = { onToggleFavorite(preset.id) },
                                )
                            }
                        }
                    }

                    GlassSearchBar(
                        query = query,
                        onQueryChange = { query = it },
                        placeholder = pluralStringResource(R.plurals.presets_search_hint, index.presets.size, index.presets.size),
                        hazeState = haze,
                        // Permanent chrome of this panel, so the trailing
                        // button has nothing to dismiss once the field is
                        // empty.
                        onClose = null,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            // With the pane's own inset, the rows' 16 dp.
                            .padding(horizontal = 4.dp)
                            // Measured on the bar itself. Measuring a wrapper
                            // that animates its height reports a value climbing
                            // from zero and the inset spends the animation
                            // chasing it.
                            .onSizeChanged { size ->
                                searchBarHeight = with(density) { size.height.toDp() }
                            },
                    ) {
                        // The axis switch lives in the bar's own pane, so the
                        // browser and the field are one sheet of glass. Only at
                        // the roots: once you are inside Reaction, offering to
                        // reinterpret that as an author is meaningless.
                        if (!searching && scope == PresetScope.Roots) {
                            SingleChoiceSegmentedButtonRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 10.dp),
                            ) {
                                BrowseAxis.entries.forEachIndexed { i, option ->
                                    SegmentedButton(
                                        selected = axis == option,
                                        onClick = { axis = option },
                                        shape = SegmentedButtonDefaults.itemShape(
                                            index = i,
                                            count = BrowseAxis.entries.size,
                                        ),
                                        colors = SegmentedButtonDefaults.colors(
                                            activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                        ),
                                        label = { Text(stringResource(option.label), maxLines = 1) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** A "no particular preset" choice, for a setting where that means something. */
class PresetAutoOption(
    val label: String,
    val description: String,
    val onSelect: () -> Unit,
)

@Composable
private fun PresetAutoRow(option: PresetAutoOption, selected: Boolean, onClick: () -> Unit) {
    PresetCard(selected = selected, onClick = onClick) {
        Icon(
            Icons.Default.AutoAwesome,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else LocalContentColor.current.copy(alpha = 0.7f),
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(option.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                option.description,
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current.quiet(0.7f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (selected) Icon(Icons.Default.Check, contentDescription = stringResource(R.string.state_selected), tint = MaterialTheme.colorScheme.primary)
    }
}

/**
 * The preset that is chosen now, at the top of the roots, so the answer to
 * "what is it set to?" is not nine thousand rows away. A tap opens its drawer.
 */
@Composable
private fun CurrentPresetCard(title: String, where: String, onClick: () -> Unit) {
    PresetCard(selected = true, onClick = onClick) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                stringResource(R.string.current),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                where,
                style = MaterialTheme.typography.bodySmall,
                color = LocalContentColor.current.quiet(0.7f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = stringResource(R.string.show_its_group),
            tint = LocalContentColor.current.copy(alpha = 0.7f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** The rows' shared card: the same shape, fill and rim as a preset row. */
@Composable
private fun PresetCard(
    selected: Boolean,
    onClick: () -> Unit,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    PresetSurface(
        selected = selected,
        shape = RoundedCornerShape(OUTER_CORNER),
        onClick = onClick,
        modifier = Modifier.padding(bottom = GROUP_GAP),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
private fun EmptyPresetList(message: String) {
    Text(
        message,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 24.dp),
    )
}

/** Where the preset sits, which is what the row's second line is for. */
@Composable
private fun subtitleFor(
    index: VisualizerPresetIndex,
    preset: VisualizerPreset,
    scope: PresetScope,
): String {
    // Under an author, saying the author again on every row wastes the line.
    val credits = if (scope is PresetScope.Author) emptyList() else index.authorsOf(preset)
    val place = preset.tags.joinToString(" · ") { it.label }
    val author = credits.firstOrNull()?.let(index::authorLabel)
    return listOfNotNull(author, place.takeIf { it.isNotBlank() }).joinToString(" · ")
        .ifBlank { stringResource(R.string.uncategorised) }
}

/**
 * The title bar, which doubles as the way back up.
 *
 * It reads as a breadcrumb rather than a static heading because the browser is
 * now several levels deep, and a listener inside `Reaction / Aurora` needs to
 * see where they are without leaving to find out.
 */
@Composable
private fun PresetBrowserHeader(
    rootTitle: String,
    index: VisualizerPresetIndex,
    scope: PresetScope,
    searching: Boolean,
    matches: Int,
    onUp: () -> Unit,
    onSettingsClick: (() -> Unit)?,
) {
    val atRoot = scope == PresetScope.Roots && !searching
    val title = when {
        searching -> stringResource(R.string.tab_search)
        scope is PresetScope.Favorites -> stringResource(R.string.favourites)
        scope is PresetScope.Author -> scope.facet.label
        scope is PresetScope.Sub -> scope.facet.label
        scope is PresetScope.Category -> scope.facet.label
        else -> rootTitle
    }
    val detail = when {
        searching -> stringResource(R.string.matches_of_total, matches, index.presets.size)
        scope is PresetScope.Roots ->
            listOf(
                pluralStringResource(R.plurals.presets_count, index.presets.size, index.presets.size),
                pluralStringResource(R.plurals.authors_count, index.authors.size, index.authors.size),
            ).joinToString(" · ")
        scope is PresetScope.Category -> stringResource(
            R.string.presets_in_groups,
            pluralStringResource(R.plurals.presets_count, scope.facet.count, scope.facet.count),
            pluralStringResource(R.plurals.groups_count, index.subcategoriesOf(scope.facet.id).size, index.subcategoriesOf(scope.facet.id).size),
        )
        scope is PresetScope.Sub -> "${scope.category.label} · " + pluralStringResource(R.plurals.presets_count, matches, matches)
        else -> pluralStringResource(R.plurals.presets_count, matches, matches)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!atRoot) {
            IconButton(onClick = onUp, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
        }
        if (onSettingsClick != null) {
            IconButton(onClick = onSettingsClick) {
                Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
            }
        }
    }
}

/**
 * One drawer of the cabinet: a name, how much is behind it, and an arrow.
 *
 * The count is the point. "Reaction" alone says nothing about whether it is
 * worth opening; "Reaction 1,791" says it is most of the pack, and "Supernova
 * 380" says it is a corner of it.
 */
@Composable
private fun FacetRow(
    label: String,
    count: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** In a tile ahead of the name; null for none. */
    icon: ImageVector? = null,
    shape: Shape = RoundedCornerShape(OUTER_CORNER),
) {
    PresetSurface(selected = false, shape = shape, onClick = onClick, modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.18f), RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                }
            }
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "%,d".format(count),
                style = MaterialTheme.typography.labelLarge,
                color = LocalContentColor.current.quiet(0.7f),
            )
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = LocalContentColor.current.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

private val OUTER_CORNER = 20.dp
private val INNER_CORNER = 6.dp
/** Between the rows of a group, and what a group adds to it before the next. */
private val ROW_GAP = 3.dp
private val GROUP_GAP = 9.dp

/** Row [i] of [size]: a group is one rounded block, cut into rows. */
private fun groupedShape(i: Int, size: Int): Shape {
    val top = if (i == 0) OUTER_CORNER else INNER_CORNER
    val bottom = if (i == size - 1) OUTER_CORNER else INNER_CORNER
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/** The pack's eleven top folders. One added later gets the general mark. */
private fun categoryIcon(label: String): ImageVector = when (label.lowercase().trim('!', ' ')) {
    "reaction" -> Icons.Default.Bolt
    "fractal" -> Icons.Default.Hub
    "dancer" -> Icons.Default.MusicNote
    "waveform" -> Icons.Default.GraphicEq
    "drawing" -> Icons.Default.Brush
    "geometric" -> Icons.Default.Category
    "sparkle" -> Icons.Default.AutoAwesome
    "particles" -> Icons.Default.Grain
    "supernova" -> Icons.Default.Flare
    "hypnotic" -> Icons.Default.Cyclone
    "transition" -> Icons.Default.Shuffle
    else -> Icons.Default.Waves
}

/**
 * What every row here stands on: the sheet's own glass, shaded away from its
 * ink, so a row takes the colour of the player and its text is always clearer
 * than on the bare pane. The theme's container fill was a slab of another
 * colour on it. Never no fill at all: the visualizer moves behind this.
 */
@Composable
private fun PresetSurface(
    selected: Boolean,
    shape: Shape,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val ink = LocalContentColor.current
    val shade = if (ink.luminance() > 0.5f) Color.Black else Color.White
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .glassSqueeze(press = rememberGlassPress(), onClick = onClick),
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else shade.copy(alpha = 0.4f),
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else ink,
        border = if (selected) {
            BorderStroke(MonoDimens.glassBorderWidth, MaterialTheme.colorScheme.primary.copy(alpha = 0.7f))
        } else {
            null
        },
        content = content,
    )
}

@Composable
private fun VisualizerPresetRow(
    preset: VisualizerPreset,
    title: String,
    subtitle: String,
    selected: Boolean,
    isFavorite: Boolean,
    flagged: Boolean,
    shape: Shape,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    PresetSurface(
        selected = selected,
        shape = shape,
        onClick = onClick,
        modifier = Modifier.alpha(if (flagged) FLAGGED_ROW_ALPHA else 1f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 60.dp)
                .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (flagged) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = stringResource(R.string.preset_flagged_cd),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    // Derived from the row's own content colour rather than
                    // pinned to onSurfaceVariant, which is a foreground for the
                    // surface roles and lands on primaryContainer when the row
                    // is selected -- the one row where the subtitle would be
                    // hardest to read.
                    color = LocalContentColor.current.quiet(0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                    contentDescription = if (isFavorite) stringResource(R.string.favourite_remove) else stringResource(R.string.favourite_add),
                    tint = if (isFavorite) MaterialTheme.colorScheme.primary else LocalContentColor.current.copy(alpha = 0.6f)
                )
            }
            if (selected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/** Dimmed rather than hidden: a preset that silently vanished would look like a bug in the browser. */
private const val FLAGGED_ROW_ALPHA = 0.55f
