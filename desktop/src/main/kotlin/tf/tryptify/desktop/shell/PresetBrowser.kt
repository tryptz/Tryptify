package tf.tryptify.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.visualizer.VisualizerPresetIndex
import tf.monochrome.android.visualizer.VisualizerPresetIndex.Facet
import tf.tryptify.desktop.pages.Choice
import tf.tryptify.desktop.pages.SettingsCategory
import tf.tryptify.desktop.strings.K
import tf.tryptify.desktop.strings.LocalStrings
import tf.tryptify.desktop.strings.str
import tf.tryptify.desktop.visualizer.MilkDropEngine

/** Where the preset browser stands: what is typed into its search, and which drawer of the library is open. */
class PresetBrowserState {
    enum class Axis { Category, Author }

    /** A place in the library, as the phone's browser has them. */
    sealed interface Scope {
        data object Roots : Scope
        data class Category(val facet: Facet) : Scope
        data class Sub(val category: Facet, val facet: Facet) : Scope
        data class Author(val facet: Facet) : Scope
        data object Favorites : Scope
    }

    /** Opened from the settings, to choose the preset MilkDrop opens on, rather than from the song's page for the one drawn now. */
    var choosingDefault: Boolean by mutableStateOf(false)

    var query: String by mutableStateOf("")
    var axis: Axis by mutableStateOf(Axis.Category)
    var scope: Scope by mutableStateOf(Scope.Roots)

    val searching: Boolean get() = query.isNotBlank()

    /** Opened afresh: the top of the library, nothing typed. */
    fun reset() {
        query = ""
        axis = Axis.Category
        scope = Scope.Roots
    }

    /**
     * One step back, the phone's back key's order: the search is cleared,
     * then a group goes to its category, then anything goes to the top.
     * False at the top with nothing typed: there is nothing left to leave
     * but the browser.
     */
    fun back(): Boolean {
        val at = scope
        when {
            searching -> query = ""
            at is Scope.Sub -> scope = Scope.Category(at.category)
            at != Scope.Roots -> scope = Scope.Roots
            else -> return false
        }
        return true
    }
}

/** The names of the strings the browser uses, all the phone's own. `PresetBrowserTest` holds them to the phone's sheet. */
internal object PresetBrowserStrings {
    const val TITLE = "visualizer_presets_title"
    const val SEARCH = "tab_search"
    const val FAVOURITES = "favourites"
    const val BACK = "action_back"
    const val SETTINGS = "settings"
    const val CLOSE = K.CLOSE
    const val MATCHES = "matches_of_total"
    const val IN_GROUPS = "presets_in_groups"
    const val BY_CATEGORY = "browse_by_category"
    const val BY_AUTHOR = "browse_by_author"
    const val CURRENT = "current"
    const val SHOW_GROUP = "show_its_group"
    const val FLAGGED = "preset_flagged_cd"
    const val FLAGGED_NOTE = "preset_flagged_crashes"
    const val UNCATEGORISED = "uncategorised"
    const val FAVOURITE_ADD = "favourite_add"
    const val FAVOURITE_REMOVE = "favourite_remove"
    const val SELECTED = "state_selected"
    const val NO_MATCH = "presets_no_match"
    const val NO_FAVOURITES = "favourites_empty"
    const val NOTHING = "nothing_here"

    // The settings' use of the browser (the phone's `LyricsFxStudioScreen`): which preset to open on.
    const val DEFAULT_TITLE = "fx_default_preset"
    const val AUTO = "fx_auto_select"
    const val AUTO_NOTE = "fx_let_the_visualizer_pick_a_bundled_preset_when_it"

    // Counted.
    const val PRESETS = "presets_count"
    const val CATEGORIES = "categories_count"
    const val AUTHORS = "authors_count"
    const val FAVOURITES_COUNT = "favourites_count"
    const val GROUPS = "groups_count"
    const val SEARCH_HINT = "presets_search_hint"

