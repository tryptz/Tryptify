package tf.tryptify.db

import androidx.room.RoomDatabaseConstructor
import tf.monochrome.android.data.db.MusicDatabase

/** Room writes the other half at the build. */
@Suppress("KotlinNoActualForExpect", "NO_ACTUAL_FOR_EXPECT")
expect object MusicDatabaseConstructor : RoomDatabaseConstructor<MusicDatabase> {
    override fun initialize(): MusicDatabase
}
