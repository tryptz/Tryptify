// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.ui.lyrics

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tf.monochrome.android.audio.transcribe.AiNote
import tf.monochrome.android.audio.transcribe.LyricAligner
import tf.monochrome.android.audio.transcribe.LyricsAiJobs
import tf.monochrome.android.audio.transcribe.WhisperModel
import tf.monochrome.android.audio.transcribe.WhisperModelStore
import tf.monochrome.android.data.api.LrcFormat
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.data.repository.MusicRepository
import tf.monochrome.android.data.repository.TimedLyricsStore
import tf.monochrome.android.domain.model.LyricsFxSettings
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.player.NowPlayingLyricsHolder
import tf.monochrome.android.player.QueueManager
import tf.monochrome.android.player.SpeedOverride

/**
 * The lyrics editor's working copy of the playing song's lyrics, and every
 * move on it ([LyricsEdit]) with undo. Saving hands the copy to
 * [TimedLyricsStore.publish]: kept for good, shown in the player at once,
 * and written beside the download as an `.lrc`.
 *
 * The copy starts from whatever the player shows (the race's answer, a
 * server's, or an earlier edit) the first time a song is on, and from a
 * server's answer arriving while nothing has been changed.
 *
 * Lyrics by AI ([LyricsAiJobs]) write the copy, or time it, by listening
 * to the song on the phone, in the background: one undoable move like any
 * other while the page is on screen, saved for the song while it is not.
 */
