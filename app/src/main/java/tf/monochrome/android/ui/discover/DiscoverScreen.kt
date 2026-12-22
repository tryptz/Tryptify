package tf.monochrome.android.ui.discover

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import tf.monochrome.android.player.ListRef
import tf.monochrome.android.player.ListTrail
import tf.monochrome.android.ui.components.CoverImage
import tf.monochrome.android.ui.components.bounceCombinedClick
import tf.monochrome.android.ui.components.GlassPanel
import tf.monochrome.android.ui.components.SearchOverlay
import tf.monochrome.android.ui.navigation.LocalMiniPlayerGlass
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import tf.monochrome.android.domain.model.DiscoveryItem
import tf.monochrome.android.domain.model.DiscoveryShelf
import tf.monochrome.android.domain.model.DiscoverySort
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.domain.usecase.DISCOVERY_SERVICES
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.ui.components.AlbumItem
import tf.monochrome.android.ui.components.ArtistItem
import tf.monochrome.android.ui.components.DiscoveryTrackCard
import tf.monochrome.android.ui.components.SectionHeader
import tf.monochrome.android.ui.components.UnifiedTrackContextMenuHost
import tf.monochrome.android.ui.components.swallowHorizontalScroll
import tf.monochrome.android.ui.navigation.Screen
import tf.monochrome.android.ui.navigation.navigateTool
import tf.monochrome.android.ui.navigation.navigateSafe
import tf.monochrome.android.ui.navigation.openCatalogAlbum
import tf.monochrome.android.ui.navigation.openCatalogArtist
import tf.monochrome.android.ui.player.PlayerViewModel
import tf.monochrome.android.ui.theme.MonoDimens
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import tf.monochrome.android.R

