package tf.tryptify.db

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * A migration of the phone's, run by Room on iPhone as it is written: the
 * same SQL, so a database moves from one version to the next here exactly as
 * it does on Android, and a new version needs nothing done twice.
 */
abstract class PhoneMigration(startVersion: Int, endVersion: Int) : Migration(startVersion, endVersion) {
    abstract fun migrate(db: SupportSQLiteDatabase)
    final override fun migrate(connection: SQLiteConnection) = migrate(SupportSQLiteDatabase(connection))
}
