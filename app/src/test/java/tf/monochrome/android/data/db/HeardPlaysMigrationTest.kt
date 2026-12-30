package tf.monochrome.android.data.db

import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tf.monochrome.android.data.db.entity.PlayEventEntity

/**
 * A skipped song is not a play. v28 → v29 keeps what was heard of each play,
 * and measures the ones already recorded by when the next song started.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HeardPlaysMigrationTest {

    private val fresh = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), MusicDatabase::class.java)
        .allowMainThreadQueries()
        .build()

    @After
    fun close() = fresh.close()

    /** Name and type of every column, and the view's own text, which Room compares when it opens. */
    private fun shape(db: SupportSQLiteDatabase): Pair<Set<String>, String> {
        val columns = db.query("PRAGMA table_info(`play_events`)").use { c ->
            buildSet { while (c.moveToNext()) add("${c.getString(1)} ${c.getString(2)} ${c.getInt(3)} ${c.getInt(5)}") }
        }
        val view = db.query("SELECT sql FROM sqlite_master WHERE type = 'view' AND name = 'counted_plays'").use { c ->
            c.moveToFirst()
            c.getString(0)
        }
        return columns to view
    }

    @Test
    fun `the migrated database is the one a fresh install has, with skips measured`() {
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(ApplicationProvider.getApplicationContext())
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(28) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        val db = helper.writableDatabase
        db.execSQL(
            "CREATE TABLE `play_events` (`rowId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trackId` INTEGER NOT NULL, " +
                "`title` TEXT NOT NULL, `duration` INTEGER NOT NULL, `artistId` INTEGER, `artistName` TEXT NOT NULL, " +
                "`albumId` INTEGER, `albumTitle` TEXT, `albumCover` TEXT, `audioQuality` TEXT, `source` TEXT, " +
                "`playedAt` INTEGER NOT NULL, `cloudRowId` INTEGER)",
        )
        // Skipped after a second, heard whole, and the last one.
        listOf(0L, 1_000L, 241_000L).forEachIndexed { i, at ->
            db.execSQL("INSERT INTO play_events (trackId, title, duration, artistName, playedAt) VALUES ($i, 't$i', 240, 'a', $at)")
        }
        MusicDatabase.MIGRATION_28_29.migrate(db)
        assertEquals(shape(fresh.openHelper.writableDatabase), shape(db))
        val counted = db.query("SELECT title, listenedSeconds FROM counted_plays ORDER BY playedAt").use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to c.getInt(1)) }
        }
        assertEquals(listOf("t1" to 240, "t2" to 240), counted)
        helper.close()
    }

    private fun play(id: Long, at: Long, heard: Int?, seconds: Int = 240) =
        PlayEventEntity(trackId = id, title = "t$id", duration = seconds, artistName = "a", playedAt = at, heardSeconds = heard)

    @Test
    fun `the stats add up what was heard, not the songs' lengths`() = runBlocking {
        val dao = fresh.playEventDao()
        dao.insert(play(1, 0, heard = 130))
        dao.insert(play(2, 1_000_000, heard = 5))
        // An hour's mix left after five minutes is five minutes.
        dao.insert(play(3, 2_000_000, heard = 300, seconds = 3600))
        assertEquals(2, dao.playCount().first())
        assertEquals(430L, dao.totalListeningSeconds().first())
        assertEquals(listOf(130, 300), dao.momentsSince(0).map { it.listenedSeconds })
        assertEquals(listOf(240 to 130, 3600 to 300), dao.playsBetween(0, Long.MAX_VALUE).map { it.duration to it.listenedSeconds })
    }

    @Test
    fun `skips pulled from the cloud are measured, and plays that say are left alone`() = runBlocking {
        val dao = fresh.playEventDao()
        // Ten songs skipped a second apart, as the owner's video showed.
        (0L until 10).forEach { dao.insertFromCloud(play(it, it * 1_000, heard = null).copy(cloudRowId = it)) }
        dao.insert(play(20, 10_000, heard = 200))
        dao.insert(play(21, 20_000, heard = 240))
        dao.measureOldPlays()
        assertEquals(2, dao.playCount().first())
        assertEquals(440L, dao.totalListeningSeconds().first())
    }
}