/** For you leads with a playable queue. Mood and genre pages go straight to their own shelves. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    // The nav host's way of opening a page — World radio's entry button moves
    // the pager there rather than pushing a screen.
    onSelectPage: (String) -> Unit,
    viewModel: DiscoverViewModel = rememberDiscoverViewModel(),
) {
    val shelves by viewModel.visibleShelves.collectAsStateWithLifecycle()
    val selectedChip by viewModel.selectedChip.collectAsStateWithLifecycle()
    val selectedMoods by viewModel.selectedMoods.collectAsStateWithLifecycle()
    val combinedLabels = remember(selectedMoods) { viewModel.labelsForMoods(selectedMoods) }
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val sort by viewModel.sort.collectAsStateWithLifecycle()
    val loadingMore by viewModel.loadingMore.collectAsStateWithLifecycle()
    val exhausted by viewModel.exhausted.collectAsStateWithLifecycle()
    val service by viewModel.service.collectAsStateWithLifecycle()
    val availableServices by viewModel.availableServices.collectAsStateWithLifecycle()
    val radar by viewModel.radar.collectAsStateWithLifecycle()

    // A new day turns over when the page is next shown, not on a timer.
    LaunchedEffect(Unit) { viewModel.onShown() }

    var asking by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = asking) { asking = false }
    val listState = rememberLazyListState()
    // Start the next page within two items of the end.
    LaunchedEffect(listState, shelves.size, selectedChip, loading, asking) {
        if (asking) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 3
        }
            .distinctUntilChanged()
            .collect { atEnd -> if (atEnd && !loading && shelves.isNotEmpty()) viewModel.loadMore() }
    }

    // The ⋮ sheet for a tapped-and-held track card. Held here, outside the
    // list, so it survives the row that opened it scrolling out of view.
    var menuTrack by remember { mutableStateOf<UnifiedTrack?>(null) }

    val answer by viewModel.answer.collectAsStateWithLifecycle()
    val forYou = selectedChip == null && selectedMoods.isEmpty()
    val quick = if (forYou) viewModel.quickPicks.collectAsStateWithLifecycle().value else emptyList()
    var tuning by rememberSaveable { mutableStateOf(false) }
    val mix = if (forYou) viewModel.mix.collectAsStateWithLifecycle().value else null
    val hidden by viewModel.lastHidden.collectAsStateWithLifecycle()
    var expanded by rememberSaveable(mix?.mode) { mutableStateOf(false) }
    val liked = if (expanded) playerViewModel.favoriteTrackIds.collectAsStateWithLifecycle().value else emptySet()
    val needsNotice = service == ApiService.DEEZER || availableServices?.contains(service) == false

    // The page's own backdrop for its glass, a sibling of everything drawn over
    // it — never the app-wide source this page is itself inside. The plain
    // page: the starfield sky that used to be here is gone, on request, and
    // the glass is the Studio's UI panels material over the page itself.
    val haze = rememberHazeState()
    Box(modifier = Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .hazeSource(haze),
    )
    // Every pill on the page frosts that backdrop (GlassChoiceChip reads it).
    CompositionLocalProvider(tf.monochrome.android.ui.components.LocalGlassBackdrop provides haze) {
    Column(modifier = Modifier.fillMaxSize()) page@{
        TopAppBar(
            navigationIcon = {
                if (asking) {
                    IconButton(onClick = { asking = false }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.deck_back))
                    }
                }
            },
            title = {
                Column {
                    Text(stringResource(R.string.tab_discover), maxLines = 1)
                    Text(service.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
            },
            actions = {
                if (!asking) TextButton(onClick = { tuning = true }) { Text(stringResource(R.string.discover_explore)) }
                // Every page can now be the only visible one, so every page has
                // to be a way into Settings — which is the only place to make
                // another page visible again. Discover was the one top bar
                // without this, which made "hide everything but Discover" a
                // three-tap way to strand yourself.
                IconButton(onClick = {
                    navController.navigateTool(Screen.Settings, Screen.Settings.createRoute())
                }) {
                    Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings))
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        )

        LaunchedEffect(Unit) {
            kotlinx.coroutines.flow.combine(viewModel.selectedChip, viewModel.selectedMoods, viewModel.service) { chip, moods, source -> Triple(chip, moods, source) }
                .drop(1).collect { listState.scrollToItem(0) }
        }
        // Keep the feed state above this switch so Back restores its scroll position.
        if (asking) {
            DiscoverRequest(viewModel, playerViewModel) { asking = false }
            return@page
        }
        if (tuning) {
            val today by viewModel.today.collectAsStateWithLifecycle()
            val starting by viewModel.startingGenre.collectAsStateWithLifecycle()
            val heartedGenres by viewModel.heartedGenres.collectAsStateWithLifecycle()
            val deckProgress by viewModel.deckProgress.collectAsStateWithLifecycle()
            val genreRail by viewModel.genreRail.collectAsStateWithLifecycle()
            val combinedGenres by viewModel.combinedGenres.collectAsStateWithLifecycle()
            val excluded by viewModel.excludedGenres.collectAsStateWithLifecycle()
            val genreQuery by viewModel.genreQuery.collectAsStateWithLifecycle()
            val graph = viewModel.genreGraph
            val spotlight by viewModel.spotlight.collectAsStateWithLifecycle()
            val explored by viewModel.exploredGenres.collectAsStateWithLifecycle()
            ModalBottomSheet(onDismissRequest = { tuning = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.discover_explore), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        TextButton(onClick = { tuning = false }) { Text(stringResource(R.string.action_done)) }
                    }
                    SearchOverlay(
                        open = true,
                        query = genreQuery,
                        onQueryChange = viewModel::setGenreQuery,
                        placeholder = stringResource(R.string.search_genres_hint),
                        onClose = null,
                        autoFocus = false,
                        wrapHeight = true,
                    ) { inset ->
                        LazyColumn(contentPadding = PaddingValues(top = inset, bottom = 24.dp)) {
                            item {
                                Column(Modifier.fillMaxWidth()) {
                                    GenreRail(
                                        items = genreRail,
                                        query = genreQuery,
                                        selected = selectedChip,
                                        onSelect = {
                                            tuning = false
                                            if (selectedChip == it.node.name) viewModel.selectChip(null)
                                            else viewModel.selectGenre(it.node.id)
                                        },
                                        onOpenMap = { tuning = false; navController.navigateSafe(Screen.GenreMap.route) },
                                    )
                                    DiscoveryChipRail(
                                        chips = viewModel.chips.map { it.label },
                                        selected = selectedChip,
                                        combinedLabels = combinedLabels,
                                        onSelect = { viewModel.selectChip(it) },
                                        onToggle = { viewModel.toggleMood(it) },
                                    )

                                    if (selectedMoods.size >= 2) {
                                        CombinedGenreRow(
                                            genres = combinedGenres,
                                            excludedCount = excluded.size,
                                            onSubtract = { viewModel.subtractGenre(it) },
                                            onReset = { viewModel.clearSubtractions() },
                                        )
                                    }

                                    ServiceRow(selected = service, available = availableServices, onSelect = viewModel::setService)
                                    SortRow(selected = sort, onSelect = viewModel::setSort)
                                    TextButton(onClick = { viewModel.showSomethingElse(); tuning = false }) {
                                        Text(stringResource(R.string.show_something_else))
                                    }
                                    val feedCard: @Composable (FeedCard) -> Unit = { card ->
                                        when (card) {
                                            FeedCard.DECK -> DiscoverGlassCard(
                                                haze = haze,
                                                onClick = { tuning = false; navController.navigateSafe(Screen.DiscoverDeck.route) },
                                            ) {
                                                DeckEntryCard(progress = deckProgress)
                                            }
                                            FeedCard.GALAXY -> DiscoverGlassCard(
                                                haze = haze,
                                                onClick = {
                                                    today?.let { viewModel.openOnMap(it.genre.id, withHistory = false) }
                                                    tuning = false; navController.navigateSafe(Screen.GenreMap.route)
                                                },
                                            ) {
                                                GalaxyCard(graph = graph, explored = explored, next = today?.genre)
                                            }
                                            FeedCard.SPOTLIGHT -> spotlight?.let { spot ->
                                                DiscoverGlassCard(haze = haze) {
                                                    SpotlightCard(
                                                        graph = graph,
                                                        spotlight = spot,
                                                        starting = starting == spot.genre.id,
                                                        onPlay = { viewModel.playGenre(spot.genre.id, playerViewModel) },
                                                        onReadHistory = {
                                                            viewModel.openOnMap(spot.genre.id, withHistory = true)
                                                            tuning = false; navController.navigateSafe(Screen.GenreMap.route)
                                                        },
                                                    )
                                                }
                                            }
                                            FeedCard.WORLD_RADIO -> DiscoverGlassCard(
                                                haze = haze,
                                                // A page, not a destination: move the pager rather
                                                // than pushing a screen onto the stack.
                                                onClick = { tuning = false; onSelectPage(tf.monochrome.android.ui.navigation.RADIO_PAGE_ID) },
                                            ) {
                                                WorldRadioCard()
                                            }
                                        }
                                    }

                                    feedCard(FeedCard.GALAXY)
                                    feedCard(FeedCard.DECK)
                                    feedCard(FeedCard.WORLD_RADIO)
                                    today?.let { pick ->
                                            DiscoverGlassCard(haze = haze) {
                                                TodayHero(
                                                    graph = graph,
                                                    pick = pick,
                                                    hearted = pick.genre.id in heartedGenres,
                                                    starting = starting == pick.genre.id,
                                                    onPlay = { viewModel.playGenre(pick.genre.id, playerViewModel) },
                                                    onRadio = { viewModel.radioGenre(pick.genre.id, playerViewModel) },
                                                    onHeart = { viewModel.toggleHeartGenre(pick.genre.id) },
                                                    onOpenMap = {
                                                        viewModel.openOnMap(pick.genre.id, withHistory = false)
                                                        tuning = false; navController.navigateSafe(Screen.GenreMap.route)
                                                    },
                                                )
                                            }
                                    }

                                    feedCard(FeedCard.SPOTLIGHT)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!forYou) {
            TextButton(onClick = { viewModel.selectChip(null) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(combinedLabels.joinToString(" + ").ifBlank { selectedChip.orEmpty() },
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Default.Close, stringResource(R.string.action_reset))
            }
        }

        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.fillMaxSize(),
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = tf.monochrome.android.ui.navigation.bottomChromePadding),
        ) {
            if (quick.isNotEmpty()) item(key = "quick") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    quick.chunked(2).forEach { pair ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            pair.forEach { track ->
                                Row(Modifier.weight(1f).clip(MonoDimens.shapeMd)
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .65f))
                                    .bounceCombinedClick(onLongClick = { menuTrack = track }) {
                                        playerViewModel.playUnifiedTrack(track, quick)
                                    }, verticalAlignment = Alignment.CenterVertically) {
                                    CoverImage(track.artworkUri, null, size = 50.dp)
                                    Text(track.title, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                                        style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            item(key = "ask") {
                GlassPanel(
                    hazeState = haze,
                    glass = LocalMiniPlayerGlass.current,
                    modifier = Modifier.padding(horizontal = 4.dp),
                    avoidNavigationBar = false,
                    blockTouchesBelow = false,
                ) {
                    Row(
                        Modifier.fillMaxWidth().bounceCombinedClick { asking = true }.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val response = answer
                        if (response?.loading == true) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Default.Search, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        val label = when {
                            response == null -> stringResource(R.string.discover_ask)
                            response.loading -> stringResource(if (response.tracks.isEmpty()) R.string.searching else R.string.building_feed)
                            response.failed -> stringResource(R.string.action_retry)
                            response.tracks.isEmpty() -> stringResource(R.string.discover_ask)
                            else -> pluralStringResource(R.plurals.track_count, response.tracks.size, response.tracks.size) +
                                " · " + response.tracks.first().title
                        }
                        Text(label, Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 16.dp),
                            style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (response != null) IconButton(onClick = viewModel::clearRequest) {
                            Icon(Icons.Default.Close, stringResource(if (response.loading) R.string.action_cancel else R.string.action_clear))
                        }
                    }
                }
            }
            if (needsNotice) {
                item(key = "service_notice") {
                    ServiceNotice(service, availableServices, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                }
            }
            if (mix != null) {
                mixPanel(mix, haze, loading, expanded, hidden != null, liked, viewModel, playerViewModel,
                    onExpand = { expanded = !expanded }, onMenu = { menuTrack = it })
            }

            if (forYou && radar.isNotEmpty()) {
                item(key = "radar") {
                    ReleaseRadarRow(
                        items = radar,
                        onOpen = { item ->
                            ListTrail.opened(item, radar) { ListRef.Album(it.release.albumId) }
                            navController.openCatalogAlbum(item.release.albumId)
                        },
                        onShown = viewModel::markRadarSeen,
                    )
                }
            }

            val rows = if (forYou && sort == DiscoverySort.FOR_YOU) shelves.sortedBy { it.id == "favorites" } else shelves
            rows.forEachIndexed { index, shelf ->
              item(key = shelf.id) {
                DiscoveryShelfRow(
                    shelf = shelf,
                    onSeeAll = {
                        navController.navigateSafe(Screen.DiscoverShelf.createRoute(shelf.id))
                    },
                    onItemClick = { item ->
                        openDiscoveryItem(navController, playerViewModel, shelf, item)
                    },
                    onItemLongClick = { item ->
                        when (item) {
                            is DiscoveryItem.TrackItem -> menuTrack = item.track
                            // Albums and artists have their own pages, which
                            // are the menu; long-press just gets you there.
                            else -> openDiscoveryItem(navController, playerViewModel, shelf, item)
                        }
                    },
                    onDismissShelf = { viewModel.dismissShelf(shelf.id) },
                    onQueueAll = {
                        playerViewModel.addUnifiedToQueue(
                            shelf.items.filterIsInstance<DiscoveryItem.TrackItem>().map { it.track }
                        )
                    },
                )
              }
            }

            // The paging footer. PullToRefreshBox owns the *top* indicator, so
            // this one only ever speaks for the fetch happening below — either
            // the next page, or the rest of a page that is still drawing itself
            // row by row.
            if (shelves.isNotEmpty() || (loading && (quick.isNotEmpty() || forYou && radar.isNotEmpty()))) {
                item(key = "paging_footer") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            loadingMore || loading -> CircularProgressIndicator(
                                modifier = Modifier.size(26.dp),
                                strokeWidth = 2.5.dp,
                            )
                            exhausted -> Text(
                                text = stringResource(R.string.feed_end),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // Something to look at while the feed is built. Picking a mood or a
            // genre fans out into catalogue searches, and until the first shelf
            // arrives the page was simply empty — indistinguishable from a
            // chip that returned nothing, so the honest empty-state message
            // below was being pre-empted by a blank screen that said less.
            if (loading && shelves.isEmpty() && mix?.picks.isNullOrEmpty() && quick.isEmpty() && (!forYou || radar.isEmpty())) {
                item(key = "loading") {
                    DiscoveryLoading(
                        label = when {
                            combinedLabels.size >= 2 -> combinedLabels.joinToString(" + ")
                            selectedChip != null -> selectedChip
                            else -> null
                        },
                    )
                }
            }

            if (!loading && shelves.isEmpty() && mix?.picks.isNullOrEmpty()) {
                item(key = "empty") {
                    Text(
                        text = if (selectedChip == null) {
                            stringResource(R.string.discover_empty_feed)
                        } else {
                            stringResource(R.string.discover_empty_chip, service.label)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
                    )
                }
            }
        }
        }
    }
    }
    }

    UnifiedTrackContextMenuHost(
        track = menuTrack,
        onDismissRequest = { menuTrack = null },
        navController = navController,
        playerViewModel = playerViewModel,
        onRemove = menuTrack?.let { held -> { viewModel.dismissItem("t:" + held.id) } },
        removeLabel = stringResource(R.string.not_interested),
    )
}

@Composable
private fun DiscoveryLoading(label: String?) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(
            text = if (label != null) stringResource(R.string.building_label, moodLabel(label)) else stringResource(R.string.building_feed),
            style = MaterialTheme.typography.bodyMedium,
        )
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    }
}

/**
 * The listener's own genres — hearted on the map, or recently played from it.
 *
 * Sits above the moods because the moods are the same seven for everybody and
 * this row isn't. Empty until they've used the map, and then it says so and
 * offers the way there rather than rendering as a blank strip: an invisible
 * feature is one nobody finds.
 */
