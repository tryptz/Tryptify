package tf.monochrome.android.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.AudioCodec
import tf.monochrome.android.domain.model.AudioQuality
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.SourceType
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.domain.model.UnifiedTrack

class PlaybackSnapshotTest {

    private fun track(id: Long, title: String = "Track $id") = Track(id = id, title = title)

    private fun unified(id: String, source: PlaybackSource, type: SourceType) = UnifiedTrack(
        id = id,
        title = "Title",
        durationSeconds = 200,
        artistName = "Artist",
        source = source,
        sourceType = type,
    )

    // ── Serialization ───────────────────────────────────────────────
    //
    // PlaybackSource is sealed, discriminated by @SerialName. A rename there
    // would not fail the build — it would send every restored local file down
    // the legacy catalog path to play a different song under the right title.
    // Hence a test per source.

    private fun assertSourceRoundTrips(source: PlaybackSource, type: SourceType) {
        val snapshot = PersistedQueue(
            version = PLAYBACK_SNAPSHOT_VERSION,
            entries = listOf(PersistedQueueEntry(track(1), unified("u1", source, type))),
        )
        val decoded = PlaybackSnapshotCodec.decode(PlaybackSnapshotCodec.encode(snapshot))
        assertNotNull(decoded)
        assertEquals(source, decoded!!.entries.single().unified?.source)
    }

    @Test
    fun `a local file survives the round trip`() {
        assertSourceRoundTrips(
            PlaybackSource.LocalFile(
                filePath = "/storage/emulated/0/Music/a.flac",
                codec = AudioCodec.FLAC,
                sampleRate = 44_100,
                bitDepth = 16,
            ),
            SourceType.LOCAL,
        )
    }

    @Test
    fun `a live station survives the round trip`() {
        assertSourceRoundTrips(
            PlaybackSource.RadioStream(stationUuid = "abc", url = "https://example/stream"),
            SourceType.LIVE_RADIO,
        )
    }

    @Test
    fun `a catalog track survives the round trip`() {
        assertSourceRoundTrips(
            PlaybackSource.QobuzCached(qobuzId = 42, preferredQuality = AudioQuality.LOSSLESS),
            SourceType.QOBUZ,
        )
    }

    @Test
    fun `an entry with no unified track is allowed`() {
        val snapshot = PersistedQueue(
            version = PLAYBACK_SNAPSHOT_VERSION,
            entries = listOf(PersistedQueueEntry(track(7))),
        )
        val decoded = PlaybackSnapshotCodec.decode(PlaybackSnapshotCodec.encode(snapshot))
        assertNotNull(decoded)
        assertEquals(7L, decoded!!.entries.single().track.id)
        assertNull(decoded.entries.single().unified)
    }

    // ── Refusing to act on a bad snapshot ───────────────────────────
    //
    // Each must read as "no snapshot" rather than throw or restore something
    // wrong. Landing where they are today is the acceptable failure.

    @Test
    fun `malformed json is no snapshot`() {
        assertNull(PlaybackSnapshotCodec.decode("{ not json"))
    }

    @Test
    fun `empty and null are no snapshot`() {
        assertNull(PlaybackSnapshotCodec.decode(""))
        assertNull(PlaybackSnapshotCodec.decode(null))
    }

    @Test
    fun `a snapshot from a different version is no snapshot`() {
        val raw = PlaybackSnapshotCodec.encode(
            PersistedQueue(
                version = PLAYBACK_SNAPSHOT_VERSION + 1,
                entries = listOf(PersistedQueueEntry(track(1))),
            )
        )
        assertNull(PlaybackSnapshotCodec.decode(raw))
    }

    @Test
    fun `an empty queue is no snapshot`() {
        val raw = PlaybackSnapshotCodec.encode(PersistedQueue(version = PLAYBACK_SNAPSHOT_VERSION))
        assertNull(PlaybackSnapshotCodec.decode(raw))
    }

    // ── Queue ordering ──────────────────────────────────────────────

    @Test
    fun `an unshuffled queue stores no ordering`() {
        val queue = listOf(track(1), track(2), track(3))
        assertTrue(QueueOrdering.encode(queue, queue).isEmpty())
    }

    @Test
    fun `a shuffled queue round-trips to its original order`() {
        val original = listOf(track(1), track(2), track(3), track(4))
        val shuffled = listOf(track(3), track(1), track(4), track(2))
        val order = QueueOrdering.encode(shuffled, original)
        assertEquals(original.map { it.id }, QueueOrdering.decode(shuffled, order).map { it.id })
    }

