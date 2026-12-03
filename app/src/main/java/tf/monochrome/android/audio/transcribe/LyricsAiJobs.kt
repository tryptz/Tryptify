// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import tf.monochrome.android.domain.model.LyricLine
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.Track

/**
 * Lyrics by AI as a background job: the one asked for, how far it is, and
 * what came of it. [LyricsAiWorker] does the work; the lyrics editor starts
 * it and watches this, so leaving the page, or the app, leaves it running,
 * and coming back shows the same progress.
 *
 * One job at a time, a model's download or a song heard. What a song's job
 * hears goes to the editor while the editor is on screen and shows that song
 * ([page]): into the page, one undo step, for the listener to save. Otherwise
 * it is saved for the song (the owner's choice, 2026-12-03).
 *
 * The job is held in memory: a process Android ends takes it along, and the
 * worker it restarts finds nothing to do.
 */
@Singleton
class LyricsAiJobs @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    sealed interface Job {
        data class Download(val model: WhisperModel) : Job

        /** A song heard by [model] (null: the listener's own model file), in [language] ("auto" to tell). */
        sealed interface Listen : Job {
            val track: Track
            val model: WhisperModel?
            val language: String
        }

        /** The lyrics it hears, every word timed. */
        data class Write(
            override val track: Track,
            override val model: WhisperModel?,
            override val language: String,
        ) : Listen

        /** [lyrics], word for word, timed where it hears them. */
        data class Sync(
            override val track: Track,
            val lyrics: Lyrics,
            override val model: WhisperModel?,
            override val language: String,
        ) : Listen
    }

    sealed interface State {
        data object Idle : State
        data class Downloading(val model: WhisperModel, val progress: Float) : State

        /** Hearing [trackId]'s song; [progress] 0..1, or below 0 while how far is not known. */
        data class Working(
            val trackId: Long,
            val title: String,
            val stage: LyricsTranscriber.Stage,
            val progress: Float,
        ) : State
    }

    /** What a song's job heard, for the page that may take it. */
    sealed interface Heard {
        val trackId: Long
        data class Written(override val trackId: Long, val lines: List<LyricLine>) : Heard
        data class Synced(override val trackId: Long, val result: LyricAligner.Result) : Heard
    }

    /** The lyrics editor while it is on screen. Called on the main thread. */
    fun interface Page {
        /** Puts [heard] in the page and says how it went; null when the page shows another song. */
        fun take(heard: Heard): AiNote?
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _note = MutableStateFlow<AiNote?>(null)

    /** How the last job ended, until the page clears it. */
    val note: StateFlow<AiNote?> = _note.asStateFlow()

    private val _saved = MutableSharedFlow<Pair<Long, Lyrics>>(extraBufferCapacity = 4)

    /** Lyrics a job saved for a song, by track id, as it saves them. */
    val saved: SharedFlow<Pair<Long, Lyrics>> = _saved.asSharedFlow()

    /** The editor, while it is on screen; set and cleared on the main thread. */
    @Volatile var page: Page? = null

    private var current: Job? = null

    /** What runs a job: [LyricsAiWorker], or a stand-in in tests. */
    internal interface Runner {
        fun start()
        fun cancel()
    }

    internal var runner: Runner = object : Runner {
        override fun start() = LyricsAiWorker.start(context)
        override fun cancel() = LyricsAiWorker.cancel(context)
    }

    /** Starts [job]; false, and nothing started, while another is under way. */
    fun start(job: Job): Boolean {
        synchronized(this) {
            if (current != null) return false
            current = job
            _note.value = null
            _state.value = when (job) {
                is Job.Download -> State.Downloading(job.model, 0f)
                is Job.Listen -> State.Working(job.track.id, job.track.title, LyricsTranscriber.Stage.HEARING, -1f)
            }
        }
        runner.start()
        return true
    }

    /** Stops the job: no note, and nothing saved. */
    fun cancel() {
        synchronized(this) {
            if (current == null) return
            current = null
            _state.value = State.Idle
        }
        runner.cancel()
    }

    fun clearNote() {
        _note.value = null
    }

    /** A note for the page from outside a job: a model file taken, or refused. */
    fun say(note: AiNote) {
        _note.value = note
    }

    /** The job to do, for the worker. */
    internal fun current(): Job? = synchronized(this) { current }

    /** Whether [job] is still the one asked for (not cancelled, not done). */
    internal fun isCurrent(job: Job): Boolean = synchronized(this) { current === job }

    internal fun report(job: Job, state: State) {
        synchronized(this) { if (current === job) _state.value = state }
    }

    internal fun saved(trackId: Long, lyrics: Lyrics) {
        _saved.tryEmit(trackId to lyrics)
    }

    /** [job] is over, with [note] to say (none when cancelled). */
    internal fun finish(job: Job, note: AiNote?) {
        synchronized(this) {
            if (current !== job) return
            current = null
            _state.value = State.Idle
            if (note != null) _note.value = note
        }
    }
}

/** What the lyrics AI has to say when it is done. */
sealed interface AiNote {
    data object ModelReady : AiNote
    data class ModelFailed(val reason: WhisperModelStore.Reason) : AiNote
    data class Heard(val lines: Int) : AiNote
    data object HeardNothing : AiNote
    data class Synced(val lines: Int, val percent: Int) : AiNote
    /** Synced, but too few of the words were heard to trust it. */
    data class Doubtful(val percent: Int) : AiNote
    data object SyncedNothing : AiNote
    data class Failed(val reason: TranscribeError.Reason) : AiNote
    /** [what] was saved for the song called [title], the editor not being on it. */
    data class Saved(val title: String, val what: AiNote) : AiNote
}
