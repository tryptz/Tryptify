// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tf.monochrome.android.domain.model.LyricLine
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.Track

/** Lyrics by AI's one background job ([LyricsAiJobs]) and what it says when done ([LyricsAiText]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class LyricsAiJobsTest {
    private lateinit var context: Context
    private lateinit var jobs: LyricsAiJobs
    private var started = 0
    private var cancelled = 0

    private val song = Track(id = 7, title = "Song")
    private val write = LyricsAiJobs.Job.Write(song, WhisperModel.TINY, "auto")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        jobs = LyricsAiJobs(context)
        jobs.runner = object : LyricsAiJobs.Runner {
            override fun start() { started++ }
            override fun cancel() { cancelled++ }
        }
    }

    @Test
    fun `a job shows at once, and one runs at a time`() {
        assertTrue(jobs.start(write))
        assertEquals(1, started)
        val state = jobs.state.value as LyricsAiJobs.State.Working
        assertEquals(7L, state.trackId)
        assertEquals("Song", state.title)
        assertTrue("how far is not known yet", state.progress < 0f)

        assertFalse(jobs.start(LyricsAiJobs.Job.Download(WhisperModel.BASE)))
        assertEquals(1, started)
        assertTrue(jobs.isCurrent(write))
    }

    @Test
    fun `a download shows as one`() {
        assertTrue(jobs.start(LyricsAiJobs.Job.Download(WhisperModel.BASE)))
        assertEquals(LyricsAiJobs.State.Downloading(WhisperModel.BASE, 0f), jobs.state.value)
    }

    @Test
    fun `finishing says how it went and frees the way`() {
        jobs.start(write)
        jobs.report(write, LyricsAiJobs.State.Working(7, "Song", LyricsTranscriber.Stage.LISTENING, 0.5f))
        assertEquals(0.5f, (jobs.state.value as LyricsAiJobs.State.Working).progress)

        jobs.finish(write, AiNote.Heard(12))
        assertEquals(LyricsAiJobs.State.Idle, jobs.state.value)
        assertEquals(AiNote.Heard(12), jobs.note.value)
        assertNull(jobs.current())

        // The next one clears the last one's note.
        assertTrue(jobs.start(LyricsAiJobs.Job.Download(WhisperModel.BASE)))
        assertNull(jobs.note.value)
    }

    @Test
    fun `cancelling stops it with nothing to say`() {
        jobs.start(write)
        jobs.cancel()
        assertEquals(1, cancelled)
        assertEquals(LyricsAiJobs.State.Idle, jobs.state.value)
        assertNull(jobs.note.value)
        assertFalse(jobs.isCurrent(write))
    }

    @Test
    fun `a cancelled job ending late does not touch the next one`() {
        jobs.start(write)
        jobs.cancel()
        val next = LyricsAiJobs.Job.Sync(song, Lyrics(listOf(LyricLine(0, "hello")), isSynced = false), null, "en")
        assertTrue(jobs.start(next))

        // The first worker unwinds after the second began.
        jobs.report(write, LyricsAiJobs.State.Working(7, "Song", LyricsTranscriber.Stage.LISTENING, 0.9f))
        jobs.finish(write, AiNote.Failed(TranscribeError.Reason.FAILED))

        assertTrue(jobs.isCurrent(next))
        assertTrue((jobs.state.value as LyricsAiJobs.State.Working).progress < 0f)
        assertNull(jobs.note.value)
    }

    @Test
    fun `every note has words, and a saved one names the song`() {
        val res = context.resources
        val notes = listOf(
            AiNote.ModelReady,
            AiNote.Heard(1),
            AiNote.Heard(12),
            AiNote.HeardNothing,
            AiNote.Synced(3, 90),
            AiNote.Doubtful(20),
            AiNote.SyncedNothing,
        ) + WhisperModelStore.Reason.entries.map { AiNote.ModelFailed(it) } +
            TranscribeError.Reason.entries.map { AiNote.Failed(it) }
        for (note in notes) assertTrue("$note", LyricsAiText.note(res, note).isNotBlank())

        val saved = LyricsAiText.note(res, AiNote.Saved("Song", AiNote.Heard(12)))
        assertEquals("Saved for “Song”: 12 lines heard", saved)
        assertTrue(LyricsAiText.isTrouble(AiNote.Saved("Song", AiNote.Doubtful(20))))
        assertFalse(LyricsAiText.isTrouble(AiNote.Saved("Song", AiNote.Synced(3, 90))))
    }
}