@Composable
private fun GenreRail(
    items: List<GenreRailItem>,
    query: String,
    selected: String?,
    onSelect: (GenreRailItem) -> Unit,
    onOpenMap: () -> Unit,
) {
    if (items.isEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A query that matches nothing and a query still being typed look
            // identical without this.
            if (query.isNotBlank()) {
                Text(
                    text = stringResource(R.string.no_genre_match),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 10.dp),
                )
            }
            tf.monochrome.android.ui.mixer.GlassChoiceChip(
                label = stringResource(if (query.isNotBlank()) R.string.browse_the_map else R.string.pick_genres_on_map),
                selected = false,
                accent = MaterialTheme.colorScheme.primary,
                onClick = onOpenMap,
                leadingIcon = Icons.Default.AccountTree,
            )
        }
        return
    }
    LazyRow(
        modifier = Modifier.fillMaxWidth().swallowHorizontalScroll(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(items, key = { it.node.id }) { item ->
            tf.monochrome.android.ui.mixer.GlassChoiceChip(
                label = item.node.name,
                selected = selected == item.node.name,
                accent = MaterialTheme.colorScheme.primary,
                onClick = { onSelect(item) },
                leadingIcon = if (item.hearted) Icons.Default.Favorite else null,
                description = if (item.hearted) item.node.name + ", " + stringResource(R.string.hearted) else item.node.name,
            )
        }
        // The map, always one more pill along: the field this replaced
        // carried it permanently, and the search bar no longer does.
        item(key = "open_map") {
            tf.monochrome.android.ui.mixer.GlassChoiceChip(
                label = stringResource(R.string.browse_the_map),
                selected = false,
                accent = MaterialTheme.colorScheme.primary,
                onClick = onOpenMap,
                leadingIcon = Icons.Default.AccountTree,
            )
        }
    }
}

