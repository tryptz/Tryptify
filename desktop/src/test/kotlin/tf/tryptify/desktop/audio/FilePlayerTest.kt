package tf.tryptify.desktop.audio

import tf.monochrome.android.audio.eq.LinkBandAnalysis
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import tf.monochrome.android.audio.eq.SpectrogramRules
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The file player, with no sound device: what goes out is collected, or
 * taken at the pace of a clock the test moves.
 */
class FilePlayerTest {
    @get:Rule val folder = TemporaryFolder()

    private var player: FilePlayer? = null

    @After
    fun close() {
        player?.close()
    }

    /** Takes everything at once and keeps it. */
    private class Collected : AudioOutput {
        val heard = ArrayList<Float>()
        var rate = 0
        var opens = 0
        private var total = 0L
        override val audible get() = true
        override fun open(sampleRate: Int): Boolean {
            rate = sampleRate
            opens++
            total = 0L
            return true
        }
        @Synchronized override fun write(stereo: FloatArray, frames: Int) {
            for (i in 0 until frames * 2) heard += stereo[i]
            total += frames
        }
        override val played: Long @Synchronized get() = total
        override val written: Long @Synchronized get() = total
        override fun pause() = Unit
        override fun resume() = Unit
        override fun flush() = Unit
        override fun drain() = Unit
        override fun close() = Unit
        @Synchronized fun copy(): FloatArray = heard.toFloatArray()
    }

