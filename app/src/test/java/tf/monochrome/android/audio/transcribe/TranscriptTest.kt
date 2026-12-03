// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.LyricLine

/** What a model heard, made lyric lines (TranscriptLyrics). Ported from TrypT-Recorder. */
class TranscriptTest {
    private fun lines(vararg s: TranscriptSegment) = TranscriptLyrics.lines(s.toList())
    private fun seg(text: String, s: Long, e: Long, words: List<TranscriptWord> = emptyList()) = TranscriptSegment(s * SEC, e * SEC, text, words)

    /** The player puts a space between two words: a line's words spell it so. */
    private fun spelled(line: LyricLine) = line.words.joinToString(" ") { it.text } == line.text

    @Test
    fun `segments become timed lines, in time order`() {
        val l = lines(seg(" Second line", 4, 6), seg("First line ", 1, 3))
        assertEquals(listOf("First line", "Second line"), l.map { it.text })
        assertEquals(listOf(1_000L, 4_000L), l.map { it.timeMs })
    }

    @Test
    fun `sound labels and invented sign-offs are not lyrics`() {
        val l = lines(
            seg("[Music]", 0, 5), seg("(instrumental)", 5, 8), seg("♪ ♪", 8, 9),
            seg("♪ Fly me to the moon ♪", 10, 12), seg("Thank you for watching!", 50, 52), seg("Subtitles by the Amara.org community", 52, 55),
        )
        assertEquals(listOf("Fly me to the moon"), l.map { it.text })
    }

    @Test
    fun `labels inside a line are taken out of it`() {
        assertEquals("Hold me close and", TranscriptLyrics.clean(seg("Hold me (Oh!) close [Guitar] and", 0, 1))?.text)
        assertNull(TranscriptLyrics.clean(seg("  ", 0, 1)))
        assertNull(TranscriptLyrics.clean(seg("...", 0, 1)))
    }

    @Test
    fun `a line sung again stays, but a loop the model is stuck in does not`() {
        val chorus = (0 until 3).map { seg("Never gonna give you up", it * 2L, it * 2L + 2) }.toTypedArray()
        assertEquals(3, lines(*chorus).size)
        val loop = (0 until 12).map { seg("La la la.", it.toLong(), it + 1L) }.toTypedArray()
        assertEquals(TranscriptLyrics.MAX_REPEATS, lines(*loop).size)
    }

    @Test
    fun `word times become karaoke words, without their spaces`() {
        val words = listOf(TranscriptWord(" Hello", 1 * SEC, 3 * SEC / 2), TranscriptWord(" there", 3 * SEC / 2, 2 * SEC), TranscriptWord(" friend", 2 * SEC, 3 * SEC))
        val line = lines(seg("Hello there friend", 1, 3, words)).single()
        assertEquals(listOf("Hello", "there", "friend"), line.words.map { it.text })
        assertEquals(listOf(1_000L, 1_500L, 2_000L), line.words.map { it.startMs })
        assertEquals(listOf(1_500L, 2_000L, 3_000L), line.words.map { it.endMs })
        assertTrue(spelled(line))
    }

    @Test
    fun `words that do not spell the line are dropped, keeping the line`() {
        val line = lines(seg("Hello there", 1, 3, listOf(TranscriptWord(" Goodbye", SEC)))).single()
        assertEquals("Hello there", line.text)
        assertTrue(line.words.isEmpty())
    }

    @Test
    fun `a word never ends after its line`() {
        val line = lines(seg("Hold on", 1, 2, listOf(TranscriptWord(" Hold", SEC, 3 * SEC / 2), TranscriptWord(" on", 3 * SEC / 2, 9 * SEC)))).single()
        assertEquals(2_000L, line.words.last().endMs)
    }

    @Test
    fun `a long segment is split near its middle, by its word times`() {
        val text = "This is a very long line of lyrics that a model heard as one single breath"
        val ws = text.split(' ').mapIndexed { i, w -> TranscriptWord(" $w", (10 + i) * SEC / 2) }
        val l = lines(TranscriptSegment(5 * SEC, 20 * SEC, text, ws))
        assertEquals(2, l.size)
        assertTrue(l.all { it.text.length <= TranscriptLyrics.MAX_LINE_CHARS })
        assertEquals(text, l.joinToString(" ") { it.text })
        assertEquals(l[1].words.first().startMs, l[1].timeMs)
        assertTrue(l.all { spelled(it) })
    }

    @Test
    fun `a long segment without word times is split by its letters`() {
        val text = "a".repeat(40) + " " + "b".repeat(40)
        val l = lines(TranscriptSegment(0, 81 * SEC, text))
        assertEquals(listOf(0L, 40_000L), l.map { it.timeMs })
        assertTrue(l.all { it.words.isEmpty() })
    }

    private companion object {
        const val SEC = 1_000_000L
    }
}
