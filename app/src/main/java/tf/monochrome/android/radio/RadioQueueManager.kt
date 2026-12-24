package tf.monochrome.android.radio

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.data.api.QobuzIdRegistry
import tf.monochrome.android.data.local.repository.LocalMediaRepository
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.repository.LibraryRepository
import tf.monochrome.android.data.repository.MusicRepository
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.player.QueueManager
import tf.monochrome.android.player.UnifiedTrackRegistry
import tf.monochrome.android.ui.library.toUnifiedTrack
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The radio "queue maker" for the Qobuz (trypt-hifi) catalog: seeds from the
 * playing track, gathers candidates, ranks them against the listener's
 * recommendation weights, and appends batches through [QueueManager]. Refills
 * as the listener nears the queue tail.
 *
 * Ranking is on-device, in [LocalRadioPlanner], and always runs. A remote
 * Tryptify-Playlist planner used to supply extra candidates alongside the
 * catalog; it has been removed, and radio worked without it before it went.
 *
 * Resolution is Qobuz-first by design — `searchQobuz` registers every
 * returned id in [QobuzIdRegistry], so appended tracks play through the
 * QobuzCached path on the configured instance. Candidates are always
 * validated against the catalog, whatever suggested them. TIDAL is used only
 * as a last resort, when no Qobuz instance is configured or it has nothing for
 * the song. This class never mutates ExoPlayer; all queue changes flow through
 * [QueueManager].
 *
 * It is not meant to run dry: with nothing new to add it looks further afield
 * and in the end on the phone itself ([RadioFallback]).
 */
