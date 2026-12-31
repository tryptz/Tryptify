package androidx.sqlite.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * What the phone's migrations are written on: here, a connection of the
 * bundled SQLite inside the migration's own transaction. Room on iOS hands
 * its migrations that connection ([tf.tryptify.db.PhoneMigration]).
 */
class SupportSQLiteDatabase(private val connection: SQLiteConnection) {
    fun execSQL(sql: String) = connection.execSQL(sql)
}
