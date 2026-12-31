package tf.monochrome.android.ui.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.repository.WorldRadioRepository
import tf.monochrome.android.domain.model.GlobeFxSettings
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.PlacedStation
import tf.monochrome.android.domain.model.RadioCity
import tf.monochrome.android.domain.model.RadioCountry
import tf.monochrome.android.domain.model.RadioStation
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.UnifiedArtistRef
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.domain.model.WorldRadioData
import tf.monochrome.android.domain.model.withPlaced
import tf.monochrome.android.ui.player.PlayerViewModel
import javax.inject.Inject

/** How far the station half of a search has got. */
enum class SearchStatus {
    Idle,
    Searching,
    Ready,

    /** Asked and couldn't reach the directory — not the same as finding nothing. */
    Unreachable,
}

/**
 * What the search bar has to offer for what is being typed.
 *
 * Two sources with very different costs, so they are two fields rather than one
 * merged list. Cities come out of the bundled asset and are there by the time
 * the keystroke has rendered; stations are a network round-trip away. Holding
 * them apart is what lets the row fill in immediately and then grow, instead of
 * staying empty until the slower half arrives.
 */
data class SearchSuggestions(
    val countries: List<RadioCountry> = emptyList(),
    val cities: List<RadioCity> = emptyList(),
    val stations: List<RadioStation> = emptyList(),
    val status: SearchStatus = SearchStatus.Idle,
    /**
     * Set once a country pill has been opened. The row then shows that
     * country's cities instead of the typed results, with a way back — a
     * country is an answer that leads somewhere rather than one you can play.
     */
    val inCountry: RadioCountry? = null,
) {
    val isEmpty: Boolean
        get() = countries.isEmpty() && cities.isEmpty() && stations.isEmpty()
}

/** Shortest query worth a request. */
private const val MIN_QUERY = 2

/** How long typing has to pause before the directory is asked. */
private const val SEARCH_DEBOUNCE_MS = 350L

/** How long a city's card waits for the stations placed on it before it shows without them. */
private const val PLACED_WAIT_MS = 1_500L

/** What the panel knows about a city's stations right now. */
sealed interface StationsState {
    data object Idle : StationsState
    data object Loading : StationsState
    data class Ready(
        val stations: List<RadioStation>,
        /** The ones only known to be from this country: their rows say so, and not this city. */
        val countryOnly: Set<String> = emptySet(),
    ) : StationsState