    val stringKeys: List<String> = listOf(
        TITLE, SEARCH, FAVOURITES, BACK, SETTINGS, CLOSE, MATCHES, IN_GROUPS, BY_CATEGORY, BY_AUTHOR, CURRENT, SHOW_GROUP, FLAGGED,
        FLAGGED_NOTE, UNCATEGORISED, FAVOURITE_ADD, FAVOURITE_REMOVE, SELECTED, NO_MATCH, NO_FAVOURITES, NOTHING,
        DEFAULT_TITLE, AUTO, AUTO_NOTE, K.MILKDROP_PREPARING,
    )
    val pluralKeys: List<String> = listOf(PRESETS, CATEGORIES, AUTHORS, FAVOURITES_COUNT, GROUPS, SEARCH_HINT)

    /**
     * The phone's sheet's strings that are not here: its scrim's "Dismiss"
     * (the panel has a close button, and is beside the page), and the label
     * of its segmented control's checked state, which Material writes.
     */
    val LEFT_OUT: Set<String> = setOf("action_dismiss")
}

/**
 * MilkDrop's presets, to pick from: the phone's browser
 * (`VisualizerPresetSheet.kt`) in the panel beside the page. The same
 * library by the same index ([VisualizerPresetIndex]): categories and their
 * groups, authors, favourites, and a search across every name.
 *
 * Beside the page a pick leaves the browser open, for the next one: the
 * preset is drawn right there to judge. Where the panel covers the page
 * ([closeOnPick]) a pick closes it, as on the phone.
 */
@Composable
internal fun PresetBrowser(state: ShellState, engine: MilkDropEngine, closeOnPick: Boolean) {
    val browser = state.presetBrowser
    val catalog = engine.catalog
    val index = remember(catalog) { VisualizerPresetIndex.build(catalog) }
    val flaggedPlaces = engine.flagged?.all().orEmpty()
    val flagged = remember(catalog, flaggedPlaces) {
        if (flaggedPlaces.isEmpty()) emptySet() else catalog.filter { it.filePath.removePrefix(MilkDropEngine.PRESET_DIR_PREFIX) in flaggedPlaces }.map { it.id }.toSet()
    }
    val forDefault = browser.choosingDefault
    PresetBrowserPanel(
        browser = browser,
        index = index,
        selectedId = if (forDefault) state.defaultPreset?.first else engine.preset?.id,
        favorites = state.favoritePresets,
        flagged = flagged,
        title = str(if (forDefault) PresetBrowserStrings.DEFAULT_TITLE else PresetBrowserStrings.TITLE),
        // "None in particular" means something only for the preset to open on.
        onAuto = if (forDefault) ({ state.chooseDefaultPreset(null) }) else null,
        // Read on a thread of its own the first time (the presets are unpacked for it): say so meanwhile.
        preparing = catalog.isEmpty() && forDefault,
        onPick = { preset ->
            if (forDefault) state.chooseDefaultPreset(preset) else engine.select(preset)
            if (closeOnPick) state.panelOpen = false
        },
        onToggleFavorite = state::toggleFavoritePreset,
        onSettings = {
            state.panelOpen = false
            state.settingsCategory = SettingsCategory.Visuals
            state.visualsTab = 4
            state.nav.go(Section.Settings)
        },
        onClose = { state.panelOpen = false },
    )
}

