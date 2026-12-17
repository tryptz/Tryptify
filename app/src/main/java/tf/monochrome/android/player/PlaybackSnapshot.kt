package tf.monochrome.android.player

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack

/**
 * What the player writes down so it can come back to where it was.
 *
 * Pure Kotlin on purpose — no Android, no Room, no coroutines — so every
 * decision worth pinning is callable from the unit tests, which carry JUnit
 * and nothing else.
 */

/** Bumped when the shape below changes incompatibly; older blobs are discarded. */
const val PLAYBACK_SNAPSHOT_VERSION = 1

/**
 * One queue position.
 *
 * [unified] is load-bearing, not an optimization: `UnifiedTrackRegistry` is
 * in-memory and empty after process death, so a queue of bare [Track]s falls
 * through `resolveAndPlay` to the legacy TIDAL branch and plays a different
 * song under the right title.
 *
 * Both halves are stored because `UnifiedTrack.toLegacyTrack()` is not a
 * faithful inverse — it rewrites the album id to a hash — so deriving either
 * one would corrupt the entries that arrived as legacy tracks.
 */
@Serializable
data class PersistedQueueEntry(
    val track: Track,
    val unified: UnifiedTrack? = null,
)

/**
 * The entry the queue file keeps for [track]: [unified] without the lyrics
 * tagged inside the song's file. Every song of the listener's own carries
 * them, a few kilobytes each, and nothing reads them from here (the lyrics
 * view asks the file, `LocalLyrics`): in a queue of thousands they can be
 * most of the file, written again at every change to the queue.
 */
fun savedQueueEntry(track: Track, unified: UnifiedTrack?): PersistedQueueEntry =
    PersistedQueueEntry(track, if (unified?.lyrics == null) unified else unified.copy(lyrics = null))

@Serializable
data class PersistedQueue(
    /** No default: it must survive `encodeDefaults = false` to be worth checking. */
    val version: Int,
    val entries: List<PersistedQueueEntry> = emptyList(),
    /**
     * Pre-shuffle order, as indices into [entries]. Empty means identity — the
     * common case. A second copy of the list would double the blob to say it.
     */
    val originalOrder: List<Int> = emptyList(),
    /**
     * The lists the queue was played from, so it still carries on into the
     * next one after a restart. Optional, so blobs from before it read as
     * "none" and older builds skip it (`ignoreUnknownKeys`): no version bump.
     */
    val listContext: ListContext? = null,
)

object PlaybackSnapshotCodec {

    /**
     * `encodeDefaults = false` roughly halves the blob (most of `UnifiedTrack`
     * is null on any given track); `ignoreUnknownKeys` keeps a snapshot
     * readable after a later build adds a field. Same config the history rows
     * already round-trip `UnifiedTrack` through.
     */
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    fun encode(queue: PersistedQueue): String? =
        runCatching { json.encodeToString(queue) }.getOrNull()

    /** [queue] written to [out] as it is encoded, never as one string ([QueueFile]). */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun encodeTo(queue: PersistedQueue, out: java.io.OutputStream) {
        json.encodeToStream(PersistedQueue.serializer(), queue, out)
    }

    /** What [decode] answers, read from [input] as a stream. */
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    fun decodeFrom(input: java.io.InputStream): PersistedQueue? {
        val decoded = runCatching { json.decodeFromStream(PersistedQueue.serializer(), input) }.getOrNull()
            ?: return null
        if (decoded.version != PLAYBACK_SNAPSHOT_VERSION) return null
        if (decoded.entries.isEmpty()) return null
        return decoded
    }

    /**
     * Null for anything not worth acting on — malformed, wrong version, empty.
     * The caller reads that as "no snapshot" and leaves the user where they
     * are rather than somewhere wrong.
     */
    fun decode(raw: String?): PersistedQueue? {
        if (raw.isNullOrBlank()) return null
        val decoded = runCatching { json.decodeFromString<PersistedQueue>(raw) }.getOrNull()
            ?: return null
        if (decoded.version != PLAYBACK_SNAPSHOT_VERSION) return null
        if (decoded.entries.isEmpty()) return null
        return decoded
    }
}

/**
 * Encoding of the pre-shuffle queue order. Positional, never by track id: a
 * queue may hold the same track twice, and an id-keyed map collapses both
 * copies onto whichever it found first.
 */
object QueueOrdering {

    /**
     * [original] as indices into [current], dropping originals [current] no
     * longer holds. The two genuinely diverge: `QueueManager.originalQueue` is
     * maintained only by setQueue, addToQueue, clearUpcoming and toggleShuffle,
     * so treating it as a permutation would let a shuffle toggled off after a
     * restore resurrect tracks the user removed.
     *
     * Empty when the result is the identity — an unshuffled queue, not worth
     * storing.
     */
    fun encode(current: List<Track>, original: List<Track>): List<Int> {
        if (original.isEmpty() || current.isEmpty()) return emptyList()

        val free = HashMap<Long, ArrayDeque<Int>>()
        current.forEachIndexed { index, track ->
            free.getOrPut(track.id) { ArrayDeque() }.addLast(index)
        }

        val order = ArrayList<Int>(current.size)
        for (track in original) {
            val slots = free[track.id] ?: continue
            if (slots.isEmpty()) continue
            order.add(slots.removeFirst())
        }

        val identity = order.size == current.size && order.withIndex().all { it.value == it.index }
        return if (identity) emptyList() else order
    }

    /** [entries] back in their pre-shuffle order. An empty [order] is identity. */
    fun decode(entries: List<Track>, order: List<Int>): List<Track> {
        if (order.isEmpty()) return entries
        return order.mapNotNull { entries.getOrNull(it) }
    }
}

