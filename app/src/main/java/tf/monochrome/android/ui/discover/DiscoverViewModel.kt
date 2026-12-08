package tf.monochrome.android.ui.discover

import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tf.monochrome.android.data.api.ApiService
import tf.monochrome.android.data.api.QobuzIdRegistry
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.repository.GenreGraphRepository
import tf.monochrome.android.data.repository.GenreHistoryRepository
import tf.monochrome.android.data.repository.LibraryRepository
import tf.monochrome.android.data.repository.RecommendationSeed
import tf.monochrome.android.data.repository.RecommendationSeedsRepository
import tf.monochrome.android.domain.model.DailyDiscovery
import tf.monochrome.android.domain.model.DiscoveryAdventure
import tf.monochrome.android.domain.model.DiscoveryItem
import tf.monochrome.android.domain.model.DiscoveryShelf
import tf.monochrome.android.domain.model.DiscoverySort
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreHistory
import tf.monochrome.android.domain.model.GenreNode
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.domain.usecase.DEFAULT_DISCOVERY_SERVICE
import tf.monochrome.android.domain.usecase.DiscoveryCatalogs
import tf.monochrome.android.domain.usecase.DiscoveryFeedUseCase
import tf.monochrome.android.domain.usecase.toUnifiedTrackAuto
import java.time.LocalDate
import javax.inject.Inject

/**
 * The one [DiscoverViewModel] for the whole Discover feature, scoped to the
 * Activity.
 *
 * Discover lives in the tab pager while its "See All" screens are NavHost
 * destinations, so the default `hiltViewModel()` owner differs between them —
 * the grid would get its own ViewModel, rebuild the feed from scratch, and
 * could easily show a different set of records than the row the user tapped.
 * Both call this instead so they read the same feed.
 */
@Composable
fun rememberDiscoverViewModel(): DiscoverViewModel {
    val context = LocalContext.current
    val owner = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<ViewModelStoreOwner>()
            .firstOrNull()
    }
    // firstOrNull, not first: a preview or test can be composed under a bare
    // context with no Activity in the chain, and falling back to the ambient
    // owner is a worse feed, not a crash.
    return if (owner != null) hiltViewModel(owner) else hiltViewModel()
}

/** One genre on Discover's genre rail, and why it's there. */
data class GenreRailItem(val node: GenreNode, val hearted: Boolean)

/** One release on the radar, and whether it wears the NEW badge. */
data class RadarItem(val release: tf.monochrome.android.domain.model.RadarRelease, val isNew: Boolean)

/** How far through today's swipe deck the listener is. */
data class DeckProgress(val swiped: Int, val size: Int, val kept: Int) {
    val done: Boolean get() = swiped >= size
}

/** The genre of the day, with the history its card quotes from. */
data class GenreSpotlight(val genre: GenreNode, val history: GenreHistory)

/**
 * What the map's panel knows about the selected genre's history.
 *
 * [Missing] is a real state and not an error: a few dozen of the 771 genres are
 * documented nowhere that could be verified, and the panel says so rather than
 * spinning forever or inventing a paragraph.
 */
/** What the map's panel knows about the selected genre's chart right now. */
sealed interface GenreChartState {
    data object Idle : GenreChartState
    data object Loading : GenreChartState
    data class Ready(val chart: tf.monochrome.android.data.charts.GenreChart) : GenreChartState

    /**
     * The chart sources couldn't be reached. Distinct from a [Ready] with no
     * entries for the same reason the world globe's panel distinguishes them:
     * "we couldn't ask" and "nobody charts this genre" are different claims.
     */
    data object Unreachable : GenreChartState
}

sealed interface GenreHistoryState {
    /** The panel isn't expanded, so nothing has been asked for. */
    data object Idle : GenreHistoryState

    data object Loading : GenreHistoryState

    data class Ready(val history: GenreHistory) : GenreHistoryState

    /** Researched, and nothing verifiable was found. */
    data object Missing : GenreHistoryState
}

/**
 * Index in the chip rail from which chips start combining.
 *
 * The first three are the listener's own entry points — a single choice about
 * whose taste the page follows, which does not compose. Moods begin after them
 * and are the only chips that combine.
 */
const val COMBINABLE_FROM = 3

/** How many contributing genres the subtract control offers. */
const val COMBINED_GENRE_LIMIT = 14