/** The browser itself, over any library: what [PresetBrowser] shows and what its test drives. */
@Composable
internal fun PresetBrowserPanel(
    browser: PresetBrowserState,
    index: VisualizerPresetIndex,
    selectedId: String?,
    favorites: Set<String>,
    flagged: Set<String>,
    onPick: (VisualizerPreset) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onSettings: () -> Unit,
    onClose: () -> Unit,
    title: String = str(PresetBrowserStrings.TITLE),
    /** Given, the library's top has a "none in particular" row, chosen while nothing is selected. */
    onAuto: (() -> Unit)? = null,
    preparing: Boolean = false,
) {
    val scheme = MaterialTheme.colorScheme
    val strings = LocalStrings.current
    val scope = browser.scope
    val searching = browser.searching
    val total = index.presets.size

    // The presets of where the browser stands; a search looks at every name, wherever that is.
    val matches: List<VisualizerPreset> = remember(index, scope, browser.query, favorites) {
        val query = browser.query.trim()
        when {
            query.isNotEmpty() -> index.presets.filter { it.displayName.contains(query, ignoreCase = true) }
            scope is PresetBrowserState.Scope.Sub ->
                index.presets.filter { it.tags.getOrNull(0)?.id == scope.category.id && it.tags.getOrNull(1)?.id == scope.facet.id }
            scope is PresetBrowserState.Scope.Author -> index.presets.filter { scope.facet.id in index.authorsOf(it) }
            scope == PresetBrowserState.Scope.Favorites -> index.presets.filter { it.id in favorites }
            else -> emptyList()
        }
    }
    val listsPresets = searching || scope is PresetBrowserState.Scope.Sub || scope is PresetBrowserState.Scope.Author || scope == PresetBrowserState.Scope.Favorites

    val list = rememberLazyListState()
    // A new place starts at its top.
    LaunchedEffect(scope, browser.axis, searching) { list.scrollToItem(0) }

    Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp).testTag("preset-browser")) {
        // Where this is, and the way back.
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            if (scope != PresetBrowserState.Scope.Roots || searching) {
                BarButton(Icons.AutoMirrored.Rounded.ArrowBack, str(PresetBrowserStrings.BACK), tag = "presets-back") { browser.back() }
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        searching -> str(PresetBrowserStrings.SEARCH)
                        scope == PresetBrowserState.Scope.Favorites -> str(PresetBrowserStrings.FAVOURITES)
                        scope is PresetBrowserState.Scope.Author -> scope.facet.label
                        scope is PresetBrowserState.Scope.Sub -> scope.facet.label
                        scope is PresetBrowserState.Scope.Category -> scope.facet.label
                        else -> title
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("presets-title"),
                )
                Text(
                    when {
                        searching -> strings.format(PresetBrowserStrings.MATCHES, matches.size, total)
                        scope is PresetBrowserState.Scope.Category -> strings.format(
                            PresetBrowserStrings.IN_GROUPS,
                            strings.plural(PresetBrowserStrings.PRESETS, scope.facet.count),
                            strings.plural(PresetBrowserStrings.GROUPS, index.subcategoriesOf(scope.facet.id).size),
                        )
                        scope is PresetBrowserState.Scope.Sub -> scope.category.label + " · " + strings.plural(PresetBrowserStrings.PRESETS, matches.size)
                        scope is PresetBrowserState.Scope.Author || scope == PresetBrowserState.Scope.Favorites ->
                            strings.plural(PresetBrowserStrings.PRESETS, matches.size)
                        else -> listOf(
                            strings.plural(PresetBrowserStrings.PRESETS, total),
                            strings.plural(PresetBrowserStrings.CATEGORIES, index.categories.size),
                            strings.plural(PresetBrowserStrings.AUTHORS, index.authors.size),
                            strings.plural(PresetBrowserStrings.FAVOURITES_COUNT, favorites.size),
                        ).joinToString(" · ")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("presets-detail"),
                )
            }
            BarButton(Icons.Rounded.Settings, str(PresetBrowserStrings.SETTINGS), tag = "presets-settings", onClick = onSettings)
            BarButton(Icons.Rounded.Close, str(PresetBrowserStrings.CLOSE), Command.Escape, tag = "panel-close", onClick = onClose)
        }
        Spacer(Modifier.height(8.dp))

        OutlinedTextField(
            value = browser.query,
            onValueChange = { browser.query = it },
            singleLine = true,
            placeholder = { Text(strings.plural(PresetBrowserStrings.SEARCH_HINT, total), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = scheme.surface.copy(alpha = 0.6f),
                unfocusedContainerColor = scheme.surface.copy(alpha = 0.6f),
                unfocusedBorderColor = scheme.outline,
            ),
            modifier = Modifier.fillMaxWidth().padding(end = 8.dp).testTag("presets-search"),
        )

        // Which way the library is laid out, at its top.
        if (scope == PresetBrowserState.Scope.Roots && !searching) {
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(str(PresetBrowserStrings.BY_CATEGORY), browser.axis == PresetBrowserState.Axis.Category, "presets-axis-category") {
                    browser.axis = PresetBrowserState.Axis.Category
                }
                Choice(str(PresetBrowserStrings.BY_AUTHOR), browser.axis == PresetBrowserState.Axis.Author, "presets-axis-author") {
                    browser.axis = PresetBrowserState.Axis.Author
                }
            }
        }
        Spacer(Modifier.height(10.dp))

        LazyColumn(
            state = list,
            contentPadding = PaddingValues(end = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxSize().testTag("presets-list"),
        ) {
            when {
                listsPresets -> {
                    if (matches.isEmpty()) {
                        item("empty") {
                            Text(
                                when {
                                    searching -> strings.format(PresetBrowserStrings.NO_MATCH, browser.query.trim(), total)
                                    scope == PresetBrowserState.Scope.Favorites -> str(PresetBrowserStrings.NO_FAVOURITES)
                                    else -> str(PresetBrowserStrings.NOTHING)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 16.dp).testTag("presets-empty"),
                            )
                        }
                    }
                    items(matches, key = { it.id }) { preset ->
                        val isFlagged = preset.id in flagged
                        PresetRow(
                            preset = preset,
                            title = index.titleOf(preset),
                            subtitle = if (isFlagged) str(PresetBrowserStrings.FLAGGED_NOTE) else subtitleOf(index, preset, inAuthor = !searching && scope is PresetBrowserState.Scope.Author),
                            selected = preset.id == selectedId,
                            favorite = preset.id in favorites,
                            flagged = isFlagged,
                            // A preset that crashes this PC is shown, and never loaded.
                            onPick = { if (!isFlagged) onPick(preset) },
                            onToggleFavorite = { onToggleFavorite(preset.id) },
                        )
                    }
                }
                scope is PresetBrowserState.Scope.Category -> {
                    val groups = index.subcategoriesOf(scope.facet.id)
                    if (groups.isEmpty()) item("empty") { Text(str(PresetBrowserStrings.NOTHING), color = scheme.onSurfaceVariant, modifier = Modifier.testTag("presets-empty")) }
                    items(groups, key = { it.id }) { group ->
                        FacetRow(group.label, group.count, "preset-facet-${group.id}") { browser.scope = PresetBrowserState.Scope.Sub(scope.facet, group) }
                    }
                }
                else -> {
                    if (preparing) {
                        item("preparing") {
                            Text(
                                str(K.MILKDROP_PREPARING),
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 8.dp).testTag("presets-preparing"),
                            )
                        }
                    }
                    if (onAuto != null) {
                        item("auto") { AutoRow(selected = selectedId == null, onClick = onAuto) }
                    }
                    // What is on screen now, first: the answer to "what is it set to?" is not nine thousand rows away.
                    val current = index.presets.firstOrNull { it.id == selectedId }
                    if (current != null) {
                        item("current") {
                            CurrentRow(index.titleOf(current), subtitleOf(index, current, inAuthor = false)) {
                                val category = index.categories.firstOrNull { it.id == current.tags.getOrNull(0)?.id } ?: return@CurrentRow
                                val group = index.subcategoriesOf(category.id).firstOrNull { it.id == current.tags.getOrNull(1)?.id }
                                browser.scope = if (group != null) PresetBrowserState.Scope.Sub(category, group) else PresetBrowserState.Scope.Category(category)
                            }
                        }
                    }
                    item("favourites") {
                        FacetRow(str(PresetBrowserStrings.FAVOURITES), favorites.size, "preset-facet-favourites") { browser.scope = PresetBrowserState.Scope.Favorites }
                    }
                    val facets = if (browser.axis == PresetBrowserState.Axis.Category) index.categories else index.authors
                    items(facets, key = { browser.axis.name + it.id }) { facet ->
                        FacetRow(facet.label, facet.count, "preset-facet-${facet.id}") {
                            browser.scope =
                                if (browser.axis == PresetBrowserState.Axis.Category) PresetBrowserState.Scope.Category(facet) else PresetBrowserState.Scope.Author(facet)
                        }
                    }
                }
            }
        }
    }
}