@HiltViewModel
class LyricsEditorViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    queueManager: QueueManager,
    private val holder: NowPlayingLyricsHolder,
    private val store: TimedLyricsStore,
    private val repository: MusicRepository,
    private val preferences: PreferencesManager,
    private val jobs: LyricsAiJobs,
    private val models: WhisperModelStore,
    private val speedOverride: SpeedOverride,
) : ViewModel() {

    val track: StateFlow<Track?> = queueManager.currentTrack
    val positionMs: StateFlow<Long> = holder.positionMs
    val lyricsFx: StateFlow<LyricsFxSettings> = preferences.lyricsFx
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LyricsFxSettings())

    private val _draft = MutableStateFlow<Lyrics?>(null)
    val draft: StateFlow<Lyrics?> = _draft.asStateFlow()

    private val _dirty = MutableStateFlow(false)
    val dirty: StateFlow<Boolean> = _dirty.asStateFlow()

    private val _selectedLine = MutableStateFlow(0)
    val selectedLine: StateFlow<Int> = _selectedLine.asStateFlow()

    private val _selectedWord = MutableStateFlow(0)
    val selectedWord: StateFlow<Int> = _selectedWord.asStateFlow()

    /** Stamps go to the selected word, not the whole line. */
    val wordMode = MutableStateFlow(false)

    /** How far a nudge moves, in ms. */
    val stepMs = MutableStateFlow(50L)

    /** How fast the song plays while words are tapped in ([WORD_SPEEDS]); 1 is its own speed. */
    val wordSpeed: StateFlow<Float> = preferences.lyricsWordSpeed
        .stateIn(viewModelScope, SharingStarted.Eagerly, 1f)

    fun setWordSpeed(speed: Float) {
        viewModelScope.launch { preferences.setLyricsWordSpeed(speed) }
    }

    /** The page is on screen (started): the slower speed and the AI's hand-off hold only then. */
    private val shown = MutableStateFlow(false)

    private val undo = ArrayDeque<Lyrics>()
    private val redo = ArrayDeque<Lyrics>()
    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()
    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    /** One-line notes for the screen: saved, shared, nothing to save. Cleared by the screen. */
    private val _note = MutableStateFlow<EditorNote?>(null)
    val note: StateFlow<EditorNote?> = _note.asStateFlow()

    private var loadedFor: Long? = null

    init {
        // The player's lyrics for the song, once, and again for each new song.
        viewModelScope.launch {
            combine(track, holder.lyrics) { t, lyrics -> t to lyrics }.collect { (t, lyrics) ->
                if (t == null) return@collect
                if (loadedFor != t.id) {
                    loadedFor = t.id
                    reset(lyrics ?: Lyrics(isSynced = true))
                } else if (!_dirty.value && _draft.value?.lines.isNullOrEmpty() && lyrics != null) {
                    reset(lyrics)
                }
            }
        }
        // Lyrics kept for the song while nothing has been changed are worth more than an empty page.
        viewModelScope.launch {
            store.results.collect { (trackId, lyrics) ->
                if (trackId == track.value?.id && !_dirty.value) reset(lyrics)
            }
        }
        // The AI saved this song's lyrics while the page was away, over changes
        // not saved: shown as one undo step, so Undo brings those changes back.
        viewModelScope.launch {
            jobs.saved.collect { (trackId, lyrics) ->
                if (trackId == loadedFor && _dirty.value) apply { lyrics }
            }
        }
        // Words tapped in at the slower speed, while the page is on screen;
        // the song's own speed again in line mode or off the page.
        viewModelScope.launch {
            combine(shown, wordMode, wordSpeed) { s, words, speed -> tappingSpeed(s, words, speed) }
                .distinctUntilChanged()
                .collect { speedOverride.setEditor(it) }
        }
        // A model downloaded in the background is on the phone now.
        viewModelScope.launch {
            var downloading = false
            jobs.state.collect { s ->
                if (downloading && s !is LyricsAiJobs.State.Downloading) refreshModels()
                downloading = s is LyricsAiJobs.State.Downloading
            }
        }
    }

    private fun reset(lyrics: Lyrics) {
        _draft.value = lyrics
        _dirty.value = false
        undo.clear()
        redo.clear()
        _canUndo.value = false
        _canRedo.value = false
        _selectedLine.value = 0
        _selectedWord.value = 0
    }

    fun select(line: Int, word: Int = 0) {
        val (at, w) = LyricsEdit.clamp(_draft.value ?: return, line, word)
        _selectedLine.value = at
        _selectedWord.value = w
    }

    /** One move, undoable. */
    fun apply(change: (Lyrics) -> Lyrics) {
        val before = _draft.value ?: return
        val after = change(before)
        if (after == before) return
        undo.addLast(before)
        if (undo.size > 100) undo.removeFirst()
        redo.clear()
        _draft.value = after
        _dirty.value = true
        _canUndo.value = true
        _canRedo.value = false
        select(_selectedLine.value, _selectedWord.value)
    }

    fun undo() {
        val before = undo.removeLastOrNull() ?: return
        _draft.value?.let { redo.addLast(it) }
        _draft.value = before
        _dirty.value = true
        _canUndo.value = undo.isNotEmpty()
        _canRedo.value = true
        select(_selectedLine.value, _selectedWord.value)
    }

    fun redo() {
        val after = redo.removeLastOrNull() ?: return
        _draft.value?.let { undo.addLast(it) }
        _draft.value = after
        _dirty.value = true
        _canUndo.value = true
        _canRedo.value = redo.isNotEmpty()
        select(_selectedLine.value, _selectedWord.value)
    }

    /**
     * The song's moment, [ms], given to the selected line (or word), and the
     * selection moved on to the next: the classic way to time lyrics, one
     * tap per line as the song plays.
     */
    fun stamp(ms: Long) {
        val lyrics = _draft.value ?: return
        val line = _selectedLine.value
        if (line !in lyrics.lines.indices) return
        if (wordMode.value && lyrics.lines[line].words.isNotEmpty()) {
            val word = _selectedWord.value
            apply { LyricsEdit.setWordTime(it, line, word, ms) }
            if (word + 1 < lyrics.lines[line].words.size) select(line, word + 1)
            else if (line + 1 < lyrics.lines.size) select(line + 1, 0)
        } else {
            apply { LyricsEdit.setLineTime(it, line, ms) }
            if (line + 1 < lyrics.lines.size) select(line + 1, 0)
        }
    }

    fun nudgeSelected(deltaMs: Long) {
        val line = _selectedLine.value
        if (wordMode.value) {
            val lyrics = _draft.value ?: return
            val word = lyrics.lines.getOrNull(line)?.words?.getOrNull(_selectedWord.value) ?: return
            apply { LyricsEdit.setWordTime(it, line, _selectedWord.value, word.startMs + deltaMs) }
        } else {
            apply { LyricsEdit.nudgeLine(it, line, deltaMs) }
        }
    }

    fun shiftAll(deltaMs: Long) = apply { LyricsEdit.shiftAll(it, deltaMs) }

    fun setText(line: Int, text: String) = apply { LyricsEdit.setText(it, line, text) }

    fun insertAfter(line: Int, text: String, ms: Long) {
        apply { LyricsEdit.insertLine(it, line, text, ms) }
        select(line + 1)
    }

    fun deleteLine(line: Int) {
        apply { LyricsEdit.deleteLine(it, line) }
        select(line.coerceAtMost((_draft.value?.lines?.size ?: 1) - 1))
    }

    fun splitWords(line: Int) {
        val lyrics = _draft.value ?: return
        val end = lyrics.lines.getOrNull(line + 1)?.timeMs ?: (lyrics.lines.getOrNull(line)?.timeMs?.plus(4_000) ?: return)
        apply { LyricsEdit.splitIntoWords(it, line, end) }
        wordMode.value = true
        select(line, 0)
    }

    fun clearWords(line: Int) = apply { LyricsEdit.clearWords(it, line) }

    /** Pasted LRC replaces the copy; pasted plain words replace it untimed, three seconds a line. */
    fun paste(text: String) {
        val parsed = LrcFormat.parse(text) ?: LyricsEdit.fromPlainText(text)
        if (parsed.lines.isEmpty()) return
        apply { parsed }
        select(0)
    }

    fun lrcText(): String? {
        val lyrics = _draft.value?.takeIf { it.lines.isNotEmpty() } ?: return null
        val t = track.value
        return LrcFormat.write(LyricsEdit.sorted(lyrics), t?.title, t?.artist?.name, t?.duration?.takeIf { it > 0 }?.let { it * 1000L })
    }

    fun save() {
        val t = track.value ?: return
        val lyrics = _draft.value?.takeIf { it.lines.isNotEmpty() } ?: run {
            _note.value = EditorNote.NOTHING_TO_SAVE
            return
        }
        viewModelScope.launch {
            val sorted = LyricsEdit.sorted(lyrics)
            store.publish(t.id, sorted, lrcText())
            repository.forgetLyrics(t.id)
            _draft.value = sorted
            _dirty.value = false
            _note.value = EditorNote.SAVED
        }
    }

    /** Drops what was saved for the song, so the next lookup races the catalogues again. */
    fun forgetSaved() {
        val t = track.value ?: return
        viewModelScope.launch {
            store.forget(t.id)
            repository.forgetLyrics(t.id)
            _note.value = EditorNote.FORGOTTEN
        }
    }

    fun clearNote() {
        _note.value = null
    }

    // ── Lyrics by AI ────────────────────────────────────────────────────

    /** What the on-device lyrics AI is doing, here or in the background ([LyricsAiJobs]). */
    val ai: StateFlow<LyricsAiJobs.State> = jobs.state
    val aiNote: StateFlow<AiNote?> = jobs.note

    private val _installedModels = MutableStateFlow<Set<WhisperModel>>(emptySet())
    val installedModels: StateFlow<Set<WhisperModel>> = _installedModels.asStateFlow()

    private val _hasCustomModel = MutableStateFlow(false)
    val hasCustomModel: StateFlow<Boolean> = _hasCustomModel.asStateFlow()

    /** The phone's memory, asked once: the model list asks for each row on every frame it draws. */
    private val totalMemory: Long by lazy {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(info)
        info.totalMem
    }

    /** The model picked to listen with; null: the listener's own model file. */
    private val _aiModel = MutableStateFlow<WhisperModel?>(WhisperModel.DEFAULT)
    val aiModel: StateFlow<WhisperModel?> = _aiModel.asStateFlow()
    private var aiModelPicked = false

    /** The song's language, as Whisper's code, or "auto" to let it tell. */
    val aiLanguage = MutableStateFlow("auto")

    /**
     * What a job hears for the song on the page, while the page is on screen:
     * into the copy, one undo step, for the listener to check and save.
     */
    private val page = LyricsAiJobs.Page { heard ->
        if (heard.trackId != loadedFor) return@Page null
        when (heard) {
            is LyricsAiJobs.Heard.Written -> {
                apply { it.copy(lines = heard.lines, isSynced = true) }
                select(0)
                AiNote.Heard(heard.lines.size)
            }
            is LyricsAiJobs.Heard.Synced -> {
                val result = heard.result
                // Only onto lines still as they were heard: one edited while
                // the model listened keeps the edit, and its own times.
                apply { now ->
                    now.copy(
                        isSynced = true,
                        lines = now.lines.mapIndexed { i, line -> result.lyrics.lines.getOrNull(i)?.takeIf { it.text == line.text } ?: line },
                    )
                }
                val percent = (result.matched * 100).roundToInt()
                if (result.matched < LyricAligner.TRUSTED_SHARE) AiNote.Doubtful(percent) else AiNote.Synced(result.timedLines, percent)
            }
        }
    }

    /** The page is on screen, or not: only then does it take what a job hears. */
    fun setShown(shown: Boolean) {
        this.shown.value = shown
        if (shown) jobs.page = page else if (jobs.page === page) jobs.page = null
    }

    override fun onCleared() {
        if (jobs.page === page) jobs.page = null
        speedOverride.setEditor(null)
    }

    fun pickModel(model: WhisperModel?) {
        _aiModel.value = model
        aiModelPicked = true
    }

    fun refreshModels() {
        viewModelScope.launch(Dispatchers.IO) {
            val installed = WhisperModel.entries.filter { models.installed(it) }.toSet()
            val custom = models.hasCustom()
            _installedModels.value = installed
            _hasCustomModel.value = custom
            // Until one is picked: a model that is on the phone, the usual one first.
            if (!aiModelPicked) {
                _aiModel.value = when {
                    WhisperModel.DEFAULT in installed -> WhisperModel.DEFAULT
                    installed.isNotEmpty() -> installed.first()
                    custom -> null
                    else -> WhisperModel.DEFAULT
                }
            }
        }
    }

    /** Whether this phone has the memory [model] is likely to need (true when it will not say). */
    fun modelFits(model: WhisperModel): Boolean = totalMemory <= 0 || totalMemory >= model.minRamBytes

    /** Downloads [model] in the background. */
    fun downloadModel(model: WhisperModel) {
        jobs.start(LyricsAiJobs.Job.Download(model))
    }

    /** Deletes [model] from the phone; null: the model picked from the phone. */
    fun deleteModel(model: WhisperModel?) {
        viewModelScope.launch(Dispatchers.IO) {
            if (model == null) models.deleteCustom() else models.delete(model)
            refreshModels()
        }
    }

    /** Takes a whisper.cpp model file the listener picked, and picks it. */
    fun importModel(uri: Uri) {
        viewModelScope.launch {
            val ok = try {
                models.import(uri)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: WhisperModelStore.ModelError) {
                jobs.say(AiNote.ModelFailed(e.reason))
                false
            } catch (e: Exception) {
                jobs.say(AiNote.ModelFailed(WhisperModelStore.Reason.NOT_A_MODEL))
                false
            }
            if (ok) {
                jobs.say(AiNote.ModelReady)
                pickModel(null)
            }
            refreshModels()
        }
    }

    /**
     * Listens to the song with [model] (null: the model picked from the
     * phone) and puts the lines it hears, every word timed, in place of the
     * copy's. One undo step. Runs in the background: off the page, it is
     * saved for the song.
     */
    fun writeWithAi(model: WhisperModel?, language: String) {
        val t = track.value ?: return
        jobs.start(LyricsAiJobs.Job.Write(t, model, language))
    }

    /**
     * Times the copy's lines, their words kept exactly, by where [model]
     * hears them in the song: every line and every word. One undo step, and
     * a note when too little of them was heard to trust. Runs in the
     * background, as [writeWithAi].
     */
    fun syncWithAi(model: WhisperModel?, language: String) {
        val t = track.value ?: return
        val lyrics = _draft.value ?: return
        if (lyrics.lines.none { it.text.isNotBlank() }) return
        jobs.start(LyricsAiJobs.Job.Sync(t, lyrics, model, language))
    }

    fun cancelAi() = jobs.cancel()

    fun clearAiNote() = jobs.clearNote()

    companion object {
        /** The speeds words can be tapped in at: the song's own, and slower. */
        val WORD_SPEEDS = listOf(1f, 0.75f, 0.5f, 0.25f)

        /**
         * The editor's slower [speed] while the page is [shown] and words are
         * tapped in ([wordMode]); null, the song's own speed, otherwise.
         */
        fun tappingSpeed(shown: Boolean, wordMode: Boolean, speed: Float): Float? =
            speed.takeIf { shown && wordMode && it > 0f && it < 1f }
    }
}

enum class EditorNote { SAVED, NOTHING_TO_SAVE, FORGOTTEN }