/**
 * What the queue file holds, with what it was written from, so that a save
 * can tell "nothing to write" without building the queue again.
 *
 * Every track change asks. Building the entries and the pre-shuffle order to
 * compare them cost a few hundred bytes a song each time, megabytes for a
 * library played from one tap; [holds] only looks.
 */
class SavedQueue(
    /** The file's contents. */
    val queue: PersistedQueue,
    /** The pre-shuffle list its order was worked out from. */
    val original: List<Track>,
    /** What the registry held for each entry when it was written, lyrics and all. */
    val unified: List<UnifiedTrack?>,
) {
    /**
     * Whether the file is still what [queue], [original] and [lists] would
     * write: the very same songs in the same places, the same pre-shuffle
     * list, the same lists, and for each song what [unifiedOf] says now
     * (a song's source can arrive after the queue was saved, and a restore
     * plays the wrong catalogue without it).
     */
    fun holds(
        queue: List<Track>,
        original: List<Track>,
        lists: ListContext?,
        unifiedOf: (Long) -> UnifiedTrack?,
    ): Boolean {
        val entries = this.queue.entries
        if (original !== this.original || lists != this.queue.listContext) return false
        if (entries.size != queue.size || unified.size != queue.size) return false
        for (i in queue.indices) {
            val track = queue[i]
            if (entries[i].track !== track || unified[i] != unifiedOf(track.id)) return false
        }
        return true
    }
}

/** Where a restored queue's play head goes. */
object SavedPlayHead {
    /**
     * The saved index when the song there is the saved song, else the first
     * place the song is found, else the saved index.
     *
     * The index is checked first, not the song looked for first: a queue may
     * hold a song twice (a playlist with it twice, an album and then a
     * playlist with one of its songs), and the search came back to its first
     * copy, hundreds of songs before the one that was playing. The search is
     * for saves whose index and queue disagree (an older build's, or one the
     * app ended between the two writes of). [savedTrackId] is 0 in saves from
     * before it was recorded, which finds nothing and leaves the index.
     */
    fun indexIn(tracks: List<Track>, savedIndex: Int, savedTrackId: Long): Int {
        if (tracks.getOrNull(savedIndex)?.id == savedTrackId) return savedIndex
        return tracks.indexOfFirst { it.id == savedTrackId }.takeIf { it >= 0 } ?: savedIndex
    }
}

/**
 * The saved queue's own file: the whole queue, as long as the list it was
 * played from, gzipped JSON in `noBackupFilesDir`.
 *
 * Until 2026-12-09 only 300 entries around the play head were saved, in one
 * text column of the database, so a shuffled playlist of thousands came back
 * as 300 songs whenever Android ended the app ("when shuffling a playlist ...
 * the song queue max out at 300", the owner). The window was there because a
 * database row is read through a cursor window of about 2 MB, and a whole
 * long queue as one row would not have been read back at all. A file has no
 * such limit, and gzip makes it about a tenth of the JSON.
 *
 * Written and read as a stream, so a long queue is never one string in
 * memory, and written to a temporary name first and moved over the old file,
 * so a write cut short (the app ended, the disk full) leaves the last good
 * save in place. The new file is synced to the disk before it takes the old
 * one's name: a rename can reach the disk before the bytes it names, and a
 * phone that loses power in between would come back with an empty file under
 * the right name, which reads as no saved queue at all.
 */
object QueueFile {
    fun write(file: File, queue: PersistedQueue) = write(file) { PlaybackSnapshotCodec.encodeTo(queue, it) }

    /** [encode]'s output as the file. A throw from it leaves the file as it was. */
    internal fun write(file: File, encode: (java.io.OutputStream) -> Unit) {
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        try {
            FileOutputStream(part).use { raw ->
                GZIPOutputStream(BufferedOutputStream(raw, BUFFER)).use { out ->
                    encode(out)
                    // The trailer and the buffer, then the disk, before the
                    // close below and the rename after it.
                    out.finish()
                    out.flush()
                    raw.fd.sync()
                }
            }
            if (!part.renameTo(file)) {
                part.copyTo(file, overwrite = true)
                part.delete()
            }
        } finally {
            part.delete()
        }
    }

    /** The saved queue; null when there is none, or it is unreadable, of another version or empty. */
    fun read(file: File): PersistedQueue? {
        if (!file.isFile) return null
        return runCatching {
            GZIPInputStream(BufferedInputStream(FileInputStream(file), BUFFER)).use { PlaybackSnapshotCodec.decodeFrom(it) }
        }.getOrNull()
    }

    fun delete(file: File) {
        file.delete()
        File(file.path + ".part").delete()
    }

    private const val BUFFER = 64 * 1024
}

/**
 * When a position is worth writing to disk. Player events and a heartbeat both
 * feed the save, so without a throttle a pause mid-seek is several writes in a
 * millisecond. [flush] is for when losing the write loses the feature: a pause,
 * a seek, the task swiped away, the service dying.
 */
object PositionWriteThrottle {
    const val MIN_INTERVAL_MS = 5_000L
    const val MIN_DELTA_MS = 1_000L

    fun shouldWrite(
        lastWriteAt: Long,
        now: Long,
        lastPositionMs: Long,
        positionMs: Long,
        flush: Boolean,
    ): Boolean {
        if (flush) return true
        // Backwards means a seek back or a new track, so the stored position
        // is wrong about which second of which song. Always write.
        if (positionMs < lastPositionMs) return true
        return now - lastWriteAt >= MIN_INTERVAL_MS &&
            positionMs - lastPositionMs >= MIN_DELTA_MS
    }
}