    @Test
    fun `duplicate tracks map to distinct positions`() {
        // Matching by id collapses both copies onto whichever it found first.
        val original = listOf(track(1), track(2), track(1))
        val shuffled = listOf(track(2), track(1), track(1))
        val order = QueueOrdering.encode(shuffled, original)
        assertEquals(listOf(1, 0, 2), order)
        assertEquals(original.map { it.id }, QueueOrdering.decode(shuffled, order).map { it.id })
    }

    @Test
    fun `originals the queue no longer holds are dropped`() {
        // originalQueue survives setQueue and toggleShuffle but not
        // removeFromQueue or move, so the two really diverge — as a permutation
        // it would resurrect deleted tracks when shuffle is toggled off.
        val original = listOf(track(1), track(2), track(3))
        val current = listOf(track(3), track(1))
        val order = QueueOrdering.encode(current, original)
        assertEquals(listOf(1L, 3L), QueueOrdering.decode(current, order).map { it.id })
    }

    @Test
    fun `an empty ordering decodes as identity`() {
        val queue = listOf(track(1), track(2))
        assertEquals(queue, QueueOrdering.decode(queue, emptyList()))
    }

    @Test
    fun `an out-of-range ordering does not throw`() {
        val queue = listOf(track(1), track(2))
        assertEquals(listOf(2L), QueueOrdering.decode(queue, listOf(1, 9)).map { it.id })
    }

    // ── The whole queue, in its own file ───────────────────────────
    //
    // Until 2026-12-09 only 300 entries around the play head were saved, so a
    // shuffled playlist of thousands came back as 300 songs after Android
    // ended the app. The whole queue is saved now, to a gzipped file.

    private fun tempFile(): java.io.File =
        java.nio.file.Files.createTempDirectory("queue").toFile().resolve("playback_queue.json.gz")

    private fun longQueue(size: Int) = PersistedQueue(
        version = PLAYBACK_SNAPSHOT_VERSION,
        entries = (1..size).map { i ->
            PersistedQueueEntry(
                track(i.toLong(), "Song number $i, a title of some length"),
                unified(
                    "local_$i",
                    PlaybackSource.LocalFile(
                        filePath = "/storage/emulated/0/Music/Artist $i/Album/$i - Song.flac",
                        codec = AudioCodec.FLAC,
                        sampleRate = 44_100,
                        bitDepth = 16,
                    ),
                    SourceType.LOCAL,
                ),
            )
        },
        // Shuffled: the pre-shuffle order is kept for every entry too.
        originalOrder = (0 until size).reversed().toList(),
    )

    @Test
    fun `a queue of thousands is saved and read back whole`() {
        val file = tempFile()
        val queue = longQueue(5_000)
        QueueFile.write(file, queue)
        val back = QueueFile.read(file)
        assertNotNull(back)
        assertEquals(5_000, back!!.entries.size)
        assertEquals(queue, back)
        // Gzipped, so even this is a small file (a database row is read
        // through a window of about 2 MB; the file has no such limit).
        assertTrue("${file.length()} bytes", file.length() < 2_000_000)
    }

    @Test
    fun `a write that fails midway leaves the last good save in place`() {
        val file = tempFile()
        val good = longQueue(10)
        QueueFile.write(file, good)
        val before = file.readBytes()
        // The encoder gets some of the queue out and then fails, as a full
        // disk or a song that will not encode would make it.
        val failure = runCatching {
            QueueFile.write(file) { out ->
                out.write(ByteArray(200_000) { (it * 31).toByte() })
                out.flush()
                throw java.io.IOException("no space left on device")
            }
        }.exceptionOrNull()
        assertTrue("the failure is the caller's to know of", failure is java.io.IOException)
        assertTrue("the saved file was touched", before.contentEquals(file.readBytes()))
        assertEquals(good, QueueFile.read(file))
        assertFalse("half a queue was left behind", java.io.File(file.path + ".part").exists())
    }

    @Test
    fun `a part file the app ended on is ignored, and gone after the next write`() {
        val file = tempFile()
        val good = longQueue(10)
        QueueFile.write(file, good)
        // What a write the app ended in the middle of leaves: a part file.
        java.io.File(file.path + ".part").writeBytes(byteArrayOf(31, -117, 8, 0))
        assertEquals(good, QueueFile.read(file))
        // The next write replaces both.
        QueueFile.write(file, longQueue(3))
        assertEquals(3, QueueFile.read(file)!!.entries.size)
        assertFalse(java.io.File(file.path + ".part").exists())
    }

