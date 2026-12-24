package tf.monochrome.android.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import tf.monochrome.android.data.opened.OpenedAudio
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.RepeatMode
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack
import tf.monochrome.android.radio.RadioQueueManager
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Continue into the next list" (Settings › Audio › Playback): a queue played
 * from a playlist, album or folder carries on into the list beside it on the
 * screen it came from, and after the last one into song radio. Previous on its
 * first song goes to the last song of the list before.
 *
 * Works like song radio ([RadioQueueManager]): it watches the queue and adds
 * to it through [QueueManager], never touching the player. The next list is
 * added as soon as the last song of the queue starts, so gapless, the blend
 * and Next all see a following track like any other; a song added with Play
 * next or Add to queue still plays first.
 *
 * A queue from anywhere else (a song from Search, a Discover row, Liked Songs)
 * goes on with song radio when its last song starts, and so does one whose
 * lists are done: the music does not stop by itself ([mayFollow] names what
 * does). At the very end, with nothing come in time, songs on the phone follow
 * ([RadioQueueManager.addPhoneSongs]).
 *
 * Repeat steps it aside: Repeat All loops the list playing, Repeat One the
 * song. So does song radio, which keeps the queue from running out.
 *
 * A list that could not be loaded (offline, a server down) is neither passed
 * over nor the end: the lists are kept, and the last song's end, or Next on
 * it, looks again ([next]).
 *
 * Finished lists stay in the queue, so the queue sheet scrolls back through
 * them and its count runs from the first song played. The queue grows only by
 * what has played, plus the one list added ahead, as it does under song radio,
 * and past [QueueManager.MAX_BEHIND] songs behind the one playing its oldest
 * lists are dropped.
 */