    /** A WAV of [frames] frames at [rate]: each channel a tone of its own, 16 bits. */
    private fun wav(name: String, frames: Int, rate: Int = 44100, hz: DoubleArray = doubleArrayOf(440.0, 1000.0), level: Double = 0.5): File {
        val channels = hz.size
        val data = ByteBuffer.allocate(frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) for (f in hz) data.putShort(Math.round(level * 32767.0 * sin(2.0 * PI * f * i / rate)).toShort())
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + data.capacity()).put("WAVE".toByteArray())
        head.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(channels.toShort()).putInt(rate)
            .putInt(rate * channels * 2).putShort((channels * 2).toShort()).putShort(16)
        head.put("data".toByteArray()).putInt(data.capacity())
        return File(folder.root, name).apply { writeBytes(head.array() + data.array()) }
    }

    private fun until(what: String, millis: Long = 10_000, done: () -> Boolean) {
        val end = System.nanoTime() + millis * 1_000_000
        while (!done()) {
            if (System.nanoTime() > end) throw AssertionError("waited $millis ms for: $what")
            Thread.sleep(2)
        }
    }

    private fun player(output: AudioOutput, volume: Float = 1f): FilePlayer =
        FilePlayer(volume, outputs = { rate -> output.also { it.open(rate) } }, tags = Track::named).also { player = it }

    private fun rms(samples: FloatArray, channel: Int): Float {
        var sum = 0.0
        var i = channel
        while (i < samples.size) {
            sum += samples[i] * samples[i]
            i += 2
        }
        return sqrt(sum / (samples.size / 2)).toFloat()
    }

    @Test
    fun `a song plays to its end, and what goes out is what the file holds`() {
        val out = Collected()
        val p = player(out)
        val file = wav("song.wav", 30_000)
        assertNull(p.nowPlaying)
        p.open(listOf(file))
        assertTrue(p.playing)
        until("the end of the song") { !p.playing }
        val heard = out.copy()
        assertEquals(30_000 * 2, heard.size)
        assertEquals(44100, out.rate)
        val whole = AudioSources.open(file).use { s -> FloatArray(60_000).also { s.read(it, 30_000) } }
        for (i in heard.indices) assertEquals("sample $i", whole[i], heard[i], 0f)
        // Back at the start of the last song, waiting.
        assertEquals(0, p.index)
        assertEquals(0L, p.positionMillis)
        assertEquals("song", p.nowPlaying?.title)
        assertEquals(680L, p.nowPlaying?.durationMillis)
        // And it plays again from there.
        p.playPause()
        until("the song a second time") { out.copy().size == 120_000 && !p.playing }
    }

    @Test
    fun `the player never announces its changes from a thread of its own`() {
        // Compose tells the window of a change on the window's thread. Told from the player's, while the
        // window composes its first reader of that state, the change is never seen (FilePlayer.change).
        val announcedOn = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val watching = androidx.compose.runtime.snapshots.Snapshot.registerApplyObserver { _, _ -> announcedOn += Thread.currentThread().name }
        try {
            val p = player(Collected())
            p.open(listOf(wav("song.wav", 30_000), wav("other.wav", 30_000)))
            until("the end of both") { !p.playing && p.index == 1 }
            p.changeVolume(0.5f)
            p.toggleMute()
            p.playPause()
            until("the last one again") { !p.playing }
        } finally {
            watching.dispose()
        }
        assertTrue("announced on $announcedOn", announcedOn.none { it.startsWith("tryptify-") })
    }

    @Test
    fun `the volume turns it down as the ear hears it, and muted is silence`() {
        val out = Collected()
        val p = player(out, volume = 0.5f)
        p.open(listOf(wav("quiet.wav", 20_000)))
        until("the end") { !p.playing }
        // Half way on the slider is a quarter of the level: the square, so the bottom of the slider is not all of the change.
        assertEquals(0.5f * 0.25f / sqrt(2f), rms(out.copy(), 0), 0.002f)

        val silent = Collected()
        player?.close()
        val q = player(silent)
        q.toggleMute()
        q.open(listOf(wav("muted.wav", 20_000)))
        until("the end, muted") { !q.playing }
        assertEquals(40_000, silent.copy().size)
        assertTrue(silent.copy().all { it == 0f })
    }

    @Test
    fun `songs follow each other, each at its own rate, and the last one stops`() {
        val out = Collected()
        val p = player(out)
        val seen = ArrayList<String>()
        val a = wav("1 first.wav", 8_000)
        val b = wav("2 second.wav", 9_000, rate = 48_000)
        val c = wav("10 third.wav", 7_000, rate = 48_000)
        p.open(listOf(c, b, a).map { it })
        // As opened: nothing sorts files the listener picked one by one.
        assertEquals(listOf("10 third", "2 second", "1 first"), p.queue.map { it.title })
        until("the end of the queue") {
            p.nowPlaying?.title?.let { if (seen.lastOrNull() != it) seen += it }
            !p.playing
        }
        assertEquals(2, p.index)
        assertEquals((7_000 + 9_000 + 8_000) * 2, out.copy().size)
        // The device is opened again only when the rate changes.
        assertEquals(2, out.opens)
        assertEquals(44100, out.rate)
    }

    @Test
    fun `a folder is its music in order, and a file that is not music is passed over and named`() {
        val out = Collected()
        val p = player(out)
        val album = folder.newFolder("Album")
        File(folder.root, "a.wav").let { wav("a.wav", 5_000).copyTo(File(album, "1 a.wav")) }
        File(album, "2 broken.flac").writeText("not a flac at all")
        wav("c.wav", 6_000).copyTo(File(album, "3 c.wav"))
        File(album, "cover.jpg").writeText("x")
        p.open(listOf(album))
        assertEquals(listOf("1 a", "2 broken", "3 c"), p.queue.map { it.title })
        until("the end") { !p.playing && p.index == 2 }
        assertEquals("2 broken", p.unplayable?.title)
        assertEquals((5_000 + 6_000) * 2, out.copy().size)
    }

    @Test
    fun `the song after a file that cannot be played is playing, and the player says so`() {
        val clock = AtomicLong(0L)
        val out = SilentOutput { clock.get() }
        val p = player(out)
        val album = folder.newFolder("Album")
        File(album, "1 broken.flac").writeText("not a flac at all")
        wav("long.wav", 44_100 * 10).copyTo(File(album, "2 long.wav"))
        p.open(listOf(album))
        until("the song after the broken one") { p.index == 1 && p.durationMillis > 0L }
        // It said "paused" from the bad file on, while the next song played.
        assertTrue(p.playing)
        clock.addAndGet(1_000_000_000L)
        until("a second of it heard") { abs(p.positionMillis - 1_000L) <= 150L }
        assertTrue(p.playing)
        assertEquals("1 broken", p.unplayable?.title)
    }

    @Test
    fun `a file that cannot be played with nothing after it leaves the player stopped`() {
        val p = player(Collected())
        val broken = File(folder.root, "broken.flac").apply { writeText("not a flac at all") }
        p.open(listOf(broken))
        until("the file to be named") { p.unplayable != null }
        assertFalse(p.playing)
    }

    @Test
    fun `the place in the song is what has been heard, pause holds it and a seek moves it`() {
        val clock = AtomicLong(0L)
        val out = SilentOutput { clock.get() }
        val p = player(out)
        p.open(listOf(wav("long.wav", 44_100 * 10)))
        until("the device to fill") { out.written >= 4_410 }
        assertEquals(0L, p.positionMillis)
        assertFalse(p.audible)

        clock.addAndGet(2_000_000_000L)
        until("two seconds heard") { abs(p.positionMillis - 2_000L) <= 150L }

        p.playPause()
        assertFalse(p.playing)
        // The device takes what it is being handed (a few milliseconds of it), and then the pause is seen.
        until("the pause to be taken") {
            clock.addAndGet(2_000_000L)
            out.paused
        }
        Thread.sleep(50)
        val held = p.positionMillis
        assertTrue("paused at $held", held in 1_900L..2_400L)
        clock.addAndGet(3_000_000_000L)
        Thread.sleep(100)
        assertEquals(held, p.positionMillis)

        p.seekTo(0.7f)
        assertEquals(7_000L, p.positionMillis)
        p.playPause()
        until("playing again") {
            clock.addAndGet(2_000_000L)
            !out.paused
        }
        clock.addAndGet(1_000_000_000L)
        until("a second after the seek") {
            clock.addAndGet(2_000_000L)
            p.positionMillis in 7_900L..8_600L
        }

        // While it plays: the place jumps at once and is not pulled back to the old one meanwhile.
        p.seekBy(-5_000)
        val asked = p.positionMillis
        assertTrue("asked for $asked", asked in 2_900L..3_600L)
        var least = asked
        until("on from five seconds back") {
            clock.addAndGet(2_000_000L)
            least = minOf(least, p.positionMillis)
            assertTrue("the place went back to ${p.positionMillis}", p.positionMillis < asked + 1_500L)
            p.positionMillis in asked + 300L..asked + 1_200L
        }
        // To the frame the millisecond falls in, no further back.
        assertTrue("it went back to $least", least >= asked - 2L)

        // Past the end is the end: the song finishes and waits at its start.
        p.seekBy(60_000)
        until("the end") {
            clock.addAndGet(2_000_000L)
            !p.playing && p.positionMillis == 0L
        }
    }

    @Test
    fun `the place for the words moves with every millisecond heard, not in the bar's tenths`() {
        val clock = AtomicLong(0L)
        val out = SilentOutput { clock.get() }
        val p = player(out)
        p.open(listOf(wav("words.wav", 44_100 * 10)))
        until("the device to fill") { out.written >= 4_410 }
        clock.addAndGet(1_000_000_000L)
        until("a second heard") { abs(p.positionMillis - 1_000L) <= 150L }
        val shown = p.positionMillis
        // 40 ms on: less than the bar's step, and the words' place has it.
        clock.addAndGet(40_000_000L)
        until("the device to take it") { p.placeNow() >= 1_035L }
        assertTrue("the place is ${p.placeNow()}", p.placeNow() in 1_035L..1_200L)
        assertTrue("the bar moved in a smaller step than it draws", p.positionMillis - shown < 150L)
        // Paused, it is where the bar is; and a seek asked for is the place at once.
        p.playPause()
        until("the pause") {
            clock.addAndGet(2_000_000L)
            out.paused
        }
        Thread.sleep(30)
        assertEquals(p.positionMillis, p.placeNow())
        p.seekTo(0.5f)
        assertEquals(5_000L, p.placeNow())
    }

    @Test
    fun `the bass of what is being heard is measured for the lyrics' beat, and silence is silence`() {
        val clock = AtomicLong(0L)
        val out = SilentOutput { clock.get() }
        val p = player(out)
        assertEquals(LinkBandAnalysis.SILENT_DB, p.bandDb(40f, 110f), 0f)
        p.open(
            listOf(
                wav("bass.wav", 44_100 * 5, hz = doubleArrayOf(60.0)),
                wav("treble.wav", 44_100 * 5, hz = doubleArrayOf(3_000.0)),
            ),
        )
        until("the device to fill") { out.written >= 4_410 }
        // Loaded and not a frame heard: nothing yet, not the last song's sound.
        assertEquals(LinkBandAnalysis.SILENT_DB, p.bandDb(40f, 110f), 0f)
        clock.addAndGet(500_000_000L)
        until("half a second heard") { abs(p.positionMillis - 500L) <= 150L }
        // A sine at half scale, inside the band: its RMS, 9 dB under full, as the music links measure a band.
        assertEquals(-9f, p.bandDb(40f, 110f), 1.5f)
        assertTrue("60 Hz reads ${p.bandDb(2_000f, 4_000f)} dB at 3 kHz", p.bandDb(2_000f, 4_000f) < -60f)

        // Before the volume: turned down, the words kick as hard.
        p.changeVolume(0.1f)
        clock.addAndGet(300_000_000L)
        until("more of it heard") { abs(p.positionMillis - 800L) <= 150L }
        assertEquals(-9f, p.bandDb(40f, 110f), 1.5f)

        // Paused, the beat rests.
        p.playPause()
        until("the pause") {
            clock.addAndGet(2_000_000L)
            out.paused
        }
        assertEquals(LinkBandAnalysis.SILENT_DB, p.bandDb(40f, 110f), 0f)

        // The next song has none in the band.
        p.next()
        until("the next song") { p.index == 1 && p.durationMillis > 0L }
        if (!p.playing) p.playPause()
        until("it to play") {
            clock.addAndGet(2_000_000L)
            p.playing && !out.paused
        }
        clock.addAndGet(500_000_000L)
        until("half a second of it heard") { abs(p.positionMillis - 500L) <= 150L }
        assertTrue("3 kHz reads ${p.bandDb(40f, 110f)} dB in the bass", p.bandDb(40f, 110f) < -60f)
        assertEquals(-9f, p.bandDb(2_000f, 4_000f), 1.5f)
    }

    @Test
    fun `previous goes to the start of the song, or to the one before when it has just begun`() {
        val clock = AtomicLong(0L)
        val out = SilentOutput { clock.get() }
        val p = player(out)
        p.open(listOf(wav("1.wav", 44_100 * 8), wav("2.wav", 44_100 * 9)))
        p.next()
        assertEquals(1, p.index)
        p.next()
        assertEquals("there is no third", 1, p.index)
        until("the second song to load") {
            clock.addAndGet(2_000_000L)
            p.durationMillis == 9_000L && out.written >= 4_410
        }
        clock.addAndGet(4_000_000_000L)
        until("four seconds in") { p.positionMillis >= 3_800L }
        p.previous()
        assertEquals(1, p.index)
        assertEquals(0L, p.positionMillis)
        p.previous()
        assertEquals(0, p.index)
        p.previous()
        assertEquals(0, p.index)
    }

    @Test
    fun `the spectrogram is fed the sound being heard, only while a picture wants it`() {
        val clock = AtomicLong(0L)
        val out = SilentOutput { clock.get() }
        val p = player(out)
        p.open(listOf(wav("tone.wav", 48_000 * 6, rate = 48_000, hz = doubleArrayOf(1000.0, 1000.0))))
        until("the device to fill") { out.written >= 4_800 }
        clock.addAndGet(1_000_000_000L)
        until("a second heard") { p.positionMillis >= 900L }
        assertEquals("nobody is looking", 0L, p.feed.count)

        p.feed.acquire()
        repeat(20) {
            clock.addAndGet(50_000_000L)
            Thread.sleep(15)
        }
        until("spectra") { p.feed.count > 20 }
        assertEquals(48_000, p.feed.sampleRate)
        val newest = p.feed.spectrum(p.feed.count - 1)
        val peak = newest.indices.maxBy { newest[it] }
        // 256 bands from 20 Hz to 20 kHz, evenly by pitch: 1 kHz is a little past the middle.
        val band = (Math.log(1000.0 / SpectrogramRules.MIN_FREQ) / Math.log((SpectrogramRules.MAX_FREQ / SpectrogramRules.MIN_FREQ).toDouble()) * (newest.size - 1)).toInt()
        assertTrue("the loudest band is $peak, 1 kHz is $band", abs(peak - band) <= 3)
        // No spectrum is of sound that has not been heard yet.
        val end = p.feed.endSample(p.feed.count - 1)
        assertTrue("a spectrum ends at $end, heard ${out.played}", end <= out.played)

        p.feed.release()
        val had = p.feed.count
        clock.addAndGet(500_000_000L)
        Thread.sleep(100)
        assertEquals(had, p.feed.count)
    }

    @Test
    fun `one channel goes to both ears, and six are folded to two without clipping`() {
        val mono = Collected()
        val p = player(mono)
        p.open(listOf(wav("mono.wav", 10_000, hz = doubleArrayOf(440.0))))
        until("the end") { !p.playing }
        val m = mono.copy()
        assertEquals(20_000, m.size)
        for (i in 0 until 10_000 step 97) assertEquals(m[i * 2], m[i * 2 + 1], 0f)
        assertEquals(0.5f / sqrt(2f), rms(m, 0), 0.002f)

        player?.close()
        val wide = Collected()
        val q = player(wide)
        // Every channel the same full-scale tone: the worst case for a fold.
        q.open(listOf(wav("surround.wav", 10_000, hz = DoubleArray(6) { 440.0 }, level = 1.0)))
        until("the end, six channels") { !q.playing }
        val w = wide.copy()
        assertEquals(20_000, w.size)
        assertTrue("the loudest sample is ${w.maxOf { abs(it) }}", w.all { abs(it) <= 1f })
        assertTrue(rms(w, 0) > 0.3f)
    }

    @Test
    fun `files are added to what is there, once each`() {
        val out = Collected()
        val p = player(out)
        val a = wav("a.wav", 4_000)
        val b = wav("b.wav", 4_000)
        p.add(listOf(a))
        until("the first to end") { !p.playing }
        p.add(listOf(a, b))
        assertEquals(listOf("a", "b"), p.queue.map { it.title })
        assertEquals(0, p.index)
        p.playAt(1)
        until("the second to end") { !p.playing && out.copy().size == 16_000 }
        assertEquals(1, p.index)
    }
}
