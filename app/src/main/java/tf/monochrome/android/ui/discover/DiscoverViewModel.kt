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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.R
import tf.monochrome.android.audio.tempo.SoundIndex
import tf.monochrome.android.domain.model.ArtistIdentity
import tf.monochrome.android.domain.model.MusicRequest
import tf.monochrome.android.domain.model.route
import tf.monochrome.android.domain.model.RecordingSet
import tf.monochrome.android.domain.usecase.genreResults
import tf.monochrome.android.domain.usecase.requestMix
import tf.monochrome.android.data.charts.GalaxyCatalog
import tf.monochrome.android.data.charts.GalaxyTracks
import tf.monochrome.android.data.charts.MapSongs
import tf.monochrome.android.data.charts.filledWith
import kotlinx.coroutines.flow.catch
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
import tf.monochrome.android.domain.model.DiscoverMix
import tf.monochrome.android.domain.model.SwipeDeck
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
import tf.monochrome.android.domain.usecase.recordedYears
import tf.monochrome.android.domain.usecase.unlessAllOf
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
 * [Missing] is a real state and not an error: the smaller genres often are
 * documented nowhere that could be verified, and the panel says so rather than
 * spinning forever or inventing a paragraph.
 */
/** What the map's panel knows about the selected genre's chart right now. */
sealed interface GenreChartState {
    data object Idle : GenreChartState
    data object Loading : GenreChartState
    data class Ready(val chart: GalaxyTracks) : GenreChartState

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
    private val galaxyCatalog: GalaxyCatalog,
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
    @Volatile private var rotation = 0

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
        clearRequest()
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
     * the search, so the row is a way into every genre rather than a fixed
     * shortlist of the handful already visited.
     */
    val genreSuggestions: StateFlow<Pair<String, List<GenreRailItem>>> =
        combine(
            preferences.discoveryHeartedGenres,
            preferences.discoveryRecentGenres,
            _genreQuery,
        ) { hearted, recent, query ->
            val graph = genreGraphRepo.graph
            query to if (query.isBlank()) {
                val heartedNodes = hearted.mapNotNull { graph[it] }.sortedBy { it.name }
                    .map { GenreRailItem(it, hearted = true) }
                val recentNodes = recent.filterNot { it in hearted }.mapNotNull { graph[it] }
                    .map { GenreRailItem(it, hearted = false) }
                (heartedNodes + recentNodes).distinctBy { it.node.id }
            } else {
                genreSearch.search(query).map { GenreRailItem(it, hearted = it.id in hearted) }
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, "" to emptyList())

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
        val day = LocalDate.now().toEpochDay()
        if (_day.value != day) {
            _day.value = day
            builtPages.clear()
            if (_selectedChip.value == null && _selectedMoods.value.isEmpty()) rebuild()
        }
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

    private val taste = combine(
        libraryRepository.discoverPlays().distinctUntilChanged(),
        libraryRepository.getFavoriteTracks(), libraryRepository.getFavoriteArtists(), anchors, _day,
    ) { plays, likes, follows, genres, _ ->
        DiscoverMix.learn(
            plays.map { DiscoverMix.Play(it.artistName, it.title, it.playedAt) },
            likes.map { it.displayArtist to it.title }, follows.map { it.name },
            genres, System.currentTimeMillis(),
        )
    }.catch { emit(DiscoverMix.Taste()) }.flowOn(Dispatchers.Default)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000, 0), replay = 1)

    private val skips = combine(deckStore.state, _day) { state, day ->
        SwipeDeck.liveSkips((state ?: deckStore.load()).skipped, day).keys
    }.distinctUntilChanged()

    private val _lastHidden = MutableStateFlow<String?>(null)
    internal val lastHidden = _lastHidden.asStateFlow()

    internal fun hideFromMix(track: UnifiedTrack) {
        val key = SwipeDeck.trackKey(track)
        viewModelScope.launch {
            val day = LocalDate.now().toEpochDay()
            deckStore.update { state ->
                state.copy(skipped = SwipeDeck.liveSkips(mapOf(key to day) + (state.skipped - key), day))
            }
            _lastHidden.value = key
        }
    }

    internal fun undoMixHide() {
        val key = _lastHidden.value ?: return
        viewModelScope.launch {
            deckStore.update { it.copy(skipped = it.skipped - key) }
            _lastHidden.value = null
        }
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
        combine(_shelves, _dismissedItems, _dismissedShelves, sort, taste) {
            shelves, items, hiddenShelves, order, profile ->
            val familiar = profile.artists.take(FAMILIAR_ARTISTS).map { it.lowercase() }.toSet()
            val seen = RecordingSet()
            val kept = shelves
                .filterNot { it.id in hiddenShelves }
                .map { shelf -> shelf.copy(items = shelf.items.filterNot {
                    it.key in items || (it is DiscoveryItem.TrackItem && shelf.id != "favorites" && !seen.add(it.track))
                }) }
                .filter { it.items.isNotEmpty() }
            // Sorting last, and here rather than in the builder: it reorders
            // what has already been fetched, so changing it is instant and
            // costs no round trip. Qobuz ranks a genre search one way and one
            // way only — "the newest drum & bass" is not a question it answers.
            val albums = kept.filter { it.id.startsWith("new_from_") }
            val rows = if (albums.isEmpty() || "artist_picks" in hiddenShelves) {
                kept - albums.toSet()
            } else {
                // One row across artists, with an equal first turn for each artist.
                val tracks = (0 until albums.maxOf { it.items.size }).flatMap { i ->
                    albums.mapNotNull { it.items.getOrNull(i) }
                }
                buildList {
                    for (row in kept) when {
                        row == albums.first() -> add(DiscoveryShelf("artist_picks", "From your artists", items = tracks))
                        row !in albums -> add(row)
                    }
                }
            }
            DiscoverySort.apply(rows, order, familiar)
            // Eagerly for the same reason as flowTracks below: a See All grid
            // reached on a restored back stack would otherwise read the initial
            // empty list and report the shelf missing.
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    internal data class Reason(@androidx.annotation.StringRes val text: Int, val argument: String? = null)
    internal data class Answer(
        val tracks: List<UnifiedTrack> = emptyList(),
        val loading: Boolean = true,
        val failed: Boolean = false,
        val estimated: Boolean = false,
        val subject: String = "",
        val requested: Int? = null,
        val bpmFilter: Boolean = false,
        val reasons: Map<String, Reason> = emptyMap(),
        val unsupported: Boolean = false,
        val missingAudio: Boolean = false,
        val genreRequest: Boolean = false,
        val combinedGenreId: String? = null,
        /** The years a genre was searched in; null for all of them. */
        val years: IntRange? = null,
    )

    // Share decoded history between the immediately playable shortcuts and the mix.
    private val replays = libraryRepository.discoverReplays().flowOn(Dispatchers.Default)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5000), replay = 1)

    internal val quickPicks = combine(replays, _dismissedItems) { songs, hidden ->
        val seen = RecordingSet()
        songs.asSequence().filter { "t:" + it.id !in hidden && seen.add(it) }.distinctBy { it.artistName.lowercase() }.take(4).toList()
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    internal var lastPrompt = ""
        private set
    private val _queued = MutableStateFlow(false)
    internal val queued = _queued.asStateFlow()

    internal fun queueAnswer(ready: Answer, player: tf.monochrome.android.ui.player.PlayerViewModel) {
        if (answer.value !== ready || ready.loading || _queued.value) return
        player.addUnifiedToQueue(ready.tracks)
        _queued.value = true
    }

    internal fun playAnswer(
        ready: Answer, song: UnifiedTrack, player: tf.monochrome.android.ui.player.PlayerViewModel,
    ) {
        // A provider may have appended a batch since the tap was drawn.
        val current = answer.value ?: return
        if (current !== ready && (ready.combinedGenreId == null ||
            ready.combinedGenreId != current.combinedGenreId || song !in current.tracks)) return
        player.playUnifiedTrack(song, current.tracks)
        if (!current.loading) {
            _queued.value = true
            return
        }
        // Early play starts immediately. Append only to that same untouched queue.
        val job = requestJob ?: return
        val started = player.queue.value
        viewModelScope.launch {
            job.join()
            val final = answer.value ?: return@launch
            if (requestJob !== job || job.isCancelled || player.queue.value !== started ||
                final.tracks.take(current.tracks.size) != current.tracks || _queued.value) return@launch
            player.addUnifiedToQueue(final.tracks.drop(current.tracks.size))
            _queued.value = true
        }
    }
    internal enum class Save { IDLE, BUSY, SAVED, ERROR }
    private val _save = MutableStateFlow(Save.IDLE)
    internal val save = _save.asStateFlow()
    internal fun saveAnswer() {
        val ready = answer.value ?: return
        if (ready.loading || ready.tracks.isEmpty() || save.value == Save.BUSY || save.value == Save.SAVED) return
        val name = ready.subject.ifBlank { lastPrompt.trim() }
        _save.value = Save.BUSY
        viewModelScope.launch {
            val state = try {
                val id = libraryRepository.createPlaylist(name)
                val added = libraryRepository.addTracksToPlaylist(id, ready.tracks.map { it.toLegacyTrack() })
                if (added > 0) Save.SAVED else Save.ERROR
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Save.ERROR
            }
            if (answer.value === ready) _save.value = state
        }
    }

    private var requestJob: Job? = null
    private val _answer = MutableStateFlow<Answer?>(null)
    internal val answer = _answer.asStateFlow()

    // Keep only the last successful intent and bounded exclusions. No transcript on disk.
    private var previous: MusicRequest? = null
    private var offered = emptyList<String>()

    internal fun clearRequest() {
        previous = null
        offered = emptyList()
        cancelRequest()
    }

    internal fun cancelRequest() {
        requestJob?.cancel()
        lastPrompt = ""
        _queued.value = false
        _save.value = Save.IDLE
        _answer.value = null
    }

    /**
     * The years genres are played from, where there are pills to say so: the
     * genre page, and the map's Play, Tracks and the songs its Radio opens with.
     * Null for all. Kept from one genre to the next while the app is open,
     * since the years are what is being explored. Not stored: an old filter
     * nobody remembers setting would look like missing music.
     */
    private val _era = MutableStateFlow<IntRange?>(null)
    val era: StateFlow<IntRange?> = _era.asStateFlow()

    /** The years to play [node] from: null for all of them, or when [era] leaves nothing of it out. */
    internal fun yearsFor(node: GenreNode, era: IntRange? = _era.value): IntRange? =
        era?.unlessAllOf(node.recordedYears(java.time.Year.now().value))

    /** Only says so: the page that shows a genre looks again itself ([searchYearsAgain]), when it is the one on screen. */
    fun setEra(years: IntRange?) { _era.value = years }

    /** The genre page's [node] in the years as they are now, if it shows others. */
    internal suspend fun searchYearsAgain(node: GenreNode) {
        if (answer.value?.combinedGenreId != node.id || answer.value?.years == yearsFor(node)) return
        // The years may still be on their way somewhere, a step at a time.
        kotlinx.coroutines.delay(ERA_SETTLE_MS)
        searchGenre(node, lastPrompt.ifBlank { node.name }, again = true)
    }

    internal fun searchGenre(node: GenreNode, query: String = node.name, again: Boolean = false) {
        if (!again && answer.value?.combinedGenreId == node.id && answer.value?.failed == false &&
            (answer.value?.loading == true || !answer.value?.tracks.isNullOrEmpty())) {
            lastPrompt = query
            return
        }
        clearRequest()
        lastPrompt = query
        val years = yearsFor(node)
        var page = Answer(subject = node.name, genreRequest = true, combinedGenreId = node.id, years = years)
        _answer.value = page
        requestJob = viewModelScope.launch {
            val failed = try {
                withTimeoutOrNull(18_000L) {
                    genreCharts.searchGenre(node.id, years = years).flowOn(Dispatchers.IO).collect { songs ->
                        currentCoroutineContext().ensureActive()
                        if (page.tracks.isEmpty() && !again) noteGenreVisited(node.id)
                        page = page.copy(tracks = songs)
                        _answer.value = page
                    }
                } == null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                true
            }
            currentCoroutineContext().ensureActive()
            _answer.value = page.copy(loading = false, failed = failed && page.tracks.isEmpty())
        }
    }

    internal fun ask(text: String) {
        cancelRequest()
        lastPrompt = text
        val request = MusicRequest.parse(text, previous).copy(sounds = SoundIndex.snapshot)
        val excluded = if (request.more) offered else emptyList()
        if (request.query.isBlank()) {
            _answer.value = Answer(loading = false, unsupported = request.filters.unavailable)
            return
        }
        _answer.value = Answer(subject = request.title)
        requestJob = viewModelScope.launch {
            val intent = withContext(Dispatchers.Default) { request.route(genreGraph) }
            val combinedId = intent.genre?.let { "request:$text" }
            val pending = Answer(combinedGenreId = combinedId, subject = request.title)
            _answer.value = pending
            var first: UnifiedTrack? = null
            val partial = mutableListOf<UnifiedTrack>()
            suspend fun preview(song: UnifiedTrack) {
                withContext(Dispatchers.Main.immediate) {
                    if (first == null) {
                        first = song
                        _answer.value = pending.copy(tracks = listOf(song))
                    }
                }
            }
            var estimated = false
            var subject = request.query
            var genreRequest = false
            var profile = DiscoverMix.Taste()
            val labels = java.util.concurrent.ConcurrentHashMap<String, String>()
            val preferSound = request.filters.kick || request.filters.energy != 0
            fun explain(songs: List<UnifiedTrack>, index: Int): Reason {
                val track = songs[index]
                val sound = request.sounds[track.id]
                val prior = songs.getOrNull(index - 1)
                val seed = songs.first()
                val artist = ArtistIdentity.key(track.artistName)
                val chart = labels[track.id]
                return when {
                    request.gems -> Reason(R.string.ask_gem)
                    request.album -> Reason(R.string.ask_album)
                    index == 0 && chart == null && !request.more -> Reason(R.string.ask_seed)
                    estimated && sound?.bpm != null -> Reason(R.string.ask_bpm, request.bpm(track).toString())
                    request.filters.kick && sound != null && sound.kick >= .48f -> Reason(R.string.ask_kick)
                    request.filters.energy > 0 && sound != null && sound.energy >= .75f -> Reason(R.string.ask_high)
                    request.filters.energy < 0 && sound != null && sound.energy < .55f -> Reason(R.string.ask_low)
                    index > 0 && chart == null && !request.more && sound != null &&
                        (request.sounds[seed.id]?.similarity(sound) ?: 0f) >= .65f -> Reason(R.string.ask_similar, seed.title)
                    prior != null && (ArtistIdentity.key(prior.artistName) to artist) in profile.transitions ->
                        Reason(R.string.ask_transition)
                    SwipeDeck.trackKey(track).substringBefore('|') in profile.affinity -> Reason(R.string.ask_affinity)
                    chart != null -> Reason(R.string.ask_chart, chart)
                    else -> Reason(R.string.ask_related, subject)
                }
            }
            fun finish(songs: List<UnifiedTrack>, failed: Boolean) {
                if (songs.isNotEmpty()) {
                    previous = request.copy(sounds = emptyMap())
                    offered = (excluded + songs.flatMap { listOf(it.id, SwipeDeck.trackKey(it)) }).takeLast(240)
                    if (combinedId == null) lastPrompt = ""
                }
                _answer.value = pending.copy(tracks = songs, loading = false, failed = failed, estimated = estimated,
                    subject = subject, requested = request.count.takeUnless { request.fullAlbum },
                    bpmFilter = request.bpmRange != null, genreRequest = genreRequest,
                    reasons = songs.indices.associate { songs[it].id to explain(songs, it) },
                    missingAudio = preferSound && songs.any { it.id !in request.sounds })
            }
            try {
                val result = withTimeoutOrNull(10_000L) {
                    profile = taste.first()
                    val blocked = skips.first() + excluded + _dismissedItems.value.map { it.removePrefix("t:") }
                    withContext(Dispatchers.IO) {
                        val (genre, mood, secondary) = intent
                        subject = if (secondary != null) request.title else genre?.name ?: mood?.label ?: request.query
                        estimated = request.bpmRange != null || (request.pace != 0 &&
                            (request.refinement || genre != null || mood != null))
                        if (genre != null || mood != null) {
                            genreRequest = true
                            val nodes = if (genre != null) listOfNotNull(genre, secondary)
                                else genreGraph.genresForMood(requireNotNull(mood).id, limit = 2).map { it.node }
                            val mode = if (request.discovery) DiscoverMix.Mode.EXPLORE else DiscoverMix.Mode.DAILY
                            fun rank(songs: List<UnifiedTrack>): List<UnifiedTrack> {
                                val rows = songs.chunked(40).map { batch ->
                                    DiscoveryShelf("ask", request.title, items = batch.map { DiscoveryItem.TrackItem(it) })
                                }
                                val ranked = DiscoverMix.select(rows, emptyList(), profile, mode,
                                    blocked, _day.value, limit = songs.size, request = request).map { it.track }
                                return if (estimated) request.byTempo(ranked, genre) else ranked
                            }
                            // Keep the first playable pick stable. Tempo requests need the pool for comparison.
                            val onResolved: suspend (UnifiedTrack) -> Unit = { track ->
                                if (request.accepts(track)) {
                                    synchronized(partial) { partial.add(track) }
                                    if (!estimated && !preferSound && _answer.value?.tracks?.isEmpty() == true &&
                                        rank(listOf(track)).isNotEmpty()) preview(track)
                                }
                            }
                            suspend fun loadPool() = kotlinx.coroutines.coroutineScope {
                                nodes.map { node -> async {
                                    val record: suspend (UnifiedTrack) -> Unit = { track ->
                                        labels.putIfAbsent(track.id, node.name)
                                        onResolved(track)
                                    }
                                    val depth = ((request.count + nodes.size - 1) / nodes.size +
                                        if (request.more || request.discovery || request.bpmRange != null ||
                                            request.filters.years != null || request.filters.instrumental) 10 else 2).coerceAtMost(40)
                                    if (genre == null) {
                                        genreCharts.playablePool(node.id, depth = depth,
                                            skip = if (request.more) excluded.size / (2 * nodes.size) else 0,
                                            overread = 2, onResolved = record)
                                        return@async
                                    }
                                    val results = if (request.germanArtists && node == genre) {
                                        val entries = galaxyCatalog.tracks(node)?.entries.orEmpty().filter {
                                            it.artistArea?.lowercase() in setOf("germany", "de", "deutschland", "allemagne")
                                        }
                                        val skip = if (request.more) excluded.size / 2 else 0
                                        val candidates = entries.drop(skip).take(depth * 2)
                                        genreResults { service, publish ->
                                            if (catalogs.available(service)) {
                                                genreCharts.resolvePool(node.id, candidates, depth,
                                                    onResolved = { publish(listOf(it)) }, source = catalogs.of(service))
                                            }
                                        }
                                    } else {
                                        genreCharts.searchGenre(node.id, page = if (request.more) 1 else 0)
                                    }
                                    // Each snapshot extends the last one. Rank each recording once.
                                    var count = 0
                                    results.collect { page ->
                                        for (i in count until page.size) record(page[i])
                                        count = page.size
                                    }
                                } }.awaitAll()
                            }
                            withTimeoutOrNull(8000L) { loadPool() }
                            val order = rank(synchronized(partial) { partial.toList() })
                            val lead = first
                            if (lead == null) order.take(request.count)
                            else (listOf(lead) + order.filter { it.id != lead.id &&
                                SwipeDeck.trackKey(it) != SwipeDeck.trackKey(lead) &&
                                (lead.isrc.isNullOrBlank() || !lead.isrc.equals(it.isrc, true))
                            }).take(request.count)
                        } else catalogs.current().requestMix(request, profile, blocked, ::preview)
                    }
                }
                currentCoroutineContext().ensureActive()
                finish(result ?: listOfNotNull(first), result == null && first == null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                finish(listOfNotNull(first), first == null)
            }
        }
    }

    internal data class MixPage(
        val mode: DiscoverMix.Mode = DiscoverMix.Mode.DAILY,
        val picks: List<DiscoverMix.Pick> = emptyList(),
    )

    private val mixMode = MutableStateFlow(DiscoverMix.Mode.DAILY)
    internal fun selectMix(mode: DiscoverMix.Mode) { mixMode.value = mode }

    private val mixSettings = combine(mixMode, _day, _dismissedItems, skips) { mode, day, dismissed, skipped ->
        Triple(mode, day, skipped + dismissed.map { it.removePrefix("t:") })
    }

    internal val mix = combine(
        visibleShelves, replays, taste, mixSettings,
    ) { shelves, replays, profile, settings ->
        val (mode, day, blocked) = settings
        MixPage(mode, DiscoverMix.select(shelves, replays, profile, mode, blocked, day * 31 + rotation))
    }.flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000, 0), MixPage())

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
        if (_selectedChip.value != label) _refreshing.value = false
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
            if (!_refreshing.value) _shelves.value = emptyList()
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
                        artists = taste.first().artists, anchors = taste.first().genres, day = _day.value,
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
                if (leading.isNotEmpty() && !_refreshing.value) _shelves.value = leading

                // Append in completion order. A slow response must never insert a
                // new row above the cover someone is reaching for.
                val slots = linkedMapOf<Int, DiscoveryShelf>()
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
                if (slots.isEmpty() && seed != null && genreId == null && moodId == null && moods.isEmpty()) {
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
                artists = taste.first().artists, anchors = taste.first().genres, day = _day.value,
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
     * Which songs the map lists, plays and makes planets of. Kept from genre
     * to genre while the app is open, and the top songs again the next time.
     */
    private val _mapSongs = MutableStateFlow(MapSongs.TOP)
    val mapSongs: StateFlow<MapSongs> = _mapSongs.asStateFlow()

    fun setMapSongs(songs: MapSongs) { _mapSongs.value = songs }

    /** The list under the map for certain years: what Play would play. */
    private suspend fun tracksOf(genreId: String, years: IntRange): GalaxyTracks? = try {
        kotlinx.coroutines.delay(ERA_SETTLE_MS)
        genreCharts.fromYears(genreId, years, ERA_QUEUE)?.let {
            GalaxyTracks(
                it.mapIndexed { i, t -> t.asEntry(i + 1) },
                catalogs.currentService().label,
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun galaxyTracks(genreId: String, songs: MapSongs): GalaxyTracks? {
        val node = genreGraphRepo.graph[genreId] ?: return null
        return try {
            when (songs) {
                MapSongs.TOP -> topSongs(node)
                MapSongs.DISCOVER -> galaxyCatalog.tracks(node)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    /**
     * The genre's top songs. A small genre's few, or none because the services
     * that count did not answer, are filled up with its artists' best known
     * songs in the listener's own catalogue.
     */
    private suspend fun topSongs(node: GenreNode): GalaxyTracks? {
        val top = galaxyCatalog.top(node, numberedArtists(node.id))
        if (top != null && top.entries.size >= tf.monochrome.android.data.charts.FEW_SONGS) return top
        val more = genreCharts.ownTracks(node.id, depth = 24).map { it.asEntry() }
        return top.filledWith(more, catalogs.currentService().label)
    }

    private fun UnifiedTrack.asEntry(rank: Int = 0) =
        tf.monochrome.android.data.charts.ChartEntry(rank, title, artistName, artworkUrl = artworkUri)

    /** Off the main thread: the first time reads the file they are in. */
    private suspend fun numberedArtists(genreId: String) = withContext(Dispatchers.IO) { genreGraphRepo.numberedArtistsOf(genreId) }

    /** The list, planets and Play share the same songs. Resolution is deferred until playback. */
    val mapChart: StateFlow<GenreChartState> =
        combine(_mapSelection, _mapChartOpen, _era, _mapSongs) { node, open, era, songs ->
            // Certain years have one list, whichever was chosen for all of them.
            node?.takeIf { open }?.let { yearsFor(it, era).let { years -> Triple(it.id, years, songs.takeIf { years == null }) } }
        }
            .distinctUntilChanged()
            .transformLatest { asked ->
                if (asked == null) {
                    emit(GenreChartState.Idle)
                    return@transformLatest
                }
                emit(GenreChartState.Loading)
                val (genreId, years, songs) = asked
                val chart = if (years == null) galaxyTracks(genreId, songs ?: MapSongs.TOP) else tracksOf(genreId, years)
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
     * Whether the genre map is the 3D galaxy rather than the flat map: where
     * the listener left it. Read from the start, so the map opens as the right one.
     */
    val map3d: StateFlow<Boolean> = preferences.genreMap3d.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setMap3d(on: Boolean) {
        viewModelScope.launch { preferences.setGenreMap3d(on) }
    }

    /** Wait briefly before loading a system, so tapping through the sky does not start a request per star. */
    val mapSystem: StateFlow<tf.monochrome.android.ui.discover.galaxy.PlanetSystem?> by lazy {
        combine(mapSystemFromChart, _planetFacts) { system, facts ->
            system?.sizedBy(facts.mapNotNull { (artist, f) -> f.releases?.let { artist to it } }.toMap())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    }

    private val _missingSystem = MutableStateFlow<String?>(null)
    val missingSystem = _missingSystem.asStateFlow()

    private val mapSystemFromChart: kotlinx.coroutines.flow.Flow<tf.monochrome.android.ui.discover.galaxy.PlanetSystem?> =
        combine(_mapSelection, _mapSongs) { node, songs -> node?.id to songs }
            .distinctUntilChanged()
            .transformLatest { (genreId, songs) ->
                emit(null)
                _missingSystem.value = null
                if (genreId == null) return@transformLatest
                kotlinx.coroutines.delay(MAP_SYSTEM_DWELL_MS)
                val chart = galaxyTracks(genreId, songs)
                if (chart == null || chart.entries.isEmpty()) {
                    _missingSystem.value = genreId
                    return@transformLatest
                }
                // How much each artist has made is the size of their planet. The top songs come with it.
                val known = _planetFacts.value.mapNotNull { (artist, f) -> f.releases?.let { artist to it } }.toMap() +
                    if (songs == MapSongs.TOP) numberedArtists(genreId).filter { it.records > 0 }.associate { it.name to it.records } else emptyMap()
                val system = tf.monochrome.android.ui.discover.galaxy.PlanetSystem.from(
                    genreId,
                    chart.entries,
                    starRadius = genreStarRadius(genreId),
                    releases = known,
                )
                emit(system)
                system?.let { loadPlanetFacts(it, chart) }
            }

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

    /** Origin from the batch metadata, catalogue size from the same artist's MusicBrainz id. */
    private val _planetFacts = MutableStateFlow<Map<String, tf.monochrome.android.data.charts.ArtistFacts>>(emptyMap())
    val planetFacts: StateFlow<Map<String, tf.monochrome.android.data.charts.ArtistFacts>> = _planetFacts.asStateFlow()

    /**
     * The artists the map has wanted facts for, the most recent last. This
     * ViewModel lives as long as the activity, on purpose, and every system the
     * camera rested on used to add its artists for good; only the
     * [PLANET_FACTS_KEPT] most recently wanted are kept now, and a system come
     * back to after that simply asks again.
     */
    private val factsWanted = LinkedHashSet<String>()

    /** Asks for the facts of [system]'s artists not already known or on their way. */
    private suspend fun loadPlanetFacts(system: tf.monochrome.android.ui.discover.galaxy.PlanetSystem, chart: GalaxyTracks) {
        for (planet in system.planets) {
            val artist = planet.label
            // Wanted again: the newest, so the system on screen is never the one let go.
            factsWanted.remove(artist)
            factsWanted.add(artist)
            trimPlanetFacts()
            val entry = chart.entries.firstOrNull { it.artistName == artist } ?: continue
            if (artist in _planetFacts.value) continue
            // This belongs to transformLatest. Leaving the star cancels pending catalogue lookups.
            val facts = genreCharts.artistFacts(entry) ?: continue
            _planetFacts.update { it + (artist to facts) }
        }
    }

    /** Lets go of the facts of the artists wanted longest ago, past [PLANET_FACTS_KEPT]. */
    private fun trimPlanetFacts() {
        val excess = factsWanted.size - PLANET_FACTS_KEPT
        if (excess <= 0) return
        val gone = factsWanted.take(excess).toSet()
        factsWanted.removeAll(gone)
        _planetFacts.update { it - gone }
    }

    fun playChartEntry(
        entry: tf.monochrome.android.data.charts.ChartEntry,
        player: tf.monochrome.android.ui.player.PlayerViewModel,
    ) {
        viewModelScope.launch {
            val track = runCatching { genreCharts.resolve(entry) }.getOrNull()
            if (track == null) {
                _mapChartMessage.value = tf.monochrome.android.ui.components.UiText.Res(R.string.not_in_catalogue, listOf(entry.title))
                return@launch
            }
            player.playUnifiedTrack(track, listOf(track))
        }
    }

    private val _mapChartMessage = MutableStateFlow<tf.monochrome.android.ui.components.UiText?>(null)

    /** One-shot text for the panel; cleared once shown. */
    val mapChartMessage: StateFlow<tf.monochrome.android.ui.components.UiText?> = _mapChartMessage.asStateFlow()

    fun consumeMapChartMessage() {
        _mapChartMessage.value = null
    }

    /** Only resolve real artist/title pairs. Never call the feed's tag-chart fallback from the map. */
    private suspend fun genreQueue(genreId: String, years: IntRange?): List<UnifiedTrack> {
        var unreachable = years == null
        val tracks = try {
            if (years != null) {
                genreCharts.fromYears(genreId, years, ERA_QUEUE) ?: emptyList<UnifiedTrack>().also { unreachable = true }
            } else {
                genreCharts.resolvePool(genreId, galaxyTracks(genreId, _mapSongs.value)?.entries.orEmpty(), depth = 24)
                    // Nothing named, or nothing of it in the catalogue: the artists chosen for the genre.
                    .ifEmpty { genreCharts.ownTracks(genreId, depth = 24) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            unreachable = true
            emptyList()
        }
        if (tracks.isEmpty()) {
            _mapChartMessage.value = if (years == null || unreachable) {
                tf.monochrome.android.ui.components.UiText.Res(R.string.error_play_tracks)
            } else {
                tf.monochrome.android.ui.components.UiText.Res(
                    R.string.era_empty, listOf(genreGraphRepo.graph[genreId]?.name.orEmpty(), years.first, years.last),
                )
            }
        }
        return tracks
    }

    /** The queue being found: of which genre, years and songs, and the work, to let go of for another. */
    private var starting: Pair<Triple<String, IntRange?, MapSongs>, Job>? = null

    /**
     * Runs [play] as the start of [genreId] in [years]. Asked for the same
     * again while it is on its way, there is nothing to do; asked for another
     * genre, or the same one in other years, the one on its way is let go of,
     * or it would start playing over what was asked for last.
     */
    private fun startGenre(genreId: String, years: IntRange?, play: suspend () -> Unit) {
        if (genreGraphRepo.graph[genreId] == null) return
        val asked = Triple(genreId, years, _mapSongs.value)
        starting?.let { (of, job) ->
            if (job.isActive && of == asked) return
            job.cancel()
        }
        noteGenreVisited(genreId)
        val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                play()
            } finally {
                if (starting?.second === currentCoroutineContext()[Job]) {
                    starting = null
                    _startingGenre.value = null
                }
            }
        }
        starting = asked to job
        _startingGenre.value = genreId
        job.start()
    }

    /** [years] are the caller's to give: only where the listener can see them. */
    fun playGenre(genreId: String, player: tf.monochrome.android.ui.player.PlayerViewModel, years: IntRange? = null) =
        startGenre(genreId, years) {
            val tracks = genreQueue(genreId, years)
            // Silence rather than a wrong track: if the catalogue has nothing
            // for this genre there is nothing honest to play.
            tracks.firstOrNull()?.let { player.playUnifiedTrack(it, tracks) }
        }

    /**
     * Start a radio station from a genre.
     *
     * Seeds the existing station machinery from a random track of that genre
     * and hands over: the station then expands through neighbouring artists
     * and keeps refilling, which is the difference between this and [playGenre]
     * — that plays a finite page of search results, this doesn't end.
     */
    fun radioGenre(genreId: String, player: tf.monochrome.android.ui.player.PlayerViewModel, years: IntRange? = null) =
        startGenre(genreId, years) {
            // Dealt, or every station from a genre would open with its one most played song.
            val tracks = genreQueue(genreId, years).shuffled().take(RADIO_OPENING)
            val seed = tracks.firstOrNull() ?: return@startGenre
            // A short opening run rather than the whole pool. The station is
            // seeded from one track and then follows *that* track's neighbours,
            // so a handful of genre tracks in front keeps the first stretch
            // sounding like the genre you asked for instead of like whichever
            // artist happened to come up first. The planner treats what's
            // already queued as seen, so it appends rather than repeating them.
            player.playUnifiedTrack(seed, tracks)
            player.startRadioFrom(seed.toLegacyTrack())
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
        rebuild()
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

        /** How many songs a queue of a genre from certain years has. */
        const val ERA_QUEUE = 24

        /** How long the years are left alone before anything is looked up for them. */
        const val ERA_SETTLE_MS = 600L
    }
}