    // ── What the file holds, asked without building it ──────────────
    //
    // Every track change asks whether the file is still right. It built the
    // whole queue again to compare; SavedQueue.holds only looks.

    private fun savedFrom(
        queue: List<Track>,
        original: List<Track> = queue,
        unified: Map<Long, UnifiedTrack> = emptyMap(),
        lists: ListContext? = null,
    ) = SavedQueue(
        queue = PersistedQueue(
            version = PLAYBACK_SNAPSHOT_VERSION,
            entries = queue.map { savedQueueEntry(it, unified[it.id]) },
            originalOrder = QueueOrdering.encode(queue, original),
            listContext = lists,
        ),
        original = original,
        unified = queue.map { unified[it.id] },
    )

    @Test
    fun `the file still holds a queue nothing happened to`() {
        val queue = (1L..50L).map { track(it) }
        val local = unified("local_1", PlaybackSource.LocalFile("/music/1.flac", AudioCodec.FLAC, 44_100), SourceType.LOCAL)
        val sources = mapOf(1L to local)
        val lists = ListContext(head = ListRef.Album(7))
        val saved = savedFrom(queue, unified = sources, lists = lists)
        assertTrue(saved.holds(queue, queue, lists) { sources[it] })
        // The same songs in a new list, as a move there and back leaves them.
        assertTrue(saved.holds(queue.toList(), queue, lists) { sources[it] })
        // The registry handing out an equal copy (Recently Played reads its
        // rows back in on every change) is no change.
        assertTrue(saved.holds(queue, queue, lists) { sources[it]?.copy() })
    }

    @Test
    fun `the file no longer holds a queue that changed`() {
        val queue = (1L..50L).map { track(it) }
        val shuffled = queue.reversed()
        val local = unified("local_1", PlaybackSource.LocalFile("/music/1.flac", AudioCodec.FLAC, 44_100), SourceType.LOCAL)
        val sources = mapOf(1L to local)
        val lists = ListContext(head = ListRef.Album(7))
        val saved = savedFrom(queue, unified = sources, lists = lists)

        assertFalse("a song added", saved.holds(queue + track(51), queue, lists) { sources[it] })
        assertFalse("a song removed", saved.holds(queue.drop(1), queue, lists) { sources[it] })
        assertFalse("two songs swapped", saved.holds(listOf(queue[1], queue[0]) + queue.drop(2), queue, lists) { sources[it] })
        assertFalse("another pre-shuffle order", saved.holds(queue, shuffled, lists) { sources[it] })
        assertFalse("another list to carry on into", saved.holds(queue, queue, ListContext(head = ListRef.Album(8))) { sources[it] })
        assertFalse("no lists any more", saved.holds(queue, queue, null) { sources[it] })
        // A song's source learnt after the save: without it in the file, a
        // restore would play the song from the wrong catalogue.
        val qobuz = unified("q2", PlaybackSource.QobuzCached(2), SourceType.API)
        assertFalse("a source learnt since", saved.holds(queue, queue, lists) { if (it == 2L) qobuz else sources[it] })
        assertFalse("a source forgotten since", saved.holds(queue, queue, lists) { null })
    }

    @Test
    fun `what a restore read is what the first save finds in the file`() {
        val file = tempFile()
        val written = longQueue(200)
        QueueFile.write(file, written)
        val read = QueueFile.read(file)!!
        // As PlaybackStateRepository.restore puts it back: the tracks into the
        // queue, each source into the registry, the order decoded.
        val tracks = read.entries.map { it.track }
        val registry = read.entries.associate { it.track.id to it.unified }
        val original = QueueOrdering.decode(tracks, read.originalOrder)
        val saved = SavedQueue(read, original, read.entries.map { it.unified })
        assertTrue(saved.holds(tracks, original, read.listContext) { registry[it] })
    }

    @Test
    fun `the lyrics inside a song's file are not saved with the queue`() {
        val withLyrics = unified("local_1", PlaybackSource.LocalFile("/music/1.flac", AudioCodec.FLAC, 44_100), SourceType.LOCAL)
            .copy(lyrics = tf.monochrome.android.domain.model.TrackLyrics(basic = "[00:01.00]La la la\n".repeat(200)))
        val entry = savedQueueEntry(track(1), withLyrics)
        assertNull(entry.unified!!.lyrics)
        assertEquals("everything else is kept", withLyrics.copy(lyrics = null), entry.unified)
        // One without lyrics is kept as it is, not copied.
        val plain = withLyrics.copy(lyrics = null)
        assertTrue(savedQueueEntry(track(1), plain).unified === plain)
        assertNull(savedQueueEntry(track(1), null).unified)

        // And the file is still right for the song as the registry holds it,
        // lyrics and all: it is not written again at every track change.
        val queue = listOf(track(1))
        val saved = savedFrom(queue, unified = mapOf(1L to withLyrics))
        assertNull(saved.queue.entries.single().unified!!.lyrics)
        assertTrue(saved.holds(queue, queue, null) { withLyrics })
    }

