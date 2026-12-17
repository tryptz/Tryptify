package tf.monochrome.android.player

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import tf.monochrome.android.data.api.QobuzIdRegistry
import tf.monochrome.android.data.db.dao.PlaybackStateDao
import tf.monochrome.android.data.db.entity.PlaybackStateEntity
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.RepeatMode
import tf.monochrome.android.domain.model.Track
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Remembers what was playing, so reopening the app comes back to it. The queue,
 * play head and modes lived only in [QueueManager]'s StateFlows, which die with
 * the process.
 *
 * Restores **paused**. Nothing here resolves a stream, takes audio focus or
 * posts a notification; the first press of play is what goes to the network.
 *
 * Owns the I/O so [QueueManager] stays a plain state holder with no
 * dependencies — which is what lets `QueueManagerTest` build it with no mocks.
 * Same split as DownloadManager/DownloadQueue.
 */
@Singleton
class PlaybackStateRepository @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val dao: PlaybackStateDao,
    private val queueManager: QueueManager,
    private val unifiedTrackRegistry: UnifiedTrackRegistry,
    private val qobuzIdRegistry: QobuzIdRegistry,
) {

    /**
     * Its own scope, deliberately: the service saves from `onDestroy`, which is
     * where `serviceScope` is cancelled — a save launched there dies before
     * reaching disk, losing exactly the write that matters most.
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeMutex = Mutex()

    /** Where the first play should start, if the user hasn't moved on from it. */
    data class PendingStart(val trackId: Long, val positionMs: Long, val durationMs: Long)

    private val _pendingStart = MutableStateFlow<PendingStart?>(null)
    val pendingStart: StateFlow<PendingStart?> = _pendingStart.asStateFlow()

    private var lastWriteAt = 0L
    private var lastPositionMs = -1L
    private var restoreDone = false
    private val restored = kotlinx.coroutines.CompletableDeferred<Unit>()

    /**
     * Returns once the last session's queue is back (or there was none). A
     * queue set before then keeps the restore from coming back at all
     * ([restore]): a song opened from another app on a cold start waits here
     * first, so the last session is there beside it.
     */
    suspend fun awaitRestored() = restored.await()

    @OptIn(FlowPreview::class)
    fun start(appScope: CoroutineScope) {
        appScope.launch {
            // Before the collector subscribes: the other order publishes
            // QueueManager's empty initial state over the snapshot.
            runCatching { restore() }
                .onFailure { Log.e(TAG, "Could not restore the last session", it) }
            restoreDone = true
            restored.complete(Unit)

            combine(
                queueManager.queue,
                queueManager.currentIndex,
                queueManager.shuffleEnabled,
                queueManager.repeatMode,
                queueManager.listContext,
            ) { queue, index, shuffle, repeat, lists -> QueueShape(queue, index, shuffle, repeat, lists) }
                .debounce(QUEUE_SAVE_DEBOUNCE_MS)
                .distinctUntilChanged()
                .collect { shape ->
                    runCatching { saveQueue(shape) }
                        .onFailure { Log.e(TAG, "Could not save the queue", it) }
                }
        }
    }

    private data class QueueShape(
        val queue: List<Track>,
        val index: Int,
        val shuffle: Boolean,
        val repeat: RepeatMode,
        val lists: ListContext?,
    )

    // ── Saving ──────────────────────────────────────────────────────

    /** The whole queue, as long as the list it was played from ([QueueFile]). */
    private val queueFile: java.io.File get() = java.io.File(context.noBackupFilesDir, QUEUE_FILE)

    /**
     * What the queue file holds, as it was last written or read back; null
     * when unknown. A change that leaves it as it is, which is every track
     * change, writes the play head alone. Only the one coroutine [start]
     * launches touches it (the restore, then each save in turn), so it needs
     * no lock.
     */
    private var stored: SavedQueue? = null

    private suspend fun saveQueue(shape: QueueShape) {
        if (shape.queue.isEmpty()) {
            writeMutex.withLock {
                QueueFile.delete(queueFile)
                dao.clearQueue()
                dao.clearState()
            }
            stored = null
            _pendingStart.value = null
            return
        }

        // The queue first, then the play head that points into it: a restore
        // checks the saved index against the saved track's id, so the two
        // agree even if the app ends between the writes.
        //
        // Outside [writeMutex]: a long queue takes seconds to write, and a
        // pause or the task swiped away must not wait that long to save where
        // the song was. Nothing else writes the file, and saves come here one
        // at a time.
        val wrote = writeQueueIfChanged(shape)

        writeMutex.withLock {
            val current = shape.queue.getOrNull(shape.index)
            dao.upsertState(
                PlaybackStateEntity(
                    id = 1,
                    currentIndex = shape.index,
                    currentTrackId = current?.id ?: 0,
                    // A queue edit doesn't move the play head: carry the stored
                    // position across, or removing a track further down the queue
                    // drops the running song back to zero.
                    positionMs = dao.getState()?.takeIf { it.currentTrackId == current?.id }?.positionMs ?: 0,
                    durationMs = (current?.duration ?: 0) * 1000L,
                    shuffleEnabled = shape.shuffle,
                    repeatMode = shape.repeat.name,
                    updatedAt = System.currentTimeMillis(),
                ),
            )
            // The row the queue lived in before it had a file of its own: read
            // once by the restore after an update, and empty from then on.
            if (wrote) dao.clearQueue()
        }
    }

    /**
     * Writes the queue file unless it already holds [shape]'s queue, order
     * and lists; true when it wrote.
     */
    private fun writeQueueIfChanged(shape: QueueShape): Boolean {
        val original = queueManager.originalQueueSnapshot
        // Looked at, not built: every track change comes through here, and a
        // library played from one tap is tens of thousands of songs.
        if (stored?.holds(shape.queue, original, shape.lists) { unifiedTrackRegistry[it] } == true) return false

        // The whole queue: a shuffled playlist of thousands comes back whole.
        val unified = shape.queue.map { unifiedTrackRegistry[it.id] }
        val queue = PersistedQueue(
            version = PLAYBACK_SNAPSHOT_VERSION,
            entries = shape.queue.mapIndexed { i, track -> savedQueueEntry(track, unified[i]) },
            originalOrder = QueueOrdering.encode(shape.queue, original),
            listContext = shape.lists,
        )
        // The same entries, order and lists as the file, in new lists (the
        // same list tapped again at another song): it stays as it is.
        // Compared, not encoded, so a long queue is neither encoded nor
        // written for it.
        val same = queue == stored?.queue
        if (!same) QueueFile.write(queueFile, queue)
        stored = SavedQueue(queue, original, unified)
        return !same
    }

    /**
     * Record the play head. Fire-and-forget on this class's own scope. [flush]
     * bypasses the throttle, for when losing the write loses the feature: a
     * pause, a seek, the task swiped away, the service destroyed.
     */
    fun savePosition(positionMs: Long, durationMs: Long, flush: Boolean = false) {
        if (!restoreDone) return
        val track = queueManager.currentTrack.value ?: return
        // A station is not a recording: resuming one "where you left off"
        // seeks into a live stream. Enforced here as well as at the caller,
        // which is spread across six player events.
        val live = isLiveStream(track)
        val position = if (live) 0L else positionMs.coerceAtLeast(0L)
        val duration = if (live) 0L else durationMs.coerceAtLeast(0L)

        val now = System.currentTimeMillis()
        if (!PositionWriteThrottle.shouldWrite(lastWriteAt, now, lastPositionMs, position, flush)) return
        lastWriteAt = now
        lastPositionMs = position

        scope.launch {
            runCatching {
                writeMutex.withLock { dao.updatePosition(position, duration, track.id, now) }
            }.onFailure { Log.e(TAG, "Could not save the play position", it) }
        }
    }

    private fun isLiveStream(track: Track): Boolean =
        unifiedTrackRegistry[track.id]?.source is PlaybackSource.RadioStream

    // ── Restoring ───────────────────────────────────────────────────

    private suspend fun restore() {
        val state = dao.getState() ?: return
        // The file; else the row an earlier build saved it in (300 at most).
        val fromFile = QueueFile.read(queueFile)
        val persisted = fromFile
            ?: PlaybackSnapshotCodec.decode(dao.getQueue()?.queueJson)
            ?: return

        // A long queue takes a second or more to read, and the listener may
        // have played something meanwhile (a tap on Home, a shared link, a
        // device on Connect). That queue is theirs and stays: put back over
        // it, the saved one left their song playing in a queue it was not in.
        // Only [OpenedAudioRepository] waits for the restore.
        val started = queueManager.currentQueue.isNotEmpty()

        // Before QueueManager publishes a current track: resolveAndPlay
        // consults these first and falls through to the legacy TIDAL path when
        // they miss, which for a restored local file plays a different song
        // under the right title.
        persisted.entries.forEach { entry ->
            val unified = entry.unified ?: return@forEach
            // What a queue started meanwhile put here is newer than the save.
            if (started && unifiedTrackRegistry[entry.track.id] != null) return@forEach
            unifiedTrackRegistry.put(entry.track.id, unified)
            if (unified.source is PlaybackSource.QobuzCached) {
                qobuzIdRegistry.registerTrack(entry.track.id)
            }
        }

        if (started) {
            Log.i(TAG, "A queue was started before the last session was read; it stays")
            return
        }

        val tracks = persisted.entries.map { it.track }
        // The saved index, checked against the saved track's id.
        //
        // The two records are not written together, and snapshots already on
        // disk were written by older builds: a stale index against a fresh
        // queue silently reopens whatever track sits at that slot. So when
        // the song at the index is not the saved one, it is looked for
        // ([SavedPlayHead]); when it is, the index is right, also for a song
        // the queue holds twice.
        val savedIndex = SavedPlayHead.indexIn(tracks, state.currentIndex, state.currentTrackId)
        queueManager.restore(
            queue = tracks,
            originalQueue = QueueOrdering.decode(tracks, persisted.originalOrder),
            currentIndex = savedIndex,
            shuffleEnabled = state.shuffleEnabled,
            repeatMode = runCatching { RepeatMode.valueOf(state.repeatMode) }
                .getOrDefault(RepeatMode.OFF),
            listContext = persisted.listContext,
        )
        // The file holds exactly this, so the save that follows every start
        // writes the play head alone. It encoded and wrote the whole queue it
        // had just read, at every start of the process, a widget's and a
        // background job's included. A queue from an older build's row is not
        // in the file yet and is written.
        if (fromFile != null) {
            stored = SavedQueue(fromFile, queueManager.originalQueueSnapshot, fromFile.entries.map { it.unified })
        }

        val current = queueManager.currentTrack.value ?: return
        // The saved second belongs to the saved track. If we could not find
        // that track and fell back to the index, the position and duration
        // beside it describe a different song — starting this one 2:41 in
        // because that is where the last one was is worse than starting it at
        // the beginning. Zero is only a lost resume; the alternative is a
        // wrong one. currentTrackId is 0 in snapshots from before it was
        // recorded, which is not a mismatch, just nothing to check against.
        val samePosition = state.currentTrackId == 0L || current.id == state.currentTrackId
        val duration = state.durationMs.takeIf { it > 0 && samePosition }
            ?: (current.duration * 1000L)
        val position = when {
            !samePosition -> 0L
            isLiveStream(current) -> 0L
            // Effectively finished. Reopening onto the last four seconds,
            // where play means an immediate skip, is worse than the start.
            duration > 0 && state.positionMs >= duration - END_OF_TRACK_MS -> 0L
            else -> state.positionMs.coerceAtLeast(0L)
        }
        lastPositionMs = position
        _pendingStart.value = PendingStart(current.id, position, duration)
    }

    /**
     * The position [trackId] should start at, consumed on first use. Keyed on
     * the track so replaying it later starts at the beginning, and a restore
     * the user skipped past never seeks a different song.
     */
    fun consumePendingStart(trackId: Long): Long {
        val pending = _pendingStart.value ?: return 0L
        // Cleared either way: any resolveAndPlay spends the restored session,
        // and leaving it set keeps the scrubber seed and the pre-play seek
        // armed for the rest of the process.
        _pendingStart.value = null
        return if (pending.trackId == trackId) pending.positionMs else 0L
    }

    /** Same, without consuming — for the lock-screen / Bluetooth resume path. */
    fun peekResumePosition(track: Track?): Long {
        val pending = _pendingStart.value ?: return 0L
        if (track == null || pending.trackId != track.id) return 0L
        return pending.positionMs
    }

    /**
     * Move where the first play will start. Scrubbing before pressing play is a
     * real gesture, but a restored session holds no item yet, so the seek that
     * would carry it is dropped and play resumes at the stale position.
     */
    fun overridePendingStart(positionMs: Long) {
        val pending = _pendingStart.value ?: return
        _pendingStart.value = pending.copy(positionMs = positionMs.coerceAtLeast(0L))
    }

    /** Drop the restored position, e.g. when the track it belonged to won't play. */
    fun clearPendingStart() {
        _pendingStart.value = null
    }

    private companion object {
        const val TAG = "PlaybackState"
        /** The saved queue's file, in noBackupFilesDir. */
        const val QUEUE_FILE = "playback_queue.json.gz"
        const val QUEUE_SAVE_DEBOUNCE_MS = 1_000L
        const val END_OF_TRACK_MS = 5_000L
    }
}
