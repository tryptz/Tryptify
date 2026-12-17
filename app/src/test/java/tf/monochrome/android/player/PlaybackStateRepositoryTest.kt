package tf.monochrome.android.player

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tf.monochrome.android.data.api.QobuzIdRegistry
import tf.monochrome.android.data.db.dao.PlaybackStateDao
import tf.monochrome.android.data.db.entity.PlaybackQueueEntity
import tf.monochrome.android.data.db.entity.PlaybackStateEntity
import tf.monochrome.android.domain.model.AudioCodec
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.TrackLyrics
import tf.monochrome.android.domain.model.UnifiedTrack
import java.io.File

/**
 * The saved session as [PlaybackStateRepository] reads and writes it: the
 * queue's file and the play head's row, with the real queue and registry and
 * a database of two variables.
 *
 * The whole queue is one file since 2026-12-09, as long as the list it was
 * played from, so what was a few hundred kilobytes at most is megabytes for a
 * library played from one tap. Each test here is a write or a read of it that
 * must not happen, or a place it must not put the listener.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class PlaybackStateRepositoryTest {

    private class TwoRows : PlaybackStateDao {
        var state: PlaybackStateEntity? = null
        var queue: PlaybackQueueEntity? = null
        var stateWrites = 0

        override suspend fun getState() = state
        override suspend fun getQueue() = queue
        override suspend fun upsertState(state: PlaybackStateEntity) {
            this.state = state
            stateWrites++
        }
        override suspend fun upsertQueue(queue: PlaybackQueueEntity) {
            this.queue = queue
        }
        override suspend fun updatePosition(positionMs: Long, durationMs: Long, trackId: Long, updatedAt: Long): Int {
            val now = state ?: return 0
            state = now.copy(positionMs = positionMs, durationMs = durationMs, currentTrackId = trackId, updatedAt = updatedAt)
            return 1
        }
        override suspend fun clearState() {
            state = null
        }
        override suspend fun clearQueue() {
            queue = null
        }
    }

    private lateinit var context: Context
    private lateinit var dao: TwoRows
    private lateinit var queueManager: QueueManager
    private lateinit var registry: UnifiedTrackRegistry
    private lateinit var repository: PlaybackStateRepository

    private val file: File get() = File(context.noBackupFilesDir, "playback_queue.json.gz")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dao = TwoRows()
        queueManager = QueueManager()
        registry = UnifiedTrackRegistry(queueManager)
        repository = PlaybackStateRepository(context, dao, queueManager, registry, QobuzIdRegistry(context))
    }

    private fun track(id: Long) = Track(id = id, title = "Track $id", duration = 200)

    private fun local(id: Long) = UnifiedTrack(
        id = "local_$id",
        title = "Track $id",
        durationSeconds = 200,
        artistName = "Artist",
        source = PlaybackSource.LocalFile("/storage/emulated/0/Music/$id.flac", AudioCodec.FLAC, 44_100),
        sourceType = SourceType.LOCAL,
    )

    /** The last session as an earlier run left it: [ids] in the file, the play head at [index]. */
    private fun lastSession(ids: List<Long>, index: Int, positionMs: Long = 61_000) {
        QueueFile.write(
            file,
            PersistedQueue(
                version = PLAYBACK_SNAPSHOT_VERSION,
                entries = ids.map { PersistedQueueEntry(track(it), local(it)) },
            ),
        )
        dao.state = PlaybackStateEntity(currentIndex = index, currentTrackId = ids[index], positionMs = positionMs, durationMs = 200_000)
    }

    /** The app started, and the restore done. */
    private fun TestScope.started() {
        repository.start(backgroundScope)
        runCurrent()
    }

    /** Long enough for a change to the queue to be saved. */
    private fun TestScope.saved() {
        advanceTimeBy(2_000)
        runCurrent()
    }

    @Test
    fun `the last session comes back, and the save after it writes the play head alone`() = runTest {
        lastSession(ids = (1L..40L).toList(), index = 12)
        started()
        assertEquals((1L..40L).toList(), queueManager.currentQueue.map { it.id })
        assertEquals(12, queueManager.currentQueueIndex)
        assertEquals(61_000L, repository.pendingStart.value?.positionMs)
        assertNotNull(registry[12])

        // The file is as the restore read it. Gone now, it would be back if
        // the save that follows every start wrote the queue again.
        assertTrue(file.delete())
        saved()
        assertFalse("the whole queue was written again after a start", file.exists())
        assertEquals("the play head is still saved", 1, dao.stateWrites)
        assertEquals(12, dao.state!!.currentIndex)
        assertEquals("and keeps its second", 61_000L, dao.state!!.positionMs)
    }

    @Test
    fun `a track change writes the play head and leaves the file, a new song in the queue writes it`() = runTest {
        started()
        queueManager.setQueue((1L..30L).map { track(it) }, startIndex = 0)
        saved()
        assertEquals(30, QueueFile.read(file)!!.entries.size)

        assertTrue(file.delete())
        queueManager.skipToIndex(5)
        saved()
        assertFalse("a track change wrote the whole queue", file.exists())
        assertEquals(5, dao.state!!.currentIndex)
        assertEquals(6L, dao.state!!.currentTrackId)

        queueManager.addToQueue(listOf(track(31)))
        saved()
        assertEquals(31, QueueFile.read(file)!!.entries.size)
    }

    @Test
    fun `a queue started before the last session is read is not replaced by it`() = runTest {
        lastSession(ids = (1L..40L).toList(), index = 12)
        // A tap on Home, a shared link or Connect, while the file is read.
        queueManager.setQueue(listOf(track(100), track(101)), startIndex = 1)
        started()
        repository.awaitRestored()
        assertEquals(listOf(100L, 101L), queueManager.currentQueue.map { it.id })
        assertEquals(1, queueManager.currentQueueIndex)
        assertNull("the old session's second was put on the new song", repository.pendingStart.value)
        // The last session's songs are still known for what they are.
        assertNotNull(registry[12])

        saved()
        assertEquals(listOf(100L, 101L), QueueFile.read(file)!!.entries.map { it.track.id })
        assertEquals(101L, dao.state!!.currentTrackId)
    }

    @Test
    fun `a song the queue holds twice comes back at the copy that was playing`() = runTest {
        lastSession(ids = listOf(1, 2, 3, 1, 4), index = 3)
        started()
        assertEquals(3, queueManager.currentQueueIndex)
    }

    @Test
    fun `a play head saved for another queue finds its song`() = runTest {
        lastSession(ids = listOf(1, 2, 3, 4), index = 0)
        // As the app ending between the two writes leaves them: the new
        // queue's file beside the old queue's index.
        dao.state = dao.state!!.copy(currentIndex = 0, currentTrackId = 3)
        started()
        assertEquals(2, queueManager.currentQueueIndex)
    }

    @Test
    fun `the lyrics in a song's file stay out of the saved queue`() = runTest {
        started()
        val song = local(1).copy(lyrics = TrackLyrics(basic = "[00:01.00]La la la\n".repeat(200)))
        registry.put(1, song)
        registry.put(2, local(2))
        queueManager.setQueue(listOf(track(1), track(2)), startIndex = 0)
        saved()
        val entries = QueueFile.read(file)!!.entries
        assertNull(entries[0].unified!!.lyrics)
        assertEquals(song.copy(lyrics = null), entries[0].unified)

        // The registry still holds the lyrics; that is no reason to write the
        // file again at every track change.
        assertTrue(file.delete())
        queueManager.skipToIndex(1)
        saved()
        assertFalse(file.exists())
    }

    @Test
    fun `an emptied queue takes the saved session with it`() = runTest {
        lastSession(ids = listOf(1, 2, 3), index = 1)
        started()
        saved()
        queueManager.clearQueue()
        saved()
        assertFalse(file.exists())
        assertNull(dao.state)
    }
}