    // ── Where the play head comes back ──────────────────────────────

    @Test
    fun `the play head comes back to the saved place of a song the queue holds twice`() {
        val queue = listOf(1L, 2L, 3L, 1L, 4L).map { track(it) }
        assertEquals(3, SavedPlayHead.indexIn(queue, savedIndex = 3, savedTrackId = 1))
        assertEquals(0, SavedPlayHead.indexIn(queue, savedIndex = 0, savedTrackId = 1))
    }

    @Test
    fun `an index that is not the saved song's is not trusted`() {
        val queue = listOf(1L, 2L, 3L, 4L).map { track(it) }
        // The index of another queue: the song is looked for.
        assertEquals(2, SavedPlayHead.indexIn(queue, savedIndex = 0, savedTrackId = 3))
        assertEquals(2, SavedPlayHead.indexIn(queue, savedIndex = 40, savedTrackId = 3))
        assertEquals(2, SavedPlayHead.indexIn(queue, savedIndex = -1, savedTrackId = 3))
        // The song is not in the queue at all: the index is all there is.
        assertEquals(1, SavedPlayHead.indexIn(queue, savedIndex = 1, savedTrackId = 99))
        // A save from before the id was recorded.
        assertEquals(3, SavedPlayHead.indexIn(queue, savedIndex = 3, savedTrackId = 0))
    }

    @Test
    fun `no file, a broken file or another version is no saved queue`() {
        val file = tempFile()
        assertNull(QueueFile.read(file))
        file.parentFile!!.mkdirs()
        file.writeBytes("not gzip at all".toByteArray())
        assertNull(QueueFile.read(file))
        QueueFile.write(file, longQueue(4).copy(version = PLAYBACK_SNAPSHOT_VERSION + 1))
        assertNull(QueueFile.read(file))
        QueueFile.write(file, longQueue(4).copy(entries = emptyList()))
        assertNull(QueueFile.read(file))
    }

    @Test
    fun `deleting the saved queue removes it and any part file`() {
        val file = tempFile()
        QueueFile.write(file, longQueue(2))
        java.io.File(file.path + ".part").writeText("x")
        QueueFile.delete(file)
        assertFalse(file.exists())
        assertFalse(java.io.File(file.path + ".part").exists())
        assertNull(QueueFile.read(file))
    }

    // ── When a position is worth writing ────────────────────────────

    @Test
    fun `a flush always writes`() {
        assertTrue(
            PositionWriteThrottle.shouldWrite(
                lastWriteAt = 1_000, now = 1_010,
                lastPositionMs = 5_000, positionMs = 5_010, flush = true,
            )
        )
    }

    @Test
    fun `a small move moments later does not write`() {
        assertFalse(
            PositionWriteThrottle.shouldWrite(
                lastWriteAt = 1_000, now = 1_300,
                lastPositionMs = 5_000, positionMs = 5_300, flush = false,
            )
        )
    }

    @Test
    fun `a move after the interval writes`() {
        assertTrue(
            PositionWriteThrottle.shouldWrite(
                lastWriteAt = 1_000, now = 1_000 + PositionWriteThrottle.MIN_INTERVAL_MS,
                lastPositionMs = 5_000, positionMs = 10_000, flush = false,
            )
        )
    }

    @Test
    fun `going backwards always writes`() {
        // A seek back or a track change: the stored position is wrong about
        // which second of which song, so it can't wait for the interval.
        assertTrue(
            PositionWriteThrottle.shouldWrite(
                lastWriteAt = 1_000, now = 1_010,
                lastPositionMs = 120_000, positionMs = 0, flush = false,
            )
        )
    }

    @Test
    fun `a long wait with no movement does not write`() {
        assertFalse(
            PositionWriteThrottle.shouldWrite(
                lastWriteAt = 1_000, now = 60_000,
                lastPositionMs = 5_000, positionMs = 5_000, flush = false,
            )
        )
    }
}
