import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertTrue
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.reference.PictureTypes
import platform.Foundation.NSTemporaryDirectory
import tf.tryptify.jvm.*
import tf.tryptify.tags.FlacFile
import tf.tryptify.tags.Mp4File

/** Downloads are tagged by these: a mistake here is a song that no longer plays. */
class TagFilesTest {
    private val folder = File(NSTemporaryDirectory(), "tags-${Random.nextInt()}").also { it.mkdirs() }
    private val sound = ByteArray(5000) { (it * 7).toByte() }

    private fun block(type: Int, last: Boolean, data: ByteArray) =
        byteArrayOf((type or if (last) 0x80 else 0).toByte(), (data.size shr 16).toByte(), (data.size shr 8).toByte(), data.size.toByte()) + data

    private fun flac(padding: Int): File {
        val info = ByteArray(34) { it.toByte() }
        val comments = FlacFile.comments("libFLAC", listOf("title" to "Old", "ENCODER" to "x"))
        val tail = if (padding < 0) block(4, true, comments) else block(4, false, comments) + block(1, true, ByteArray(padding))
        return File(folder, "a$padding.flac").also { it.writeBytes("fLaC".encodeToByteArray() + block(0, false, info) + tail + sound) }
    }

    private fun checkFlac(file: File) {
        val tag = FlacFile.read(file, null)
        tag.setField(FieldKey.TITLE, "Café 音楽")
        tag.setField(FieldKey.TRACK, "3")
        tag.setField("VERSION", "Live")
        val cover = ByteArray(3000) { 5 }
        tag.setField(tag.createArtworkField(cover, PictureTypes.DEFAULT_ID, "image/jpeg", "", 10, 20, 24, 0))
        FlacFile.write(file, tag)

        val again = FlacFile.read(file, null)
        assertEquals("Café 音楽", again.getFirst(FieldKey.TITLE))
        assertEquals(1, again.getAll(FieldKey.TITLE).size)
        assertEquals("3", again.getFirst(FieldKey.TRACK))
        assertEquals("Live", again.getFirst("VERSION"))
        assertEquals("x", again.getFirst("ENCODER"))
        assertEquals("libFLAC", again.vendor)
        assertEquals(1, again.images.size)
        val bytes = file.readBytes()
        assertContentEquals(sound, bytes.copyOfRange(bytes.size - sound.size, bytes.size))
        assertEquals(1, folder.listFiles()!!.count { it.name.startsWith(file.name) })
    }

    @Test fun flacWithRoom() {
        val file = flac(8000)
        val size = file.length()
        checkFlac(file)
        assertEquals(size, file.length(), "the audio was not moved")
    }

    @Test fun flacWithoutRoom() = checkFlac(flac(-1))
    @Test fun flacWithTooLittleRoom() = checkFlac(flac(10))

    @Test fun notFlac() {
        val file = File(folder, "b.flac").also { it.writeBytes(ByteArray(100)) }
        assertFails { FlacFile.read(file, null) }
    }

    // --- MP4

    private fun int(n: Int) = byteArrayOf((n shr 24).toByte(), (n shr 16).toByte(), (n shr 8).toByte(), n.toByte())
    private fun table(offsets: List<Int>) = Mp4File.atom("stco", int(0) + int(offsets.size) + offsets.fold(ByteArray(0)) { all, o -> all + int(o) })
    private fun moov(offsets: List<Int>, udta: ByteArray = ByteArray(0)) = Mp4File.atom(
        "moov",
        Mp4File.atom("mvhd", ByteArray(100)) +
            Mp4File.atom("trak", Mp4File.atom("mdia", Mp4File.atom("minf", Mp4File.atom("stbl", table(offsets))))) + udta,
    )

    private val ftyp = Mp4File.atom("ftyp", "M4A isom".encodeToByteArray())

    /** The first chunk's bytes, found as a player finds them. */
    private fun chunk(file: File): ByteArray {
        val all = file.readBytes()
        val at = all.decodeToString(throwOnInvalidSequence = false).let { _ -> (0 until all.size - 4).first { i -> all.copyOfRange(i, i + 4).contentEquals("stco".encodeToByteArray()) } }
        val offset = (0..3).fold(0) { sum, i -> (sum shl 8) or (all[at + 12 + i].toInt() and 0xFF) }
        return all.copyOfRange(offset, offset + 16)
    }

    private fun checkMp4(file: File) {
        val items = Mp4File.read(file)
        items.set(FieldKey.TITLE, "Song")
        items.set(FieldKey.ALBUM_ARTIST, "Someone")
        items.set(FieldKey.TRACK, "7")
        items.setCover(byteArrayOf(0x89.toByte(), 1, 2, 3))
        Mp4File.write(file, items)
        assertContentEquals(sound.copyOf(16), chunk(file))
        val again = Mp4File.read(file)
        assertEquals(listOf("\u00A9nam", "aART", "trkn", "covr"), again.all.map { it.first })
        assertEquals(7, again.all[2].second[19].toInt())
        assertEquals(14, again.all[3].second[11].toInt())
        // Twice is once.
        again.set(FieldKey.TITLE, "Longer song")
        Mp4File.write(file, again)
        assertContentEquals(sound.copyOf(16), chunk(file))
        assertEquals(1, Mp4File.read(file).all.count { it.first == "\u00A9nam" })
    }

    @Test fun mp4WithTheSoundBehind() {
        val at = ftyp.size + moov(listOf(0)).size + 8
        checkMp4(File(folder, "c.m4a").also { it.writeBytes(ftyp + moov(listOf(at)) + Mp4File.atom("mdat", sound)) })
    }

    @Test fun mp4WithTheSoundInFront() =
        checkMp4(File(folder, "d.m4a").also { it.writeBytes(ftyp + Mp4File.atom("mdat", sound) + moov(listOf(ftyp.size + 8))) })

    @Test fun fragmentedMp4IsLeftAlone() {
        val whole = ftyp + moov(emptyList()) + Mp4File.atom("moof", ByteArray(8)) + Mp4File.atom("mdat", sound)
        val file = File(folder, "e.m4a").also { it.writeBytes(whole) }
        assertFails { Mp4File.read(file) }
        assertTrue(whole.contentEquals(file.readBytes()))
    }
}