@Singleton
class RadioQueueManager @Inject constructor(
    private val queueManager: QueueManager,
    private val repository: MusicRepository,
    private val libraryRepository: LibraryRepository,
    private val preferences: PreferencesManager,
    private val qobuzIdRegistry: QobuzIdRegistry,
    private val unifiedTrackRegistry: UnifiedTrackRegistry,
    private val localMedia: LocalMediaRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Ranks every batch against the user's weights. */
    private val localPlanner = LocalRadioPlanner()

    private val _isActive = MutableStateFlow(false)
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    // Human-readable note about the last generation ("Planner offline — using
    // similar artists", etc.) surfaced in the queue sheet.
    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    // Duplicate blockers: every track id ever enqueued this radio session plus
    // normalized artist|title keys, so the same song from a different release
    // (remaster, single vs album) doesn't come back around.
    private val seenTrackIds = mutableSetOf<Long>()
    private val seenTitleKeys = mutableSetOf<String>()

    private var generationJob: Job? = null

    /**
     * Radio was started by the app at the end of a queue ([startRadio] with
     * `atQueueEnd`), not by the listener: a new queue played stops it.
     */
    var startedItself = false
        private set

    private var consecutiveEmptyBatches = 0

    init {
        // Refill near the tail. Only reacts while radio is active; manual
        // reorder/delete keeps radio running (per the interaction rules), and a
        // full reset goes through stopRadio() before the queue shrinks.
        scope.launch {
            combine(queueManager.queue, queueManager.currentIndex) { queue, index ->
                queue.size - 1 - index
            }.collect { remaining ->
                if (_isActive.value && !_isGenerating.value && remaining in 0..REFILL_THRESHOLD) {
                    queueManager.currentTrack.value?.let { generate(it) }
                }
            }
        }
    }

    /**
     * Starts radio. With no argument the currently playing track seeds the
     * station; passing [seed] seeds from that specific track (queue radio on
     * any queue row). An explicit seed while radio is already running
     * re-seeds the station in place — the session dedupe survives so tracks
     * suggested for the old seed don't repeat under the new one.
     * [atQueueEnd]: the queue ran out and the app starts it ([startedItself]).
     */
    fun startRadio(seed: Track? = null, atQueueEnd: Boolean = false) {
        val seedTrack = seed ?: queueManager.currentTrack.value ?: return
        if (_isActive.value) {
            if (seed == null) return
            // Re-seed: drop the in-flight generation, keep the dedupe state.
            generationJob?.cancel()
            _isGenerating.value = false
        } else {
            seenTrackIds.clear()
            seenTitleKeys.clear()
            // Never re-suggest anything already in the queue or the seed itself.
            queueManager.currentQueue.forEach { remember(it) }
        }
        consecutiveEmptyBatches = 0
        startedItself = atQueueEnd
        _isActive.value = true
        _statusMessage.value = null
        generate(seedTrack)
    }

    /** Ask again after a batch that failed: nothing else does until the queue moves. */
    fun refill() {
        if (_isActive.value) queueManager.currentTrack.value?.let { generate(it) }
    }

    /**
     * Add songs from the phone to follow the one playing, for a queue at its
     * end with nothing else on its way, or what is in reserve. False when
     * there is neither.
     */
    suspend fun addPhoneSongs(): Boolean {
        val seed = queueManager.currentTrack.value ?: return false
        val picks = withContext(Dispatchers.IO) { phoneSongs(seed).ifEmpty { fromReserve() } }
        // Something else came, or the listener moved on, while it looked.
        if (picks.isEmpty() || queueManager.currentTrack.value !== seed) return false
        if (queueManager.peekNext() != null) return true
        picks.forEach { remember(it) }
        queueManager.addToQueue(picks)
        return true
    }

    fun stopRadio() {
        startedItself = false
        _isActive.value = false
        _isGenerating.value = false
        _statusMessage.value = null
        generationJob?.cancel()
        generationJob = null
    }

    /**
     * Queue reset means the user rejected the generated tail — stop radio so
     * it doesn't instantly refill and make reset feel broken.
     */
    fun onQueueReset() {
        if (_isActive.value) stopRadio()
    }

    private fun generate(seed: Track) {
        if (_isGenerating.value) return
        _isGenerating.value = true
        val turn = ++generation
        generationJob = scope.launch {
            try {
                val batch = withContext(Dispatchers.IO) { buildBatch(seed) }
                if (batch.isEmpty()) {
                    consecutiveEmptyBatches++
                    if (consecutiveEmptyBatches >= MAX_EMPTY_BATCHES) {
                        _statusMessage.value = "Radio stopped — no more similar tracks found"
                        stopRadio()
                    }
                } else {
                    consecutiveEmptyBatches = 0
                    batch.forEach { remember(it) }
                    queueManager.addToQueue(batch)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "radio generation failed", e)
                _statusMessage.value = "Radio couldn't fetch tracks — will retry"
            } finally {
                // A cancelled run ends after the one that replaced it began.
                if (turn == generation) _isGenerating.value = false
            }
        }
    }

    /** Search's other results, and the queue they belong to ([keepInReserve]). */
    private var reserve: Pair<Int, List<UnifiedTrack>>? = null

    /**
     * [songs] may follow in the queue just set when neither the catalogue nor
     * the phone has any: someone with only YouTube set up has neither.
     */
    fun keepInReserve(songs: List<UnifiedTrack>) {
        reserve = queueManager.queueNumber.value to songs
    }

    private fun fromReserve(): List<Track> =
        reserve?.takeIf { it.first == queueManager.queueNumber.value }?.second.orEmpty()
            .map { it to it.toLegacyTrack() }
            .filter { (_, track) -> track.id !in seenTrackIds && titleKey(track) !in seenTitleKeys }
            .take(BATCH_SIZE)
            .map { (song, track) -> track.also { unifiedTrackRegistry.put(it.id, song) } }

    /** Counts the runs of [generate]: only the latest says when it is done. */
    private var generation = 0

    /** The next songs, from the nearest source that has any ([RadioFallback]). */
    private suspend fun buildBatch(seed: Track): List<Track> {
        val queue = queueManager.currentQueue
        val recent = RadioFallback.recent(queue).mapTo(HashSet()) { titleKey(it) }
        val heard: (Track) -> Boolean = { it.id in seenTrackIds || titleKey(it) in seenTitleKeys }
        fun fresh(songs: List<Track>) = RadioFallback.freshOrRepeats(songs, heard, recent, BATCH_SIZE, ::titleKey)

        // A server that hangs must not keep the phone's own songs waiting.
        val found = withTimeoutOrNull(CATALOGUE_LIMIT_MS) {
            val ranked = related(seed).toMutableList()
            if (ranked.none { !heard(it) }) {
                val index = queueManager.currentQueueIndex
                for (other in RadioFallback.otherSeeds(queue, index, seed, MAX_OTHER_SEEDS)) {
                    val more = related(other)
                    ranked += more
                    if (more.any { !heard(it) }) break
                }
            }
            fresh(ranked)
        }.orEmpty()
        if (found.isNotEmpty()) return found
        Log.i(TAG, "nothing from the catalogue: songs on the phone")
        return phoneSongs(seed).ifEmpty { fromReserve() }
    }

    /** Songs on the phone to follow [seed], put where the player finds them. */
    private suspend fun phoneSongs(seed: Track): List<Track> {
        val songs = runCatching { localMedia.getAllTracks().first() }.getOrDefault(emptyList()) +
            runCatching { libraryRepository.getDownloadedTracks().first().map { it.toUnifiedTrack() } }
                .getOrDefault(emptyList())
        val recent = RadioFallback.recent(queueManager.currentQueue).mapTo(HashSet()) { titleKey(it) }
        return RadioFallback.phonePicks(
            seed = seed,
            seedGenre = unifiedTrackRegistry[seed.id]?.genre ?: seed.album?.genre,
            songs = songs,
            recent = recent,
            count = BATCH_SIZE,
        ).map { song -> song.toLegacyTrack().also { unifiedTrackRegistry.put(it.id, song) } }
    }

    /** Songs related to [seed], best first, those already heard included. */
    private suspend fun related(seed: Track): List<Track> {
        val history = runCatching { libraryRepository.getHistory().first() }
            .getOrDefault(emptyList())
            .take(HISTORY_CONTEXT_SIZE)

        val qobuzConfigured =
            preferences.qobuzInstanceUrl.first()?.isNotBlank() == true

        _statusMessage.value =
            if (!qobuzConfigured) "No Qobuz instance set — using TIDAL fallback" else null

        // Qobuz: the seed artist's top tracks plus similar-artist expansion.
        // TIDAL, when that has nothing: catalog track radio.
        val candidates = (if (qobuzConfigured) qobuzBackbone(seed) else emptyList())
            .ifEmpty { tidalRelated(seed) }

        // Rank on-device against the user's weights. This is what makes those
        // sliders mean something — the catalog hands back its own order, and
        // for a while the weights were only ever read by a remote service.
        val libraryKeys = libraryKeys()
        val ranked = localPlanner.rank(
            candidates = candidates.map { it.copy(inLibrary = titleKey(it.track) in libraryKeys) },
            context = RadioTasteContext(
                seed = seed,
                historyKeys = history.map { titleKey(it) },
                libraryKeys = libraryKeys,
            ),
            weights = preferences.radioPlannerWeights.first(),
        )

        // History is no longer filtered out outright — "avoid recently played"
        // is a weight, and a hard filter is the one setting of it the user
        // cannot change. It is a strong penalty instead, so recent tracks sink
        // to the bottom of the pool and only resurface when the alternative is
        // an empty batch, which is what used to stop the station dead.
        return ranked
            .asSequence()
            .map { it.candidate.track }
            .filter { it.id != seed.id }
            .toList()
    }

    /**
     * TIDAL's recommendations. They go by TIDAL's own number, so a song from
     * anywhere else is looked up by its artist first: its number there would
     * be another song's.
     */
    private suspend fun tidalRelated(seed: Track): List<RadioCandidate> {
        val id = if (isTidalNumber(seed.id)) {
            seed.id
        } else {
            val artist = seed.displayArtist.ifBlank { return emptyList() }
            repository.searchTracks(artist, limit = TOP_TRACKS_PER_ARTIST).getOrDefault(emptyList())
                .firstOrNull { it.displayArtist.equals(artist, ignoreCase = true) }?.id
                ?: return emptyList()
        }
        return repository.getRecommendations(id).getOrDefault(emptyList()).map {
            RadioCandidate(it, CandidateOrigin.SEARCH, fromQobuz = false)
        }
    }

    private fun isTidalNumber(id: Long): Boolean = when {
        unifiedTrackRegistry.isSavedLocal(id) || unifiedTrackRegistry.isUnresolvedScxyt(id) -> false
        qobuzIdRegistry.isQobuzTrack(id) || qobuzIdRegistry.isDeezerTrack(id) -> false
        else -> unifiedTrackRegistry[id]?.source.let { it == null || it is PlaybackSource.HiFiApi }
    }

    /**
     * Songs the listener already holds on-device — favourites and completed
     * downloads — as dedupe keys, for the "local library" weight.
     */
    private suspend fun libraryKeys(): Set<String> = runCatching {
        val favorites = libraryRepository.getFavoriteTracks().first().map { titleKey(it) }
        val downloads = libraryRepository.getDownloadedTracks().first()
            .map { keyOf(it.artistName, it.title) }
        (favorites + downloads).toSet()
    }.getOrDefault(emptySet())

    /**
     * Qobuz on-device backbone: the seed artist's top tracks plus the top
     * tracks of a few similar artists (both from the trypt-hifi
     * /api/get-artist endpoint, which registers every id for QobuzCached
     * playback), padded with a plain artist search. When the seed's Qobuz
     * artist id isn't known, that search gives it: without it there are no
     * similar artists, and a song played from Search (whose queued artist id
     * is only a hash of the name) was followed by five of its own artist's.
     */
    private suspend fun qobuzBackbone(seed: Track): List<RadioCandidate> = coroutineScope {
        val artistSearch = async {
            seed.displayArtist.takeIf { it.isNotBlank() }?.let { searchQobuzTracks(it) }.orEmpty()
        }
        val artistId = seedQobuzArtistId(seed) ?: artistSearch.await()
            .firstOrNull { it.displayArtist.equals(seed.displayArtist, ignoreCase = true) }
            ?.let { it.artist?.id ?: it.artists.firstOrNull()?.id }
            ?.takeIf { qobuzIdRegistry.isQobuzArtist(it) }
        val detail = artistId?.let { repository.getQobuzArtist(it).getOrNull() }
        // Position in the similar-artist list IS the distance from the seed —
        // the signal both "artist similarity" and "discovery distance" score
        // against — so it is captured here rather than lost in a flat list.
        val similarTops = detail?.similarArtists.orEmpty()
            .take(MAX_SIMILAR_ARTISTS)
            .mapIndexed { index, artist ->
                async {
                    repository.getQobuzArtist(artist.id).getOrNull()
                        ?.topTracks.orEmpty().take(TOP_TRACKS_PER_ARTIST)
                        .map {
                            RadioCandidate(
                                it,
                                CandidateOrigin.SIMILAR_ARTIST,
                                artistDistance = index + 1,
                            )
                        }
                }
            }
        detail?.topTracks.orEmpty().take(TOP_TRACKS_PER_ARTIST)
            .map { RadioCandidate(it, CandidateOrigin.SEED_ARTIST, artistDistance = 0) } +
            similarTops.flatMap { it.await() } +
            artistSearch.await().take(TOP_TRACKS_PER_ARTIST)
                .map { RadioCandidate(it, CandidateOrigin.SEARCH, artistDistance = 0) }
    }

    /**
     * The Qobuz artist id for the seed's primary artist. Direct when the seed
     * came from Qobuz search/album/artist; via the TIDAL→Qobuz alias map when
     * the playback fallback established one; null otherwise.
     */
    private fun seedQobuzArtistId(seed: Track): Long? {
        // The song as it was found keeps the catalogue's number for its artist.
        val id = unifiedTrackRegistry[seed.id]?.artistId
            ?: seed.artist?.id ?: seed.artists.firstOrNull()?.id ?: return null
        return when {
            qobuzIdRegistry.isQobuzArtist(id) -> id
            else -> qobuzIdRegistry.qobuzArtistIdFor(id)
        }
    }

    private suspend fun searchQobuzTracks(query: String): List<Track> =
        repository.searchQobuz(query).getOrDefault(
            tf.monochrome.android.domain.model.SearchResult()
        ).tracks

    private fun remember(track: Track) {
        seenTrackIds += track.id
        seenTitleKeys += titleKey(track)
    }

    private fun titleKey(track: Track): String = keyOf(track.displayArtist, track.title)

    private fun keyOf(artist: String, title: String): String =
        "$artist|$title".lowercase().filter { it.isLetterOrDigit() || it == '|' }

    companion object {
        private const val TAG = "RadioQueueManager"
        private const val BATCH_SIZE = 12
        private const val REFILL_THRESHOLD = 2
        private const val MAX_SIMILAR_ARTISTS = 3
        private const val TOP_TRACKS_PER_ARTIST = 5
        private const val HISTORY_CONTEXT_SIZE = 30
        private const val MAX_EMPTY_BATCHES = 2

        /** How many other songs of the queue to look around when the one playing leads nowhere new. */
        private const val MAX_OTHER_SEEDS = 3

        /** How long the catalogue may take over one batch before the phone's songs are used. */
        private const val CATALOGUE_LIMIT_MS = 30_000L
    }
}
