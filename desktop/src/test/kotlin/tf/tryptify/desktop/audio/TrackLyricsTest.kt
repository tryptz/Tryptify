package tf.tryptify.desktop.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** A file's words, from what came with it: a file beside it, or its tags. */
class TrackLyricsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun fixture(name: String, into: String = name): File {
        val out = File(folder.root, into)
        javaClass.getResourceAsStream("/audio/$name")!!.use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }

    private val lrc = "[ti:Song]\n[00:01.00]First line\n[00:02.50]Second line\n"

    @Test
    fun `an LRC beside the file is its words, timed`() {
        val song = fixture("chirp.flac", "My Song.flac")
        File(folder.root, "My Song.lrc").writeText(lrc)
        // Another song's words in the same folder are not this one's.
        File(folder.root, "Other.lrc").writeText("[00:01.00]Wrong")
        val words = TrackLyrics.read(song)!!
        assertTrue(words.isSynced)
        assertEquals(listOf("First line", "Second line"), words.lines.map { it.text })
        assertEquals(listOf(1000L, 2500L), words.lines.map { it.timeMs })
    }

    @Test
    fun `the LRC is found whatever the case of its ending, and read whatever it was saved as`() {
        val song = fixture("chirp.flac", "a.flac")
        val file = File(folder.root, "a.LRC")
        // UTF-8 with its mark, as Notepad saves it.
        file.writeBytes(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "[00:01.00]Für Élise\n".toByteArray())
        assertEquals("Für Élise", TrackLyrics.read(song)!!.lines.single().text)
        // UTF-16, as Windows' own "Unicode".
        file.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "[00:01.00]日本語の歌詞\n".toByteArray(Charsets.UTF_16LE))
        assertEquals("日本語の歌詞", TrackLyrics.read(song)!!.lines.single().text)
        // Neither: an old file in Windows' Latin.
        file.writeBytes("[00:01.00]Señorita café\n".toByteArray(charset("windows-1252")))
        assertEquals("Señorita café", TrackLyrics.read(song)!!.lines.single().text)
    }

    @Test
    fun `the words in the tags are read where no file is beside it, and a file beside it comes first`() {
        val song = fixture("lyrics-tag.flac")
        val tagged = TrackLyrics.read(song)!!
        assertTrue(tagged.isSynced)
        assertEquals(listOf("First from the tag", "Second from the tag"), tagged.lines.map { it.text })
        File(folder.root, "lyrics-tag.lrc").writeText(lrc)
        assertEquals("First line", TrackLyrics.read(song)!!.lines.first().text)
    }

    @Test
    fun `plain words are lines without times`() {
        val words = TrackLyrics.ofText("\n  One line\n\nAnother after a gap\n\n")!!
        assertFalse(words.isSynced)
        assertEquals(listOf("One line", "", "Another after a gap"), words.lines.map { it.text })
        assertNull(TrackLyrics.ofText("   \n \n"))
    }

    @Test
    fun `a TTML beside the file is its words`() {
        val song = fixture("chirp.flac", "t.flac")
        File(folder.root, "t.ttml").writeText(
            """<tt xmlns="http://www.w3.org/ns/ttml"><body><div><p begin="00:01.000" end="00:02.000">Timed by the word</p></div></body></tt>""",
        )
        val words = TrackLyrics.read(song)!!
        assertTrue(words.isSynced)
        assertEquals("Timed by the word", words.lines.single().text)
        assertEquals(1000L, words.lines.single().timeMs)
    }

    @Test
    fun `a file with nothing has no words`() {
        assertNull(TrackLyrics.read(fixture("chirp.flac")))
        assertNull(TrackLyrics.read(fixture("chirp.mp3")))
        // A broken LRC is not words.
        val song = fixture("chirp.flac", "b.flac")
        File(folder.root, "b.lrc").writeText("")
        assertNull(TrackLyrics.read(song))
    }
}
