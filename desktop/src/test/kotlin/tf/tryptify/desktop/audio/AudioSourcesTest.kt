package tf.tryptify.desktop.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The decoders: what a file holds comes out as it is, at any place asked
 * for.
 *
 * The FLAC and MP3 files in `test/resources/audio` were made by ffmpeg from
 * sound that is known: a tone that climbs on the left (200 Hz and up) and
 * a steady 1 kHz on the right, so a swapped channel, a wrong scale or a
 * seek that lands elsewhere all show.
 */
class AudioSourcesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun fixture(name: String): File {
        val out = folder.newFile(name)
        val from = javaClass.getResourceAsStream("/audio/$name") ?: error("no fixture $name")
        from.use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }

    private fun all(source: AudioSource): FloatArray {
        val out = ArrayList<Float>()
        val block = FloatArray(1000 * source.channels)
        while (true) {
            val n = source.read(block, 1000)
            if (n == 0) break
            for (i in 0 until n * source.channels) out += block[i]
        }
        return out.toFloatArray()
    }

    private fun rms(samples: FloatArray, channel: Int, channels: Int): Float {
        var sum = 0.0
        var count = 0
        var i = channel
        while (i < samples.size) {
            sum += samples[i] * samples[i]
            count++
            i += channels
        }
        return sqrt(sum / count).toFloat()
    }

    /** A WAV of a 440 Hz tone on the left and half of it, upside down, on the right. */
    private fun wav(name: String, bits: Int, float: Boolean, frames: Int = 4410, extensible: Boolean = false): File {
        val width = bits / 8
        val fmtSize = if (extensible) 40 else 16
        val data = ByteBuffer.allocate(frames * 2 * width).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val left = 0.5 * sin(2.0 * PI * 440.0 * i / 44100.0)
            for (v in doubleArrayOf(left, -left / 2)) when {
                float && bits == 32 -> data.putFloat(v.toFloat())
                float -> data.putDouble(v)
                bits == 8 -> data.put((Math.round(v * 127.0) + 128).toByte())
                bits == 16 -> data.putShort(Math.round(v * 32767.0).toShort())
                bits == 24 -> {
                    val s = Math.round(v * 8388607.0).toInt()
                    data.put(s.toByte()).put((s shr 8).toByte()).put((s shr 16).toByte())
                }
                else -> data.putInt(Math.round(v * 2147483647.0).toInt())
            }
        }
        val head = ByteBuffer.allocate(12 + 8 + fmtSize + 12 + 8).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(4 + 8 + fmtSize + 12 + 8 + data.capacity()).put("WAVE".toByteArray())
        head.put("fmt ".toByteArray()).putInt(fmtSize)
        val tag = if (float) 3 else 1
        head.putShort((if (extensible) 0xFFFE else tag).toShort()).putShort(2).putInt(44100)
            .putInt(44100 * 2 * width).putShort((2 * width).toShort()).putShort(bits.toShort())
        if (extensible) {
            head.putShort(22).putShort(bits.toShort()).putInt(3).putShort(tag.toShort())
            head.put(byteArrayOf(0, 0, 0, 0, 0x10, 0, 0x80.toByte(), 0, 0, 0xAA.toByte(), 0, 0x38, 0x9B.toByte(), 0x71))
        }
        // A chunk no player needs, of an odd length: the padding byte after it must be stepped over.
        head.put("LIST".toByteArray()).putInt(3).put(byteArrayOf(1, 2, 3, 0))
        head.put("data".toByteArray()).putInt(data.capacity())
        return folder.newFile(name).apply { writeBytes(head.array() + data.array()) }
    }

    @Test
    fun `a WAV at every depth reads back as the tone it holds`() {
        for ((bits, float, step) in listOf(
            Triple(8, false, 1f / 127f), Triple(16, false, 1f / 32767f), Triple(24, false, 1e-6f),
            Triple(32, false, 1e-6f), Triple(32, true, 1e-7f), Triple(64, true, 1e-7f),
        )) {
            AudioSources.open(wav("t$bits$float.wav", bits, float)).use { source ->
                assertEquals(44100, source.sampleRate)
                assertEquals(2, source.channels)
                assertEquals(4410L, source.frames)
                val got = all(source)
                assertEquals(4410 * 2, got.size)
                for (i in 0 until 4410 step 37) {
                    val left = (0.5 * sin(2.0 * PI * 440.0 * i / 44100.0)).toFloat()
                    assertEquals("$bits bits, frame $i, left", left, got[i * 2], step * 1.01f)
                    assertEquals("$bits bits, frame $i, right", -left / 2, got[i * 2 + 1], step * 1.01f)
                }
            }
        }
    }

    @Test
    fun `a WAV with the extensible header is read by the format inside it`() {
        AudioSources.open(wav("ext.wav", 24, float = false, extensible = true)).use { source ->
            val got = all(source)
            assertEquals(0.5f / sqrt(2f), rms(got, 0, 2), 0.01f)
            assertEquals(0.25f / sqrt(2f), rms(got, 1, 2), 0.01f)
        }
    }

    @Test
    fun `a WAV is found again at any frame`() {
        AudioSources.open(wav("seek.wav", 16, float = false)).use { source ->
            val whole = all(source)
            val block = FloatArray(200)
            for (frame in longArrayOf(0, 1, 999, 4409, 2000)) {
                assertEquals(frame, source.seek(frame))
                val n = source.read(block, 100)
                assertEquals(minOf(100L, 4410 - frame).toInt(), n)
                for (i in 0 until n * 2) assertEquals(whole[(frame * 2 + i).toInt()], block[i], 0f)
            }
            assertEquals(4410L, source.seek(99_999))
            assertEquals(0, source.read(block, 100))
        }
    }

    @Test
    fun `a FLAC holds the climbing tone on the left and the steady one on the right`() {
        AudioSources.open(fixture("chirp.flac")).use { source ->
            assertEquals(44100, source.sampleRate)
            assertEquals(2, source.channels)
            assertEquals(66150L, source.frames)
            val got = all(source)
            assertEquals(66150 * 2, got.size)
            assertEquals(0.5f / sqrt(2f), rms(got, 0, 2), 0.01f)
            assertEquals(0.4f / sqrt(2f), rms(got, 1, 2), 0.01f)
            // The right is 1 kHz from the first sample: lossless, to 16 bits.
            for (i in 0 until 2000 step 13) {
                assertEquals("frame $i", (0.4 * sin(2.0 * PI * 1000.0 * i / 44100.0)).toFloat(), got[i * 2 + 1], 2f / 32768f)
            }
        }
    }

    @Test
    fun `a FLAC at 24 bits and 96 kHz comes out at its own scale`() {
        AudioSources.open(fixture("chirp-96k-24bit.flac")).use { source ->
            assertEquals(96000, source.sampleRate)
            val got = all(source)
            assertEquals(source.frames * 2, got.size.toLong())
            assertEquals(0.5f / sqrt(2f), rms(got, 0, 2), 0.01f)
            assertEquals(0.25f / sqrt(2f), rms(got, 1, 2), 0.01f)
        }
    }

    @Test
    fun `a FLAC is found again at any frame, to the sample`() {
        for (name in listOf("chirp.flac", "chirp-96k-24bit.flac")) {
            AudioSources.open(fixture(name)).use { source ->
                val whole = all(source)
                val total = source.frames
                val block = FloatArray(600)
                val places = longArrayOf(0, 1, 4095, 4096, 4097, total / 2, total - 1, total / 3, 17, total - 300, 9000)
                for (frame in places) {
                    assertEquals("$name: seek to $frame", frame, source.seek(frame))
                    val n = source.read(block, 300)
                    assertEquals("$name: frames read at $frame", minOf(300L, total - frame).toInt(), n)
                    for (i in 0 until n * 2) {
                        assertEquals("$name: sample $i after $frame", whole[(frame * 2 + i).toInt()], block[i], 0f)
                    }
                }
                assertEquals(total, source.seek(total + 5))
                assertEquals(0, source.read(block, 300))
                // And back from the end.
                assertEquals(100L, source.seek(100))
                assertEquals(300, source.read(block, 300))
                assertEquals(whole[200], block[0], 0f)
            }
        }
    }

    @Test
    fun `an MP3 holds the same two tones, about as long as it was made`() {
        AudioSources.open(fixture("chirp.mp3")).use { source ->
            assertEquals(44100, source.sampleRate)
            assertEquals(2, source.channels)
            // Two seconds, and the encoder's padding at each end.
            assertTrue("frames ${source.frames}", source.frames in 88_200L..92_000L)
            val got = all(source)
            assertEquals(source.frames * 2, got.size.toLong())
            assertEquals(0.5f / sqrt(2f), rms(got, 0, 2), 0.03f)
            assertEquals(0.4f / sqrt(2f), rms(got, 1, 2), 0.03f)
        }
    }

    @Test
    fun `an MP3 is found again at any frame, near enough that nothing is heard`() {
        AudioSources.open(fixture("chirp.mp3")).use { source ->
            val whole = all(source)
            val block = FloatArray(2000)
            for (frame in longArrayOf(0, 1152, 5000, 44100, 70_001, 300)) {
                assertEquals(frame, source.seek(frame))
                val n = source.read(block, 1000)
                assertEquals(1000, n)
                var worst = 0f
                for (i in 0 until n * 2) worst = maxOf(worst, abs(whole[(frame * 2 + i).toInt()] - block[i]))
                assertTrue("after a seek to $frame the sound is off by $worst", worst < 0.01f)
            }
        }
    }

    @Test
    fun `a mono MP3 is one channel`() {
        AudioSources.open(fixture("mono-tagged.mp3")).use { source ->
            assertEquals(22050, source.sampleRate)
            assertEquals(1, source.channels)
            val got = all(source)
            assertEquals(source.frames, got.size.toLong())
            assertEquals(0.5f / sqrt(2f), rms(got, 0, 1), 0.04f)
        }
    }

    @Test
    fun `a file is read by what it holds, not by its name`() {
        val flac = fixture("chirp.flac")
        val renamed = File(flac.parentFile, "really-flac.wav").also { flac.copyTo(it) }
        AudioSources.open(renamed).use { assertEquals(66150L, it.frames) }
    }

    @Test
    fun `what is not music is refused, with a reason`() {
        val text = folder.newFile("notes.wav").apply { writeText("this is not a wave file at all") }
        assertThrows(UnplayableFile::class.java) { AudioSources.open(text) }
        assertThrows(UnplayableFile::class.java) { AudioSources.open(File(folder.root, "missing.flac")) }
        val cut = folder.newFile("cut.flac").apply { writeBytes(fixture("chirp.flac").readBytes().copyOf(20)) }
        assertThrows(UnplayableFile::class.java) { AudioSources.open(cut) }
        // An ADPCM WAV: a WAV, and not one this build decodes.
        val adpcm = wav("adpcm.wav", 16, float = false).apply {
            val bytes = readBytes()
            bytes[20] = 2
            writeBytes(bytes)
        }
        assertThrows(UnplayableFile::class.java) { AudioSources.open(adpcm) }
    }

    @Test
    fun `a file cut short plays to where it was cut`() {
        val whole = fixture("chirp.flac").readBytes()
        val cut = folder.newFile("short.flac").apply { writeBytes(whole.copyOf(whole.size / 2)) }
        AudioSources.open(cut).use { source ->
            val got = all(source)
            assertTrue("frames read: ${got.size / 2}", got.size / 2 in 20_000..45_000)
        }
        val mp3 = fixture("chirp.mp3").readBytes()
        val cutMp3 = folder.newFile("short.mp3").apply { writeBytes(mp3.copyOf(mp3.size / 2)) }
        AudioSources.open(cutMp3).use { source ->
            val got = all(source)
            assertTrue("frames read: ${got.size / 2}", got.size / 2 in 30_000..50_000)
        }
    }

    @Test
    fun `tags name the song, and a file without them goes by its name`() {
        val tagged = TrackTags.read(fixture("tagged.flac"))
        assertEquals("Water Music", tagged.title)
        assertEquals("The Testers", tagged.artist)
        assertEquals("Fixtures", tagged.album)
        assertEquals(1500L, tagged.durationMillis)
        val cover = TrackTags.cover(tagged.file)
        assertTrue("the cover is a PNG", cover != null && cover.size > 8 && cover[1] == 'P'.code.toByte())

        val plain = TrackTags.read(fixture("chirp.flac"))
        assertEquals("chirp", plain.title)
        assertEquals("", plain.artist)
        assertEquals(null, TrackTags.cover(plain.file))

        assertEquals("Mono", TrackTags.read(fixture("mono-tagged.mp3")).title)
        assertEquals("notes", TrackTags.read(folder.newFile("notes.mp3").apply { writeText("nothing") }).title)
    }

    @Test
    fun `opened folders are walked in the order a person reads them`() {
        val album = folder.newFolder("Album")
        val disc2 = File(album, "Disc 2").apply { mkdirs() }
        for (name in listOf("10 - last.flac", "2 - second.mp3", "1 - first.wav", "cover.jpg", "notes.txt")) File(album, name).writeText("x")
        File(disc2, "1 - again.FLAC").writeText("x")
        val single = folder.newFile("single.mp3")
        val got = OpenedFiles.expand(listOf(album, single)).map { it.name }
        assertEquals(listOf("1 - again.FLAC", "1 - first.wav", "2 - second.mp3", "10 - last.flac", "single.mp3"), got)
        assertEquals(2, OpenedFiles.expand(listOf(album), most = 2).size)
    }
}
