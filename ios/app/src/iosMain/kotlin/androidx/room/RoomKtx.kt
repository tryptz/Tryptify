package androidx.room

/**
 * room-ktx's, which is Android's: [block] and every DAO call in it as one
 * write, undone whole if it throws. One inside another joins it.
 */
suspend fun <R> RoomDatabase.withTransaction(block: suspend () -> R): R =
    useWriterConnection { it.immediateTransaction { block() } }
