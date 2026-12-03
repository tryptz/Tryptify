// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WordTimingTest {
    private fun w(text: String, startMs: Long, endMs: Long) = TranscriptWord(text, startMs * 1000, endMs * 1000)

    private fun seg(startMs: Long, endMs: Long, vararg words: TranscriptWord) =
        TranscriptSegment(startMs * 1000, endMs * 1000, words.joinToString("") { it.text }, words.toList())

    /** Eight 300 ms words, so a typical word is 300 ms and the longest 600 ms; then [last]. */
    private fun steady(last: TranscriptWord) = seg(
        0, last.endUs / 1000,
        *(0 until 8).map { w(" w$it", it * 300L, it * 300L + 300) }.toTypedArray(),
        last,
    )

    @Test
    fun `a word after a pause starts twice a typical word before its end`() {
        // " late" ran from the end of the word before, over a 2 s pause.
        val s = seg(0, 5000, *(0 until 8).map { w(" w$it", it * 300L, it * 300L + 300) }.toTypedArray(), w(" late", 2400, 4700), w(" end", 4700, 5000))
        val late = WordTiming.settle(listOf(s))[0].words[8]
        assertEquals(4_100_000L, late.startUs)
        assertEquals(4_700_000L, late.endUs)
    }

    @Test
    fun `a line's last word keeps its length, where a note is held`() {
        val held = WordTiming.settle(listOf(steady(w(" oh", 2400, 5400))))[0].words.last()
        assertEquals(2_400_000L, held.startUs)
    }

    @Test
    fun `a line of one word is trimmed like any other`() {
        val alone = seg(0, 4000, w(" oh", 1000, 4000))
        val typical = steady(w(" end", 2400, 2700))
        val settled = WordTiming.settle(listOf(typical, alone))
        // Typical: 300 ms (eight of them and the 3 s one): longest 600 ms.
        assertEquals(3_400_000L, settled[1].words.single().startUs)
    }

    @Test
    fun `a typical word is never taken as longer than 0·7 s`() {
        // Every word 2 s long: still trimmed to 1.4 s.
        val s = seg(0, 8000, w(" a", 0, 2000), w(" b", 2000, 4000), w(" c", 4000, 6000), w(" d", 6000, 8000))
        val settled = WordTiming.settle(listOf(s))[0]
        assertEquals(listOf(600_000L, 2_600_000L, 4_600_000L, 6_000_000L), settled.words.map { it.startUs })
        assertEquals(WordTiming.MAX_MEDIAN_US, 700_000L)
    }

    @Test
    fun `a line starts on its first word and ends with its last`() {
        val s = seg(0, 9000, *(0 until 8).map { w(" w$it", 1000 + it * 300L, 1300 + it * 300L) }.toTypedArray())
        val settled = WordTiming.settle(listOf(s))[0]
        assertEquals(1_000_000L, settled.startUs)
        assertEquals(3_400_000L, settled.endUs)
    }

    @Test
    fun `a line lasts at least a typical word past its last word's start`() {
        // The model put two tokens at the same moment: the last word has no length.
        val settled = WordTiming.settle(listOf(steady(w(" end", 2400, 2400))))[0]
        assertEquals(2_700_000L, settled.endUs)
    }

    @Test
    fun `the model's segment time is kept when it is well inside the words'`() {
        // As OpenAI's Whisper: a first word reaching half a second before the
        // segment starts by the model's own timestamps starts there instead,
        // or a typical word before its end if that is sooner.
        val first = w(" a", 200, 1300) // trimmed to 700..1300 first
        val s = seg(1250, 3700, first, *(1 until 9).map { w(" w$it", 1000 + it * 300L, 1300 + it * 300L) }.toTypedArray())
        val settled = WordTiming.settle(listOf(s))[0]
        assertEquals(1_000_000L, settled.words.first().startUs)
        assertEquals(1_000_000L, settled.startUs)
        // At the end, a last word running on half a second past the segment is
        // brought back to it, keeping a typical word's length.
        val long = seg(0, 2500, *(0 until 8).map { w(" w$it", it * 300L, it * 300L + 300) }.toTypedArray(), w(" on", 2400, 3200))
        val ended = WordTiming.settle(listOf(long))[0]
        assertEquals(2_700_000L, ended.words.last().endUs)
        assertEquals(2_700_000L, ended.endUs)
    }

    @Test
    fun `words stay in order, and lines without word times are left as they are`() {
        val bare = TranscriptSegment(0, 1_000_000, "no words")
        val s = steady(w(" end", 2400, 2700))
        val settled = WordTiming.settle(listOf(bare, s))
        assertEquals(bare, settled[0])
        assertTrue(settled[1].words.zipWithNext().all { (a, b) -> a.startUs <= b.startUs })
        // No word has a length: nothing to go by.
        val flat = listOf(seg(0, 1000, w(" a", 0, 0), w(" b", 500, 500)))
        assertEquals(flat, WordTiming.settle(flat))
    }

    @Test
    fun `on a real recording the words start where they are spoken`() {
        // whisper_bridge.cpp's output for the JFK recording with Base, timed by
        // its alignment heads (host test, recorder_whisper_test), and the same
        // model's own timestamp guesses for comparison. The recording's pauses
        // end where "And", "ask", "not", "what" and the second "ask" begin.
        val aligned = """
            S	0	10640000	 And so my fellow Americans ask not what your country can do for you, ask what you can do for your country.
            W	0	520000	 And
            W	520000	860000	 so
            W	860000	1200000	 my
            W	1200000	1600000	 fellow
            W	1600000	2320000	 Americans
            W	2320000	3820000	 ask
            W	3820000	4200000	 not
            W	4200000	5560000	 what
            W	5560000	5800000	 your
            W	5800000	6640000	 country
            W	6640000	6640000	 can
            W	6640000	6860000	 do
            W	6860000	7080000	 for
            W	7080000	7280000	 you,
            W	8520000	8520000	 ask
            W	8520000	8720000	 what
            W	8720000	9040000	 you
            W	9040000	9340000	 can
            W	9340000	9560000	 do
            W	9560000	9780000	 for
            W	9780000	9940000	 your
            W	9940000	10380000	 country.
        """.trimIndent()
        val guessed = listOf(220L, 2010L, 4020L, 4280L, 8190L).map { it * 1000 }
        val spoken = listOf(320L, 3280L, 4000L, 5400L, 8180L).map { it * 1000 }
        val onsets = listOf(0, 5, 6, 7, 14)

        val raw = WhisperTranscript.parse(aligned.toByteArray()).single().words
        val settled = WordTiming.settle(WhisperTranscript.parse(aligned.toByteArray())).single().words
        assertEquals(raw.map { it.text }, settled.map { it.text })
        fun errors(starts: List<Long>) = starts.zip(spoken) { a, b -> abs(a - b) }
        val before = errors(onsets.map { raw[it].startUs })
        val after = errors(onsets.map { settled[it].startUs })
        val guesses = errors(guessed)
        // Every word within about half a second of where it is spoken…
        assertTrue(after.toString(), after.all { it <= 520_000 })
        // …closer than the alignment alone or the model's guesses, on average
        // and at worst.
        assertTrue(after.average() < before.average() && after.average() < guesses.average())
        assertTrue(after.max() < before.max() && after.max() < guesses.max())
        assertTrue(after.average() < 300_000)
    }
}