    /**
     * The directory couldn't be reached. Deliberately distinct from an empty
     * [Ready]: "we couldn't ask" and "there is nothing here" are different
     * claims, and a city only reached this globe because it *did* have stations
     * when the asset was built.
     */
    data object Unreachable : StationsState
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class WorldRadioViewModel @Inject constructor(
    private val repository: WorldRadioRepository,
    private val preferences: PreferencesManager,
    private val achievements: tf.monochrome.android.data.achievements.AchievementStore,
) : ViewModel() {

    private val _globe = MutableStateFlow(WorldRadioData())

    /** Coastlines and every city that broadcasts. Empty until the asset loads. */
    val globe: StateFlow<WorldRadioData> = _globe.asStateFlow()

    private val _selected = MutableStateFlow<RadioCity?>(null)
    val selected: StateFlow<RadioCity?> = _selected.asStateFlow()

    private val _nearby = MutableStateFlow<List<RadioCity>>(emptyList())
    val nearby: StateFlow<List<RadioCity>> = _nearby.asStateFlow()

    /** Station uuids the listener has kept. */
    val favourites: StateFlow<Set<String>> = preferences.favouriteStations
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val _searchOpen = MutableStateFlow(false)

    /** Whether the search bar is showing. */
    val searchOpen: StateFlow<Boolean> = _searchOpen.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _openCountry = MutableStateFlow<RadioCountry?>(null)

    fun toggleSearch() {
        val opening = !_searchOpen.value
        _searchOpen.value = opening
        // Closing clears the query. Leaving a stale one behind means re-opening
        // shows results for something typed minutes ago, under a bar that looks
        // like it is waiting for input.
        if (!opening) {
            _query.value = ""
            _openCountry.value = null
        }
    }

    fun setQuery(value: String) {
        _query.value = value
        // Typing is a new question. Staying inside a country while the text
        // changes would leave the row answering the previous one.
        _openCountry.value = null
    }

    /**
     * What the directory has for what is being typed.
     *
     * Debounced, because this is a network round-trip per keystroke otherwise
     * and the directory is a volunteer-run service. Short queries emit nothing
     * at all rather than asking for every station whose name contains "ra".
     */
    val suggestions: StateFlow<SearchSuggestions> = combine(
        _query.map { it.trim() }.distinctUntilChanged(),
        _openCountry,
    ) { typed, country -> typed to country }
        .transformLatest { (typed, country) ->
            // Inside a country, the row is that country's cities and nothing
            // else. Mixing the typed results back in would put Berlin beside
            // the cities of Brazil because both were on screen a moment ago.
            if (country != null) {
                emit(
                    SearchSuggestions(
                        cities = repository.citiesIn(country.code),
                        status = SearchStatus.Ready,
                        inCountry = country,
                    ),
                )
                return@transformLatest
            }

            if (typed.length < MIN_QUERY) {
                emit(SearchSuggestions())
                return@transformLatest
            }
            // Countries and cities are local, so they land on this keystroke
            // rather than after the debounce — the row is never empty while the
            // directory is being asked, which is most of the time spent typing.
            val countries = repository.searchCountries(typed)
            val cities = repository.searchCities(typed)
            emit(
                SearchSuggestions(
                    countries = countries,
                    cities = cities,
                    status = SearchStatus.Searching,
                ),
            )

            delay(SEARCH_DEBOUNCE_MS)
            val found = repository.searchStations(typed)
            emit(
                SearchSuggestions(
                    countries = countries,
                    cities = cities,
                    stations = found.orEmpty(),
                    status = if (found == null) SearchStatus.Unreachable else SearchStatus.Ready,
                ),
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SearchSuggestions())

    /** Open a country's cities in the prediction row. */
    fun openCountry(country: RadioCountry?) {
        _openCountry.value = country
        // Opening one is a search that went somewhere, even though it is not
        // the last step. Closing it is not.
        if (country != null) rememberQuery()
    }

    /** What has been looked up here before, most recent first. */
    val recentSearches: StateFlow<List<String>> = preferences.radioSearchHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    fun clearRecentSearches() {
        viewModelScope.launch { preferences.clearRadioSearchHistory() }
    }

    /**
     * Keep the current query, if it led anywhere.
     *
     * Recorded on the *pick* rather than on the typing. Storing what was typed
     * would fill the row with every prefix on the way to a word — "b", "be",
     * "ber", "berl" — and none of them are things anyone searched for. A query
     * someone acted on is one they meant.
     */
    private fun rememberQuery() {
        val typed = _query.value.trim()
        if (typed.length < MIN_QUERY) return
        viewModelScope.launch { preferences.addRadioSearchQuery(typed) }
    }

    /** Pick a city from the search row: remember the query, then fly to it. */
    fun pickSearchCity(city: RadioCity) {
        rememberQuery()
        select(city)
    }

    /**
     * Fly to a searched station and tune in.
     *
     * Selecting the city is what moves the camera — the screen already flies to
     * whatever is selected — so this is one action and not two: you land on the
     * place and hear it at the same time. A station the globe has no city for
     * still plays; it just plays without the journey.
     */
    fun playSearchResult(station: RadioStation, player: PlayerViewModel) {
        rememberQuery()
        viewModelScope.launch {
            val city = repository.locate(station)
            if (city != null) select(city)
            achievements.radioCountryHeard(city?.country?.takeIf { it.isNotBlank() } ?: station.countryCode)
            player.playRadioStation(asTrack(station, city))
            runCatching { repository.reportPlay(station) }
        }
    }

    /** Live tuning for how the outlines are lit. */
    val globeFx: StateFlow<GlobeFxSettings> = preferences.globeFx
        .stateIn(viewModelScope, SharingStarted.Eagerly, GlobeFxSettings())

    fun updateGlobeFx(transform: (GlobeFxSettings) -> GlobeFxSettings) {
        viewModelScope.launch { preferences.setGlobeFx(transform(globeFx.value)) }
    }

    fun resetGlobeFx() {
        viewModelScope.launch { preferences.setGlobeFx(GlobeFxSettings()) }
    }

    /**
     * The lossless and hard dance stations of the whole world, on their cities.
     * Fetched once, as the globe opens: a city's own search finds only those
     * that spell its name, and misses most of these.
     */
    private val placed: Deferred<Map<String, List<PlacedStation>>> = viewModelScope.async {
        try {
            repository.placedStations()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
    }

    init {
        viewModelScope.launch { _globe.value = repository.data() }
    }

    private fun stateOf(own: List<RadioStation>?, all: List<RadioStation>, placed: List<PlacedStation>): StationsState =
        if (own == null && all.isEmpty()) StationsState.Unreachable
        else StationsState.Ready(all, placed.filterNot { it.exact }.mapTo(HashSet()) { it.station.uuid })

    val stations: StateFlow<StationsState> = _selected
        .map { it?.id }
        .distinctUntilChanged()
        .transformLatest { _ ->
            val city = _selected.value
            if (city == null) {
                emit(StationsState.Idle)
                return@transformLatest
            }
            emit(StationsState.Loading)
            val found = runCatching { repository.stations(city) }.getOrNull()
            // Usually here long before a city is tapped. If not, the city's own
            // go up first and these follow at the end, so no row moves under a finger.
            val ready = withTimeoutOrNull(PLACED_WAIT_MS) { placed.await() }
            if (ready != null) {
                emit(ready[city.id].orEmpty().let { stateOf(found, withPlaced(found.orEmpty(), it), it) })
            } else {
                emit(stateOf(found, found.orEmpty(), emptyList()))
                val late = placed.await()[city.id].orEmpty()
                val shown = found.orEmpty()
                val all = withPlaced(shown, late)
                emit(stateOf(found, shown + all.filter { it !in shown }, late))
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StationsState.Idle)


    fun select(city: RadioCity?) {
        _selected.value = city
        _nearby.value = emptyList()
        if (city == null) return
        viewModelScope.launch { _nearby.value = repository.nearby(city) }
    }

    fun toggleFavourite(station: RadioStation) {
        viewModelScope.launch { preferences.toggleFavouriteStation(station.uuid) }
    }

    /**
     * Tune in.
     *
     * The station is turned into a [UnifiedTrack] here rather than in the
     * player, because the resolver runs on the main thread immediately before
     * the item is handed to ExoPlayer and must not go looking anything up. Every
     * fact it needs is already in hand by this point.
     */
    /**
     * Tune in, with the rest of the city queued behind it.
     *
     * [index] is the row that was tapped, not a value to look up: the directory
     * does not promise unique station uuids, so searching the list for the
     * tapped station can land on a different row with the same id.
     *
     * The queue is the list exactly as the panel is showing it — the panel
     * renders `StationsState.Ready.stations` unfiltered and unsorted, so the
     * two cannot disagree about what "next" means. If the list is somehow not
     * ready, the tapped station plays alone rather than the tap doing nothing.
     */
    fun play(station: RadioStation, index: Int, city: RadioCity, player: PlayerViewModel) {
        achievements.radioCountryHeard(city.country.takeIf { it.isNotBlank() } ?: station.countryCode)
        val ready = stations.value as? StationsState.Ready
        val listed = ready?.stations.orEmpty()
        // One only known to be from the country is not credited to the city.
        fun cityOf(of: RadioStation) = city.takeUnless { ready != null && of.uuid in ready.countryOnly }
        if (listed.isEmpty()) {
            player.playRadioStation(asTrack(station, city))
        } else {
            player.playRadioStations(listed.map { asTrack(it, cityOf(it)) }, index)
        }
        // The directory builds its popularity ordering — the order this very
        // panel sorts by — out of these. Fire and forget, after playback.
        viewModelScope.launch { runCatching { repository.reportPlay(station) } }
    }

    /**
     * Where a station is from, for the slot an artist would occupy.
     *
     * A station reached from a city knows exactly where it is. One reached from
     * the search bar may not — the globe has no city for every country — so it
     * falls back to the country code the directory gave, and to the station's
     * own name only when even that is blank. Never to an invented place.
     */
    private fun originOf(station: RadioStation, city: RadioCity?): String = when {
        city != null -> "${city.name}, ${city.country}"
        station.countryCode.isNotBlank() -> station.countryCode
        else -> "Live radio"
    }

    private fun asTrack(station: RadioStation, city: RadioCity?): UnifiedTrack = UnifiedTrack(
        id = "radio_${station.uuid}",
        title = station.name,
        // Where it broadcasts from, in the slot an artist would occupy. It is
        // the honest subtitle for a station, and it is what the notification and
        // the lock screen will show underneath the name.
        artistName = originOf(station, city),
        // A null id, so the city never renders as a tappable link to a
        // catalogue artist page that cannot exist.
        artists = listOf(UnifiedArtistRef(id = null, name = originOf(station, city))),
        // Zero rather than a guess: it is what marks this as live, and it is
        // what makes the Discord card omit its progress bar instead of drawing
        // a false one.
        durationSeconds = 0,
        artworkUri = station.favicon,
        bitRate = station.bitrate.takeIf { it > 0 && !station.isLossless },
        genre = station.topTags(1).firstOrNull(),
        source = PlaybackSource.RadioStream(
            stationUuid = station.uuid,
            url = station.url,
            isHls = station.isHls,
            codecName = if (station.isLossless) "FLAC" else station.codec,
            bitrateKbps = station.bitrate.takeIf { it > 0 && !station.isLossless },
        ),
        sourceType = SourceType.LIVE_RADIO,
    )
}