@Singleton
class ListContinuation @Inject constructor(
    private val queueManager: QueueManager,
    private val radio: RadioQueueManager,
    private val loader: ListTrackLoader,
    private val preferences: PreferencesManager,
    private val registry: UnifiedTrackRegistry,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val search = ListSearch(load = loader::load, folders = loader::folders)
    private val endWait = QueueEndWait(WAIT_MS)

    private var extending: Job? = null
    private var extendingFor: ListContext? = null

    /** Song radio being started, or asked again, for a queue with no lists. */
    private var relating: Job? = null

    /** How [next] and [stepBack] came out. */
    enum class Outcome {
        /** Moved; play the queue's current track. */
        MOVED,

        /** Nothing to move to. */
        NOTHING,

        /**
         * Someone else moves the player: the queue changed while it waited,
         * or an earlier call is still waiting and will.
         */
        OVERTAKEN,
    }

    init {
        scope.launch {
            combine(
                queueManager.queue,
                queueManager.currentIndex,
                queueManager.repeatMode,
                queueManager.listContext,
                queueManager.queueNumber,
            ) { queue, index, _, context, _ -> Triple(queue, index, context) }
                .collect { (queue, index, context) -> onMoved(queue, index, context) }
        }
        scope.launch {
            // Radio started at the end of one queue is not the next one's: its
            // picks still on their way belong behind the queue that is gone.
            queueManager.queueNumber.collect { if (radio.startedItself) radio.stopRadio() }
        }
    }

    private fun onMoved(queue: List<Track>, index: Int, context: ListContext?) {
        if (index < 0 || index != queue.lastIndex) return
        if (context == null) relate(atEnd = false) else extend(context)
    }

    /**
     * The last song of a queue with no lists started, or, [atEnd], is over:
     * song radio carries on from it. Posted rather than run at once, since the
     * queue tells of a change one field at a time and this has to see them all.
     */
    private fun relate(atEnd: Boolean) {
        relating?.cancel()
        relating = scope.launch(Dispatchers.Main) {
            if (!mayRelate(atEnd) || !preferences.continueIntoNextList.first()) return@launch
            if (!mayRelate(atEnd)) return@launch
            if (radio.isActive.value) {
                if (atEnd) radio.refill()
            } else {
                radio.startRadio(atQueueEnd = true)
            }
        }
    }

    private fun mayRelate(atEnd: Boolean): Boolean {
        val current = queueManager.currentTrack.value ?: return false
        return queueManager.listContext.value == null &&
            queueManager.currentQueueIndex == queueManager.currentQueue.lastIndex &&
            mayFollow(
                repeat = queueManager.repeatMode.value,
                playsAlone = queueManager.playsAlone === current,
                upNextCleared = queueManager.upNextClearedAt === current,
                song = registry[current.id],
                atEnd = atEnd,
            )
    }

    /** The last song of the queue started: add the next list behind it, or start song radio. */
    private fun extend(context: ListContext) {
        if (queueManager.repeatMode.value != RepeatMode.OFF) return
        if (radio.isActive.value) return
        if (extending?.isActive == true) {
            if (extendingFor == context) return
            extending?.cancel()
        }
        extendingFor = context
        extending = scope.launch {
            if (!preferences.continueIntoNextList.first()) return@launch
            val found = search.beside(context, forward = true, queue = queueManager.currentQueue)
            // Something else set the queue while this one was loading.
            if (queueManager.listContext.value != context) return@launch
            when (found) {
                // Not the end, only not now: the lists stay, and the song's end tries again.
                ListSearch.Lookup.Failed -> Unit
                ListSearch.Lookup.End -> {
                    // The last list: songs like the one playing, then.
                    queueManager.forgetListContext()
                    radio.startRadio(atQueueEnd = true)
                }
                is ListSearch.Lookup.Found -> queueManager.appendList(
                    tracks = playOrder(found.tracks),
                    inOrder = found.tracks,
                    context = context.copy(tail = found.list, tailCut = false),
                    startsList = found.whole,
                )
            }
        }
    }

    /**
     * The queue has run out: the last song ended, or Next was pressed on it.
     * Waits for the next list if it is still being fetched, and for song
     * radio's first pick if that is what comes next, each for a while at most
     * ([QueueEndWait]), then for songs on the phone, and moves on.
     */
    suspend fun next(): Outcome {
        val at = queueManager.currentTrack.value ?: return Outcome.NOTHING
        return endWait.await(
            list = {
                // Nothing on its way: the next list could not be loaded when
                // this song started. Its end is when to look again, once.
                if (extending?.isActive != true) retry()
                if (queueManager.listContext.value != null) extending else relating
            },
            radioBusy = radio.isGenerating,
            lastResort = {
                if (queueManager.currentTrack.value === at && queueManager.peekNext() == null && mayPlayPhoneSongs(at)) {
                    withTimeoutOrNull(WAIT_MS) { radio.addPhoneSongs() }
                }
            },
        ) {
            when {
                queueManager.currentTrack.value !== at -> Outcome.OVERTAKEN
                queueManager.next() != null -> Outcome.MOVED
                else -> Outcome.NOTHING
            }
        } ?: Outcome.OVERTAKEN
    }

    /** Look for the next list again, if the queue still has lists and is on its last song. */
    private fun retry() {
        if (queueManager.currentQueueIndex != queueManager.currentQueue.lastIndex) return
        val context = queueManager.listContext.value
        if (context == null) relate(atEnd = true) else extend(context)
    }

    /** With a list that would not load too: it is asked for again as the last phone song starts. */
    private suspend fun mayPlayPhoneSongs(last: Track): Boolean =
        mayFollow(
            repeat = queueManager.repeatMode.value,
            playsAlone = queueManager.playsAlone === last,
            upNextCleared = false,
            song = registry[last.id],
            atEnd = true,
        ) && preferences.continueIntoNextList.first()

    /**
     * Previous on the first song of the queue: put the list before in front
     * and move to its last song. [Outcome.NOTHING] when there is none, and
     * Previous restarts the song as it always has.
     */
    suspend fun stepBack(): Outcome {
        if (queueManager.currentQueueIndex != 0) return Outcome.NOTHING
        if (queueManager.repeatMode.value != RepeatMode.OFF) return Outcome.NOTHING
        val context = queueManager.listContext.value ?: return Outcome.NOTHING
        if (context.headCut) return Outcome.NOTHING
        if (!preferences.continueIntoNextList.first()) return Outcome.NOTHING
        val head = queueManager.currentQueue.firstOrNull() ?: return Outcome.NOTHING
        val found = search.beside(context, forward = false)
        if (queueManager.listContext.value != context ||
            queueManager.currentQueue.firstOrNull() !== head ||
            queueManager.currentQueueIndex != 0
        ) {
            return Outcome.OVERTAKEN
        }
        // None, or none that would load: the song restarts, as it always has.
        if (found !is ListSearch.Lookup.Found) return Outcome.NOTHING
        queueManager.prependList(playOrder(found.tracks), found.tracks, context.copy(head = found.list))
        return Outcome.MOVED
    }

    /** Under shuffle the next list plays shuffled too. */
    private fun playOrder(tracks: List<Track>): List<Track> =
        if (queueManager.shuffleEnabled.value) tracks.shuffled() else tracks

    companion object {
        /**
         * Whether related songs may follow the last song of a queue. Not under
         * Repeat, not after a listening party's song, a live station (it has no
         * end, and hanging up is not one) or a file another app opened; and
         * where the listener cleared what was up next, only [atEnd].
         */
        internal fun mayFollow(
            repeat: RepeatMode,
            playsAlone: Boolean,
            upNextCleared: Boolean,
            song: UnifiedTrack?,
            atEnd: Boolean,
        ): Boolean = repeat == RepeatMode.OFF &&
            !playsAlone &&
            (atEnd || !upNextCleared) &&
            song?.source !is PlaybackSource.RadioStream &&
            song?.id?.startsWith(OpenedAudio.ID_PREFIX) != true

        /** How long Next on the last song waits for the next list, and then for song radio's first pick. */
        private const val WAIT_MS = 15_000L
    }
}

/**
 * The wait in [ListContinuation.next] for what follows the queue's last song:
 * one at a time, and each part of it [limitMs] at most. Without the limit a
 * slow walk through a row of lists kept the player silent after the last
 * song for as long as the walk took; without the one at a time, every press
 * of Next meanwhile started another wait, each to move the player when it
 * was done.
 */
class QueueEndWait(private val limitMs: Long) {
    private val waiting = AtomicBoolean(false)

    /**
     * Waits for [list] (the next list on its way, if one is) and then, while
     * [radioBusy], for song radio's first pick, gives [lastResort] its turn
     * (it sees for itself whether it is needed), then answers [then]. Null at
     * once, without waiting, while an earlier call is still waiting: that
     * one moves the player.
     */
    suspend fun <T> await(
        list: () -> Job?,
        radioBusy: StateFlow<Boolean>,
        lastResort: suspend () -> Unit = {},
        then: () -> T,
    ): T? {
        if (!waiting.compareAndSet(false, true)) return null
        try {
            list()?.let { job -> withTimeoutOrNull(limitMs) { job.join() } }
            if (radioBusy.value) withTimeoutOrNull(limitMs) { radioBusy.first { !it } }
            lastResort()
            return then()
        } finally {
            waiting.set(false)
        }
    }
}