/**
 * How the current category is ordered.
 *
 * Applies to whatever is on screen — a mood, a genre, or the personalized feed
 * — and reorders what has already been fetched, so switching is instant. See
 * [tf.monochrome.android.domain.model.DiscoverySort] for why it isn't pushed
 * into the search instead.
 */
@Composable
private fun SortRow(selected: DiscoverySort, onSelect: (DiscoverySort) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DiscoverySort.entries.forEach { option ->
            tf.monochrome.android.ui.mixer.GlassChoiceChip(
                label = when (option) {
                    DiscoverySort.FOR_YOU -> stringResource(R.string.for_you)
                    DiscoverySort.POPULAR -> stringResource(R.string.sort_most_popular)
                    DiscoverySort.NEWEST -> stringResource(R.string.sort_newest)
                },
                selected = option == selected,
                accent = MaterialTheme.colorScheme.primary,
                onClick = { onSelect(option) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * The three-way switch for where Discover finds its music: TIDAL, Qobuz or
 * Deezer.
 *
 * Every shelf, chart, genre play and today's pick follows it. A service with no
 * server under Settings › Connections is still shown, disabled, so the switch
 * reads the same on every phone; if the chosen one has lost its server, it
 * stays selectable and says what is missing rather than quietly emptying the
 * page. Deezer carries a note, because its tracks play from Qobuz when Qobuz
 * has them and as previews when it doesn't — a difference you would otherwise
 * only find out about by listening.
 */
@Composable
private fun ServiceRow(
    selected: ApiService,
    available: Set<ApiService>?,
    onSelect: (ApiService) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DISCOVERY_SERVICES.forEach { option ->
                // Unknown yet counts as reachable: a switch that greys itself
                // out for the first frame and then lights up reads as broken.
                val reachable = available == null || option in available
                tf.monochrome.android.ui.mixer.GlassChoiceChip(
                    label = option.label,
                    selected = option == selected,
                    accent = MaterialTheme.colorScheme.primary,
                    onClick = { onSelect(option) },
                    enabled = reachable || option == selected,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        ServiceNotice(selected, available, Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ServiceNotice(selected: ApiService, available: Set<ApiService>?, modifier: Modifier) {
    val note = when {
        available != null && selected !in available ->
            stringResource(R.string.discover_service_missing, selected.label)
        selected == ApiService.DEEZER -> stringResource(R.string.discover_service_deezer_note)
        else -> return
    }
    Text(note, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/**
 * The moods, as a row of the app's glass pills — the same pills as the
 * Library's section switcher, so the two rows that steer a page look like one
 * control. "For you" leads; the moods after [COMBINABLE_FROM] combine, and a
 * tick says which are on.
 */
@Composable
private fun DiscoveryChipRail(
    chips: List<String>,
    selected: String?,
    combinedLabels: Set<String>,
    onSelect: (String?) -> Unit,
    onToggle: (String) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    LazyRow(
        modifier = Modifier.fillMaxWidth().swallowHorizontalScroll(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "for_you") {
            tf.monochrome.android.ui.mixer.GlassChoiceChip(
                label = stringResource(R.string.for_you),
                selected = selected == null && combinedLabels.isEmpty(),
                accent = accent,
                onClick = { onSelect(null) },
            )
        }
        itemsIndexed(chips, key = { _, label -> label }) { index, label ->
            // The rail opens with the listener's own entry points, which are a
            // single choice about whose taste the page follows and don't
            // compose with each other. Moods start after them and do.
            val combinable = index >= COMBINABLE_FROM
            val isOn = if (combinable) label in combinedLabels else selected == label
            tf.monochrome.android.ui.mixer.GlassChoiceChip(
                // The label is the chip's key; only what is shown is translated.
                label = moodLabel(label),
                selected = isOn,
                accent = accent,
                onClick = {
                    if (combinable) onToggle(label)
                    else onSelect(if (selected == label) null else label)
                },
                leadingIcon = if (combinable && isOn) Icons.Default.Check else null,
            )
        }
    }
}

/**
 * What a combination is currently drawing on, and a way to take pieces out.
 *
 * Only shown once two or more moods are on, because with one mood the pool is
 * just that mood and "subtract" would be a second, worse way to say "pick a
 * different chip". Subtractions last as long as the combination does — changing
 * the moods clears them, since an exclusion only means anything against the
 * pool it was made from.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CombinedGenreRow(
    genres: List<tf.monochrome.android.domain.model.GenreNode>,
    excludedCount: Int,
    onSubtract: (String) -> Unit,
    onReset: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp),
        ) {
            Text(
                text = if (genres.isEmpty()) {
                    stringResource(R.string.mix_empty)
                } else {
                    pluralStringResource(R.plurals.drawing_on_genres, genres.size, genres.size)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (excludedCount > 0) {
                TextButton(onClick = onReset) { Text(stringResource(R.string.action_reset)) }
            }
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().swallowHorizontalScroll(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(genres, key = { it.id }) { node ->
                tf.monochrome.android.ui.mixer.GlassChoiceChip(
                    label = node.name,
                    selected = false,
                    accent = MaterialTheme.colorScheme.primary,
                    onClick = { onSubtract(node.id) },
                    leadingIcon = Icons.Default.Close,
                    description = stringResource(R.string.remove_named, node.name),
                )
            }
        }
    }
}

/**
 * The header names the shelf. The detail grid carries the full explanation.
 *
 * Holding a card opens the full action sheet, which is also where "Not
 * interested" lives, and the header dismisses the whole shelf.
 *
 * Waving a single card away is deliberately NOT a swipe. A card here sits
 * inside a horizontally-scrolling row, inside a vertically-scrolling feed,
 * inside the tab pager — all three axes are already spoken for, and a card
 * that consumed vertical drags would eat the gesture that scrolls the feed.
 * The action lives on the hold instead, where nothing competes for it.
 */
@Composable
private fun DiscoveryShelfRow(
    shelf: DiscoveryShelf,
    onSeeAll: () -> Unit,
    onItemClick: (DiscoveryItem) -> Unit,
    onItemLongClick: (DiscoveryItem) -> Unit,
    onDismissShelf: () -> Unit,
    onQueueAll: () -> Unit,
) {
    val trackCount = shelf.items.count { it is DiscoveryItem.TrackItem }
    val shelfTitle = shelf.displayHeading()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SectionHeader(
                    title = shelfTitle,
                    onSeeAllClick = onSeeAll.takeIf { shelf.seeAll && shelf.items.size > 3 },
                )
            }
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) { Icon(Icons.Default.MoreHoriz, stringResource(R.string.action_more)) }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    shelfText(shelf.reasonLine, shelf.reason)?.let {
                        Text(it, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    if (trackCount > 1) DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_add_to_queue)) },
                        onClick = { open = false; onQueueAll() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.not_interested)) },
                        onClick = { open = false; onDismissShelf() })
                }
            }
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth().swallowHorizontalScroll(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shelf.items, key = { it.key }, contentType = { it::class }) { item ->
                DiscoveryCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongClick = { onItemLongClick(item) },
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
    }
}

@Composable
internal fun DiscoveryShelf.displayHeading(): String =
    if (id == "artist_picks") stringResource(R.string.discover_artists) else shelfText(titleLine, title) ?: title

/** Renders whichever of the three card shapes this item is. */
@Composable
internal fun DiscoveryCard(
    item: DiscoveryItem,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
) {
    val modifier = if (selected) {
        Modifier.border(
            width = 2.dp,
            color = MaterialTheme.colorScheme.primary,
            shape = MonoDimens.shapeMd,
        )
    } else {
        Modifier
    }
    when (item) {
        is DiscoveryItem.TrackItem -> DiscoveryTrackCard(
            track = item.track,
            onClick = onClick,
            modifier = modifier,
            onLongClick = onLongClick,
        )
        is DiscoveryItem.AlbumItem ->
            AlbumItem(album = item.album, onClick = onClick, modifier = modifier)
        is DiscoveryItem.ArtistItem ->
            ArtistItem(artist = item.artist, onClick = onClick, modifier = modifier)
    }
}

/**
 * Tracks play (in the context of their own shelf, so the queue continues with
 * the rest of the row); albums and artists open their page.
 */
internal fun openDiscoveryItem(
    navController: NavController,
    playerViewModel: PlayerViewModel,
    shelf: DiscoveryShelf,
    item: DiscoveryItem,
) {
    when (item) {
        is DiscoveryItem.TrackItem -> {
            val queue = shelf.items.filterIsInstance<DiscoveryItem.TrackItem>().map { it.track }
            playerViewModel.playUnifiedTrack(item.track, queue)
        }
        is DiscoveryItem.AlbumItem -> {
            ListTrail.opened(item.album, shelf.items.filterIsInstance<DiscoveryItem.AlbumItem>().map { it.album }) {
                ListRef.Album(it.id)
            }
            navController.openCatalogAlbum(item.album.id)
        }
        is DiscoveryItem.ArtistItem -> navController.openCatalogArtist(item.artist.id)
    }
}

/** The cards set between the shelves on "For you". */
private enum class FeedCard(val key: String) {
    DECK("card_deck"),
    GALAXY("card_galaxy"),
    SPOTLIGHT("card_spotlight"),
    WORLD_RADIO("card_world_radio"),
}