// transformLatest, for the map's history: a new selection has to cancel the
// lookup the last one started rather than race it onto the panel.
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class DiscoverViewModel @Inject constructor(
    private val libraryRepository: LibraryRepository,
    private val discoveryFeed: DiscoveryFeedUseCase,
    private val seedsRepository: RecommendationSeedsRepository,
    private val qobuzIdRegistry: QobuzIdRegistry,
    private val preferences: PreferencesManager,
    private val genreGraphRepo: GenreGraphRepository,
    private val genreHistoryRepo: GenreHistoryRepository,
    private val genreSearch: tf.monochrome.android.domain.usecase.GenreSearchUseCase,
    private val genreCharts: tf.monochrome.android.domain.usecase.GenreChartUseCase,
    private val catalogs: DiscoveryCatalogs,
    private val deckStore: tf.monochrome.android.data.discover.SwipeDeckStore,
    private val radarUseCase: tf.monochrome.android.domain.usecase.ReleaseRadarUseCase,
) : ViewModel() {

    /**
     * Mood/activity chips, plus the curated genres, in one rail.
     *
     * De-duplicated by label because both lists come from editable assets and
     * the rail keys its lazy row on the label: one "Jazz" in each file would be
     * two chips claiming one key, which Compose treats as a duplicate and
     * crashes on. It is also what the selection is looked up by, so a repeat
     * would make one of the two chips unselectable anyway.
     */
    val chips: List<RecommendationSeed> = buildList {
        // The graph's moods lead, because those are the ones that expand into
        // real genre shelves rather than a single opaque search. The asset
        // seeds follow as a tail — and as the whole list if the graph failed to
        // load, which is the pre-graph behaviour, unchanged.
        for (mood in genreGraphRepo.graph.moods) add(RecommendationSeed(mood.label, mood.id))
        addAll(seedsRepository.moods())
        addAll(seedsRepository.seeds())
    }.distinctBy { it.label }

    /** Chip labels, by graph mood id — the reverse of [moodIdByLabel]. */
    private val labelByMoodId: Map<String, String> =
        genreGraphRepo.graph.moods.associate { it.id to it.label }

    /** Graph mood ids, by the chip label that selects them. */
    private val moodIdByLabel: Map<String, String> =
        genreGraphRepo.graph.moods.associate { it.label to it.id }

    // null = "For you", the personalized feed. Any other value is a chip label.
    private val _selectedChip = MutableStateFlow<String?>(null)
    val selectedChip: StateFlow<String?> = _selectedChip.asStateFlow()

    /**
     * Mood ids currently combined, in the order they were picked.
     *
     * Empty means no combination is active and [selectedChip] decides the page.
     * Only chips from [COMBINABLE_FROM] onward can enter this set: the rail
     * opens with the listener's own entry points, which are a single choice
     * about whose taste the page follows and don't compose with each other.
     */
    private val _selectedMoods = MutableStateFlow<List<String>>(emptyList())
    val selectedMoods: StateFlow<List<String>> = _selectedMoods.asStateFlow()

    /**
     * Genres subtracted from the current combination.
     *
     * Cleared whenever the combination changes, because a subtraction only
     * means anything against the pool it was made from — carrying "no gabber"
     * from Workout across into Wind down would silently narrow a page the
     * listener never applied it to. Session-scoped and unsaved, matching how
     * the existing "Not interested" dismissals already behave.
     */
    private val _excludedGenres = MutableStateFlow<Set<String>>(emptySet())
    val excludedGenres: StateFlow<Set<String>> = _excludedGenres.asStateFlow()

    /** The genres feeding the current combination, so the UI can offer them for removal. */
    val combinedGenres: StateFlow<List<tf.monochrome.android.domain.model.GenreNode>> =
        combine(_selectedMoods, _excludedGenres) { moods, excluded ->
            if (moods.size < 2) emptyList()
            else genreGraphRepo.graph
                .genresForMoods(moods, excluded, maxHops = 0, limit = COMBINED_GENRE_LIMIT)
                .map { it.node }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Deliberately private: everything on screen reads `visibleShelves`, which
    // is this minus what the listener has waved away. A new surface wired to
    // the raw list would silently ignore dismissals.
    private val _shelves = MutableStateFlow<List<DiscoveryShelf>>(emptyList())

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    /**
     * Set only by [refresh]. The pull-to-refresh indicator reads this rather
     * than [loading], which is also raised by the first build and by every
     * chip tap — a spinner that appears when
     * you tapped something says the wrong thing about the gesture you made.
     */
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /**
     * How far the feed reaches past what the listener already plays.
     *
     * Was a slider on the page, and it earned its place there far less than the
     * space it took: the shelf mix it moved is a couple of rows either way, and
     * the difference is easy to miss against a feed that reshuffles anyway.
     * Fixed at the balanced default now, so every listener gets the mix the
     * mix was designed around, and the page opens on music instead of on a
     * control for it.
     */
    private val adventure: Float get() = DiscoveryAdventure.DEFAULT

    /**
     * Cards and shelves the listener has waved away this session.
     *
     * Deliberately in memory rather than in the database: this is a "not right
     * now", and the app has no negative-signal store to put a durable "never"
     * in. Held on the Activity-scoped ViewModel, so it survives moving between
     * Discover, a See All grid and the Flow feed, and is forgotten on restart.
     */
    private val _dismissedItems = MutableStateFlow<Set<String>>(emptySet())
    private val _dismissedShelves = MutableStateFlow<Set<String>>(emptySet())

    /** How many times "show me something else" has been tapped, rotating the seeds. */
    private var rotation = 0

    // ── Sorting ─────────────────────────────────────────────────────────

    val sort: StateFlow<DiscoverySort> = preferences.discoverySort
        .map { DiscoverySort.fromId(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, DiscoverySort.DEFAULT)

    fun setSort(value: DiscoverySort) {
        viewModelScope.launch { preferences.setDiscoverySort(value.id) }
    }

    // ── Which service ───────────────────────────────────────────────────

    /** The streaming service the page finds its music on. */
    val service: StateFlow<ApiService> = catalogs.selected
        .stateIn(viewModelScope, SharingStarted.Eagerly, DEFAULT_DISCOVERY_SERVICE)

    private val _availableServices = MutableStateFlow<Set<ApiService>?>(null)

    /**
     * The services with a server under Settings › Connections, or null until
     * known. The switch offers the others too, disabled, so it says what
     * exists rather than looking like a two-way switch on one phone and a
     * three-way one on another.
     */
    val availableServices: StateFlow<Set<ApiService>?> = _availableServices.asStateFlow()

    private fun checkServices() {
        viewModelScope.launch {
            _availableServices.value = runCatching { catalogs.available() }.getOrNull()
        }
    }

    /**
     * Point Discover at another service, and rebuild the page on it.
     *
     * The page that was on screen stays filed under the old service, so
     * switching back is instant rather than another round of fetching.
     */
    fun setService(value: ApiService) {
        if (value == service.value) return
        viewModelScope.launch {
            catalogs.select(value)
            rebuild()
            loadRadar()
        }
    }

    // ── Release radar ───────────────────────────────────────────────────

    private val _radar = MutableStateFlow<List<RadarItem>>(emptyList())

    /** New releases from artists the listener plays; empty hides the row. */
    val radar: StateFlow<List<RadarItem>> = _radar.asStateFlow()

    private var radarJob: Job? = null

    /**
     * Loads the radar. Badges are worked out here, against what was seen
     * before this load, so they stay up for as long as this page shows them
     * even after [markRadarSeen] has moved the marker on.
     */
    private fun loadRadar(force: Boolean = false) {
        radarJob?.cancel()
        radarJob = viewModelScope.launch {
            val releases = runCatching { radarUseCase.releases(force) }.getOrDefault(emptyList())
            val seen = preferences.releaseRadarSeenThrough.first()
            val today = LocalDate.now()
            _radar.value = releases.map {
                RadarItem(it, tf.monochrome.android.domain.model.ReleaseRadar.isNew(it, seen, today))
            }
        }
    }

    /** The radar has been on screen: what it showed is no longer new next time. */
    fun markRadarSeen() {
        val newest = _radar.value.maxOfOrNull { it.release.day } ?: return
        viewModelScope.launch { preferences.setReleaseRadarSeenThrough(newest) }
    }

    /**
     * Lower-cased names of the artists the listener actually plays, for the
     * "For you" ordering.
     *
     * Compared by name rather than by id because a shelf mixes sources and only
     * some of them carry a catalogue artist id — an id match would silently
     * order half the feed as though nothing were familiar.
     */
    private val _familiarArtists = MutableStateFlow<Set<String>>(emptySet())
    private val familiarArtists: StateFlow<Set<String>> = _familiarArtists.asStateFlow()

    // ── The genre rail ──────────────────────────────────────────────────

    /**
     * Genres hearted on the map, and genres recently played from it.
     *
     * Hearted first and marked as such, then recents that aren't already
     * hearted — a genre you both hearted and played last night should appear
     * once, in the row that means something. Resolved through the graph so a
     * stale id from an older dataset simply disappears instead of rendering as
     * a blank chip.
     */

    /** What the listener has typed into the genre search. */
    private val _genreQuery = MutableStateFlow("")
    val genreQuery: StateFlow<String> = _genreQuery.asStateFlow()

    /**
     * The genres offered right now.
     *
     * With nothing typed this is the listener's own — hearted on the map, then
     * recently played — because that is the row they had before and the one
     * most likely to be what they want. The moment anything is typed it becomes
     * the search, so the row is a way into all 771 genres rather than a fixed
     * shortlist of the handful already visited.
     */
    val genreRail: StateFlow<List<GenreRailItem>> =
        combine(
            preferences.discoveryHeartedGenres,
            preferences.discoveryRecentGenres,
            _genreQuery,
        ) { hearted, recent, query ->
            val graph = genreGraphRepo.graph
            if (query.isBlank()) {
                val heartedNodes = hearted.mapNotNull { graph[it] }.sortedBy { it.name }
                    .map { GenreRailItem(it, hearted = true) }
                val recentNodes = recent.filterNot { it in hearted }.mapNotNull { graph[it] }
                    .map { GenreRailItem(it, hearted = false) }
                (heartedNodes + recentNodes).distinctBy { it.node.id }
            } else {
                genreSearch.search(query).map { GenreRailItem(it, hearted = it.id in hearted) }
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setGenreQuery(query: String) {
        _genreQuery.value = query
    }

    val heartedGenres: StateFlow<Set<String>> = preferences.discoveryHeartedGenres
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun toggleHeartGenre(genreId: String) {
        viewModelScope.launch { preferences.toggleHeartedGenre(genreId) }
    }

    private fun noteGenreVisited(genreId: String) {
        viewModelScope.launch { preferences.noteGenreVisited(genreId) }
    }

    // ── Today ───────────────────────────────────────────────────────────

    /**
     * The local day, as an epoch day. Re-read by [onShown] rather than by a
     * timer: this view model outlives a night easily, and the page is the only
     * place the day is visible.
     */
    private val _day = MutableStateFlow(LocalDate.now().toEpochDay())

    /** Called whenever the page comes on screen, so a new day turns over. */
    fun onShown() {
        _day.value = LocalDate.now().toEpochDay()
        // Coming back from Settings › Connections is the usual way a service
        // appears or goes, and this is the next time the page is seen.
        checkServices()
        viewModelScope.launch { deckStore.load() }
    }

    /**
     * Today's swipe deck, for its card in the feed; null before today's stack
     * is dealt, which is what the card's "Start" means.
     */
    val deckProgress: StateFlow<DeckProgress?> =
        combine(deckStore.state, _day) { stored, day ->
            stored?.takeIf { it.day == day && it.cards.isNotEmpty() }
                ?.let { DeckProgress(it.position, it.cards.size, it.kept.size) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The listener's genres, most telling first: hearted, then recently played. */
    private val anchors: Flow<List<String>> =
        combine(preferences.discoveryHeartedGenres, preferences.discoveryRecentGenres) { hearted, recent ->
            (hearted.sorted() + recent).distinct()
        }

    /** Every genre opened or played from Discover or the map. */
    val exploredGenres: StateFlow<Set<String>> = preferences.discoveryExploredGenres
        .map { ids -> ids.filterTo(HashSet()) { genreGraphRepo.graph[it] != null } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    /**
     * Today's discovery.
     *
     * Stored for the day once picked: playing it marks it explored, and a pick
     * recomputed from the explored set would swap itself out the moment it was
     * used. The reason line is re-derived each time from the current genres.
     *
     * Walks the graph on [Dispatchers.Default]; it is a few milliseconds, but
     * every one of them would otherwise be a frame of the page opening.
     */
    private val todayShared: Flow<DailyDiscovery.Pick?> =
        combine(anchors, preferences.discoveryExploredGenres, preferences.discoveryTodayPick, _day) {
                anchors, explored, stored, day ->
            val graph = genreGraphRepo.graph
            val kept = stored?.takeIf { it.first == day }?.let { graph[it.second] }
            if (kept != null) {
                DailyDiscovery.Pick(kept, DailyDiscovery.explain(graph, kept.id, anchors))
            } else {
                // Explained the way a stored pick is, so the reason line reads
                // the same before and after the pick is saved.
                DailyDiscovery.todaysGenre(graph, anchors, explored, day, avoid = setOfNotNull(stored?.second))
                    ?.also { preferences.setDiscoveryTodayPick(day, it.genre.id) }
                    ?.let { DailyDiscovery.Pick(it.genre, DailyDiscovery.explain(graph, it.genre.id, anchors)) }
            }
        }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    val today: StateFlow<DailyDiscovery.Pick?> =
        todayShared.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * The genre of the day, with its history.
     *
     * The history asset is the better part of a megabyte, so it is read only
     * once this card is actually being collected — never at startup — and on
     * the IO dispatcher by the repository. Combined with the shared pick rather
     * than with [today], whose initial null would put a different genre here
     * for a moment and then swap it.
     */
    val spotlight: StateFlow<GenreSpotlight?> =
        combine(
            anchors,
            todayShared,
            _day,
            flow { emit(runCatching { genreHistoryRepo.data().entries }.getOrDefault(emptyMap())) },
        ) { anchors, today, day, histories ->
            val graph = genreGraphRepo.graph
            DailyDiscovery.spotlight(graph, histories.keys, anchors, setOfNotNull(today?.genre?.id), day)
                ?.let { node -> histories[node.id]?.let { GenreSpotlight(node, it) } }
        }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * The genre whose tracks are being fetched to play, if any.
     *
     * Playing a genre waits on its chart, a network round trip, and a button
     * that does nothing visible for a second reads as a button that did not
     * work — so it is tapped again, and the second tap queued the genre twice.
     */
    private val _startingGenre = MutableStateFlow<String?>(null)
    val startingGenre: StateFlow<String?> = _startingGenre.asStateFlow()

    /**
     * Opens the map on [genreId], with its history already expanded when
     * [withHistory]. The map flies to whatever is selected when it opens.
     */
    fun openOnMap(genreId: String, withHistory: Boolean) {
        selectOnMap(genreId)
        if (withHistory) _mapExpanded.value = true
    }

    // ── Paging ──────────────────────────────────────────────────────────

    private val _loadingMore = MutableStateFlow(false)
    val loadingMore: StateFlow<Boolean> = _loadingMore.asStateFlow()

    /**
     * True once a page has come back with nothing new.
     *
     * The feed is meant to feel bottomless, but a catalogue is not, and a list
     * that keeps firing a request every time you reach the end of the same
     * shelves is worse than one that admits it has run out.
     */
    private val _exhausted = MutableStateFlow(false)
    val exhausted: StateFlow<Boolean> = _exhausted.asStateFlow()

    private var page = 0
    private var moreJob: Job? = null

    /** Shelves with a deepening request in flight, so a fast scroll fires once. */
    private val shelvesLoadingMore = mutableSetOf<String>()

    /** Shelves whose genre has no more to give, so the grid stops asking. */
    private val exhaustedShelves = mutableSetOf<String>()

    // Field order used to be load-bearing here: [rebuild] is called during
    // construction, Kotlin runs initializers in declaration order, and a field
    // declared later is still null when the constructor reaches it. The two
    // sets above were originally written down beside loadMoreInShelf, at the
    // bottom of the class, and every launch of Discover died on `.clear()`.
    //
    // The note that used to sit here said state touched only inside rebuild's
    // `viewModelScope.launch` was exempt, because that body "resumes after
    // construction has finished". That is not true, and it cost a crash on
    // every cold launch of the tab. viewModelScope dispatches on
    // Dispatchers.Main.immediate, and a ViewModel is constructed on the main
    // thread, so the launch body does not wait to be posted: it runs inline,
    // inside the constructor, right up to its first real suspension point.
    // Anything it reads before suspending is read mid-construction. The feed
    // survived only because the read of _selectedGenreId sat in a branch the
    // init path never took; hoisting it to the top of the body was enough to
    // dereference a field 500 lines below and take the app down.
    //
    // So the ordering rule is no longer a rule anyone has to keep: the init
    // block that kicks the first build off now lives at the very bottom of the
    // class, after every property. Declaration order cannot bite this class
    // again, wherever a field is declared and whenever the body reads it.

    /**
     * The feed with dismissals applied. Everything on screen reads this rather
     * than [_shelves], so waving a card away takes effect everywhere at once —
     * the shelf, its See All grid, and the Flow feed.
     */
    val visibleShelves: StateFlow<List<DiscoveryShelf>> =
        combine(_shelves, _dismissedItems, _dismissedShelves, sort, familiarArtists) {
            shelves, items, hiddenShelves, order, familiar ->
            val kept = shelves
                .filterNot { it.id in hiddenShelves }
                .map { shelf -> shelf.copy(items = shelf.items.filterNot { it.key in items }) }
                .filter { it.items.isNotEmpty() }
            // Sorting last, and here rather than in the builder: it reorders
            // what has already been fetched, so changing it is instant and
            // costs no round trip. Qobuz ranks a genre search one way and one
            // way only — "the newest drum & bass" is not a question it answers.
            DiscoverySort.apply(kept, order, familiar)
            // Eagerly for the same reason as flowTracks below: a See All grid
            // reached on a restored back stack would otherwise read the initial
            // empty list and report the shelf missing.
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * Every track in the feed, in feed order, de-duplicated — the supply the
     * Flow feed swipes through and the queue it plays into.
     */
    val flowTracks: StateFlow<List<UnifiedTrack>> =
        combine(visibleShelves, _dismissedItems) { shelves, dismissed ->
            shelves
                .flatMap { it.items }
                .filterIsInstance<DiscoveryItem.TrackItem>()
                .filterNot { it.key in dismissed }
                .map { it.track }
                .distinctBy { it.id }
            // Eagerly, not WhileSubscribed: nothing subscribes until the Flow
            // screen composes, so a lazy share would hand it the initial empty
            // list on its first frame and flash "nothing to flow through" over
            // a feed that was already built. The data is in memory either way.
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Switching chips fast would otherwise leave two builds racing to write the
    // same list, and the slower one wins whichever chip the user is looking at.
    private var feedJob: Job? = null

    /**
     * Pages already built this session, by everything that decides what is on
     * them.
     *
     * Every chip tap rebuilt from nothing, including a tap back onto a chip
     * that was on screen ten seconds ago — six shelves, a chart apiece, dozens
     * of catalogue lookups, to arrive at a page we had already assembled and
     * thrown away. The rail is a set of tabs and people use it like one, so the
     * common gesture is precisely the one that was most expensive.
     *
     * A page is kept as it was built rather than rebuilt in the background,
     * because a rail that reshuffles a row while you are looking at it has
     * lost you your place. Pull-to-refresh is what asks for new music, and it
     * drops this first.
     *
     * Insertion-ordered and capped: the rail has more chips than anyone visits
     * in a session, and holding every page one ever opened is holding every
     * track it showed.
     */
    private val builtPages = LinkedHashMap<String, List<DiscoveryShelf>>()

    /** What a built page is filed under. Anything that changes the page is in it. */
    private fun pageKey(
        service: ApiService,
        label: String?,
        moods: List<String>,
        excluded: Set<String>,
        genreId: String?,
    ): String = listOf(
        service.name,
        label.orEmpty(),
        moods.joinToString(","),
        excluded.sorted().joinToString(","),
        genreId.orEmpty(),
        rotation.toString(),
    ).joinToString("|")

    private fun remember(key: String, shelves: List<DiscoveryShelf>) {
        if (shelves.isEmpty()) return
        builtPages.remove(key)
        builtPages[key] = shelves
        while (builtPages.size > MAX_REMEMBERED_PAGES) {
            builtPages.remove(builtPages.keys.first())
        }
    }

    fun selectChip(label: String?) {
        // Picking a single chip ends any combination in progress.
        _selectedMoods.value = emptyList()
        _excludedGenres.value = emptySet()
        rebuild(label = label)
    }

    /**
     * Add or remove a mood from the combination.
     *
     * Toggling the last one off returns to "For you" rather than leaving the
     * page showing whatever the combination happened to produce last.
     */
    fun toggleMood(label: String) {
        val moodId = moodIdByLabel[label] ?: return
        val next = _selectedMoods.value.toMutableList()
        if (!next.remove(moodId)) next.add(moodId)
        _selectedMoods.value = next
        // Any change to the combination invalidates the subtractions made
        // against it — see the note on [_excludedGenres].
        _excludedGenres.value = emptySet()
        rebuild(label = if (next.isEmpty()) null else _selectedChip.value)
    }

    /** Chip labels for a set of mood ids, so the rail can light them up. */
    fun labelsForMoods(moodIds: List<String>): Set<String> =
        moodIds.mapNotNullTo(mutableSetOf()) { id -> labelByMoodId[id] }

    /** Drop a genre from the combined page. */
    fun subtractGenre(genreId: String) {
        if (_selectedMoods.value.size < 2) return
        _excludedGenres.value = _excludedGenres.value + genreId
        rebuild()
    }

    /** Put every subtracted genre back. */
    fun clearSubtractions() {
        if (_excludedGenres.value.isEmpty()) return
        _excludedGenres.value = emptySet()
        rebuild()
    }

    private fun rebuild(label: String? = _selectedChip.value) {
        _selectedChip.value = label
        feedJob?.cancel()
        moreJob?.cancel()
        page = 0
        _exhausted.value = false
        _loadingMore.value = false
        // Per-shelf paging state belongs to the feed that was on screen. Left
        // behind, a rebuilt feed that happens to reuse a shelf id would inherit
        // the old one's "nothing more to give".
        shelvesLoadingMore.clear()
        exhaustedShelves.clear()
        feedJob = viewModelScope.launch {
            val moods = _selectedMoods.value
            val genreId = _selectedGenreId.value
                // A genre picked on the map. Matched by name so that
                // switching to a chip clears it, rather than the map's
                // choice silently outliving the label on screen.
                ?.takeIf { label != null && genreGraphRepo.graph[it]?.name == label }
            val key = pageKey(catalogs.currentService(), label, moods, _excludedGenres.value, genreId)

            // A page we have already built is a page we can put back up now.
            // Note what is *not* here: no spinner, no clearing the list first,
            // and no background rebuild behind the restored one. This is the
            // page the listener was last looking at, and the fastest honest
            // thing to do with it is show it.
            builtPages[key]?.let { built ->
                _shelves.value = built
                _loading.value = false
                _refreshing.value = false
                return@launch
            }

            _loading.value = true
            _shelves.value = emptyList()
            try {
                val moodId = label?.let { moodIdByLabel[it] }
                val seed = label?.let { chips.firstOrNull { chip -> chip.label == it } }

                val streamed = when {
                    moods.isNotEmpty() -> discoveryFeed.buildForMoodsFlow(
                        moodIds = moods,
                        excluded = _excludedGenres.value,
                        adventure = adventure,
                        itemsPerShelf = SHELF_SIZE,
                    )
                    label == null -> discoveryFeed.buildFlow(
                        adventure = adventure,
                        itemsPerShelf = SHELF_SIZE,
                        rotation = rotation,
                    )
                    genreId != null -> discoveryFeed.buildForGenreFlow(
                        genreId = genreId,
                        adventure = adventure,
                        itemsPerShelf = SHELF_SIZE,
                    )
                    // A graph mood: expands into one shelf per genre, each with
                    // its own tempo and a reason in the mood's terms.
                    moodId != null -> discoveryFeed.buildForMoodFlow(
                        moodId = moodId,
                        adventure = adventure,
                        itemsPerShelf = SHELF_SIZE,
                    )
                    else -> null
                }

                // "For you" leads with what is already on the device, and it
                // can be drawn before the first request goes out.
                val leading = if (moods.isEmpty() && label == null) favouritesShelf() else emptyList()
                if (leading.isNotEmpty()) _shelves.value = leading

                // Rows are placed as they arrive, each in the slot the feed
                // planned for it, rather than the page appearing all at once
                // when its slowest row finally settles.
                val slots = sortedMapOf<Int, DiscoveryShelf>()
                streamed?.collect { ranked ->
                    slots[ranked.index] = ranked.shelf
                    // The feed keys its lazy list on the shelf id, and ids are
                    // derived from what came back rather than from a counter:
                    // two seed artist names ("AFX", "Aphex Twin") can resolve to
                    // the same Qobuz artist and produce two `similar_to_<id>`
                    // shelves. Duplicate keys crash Compose, so the last line of
                    // defence is here, where the whole feed is in one place.
                    _shelves.value = (leading + slots.values).distinctBy { it.id }
                }

                // The flat search stays a whole-page fetch: it is one request
                // sliced three ways, so there is nothing to stream, and it runs
                // only when the graph path came back with nothing at all.
                var flatShelves = emptyList<DiscoveryShelf>()
                if (slots.isEmpty() && seed != null) {
                    flatShelves = discoveryFeed.buildForQuery(seed.label, seed.query, SHELF_SIZE)
                    _shelves.value = (leading + flatShelves).distinctBy { it.id }
                }

                // Filed only once the build has run to the end, and only if it
                // brought something back. A page kept half-built would be
                // restored as though it were the whole thing; a "For you" that
                // reached nothing but the hearted tracks already on the device
                // would be filed as a one-row feed and never asked again this
                // session, which turns one unreachable moment into a session.
                if (slots.isNotEmpty() || flatShelves.isNotEmpty()) {
                    remember(key, _shelves.value)
                }
            } catch (cancelled: CancellationException) {
                // A newer chip took over. Rethrow rather than swallow, and in
                // particular do NOT clear the loading flag on the way out —
                // that belongs to the build that replaced this one.
                throw cancelled
            } catch (_: Exception) {
                // An unreachable instance shows the empty state, not a crash.
            }
            // Deliberately not a `finally`: cancellation runs that too, so a
            // fast second tap had the outgoing build clear the flag out from
            // under the incoming one, and the feed showed "nothing came back"
            // while it was still fetching.
            _loading.value = false
            _refreshing.value = false
        }
    }

    /**
     * Fetch the next page of the current category and append it.
     *
     * Called when the list is nearly scrolled out rather than on a timer or a
     * button: the feed should feel like it has no end, and the only honest
     * moment to spend a network round trip on more of it is when the listener
     * has actually reached the bottom of what's already there.
     *
     * A page that comes back with nothing new sets [exhausted] and stops the
     * loop — genuinely infinite would mean re-requesting the same shelves for
     * as long as the screen is open.
     */
    fun loadMore() {
        if (_loading.value || _loadingMore.value || _exhausted.value) return
        if (moreJob?.isActive == true) return
        val label = _selectedChip.value
        moreJob = viewModelScope.launch {
            _loadingMore.value = true
            val next = page + 1
            val built = try {
                buildPage(label, next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            val known = _shelves.value.map { it.id }.toSet()
            val fresh = built.distinctBy { it.id }.filterNot { it.id in known }
            if (fresh.isEmpty()) {
                _exhausted.value = true
            } else {
                page = next
                _shelves.value = _shelves.value + fresh
            }
            _loadingMore.value = false
        }
    }

    /**
     * Deepen one shelf in place, rather than adding another shelf below it.
     *
     * This is what the See All grid reaches for. [loadMore] widens the *feed* —
     * more genres — which is the wrong answer when someone has opened a single
     * genre and scrolled to the bottom of it: they have asked for more of this,
     * not for something adjacent. Only genre-backed shelves can grow; the rest
     * have no page two to fetch and say so by doing nothing.
     */
    fun loadMoreInShelf(shelfId: String) {
        if (shelfId in shelvesLoadingMore || shelfId in exhaustedShelves) return
        val shelf = _shelves.value.firstOrNull { it.id == shelfId } ?: return
        val genreId = shelf.genreId ?: return

        shelvesLoadingMore += shelfId
        viewModelScope.launch {
            val next = shelf.depth + 1
            val more = try {
                discoveryFeed.moreForGenre(genreId, page = next, limit = SHELF_SIZE)
            } catch (cancelled: CancellationException) {
                shelvesLoadingMore -= shelfId
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }

            // Keyed dedup against what the shelf already holds: the chart pool
            // and the catalogue search can both hand back a record that page
            // one already showed, and a repeated key crashes the lazy grid.
            val known = shelf.items.map { it.key }.toSet()
            val fresh = more.distinctBy { it.key }.filterNot { it.key in known }
            if (fresh.isEmpty()) {
                exhaustedShelves += shelfId
            } else {
                _shelves.value = _shelves.value.map { candidate ->
                    if (candidate.id == shelfId) {
                        candidate.copy(items = candidate.items + fresh, depth = next)
                    } else {
                        candidate
                    }
                }
            }
            shelvesLoadingMore -= shelfId
        }
    }

    /**
     * One page of whichever category is showing.
     *
     * Page 0 is the initial build; every page after it walks further out — into
     * the genre graph for a mood or a genre, and into the seed-artist list for
     * the personalized feed.
     */
    private suspend fun buildPage(label: String?, page: Int): List<DiscoveryShelf> {
        if (label == null) {
            // "For you" has no graph to walk, so it rotates the curated seeds
            // and the artist window instead — the same mechanism "show me
            // something else" uses, driven by depth rather than by a tap.
            return discoveryFeed.build(
                adventure = adventure,
                itemsPerShelf = SHELF_SIZE,
                rotation = rotation + page * PAGE_ROTATION,
            )
        }
        val genreId = _selectedGenreId.value
            ?.takeIf { genreGraphRepo.graph[it]?.name == label }
        val moodId = moodIdByLabel[label]
        return when {
            genreId != null -> discoveryFeed.buildForGenre(
                genreId = genreId,
                adventure = adventure,
                itemsPerShelf = SHELF_SIZE,
                page = page,
            )
            moodId != null -> discoveryFeed.buildForMood(
                moodId = moodId,
                adventure = adventure,
                itemsPerShelf = SHELF_SIZE,
                page = page,
            )
            // A plain seed chip is one search with no graph behind it, so there
            // is no second page to fetch — saying so beats firing the same
            // query again and quietly discarding the answer.
            else -> emptyList()
        }
    }

    /** The map reads the graph straight off the repository. */
    val genreGraph: GenreGraph get() = genreGraphRepo.graph

    private val _mapSelection = MutableStateFlow<GenreNode?>(null)
    val mapSelection: StateFlow<GenreNode?> = _mapSelection.asStateFlow()

    fun selectOnMap(genreId: String?) {
        _mapSelection.value = genreId?.let { genreGraphRepo.graph[it] }
        // Closing the panel closes the history with it. Selecting a *different*
        // genre deliberately does not: reading down a family is the case this
        // is for, and having to re-open the history at every step would make
        // that the one thing the panel is worst at.
        if (genreId == null) {
            _mapExpanded.value = false
            _mapChartOpen.value = false
        }
    }

    /** "You are here" on the map: the genre last visited, else the first hearted. */
    val mapHere: StateFlow<GenreNode?> =
        combine(preferences.discoveryRecentGenres, preferences.discoveryHeartedGenres) { recent, hearted ->
            tf.monochrome.android.domain.model.GenreGalaxy.here(genreGraphRepo.graph, recent, hearted)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /**
     * Flies the map somewhere the listener has not been: a well-known genre
     * they haven't explored. Selecting it is what moves the camera.
     */
    fun surpriseMe() {
        val pick = tf.monochrome.android.domain.model.GenreGalaxy.surprise(
            graph = genreGraphRepo.graph,
            explored = exploredGenres.value,
            random = kotlin.random.Random.Default,
            current = _mapSelection.value?.id,
        ) ?: return
        selectOnMap(pick.id)
    }

    private val _mapExpanded = MutableStateFlow(false)

    /** Whether the map's panel is showing the genre's history. */
    val mapExpanded: StateFlow<Boolean> = _mapExpanded.asStateFlow()

    fun toggleMapExpanded() {
        _mapExpanded.value = !_mapExpanded.value
    }

    /**
     * The researched history of whatever the map has selected.
     *
     * Only asked for once the panel is actually expanded, which is what keeps
     * the megabyte of prose off the path of simply tapping around the map. The
     * flow reads both, so collapsing and re-expanding costs nothing after the
     * first time — the repository holds the parsed asset for the process.
     */
    val mapHistory: StateFlow<GenreHistoryState> =
        combine(_mapSelection, _mapExpanded) { node, expanded -> node?.id?.takeIf { expanded } }
            .distinctUntilChanged()
            .transformLatest { genreId ->
                if (genreId == null) {
                    emit(GenreHistoryState.Idle)
                    return@transformLatest
                }
                emit(GenreHistoryState.Loading)
                val history = runCatching { genreHistoryRepo.of(genreId) }.getOrNull()
                emit(history?.let(GenreHistoryState::Ready) ?: GenreHistoryState.Missing)
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GenreHistoryState.Idle)

    private val _mapChartOpen = MutableStateFlow(false)

    /** Whether the map's panel is showing the genre's chart. */
    val mapChartOpen: StateFlow<Boolean> = _mapChartOpen.asStateFlow()

    fun toggleMapChart() {
        _mapChartOpen.value = !_mapChartOpen.value
    }

    /**
     * The selected genre's chart, for the panel's own Top 100.
     *
     * Fetched only while the section is open, on the same terms as the history
     * above: tapping around the map must not cost a chart request per genre.
     * Closing and re-opening is cheap — the repository caches — but a *different*
     * genre refetches, which is the point.
     *
     * Rows are not resolved here. A chart row is an artist and a title, not a
     * playable object, and turning all hundred into one would be a hundred
     * catalogue searches to draw a list nobody has touched. The artwork comes
     * with the chart itself, so the list can be drawn in full without any of
     * that; resolution happens on tap, in [playChartEntry].
     */
    val mapChart: StateFlow<GenreChartState> =
        combine(_mapSelection, _mapChartOpen) { node, open -> node?.id?.takeIf { open } }
            .distinctUntilChanged()
            .transformLatest { genreId ->
                if (genreId == null) {
                    emit(GenreChartState.Idle)
                    return@transformLatest
                }
                emit(GenreChartState.Loading)
                val chart = runCatching {
                    genreCharts.chart(genreId, tf.monochrome.android.data.charts.ChartWindow.DEFAULT)
                }.getOrNull()
                emit(
                    when {
                        chart == null -> GenreChartState.Unreachable
                        else -> GenreChartState.Ready(chart)
                    },
                )
            }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GenreChartState.Idle)

    // ── The galaxy's look ──

    /**
     * The edit in progress, ahead of the save: sliders move the map every
     * frame they move, and the write waits for the hand to stop.
     */
    private val galaxyVisualsEdit = MutableStateFlow<tf.monochrome.android.domain.model.GalaxyVisualSettings?>(null)
    private var galaxyVisualsSave: kotlinx.coroutines.Job? = null

    /** How the genre galaxy looks, from the map's own settings sheet. */
    val galaxyVisuals: StateFlow<tf.monochrome.android.domain.model.GalaxyVisualSettings> =
        combine(preferences.galaxyVisuals, galaxyVisualsEdit) { saved, edit -> edit ?: saved }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), tf.monochrome.android.domain.model.GalaxyVisualSettings.DEFAULT)

    fun setGalaxyVisuals(settings: tf.monochrome.android.domain.model.GalaxyVisualSettings) {
        val clamped = settings.clamped()
        galaxyVisualsEdit.value = clamped
        galaxyVisualsSave?.cancel()
        galaxyVisualsSave = viewModelScope.launch {
            kotlinx.coroutines.delay(GALAXY_VISUALS_SAVE_MS)
            preferences.setGalaxyVisuals(clamped)
        }
    }

    /**
     * The selected genre's planets and moons: its chart's most popular artists
     * and their charted tracks (see [tf.monochrome.android.ui.discover.galaxy.PlanetSystem]).
     *
     * Waits a moment on each genre first, so flying past one on the way
     * somewhere else — a chip, Surprise, a path step — costs no request. Asks
     * for the chart without the MusicBrainz cross-check: that only reorders,
     * and pays a paced page walk to do it, which the Top 100 can wait for and a
     * glance at a solar system cannot. The repository caches either way.
     */
    /**
     * The selected genre's planets: its chart as a system, each planet sized
     * by its artist's catalogue as those counts come in ([planetFacts]). The
     * counts are asked for as soon as the system is built, so the planets
     * grow to their sizes while you arrive.
     */
    val mapSystem: StateFlow<tf.monochrome.android.ui.discover.galaxy.PlanetSystem?> by lazy {
        combine(mapSystemFromChart, _planetFacts) { system, facts ->
            system?.sizedBy(facts.mapNotNull { (artist, f) -> f.releases?.let { artist to it } }.toMap())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    }

    private val mapSystemFromChart: kotlinx.coroutines.flow.Flow<tf.monochrome.android.ui.discover.galaxy.PlanetSystem?> =
        _mapSelection.map { it?.id }
            .distinctUntilChanged()
            .transformLatest { genreId ->
                emit(null)
                if (genreId == null) return@transformLatest
                kotlinx.coroutines.delay(MAP_SYSTEM_DWELL_MS)
                val chart = runCatching {
                    genreCharts.chart(
                        genreId,
                        tf.monochrome.android.data.charts.ChartWindow.DEFAULT,
                        crossCheck = false,
                    )
                }.getOrNull() ?: return@transformLatest
                val known = _planetFacts.value.mapNotNull { (artist, f) -> f.releases?.let { artist to it } }.toMap()
                val system = tf.monochrome.android.ui.discover.galaxy.PlanetSystem.from(
                    genreId,
                    chart.entries,
                    starRadius = genreStarRadius(genreId),
                    releases = known,
                )
                emit(system)
                system?.let { loadPlanetFacts(it) }
            }

    /**
     * Play one chart row.
     *
     * Resolves through the use case's verifying resolver rather than taking the
     * search backend's first hit — a chart row names a specific record, and a
     * result agreeing on neither artist nor title is not that record.
     */
    /** The most-reached genre's reach: what the map measures every star's size against. */
    private val maxGenreReach: Int by lazy {
        genreGraphRepo.graph.allGenres.maxOfOrNull { it.reach ?: 0 }?.coerceAtLeast(1) ?: 1
    }

    /** A genre's star, the way the map sizes it ([tf.monochrome.android.ui.discover.galaxy.GalaxyScene.prominence]). */
    private fun genreStarRadius(genreId: String): Float {
        val reach = genreGraphRepo.graph[genreId]?.reach ?: 0
        val prominence = kotlin.math.sqrt(reach.toFloat() / maxGenreReach)
        return tf.monochrome.android.ui.discover.galaxy.GalaxyScene.starRadius(prominence)
    }

    /**
     * What each planet shows of its artist — the opening of their bio, and
     * their catalogue's size, which is the planet's — by artist name as the
     * system names them. Filled as they arrive; an artist nothing is known
     * of (or with no Last.fm key) is simply never in it.
     */
    private val _planetFacts = MutableStateFlow<Map<String, tf.monochrome.android.data.charts.ArtistFacts>>(emptyMap())
    val planetFacts: StateFlow<Map<String, tf.monochrome.android.data.charts.ArtistFacts>> = _planetFacts.asStateFlow()
    private val factsAsked = mutableSetOf<String>()

    /**
     * The artists the map has wanted facts for, the most recent last. This
     * ViewModel lives as long as the activity, on purpose, and every system the
     * camera rested on used to add its artists for good; only the
     * [PLANET_FACTS_KEPT] most recently wanted are kept now, and a system come
     * back to after that simply asks again.
     */
    private val factsWanted = LinkedHashSet<String>()

    /** Asks for the facts of [system]'s artists not already known or on their way. */
    private fun loadPlanetFacts(system: tf.monochrome.android.ui.discover.galaxy.PlanetSystem) {
        for (planet in system.planets) {
            val artist = planet.label
            // Wanted again: the newest, so the system on screen is never the one let go.
            factsWanted.remove(artist)
            factsWanted.add(artist)
            if (artist in _planetFacts.value || !factsAsked.add(artist)) continue
            viewModelScope.launch {
                val facts = runCatching { genreCharts.artistFacts(artist) }.getOrNull()
                // Let go while it was on its way: not kept, and free to be asked for again.
                if (facts != null && artist in factsWanted) {
                    _planetFacts.update { it + (artist to facts) }
                } else {
                    factsAsked.remove(artist)
                }
            }
        }
        trimPlanetFacts()
    }

    /** Lets go of the facts of the artists wanted longest ago, past [PLANET_FACTS_KEPT]. */
    private fun trimPlanetFacts() {
        val excess = factsWanted.size - PLANET_FACTS_KEPT
        if (excess <= 0) return
        val gone = factsWanted.take(excess).toSet()
        factsWanted.removeAll(gone)
        factsAsked.removeAll(gone)
        _planetFacts.update { it - gone }
    }

    fun playChartEntry(
        entry: tf.monochrome.android.data.charts.ChartEntry,
        player: tf.monochrome.android.ui.player.PlayerViewModel,
    ) {
        viewModelScope.launch {
            val track = runCatching { genreCharts.resolve(entry) }.getOrNull()
            if (track == null) {
                _mapChartMessage.value = "\"${entry.title}\" isn't in the catalogue"
                return@launch
            }
            player.playUnifiedTrack(track, listOf(track))
        }
    }

    private val _mapChartMessage = MutableStateFlow<String?>(null)

    /** One-shot text for the panel; cleared once shown. */
    val mapChartMessage: StateFlow<String?> = _mapChartMessage.asStateFlow()

    fun consumeMapChartMessage() {
        _mapChartMessage.value = null
    }

    /**
     * How many times a genre has been played from the map this session.
     *
     * Two taps on the same genre used to be two identical queues, in the same
     * order, starting on the same song — which reads as the map being broken
     * rather than as the catalogue being stable. The counter walks the genre's
     * aliases so the underlying search differs too, not just the shuffle.
     */
    private val genrePlays = HashMap<String, Int>()

    /**
     * What "play this genre" should actually queue.
     *
     * The genre's chart comes first, in rank order, so tapping hard techno
     * starts on the record hard techno listeners actually play. The old path —
     * straight to a catalogue search for the genre's name — ranked by how well
     * a *title or album* matched the words "hard techno", which is exactly the
     * query machine-generated filler is built to win. A genre is a property of
     * the music, not a substring of its title.
     *
     * The search pool stays as the fallback for genres no chart source has
     * heard of, where a rough answer still beats silence.
     */
    private suspend fun genreQueue(genreId: String): List<UnifiedTrack> {
        val charted = runCatching { genreCharts.playablePool(genreId) }
            .getOrDefault(emptyList())
        return charted.ifEmpty { genrePool(genreId) }
    }

    /** Every track the catalogue will give us for a genre, in a fresh order each time. */
    private suspend fun genrePool(genreId: String): List<UnifiedTrack> {
        val variation = genrePlays.merge(genreId, 1, Int::plus)!! - 1
        val shelves = runCatching {
            discoveryFeed.buildForGenre(
                genreId = genreId,
                adventure = adventure,
                // A deep single shelf, not several shallow ones: "play this
                // genre" should stay inside the genre, and a wide pool is what
                // makes shuffling it worth anything.
                itemsPerShelf = 40,
                maxShelves = 1,
                variation = variation,
            )
        }.getOrDefault(emptyList())
        return shelves
            .flatMap { it.items }
            .filterIsInstance<DiscoveryItem.TrackItem>()
            .map { it.track }
            .distinctBy { it.id }
            .shuffled()
    }

    /**
     * Play a genre straight from the map.
     *
     * Searches the catalogue for the genre and plays what comes back in a
     * shuffled order, queueing the rest — the same path Flow uses, so leaving
     * the map keeps the music going. This is the "quickly listen to" half of
     * the map; [selectGenre] is the "look into it properly" half.
     */
    fun playGenre(genreId: String, player: tf.monochrome.android.ui.player.PlayerViewModel) {
        val node = genreGraphRepo.graph[genreId] ?: return
        if (_startingGenre.value == genreId) return
        noteGenreVisited(genreId)
        _startingGenre.value = genreId
        viewModelScope.launch {
            try {
                val tracks = genreQueue(genreId)
                // Silence rather than a wrong track: if the catalogue has nothing
                // for this genre there is nothing honest to play.
                tracks.firstOrNull()?.let { player.playUnifiedTrack(it, tracks) }
                // The map stays open, so the panel should reflect what's playing.
                _mapSelection.value = node
            } finally {
                if (_startingGenre.value == genreId) _startingGenre.value = null
            }
        }
    }

    /**
     * Start a radio station from a genre.
     *
     * Seeds the existing station machinery from a random track of that genre
     * and hands over: the station then expands through neighbouring artists
     * and keeps refilling, which is the difference between this and [playGenre]
     * — that plays a finite page of search results, this doesn't end.
     */
    fun radioGenre(genreId: String, player: tf.monochrome.android.ui.player.PlayerViewModel) {
        val node = genreGraphRepo.graph[genreId] ?: return
        if (_startingGenre.value == genreId) return
        noteGenreVisited(genreId)
        _startingGenre.value = genreId
        viewModelScope.launch {
            val tracks = try {
                genreQueue(genreId).take(RADIO_OPENING)
            } finally {
                if (_startingGenre.value == genreId) _startingGenre.value = null
            }
            val seed = tracks.firstOrNull() ?: return@launch
            // A short opening run rather than the whole pool. The station is
            // seeded from one track and then follows *that* track's neighbours,
            // so a handful of genre tracks in front keeps the first stretch
            // sounding like the genre you asked for instead of like whichever
            // artist happened to come up first. The planner treats what's
            // already queued as seen, so it appends rather than repeating them.
            player.playUnifiedTrack(seed, tracks)
            player.startRadioFrom(seed.toLegacyTrack())
            _mapSelection.value = node
        }
    }

    /**
     * Hand a genre to the Discover feed — the map's other exit.
     *
     * Rebuilds the page around that genre and its graph neighbours, and lights
     * the chip rail on the genre's own name so the page says what it is
     * showing rather than silently changing under the listener.
     */
    fun selectGenre(genreId: String) {
        val node = genreGraphRepo.graph[genreId] ?: return
        noteGenreVisited(genreId)
        _selectedGenreId.value = genreId
        rebuild(label = node.name)
    }

    private val _selectedGenreId = MutableStateFlow<String?>(null)

    fun refresh() {
        _refreshing.value = true
        onShown()
        loadRadar(force = true)
        // The gesture means "go and look again", so the pages built earlier
        // stop counting. Without this the restore path would hand the same
        // page straight back and pull-to-refresh would be a spinner that
        // changed nothing.
        builtPages.clear()
        selectChip(_selectedChip.value)
    }

    /**
     * Deal a different hand. Rotates the seed offset and rebuilds, so asking
     * twice doesn't produce the same page.
     */
    fun showSomethingElse() {
        rotation++
        // Dismissals are a judgement on what was on screen, not on the feed as
        // a whole — clearing them here is what makes this "something else"
        // rather than "the same thing minus what I rejected".
        _dismissedShelves.value = emptySet()
        _dismissedItems.value = emptySet()
        selectChip(_selectedChip.value)
    }

    /** Wave one card away. */
    fun dismissItem(key: String) {
        _dismissedItems.value = _dismissedItems.value + key
    }

    /** Wave a whole shelf away. */
    fun dismissShelf(id: String) {
        _dismissedShelves.value = _dismissedShelves.value + id
    }

    /**
     * The personalized feed, with the listener's own favourites pinned to the
     * front. Favourites come from the local database rather than the network,
     * so the page has something real on it before any Qobuz call returns.
     */
    /**
     * The part of "For you" that needs no network: the tracks already hearted.
     *
     * Split out from the feed proper so it can be on screen before the first
     * catalogue request comes back. It is a local database read — making the
     * page wait for six concurrent chart builds before showing it was spending
     * someone's attention on nothing.
     */
    private suspend fun favouritesShelf(): List<DiscoveryShelf> {
        val favourites = libraryRepository.getFavoriteTracks().first()
            .take(SHELF_SIZE)
            .map { DiscoveryItem.TrackItem(it.toUnifiedTrackAuto(qobuzIdRegistry)) }
            // Same reason as DiscoveryFeedUseCase.toShelf: the row is keyed on
            // the card key, and a duplicate key crashes the list.
            .distinctBy { it.key }

        val shelf = favourites.takeIf { it.isNotEmpty() }?.let {
            DiscoveryShelf(
                id = "favorites",
                title = tf.monochrome.android.domain.model.ShelfPhrase.FromYourFavorites.english(),
                reason = tf.monochrome.android.domain.model.ShelfPhrase.TracksYouHearted.english(),
                items = it,
                titleLine = tf.monochrome.android.domain.model.ShelfLine(tf.monochrome.android.domain.model.ShelfPhrase.FromYourFavorites),
                reasonLine = tf.monochrome.android.domain.model.ShelfLine(tf.monochrome.android.domain.model.ShelfPhrase.TracksYouHearted),
            )
        }

        return listOfNotNull(shelf)
    }

    /**
     * Load the artists that count as familiar for the "For you" sort.
     *
     * Down here with the build below for the same reason: an init block runs
     * where it is written, and this one's body starts inline in the
     * constructor. Nothing it touches can be declared after it if it is the
     * last thing in the class.
     */
    init {
        viewModelScope.launch {
            _familiarArtists.value = runCatching {
                libraryRepository.getSeedArtistNames(FAMILIAR_ARTISTS)
                    .map { it.lowercase() }
                    .toSet()
            }.getOrDefault(emptySet())
        }
    }

    /**
     * Build the first page.
     *
     * Deliberately the last thing in the class. [rebuild] launches on
     * viewModelScope, which dispatches on Dispatchers.Main.immediate, and a
     * ViewModel is constructed on the main thread — so that launch does not get
     * posted for later, it runs inline inside this constructor until it
     * suspends. Everything it touches on the way has to be initialized already,
     * and the only way to guarantee that for a class this size is to start it
     * once every property above has run. See the note beside [exhaustedShelves].
     */
    init {
        // After the feed's first page, never alongside it: the radar is two
        // dozen requests and the first shelf should not wait on any of them.
        viewModelScope.launch {
            _loading.first { !it }
            loadRadar()
        }
    }

    init {
        selectChip(null)
    }

    private companion object {
        /**
         * Cards per shelf. Also what "See All" opens onto, which is why it is
         * not smaller: twelve was a comfortable carousel and a disappointing
         * grid, and it capped a genre at twelve tracks in total because nothing
         * could page past the first shelf.
         */
        const val SHELF_SIZE = 20

        /** Genre tracks played ahead of a station, to anchor it in the genre. */
        const val RADIO_OPENING = 6

        /** How many library artists count as "familiar" for the For you sort. */
        const val FAMILIAR_ARTISTS = 60

        /**
         * How many built pages to keep. Enough to cover the chips a session
         * actually moves between, and small enough that it is a handful of
         * rows rather than a copy of the catalogue.
         */
        private const val MAX_REMEMBERED_PAGES = 8

        /** Seed rotation per page of the personalized feed. */
        const val PAGE_ROTATION = 3

        /** How long the map stays on a genre before its planets are fetched. */
        const val MAP_SYSTEM_DWELL_MS = 700L

        /** How many artists' planet facts are kept ([factsWanted]): at six planets a system, about sixteen systems. */
        const val PLANET_FACTS_KEPT = 100

        /** How long after the last change to the galaxy's look it is saved. */
        const val GALAXY_VISUALS_SAVE_MS = 350L
    }
}