/** The first author, then the folders: what a preset is, under its title. */
@Composable
private fun subtitleOf(index: VisualizerPresetIndex, preset: VisualizerPreset, inAuthor: Boolean): String {
    val author = if (inAuthor) null else index.authorsOf(preset).firstOrNull()?.let(index::authorLabel)
    val parts = listOfNotNull(author) + preset.tags.map { it.label }
    return if (parts.isEmpty()) str(PresetBrowserStrings.UNCATEGORISED) else parts.joinToString(" · ")
}

private val RowShape = RoundedCornerShape(14.dp)

@Composable
private fun FacetRow(label: String, count: Int, tag: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    ActionSurface(
        onActivate = onClick,
        shape = RowShape,
        modifier = Modifier.fillMaxWidth().height(48.dp).background(scheme.onSurface.copy(alpha = 0.06f), RowShape).testTag(tag),
    ) {
        Row(Modifier.align(Alignment.CenterStart).padding(start = 14.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(count.toString(), style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

/** "No particular preset": MilkDrop picks one of the pack when it starts. */
@Composable
private fun AutoRow(selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    ActionSurface(
        onActivate = onClick,
        shape = RowShape,
        role = Role.RadioButton,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .background(if (selected) scheme.primary.copy(alpha = 0.18f) else scheme.onSurface.copy(alpha = 0.06f), RowShape)
            .then(if (selected) Modifier.border(1.dp, scheme.primary.copy(alpha = 0.6f), RowShape) else Modifier)
            .semantics { this.selected = selected }
            .testTag("preset-auto"),
    ) {
        Row(Modifier.align(Alignment.CenterStart).padding(start = 14.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = if (selected) scheme.primary else scheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(str(PresetBrowserStrings.AUTO), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(str(PresetBrowserStrings.AUTO_NOTE), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (selected) Icon(Icons.Rounded.Check, contentDescription = str(PresetBrowserStrings.SELECTED), tint = scheme.primary, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun CurrentRow(title: String, subtitle: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    ActionSurface(
        onActivate = onClick,
        shape = RowShape,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .background(scheme.primary.copy(alpha = 0.18f), RowShape).border(1.dp, scheme.primary.copy(alpha = 0.6f), RowShape)
            .testTag("preset-current"),
    ) {
        Row(Modifier.align(Alignment.CenterStart).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(str(PresetBrowserStrings.CURRENT), style = MaterialTheme.typography.labelMedium, color = scheme.primary)
                Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("preset-current-title"))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = str(PresetBrowserStrings.SHOW_GROUP), tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun PresetRow(
    preset: VisualizerPreset,
    title: String,
    subtitle: String,
    selected: Boolean,
    favorite: Boolean,
    flagged: Boolean,
    onPick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().alpha(if (flagged) 0.55f else 1f)) {
        ActionSurface(
            onActivate = onPick,
            shape = RowShape,
            role = Role.RadioButton,
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                .background(if (selected) scheme.primary.copy(alpha = 0.18f) else scheme.onSurface.copy(alpha = 0.06f), RowShape)
                .then(if (selected) Modifier.border(1.dp, scheme.primary.copy(alpha = 0.6f), RowShape) else Modifier)
                .semantics { this.selected = selected }
                .testTag("preset-row-${preset.id}"),
        ) {
            // Room on the right for the heart, which is a button of its own and not part of the row's press.
            Row(Modifier.align(Alignment.CenterStart).padding(start = 14.dp, end = 52.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (flagged) {
                    Icon(Icons.Rounded.Warning, contentDescription = str(PresetBrowserStrings.FLAGGED), tint = scheme.error, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (selected) Icon(Icons.Rounded.Check, contentDescription = str(PresetBrowserStrings.SELECTED), tint = scheme.primary, modifier = Modifier.size(20.dp))
            }
        }
        Box(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp)) {
            BarButton(
                if (favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                str(if (favorite) PresetBrowserStrings.FAVOURITE_REMOVE else PresetBrowserStrings.FAVOURITE_ADD),
                tag = "preset-heart-${preset.id}",
                tint = if (favorite) scheme.primary else null,
                iconDp = 20,
                onClick = onToggleFavorite,
            )
        }
    }
}
