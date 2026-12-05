// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import tf.monochrome.android.domain.model.LyricLine
import tf.monochrome.android.domain.model.LyricWord

/**
 * What a speech-to-text model heard in a song, before it becomes lyrics: a
 * run of segments, each with its time, its text and — where the model gives
 * them — a time for each word. Times in microseconds, as the native bridge
 * writes them; lyrics keep milliseconds.
 */
data class TranscriptWord(val text: String, val startUs: Long, val endUs: Long = startUs)

data class TranscriptSegment(
    val startUs: Long,
    val endUs: Long,
    val text: String,
    val words: List<TranscriptWord> = emptyList(),
)

/**
 * Settles the word times of a transcript from a model that times each word
 * by where its attention moved on from it (whisper.cpp's alignment heads, the
 * method behind OpenAI's own Whisper word timestamps). A word runs from the
 * end of the word before to its own end, so a pause before it is counted in
 * its time, and it would light up early. Pure, so the rules are held by JVM
 * tests (WordTimingTest).
 *
 *  - **A typical word** lasts the median of the words' lengths, at most
 *    [MAX_MEDIAN_US].
 *  - **A word longer than twice that** starts that long before it ends: the
 *    rest was the pause before it. OpenAI's Whisper does this where a
 *    sentence or a segment starts; here every word but a line's last gets it,
 *    because a song is written down with little punctuation to tell where a
 *    pause was. A line's last word keeps its length: that is where a note is
 *    held.
 *  - **A line** starts on its first word and ends with its last — lasting at
 *    least a typical word — unless the model's own segment time is half a
 *    second inside the words' (as OpenAI's Whisper prefers it then).
 */
object WordTiming {
    const val MAX_MEDIAN_US = 700_000L
    private const val SEGMENT_TRUST_US = 500_000L

    fun settle(segments: List<TranscriptSegment>): List<TranscriptSegment> {
        val lengths = segments.flatMap { s -> s.words.map { it.endUs - it.startUs } }.filter { it > 0 }.sorted()
        if (lengths.isEmpty()) return segments
        val middle = lengths.size / 2
        val median = (if (lengths.size % 2 == 1) lengths[middle] else (lengths[middle - 1] + lengths[middle]) / 2)
            .coerceAtMost(MAX_MEDIAN_US)
        val longest = median * 2
        return segments.map { s ->
            if (s.words.isEmpty()) return@map s
            var previous = Long.MIN_VALUE
            val words = s.words.mapIndexed { i, w ->
                val trimmed = if (i < s.words.lastIndex || s.words.size == 1) maxOf(w.startUs, w.endUs - longest) else w.startUs
                val start = maxOf(trimmed, previous)
                previous = start
                w.copy(startUs = start, endUs = maxOf(w.endUs, start))
            }.toMutableList()
            val first = words.first()
            val moved = maxOf(0L, minOf(first.endUs - median, s.startUs))
            val trusted = s.startUs < first.endUs && s.startUs - SEGMENT_TRUST_US > first.startUs &&
                (words.size == 1 || words[1].startUs >= moved)
            val start = if (trusted) {
                words[0] = first.copy(startUs = moved)
                moved
            } else {
                first.startUs
            }
            val last = words.last()
            val end = if (s.endUs > last.startUs && s.endUs + SEGMENT_TRUST_US < last.endUs) {
                words[words.lastIndex] = last.copy(endUs = maxOf(last.startUs + median, s.endUs))
                s.endUs
            } else {
                last.endUs
            }
            s.copy(startUs = start, endUs = maxOf(end, last.startUs + median), words = words)
        }
    }
}

/**
 * Turns a transcript into lyric lines. Pure, so the rules are held by JVM
 * tests (TranscriptTest).
 *
 * Speech models hear music imperfectly, and some of what they write is not
 * lyrics at all:
 *  - **Non-lyrics.** Sound labels ("[Music]", "(instrumental)", "♪") and the
 *    sign-offs a model invents over music ("Thank you for watching",
 *    "Subtitles by …") are dropped; ♪ and bracketed labels inside a line are
 *    taken out of it.
 *  - **Loops.** A model can repeat one line many times over a stretch it
 *    cannot hear. A line sung again and again is real; the same line more
 *    than [MAX_REPEATS] times in a row is not, and the rest are dropped.
 *  - **Long lines.** A segment longer than [MAX_LINE_CHARS] is split at the
 *    word nearest its middle, by word time when the words are timed.
 *
 * Word times become [LyricWord]s, so a line comes out ready for karaoke: each
 * word's text without its spaces (the player puts one between words), and
 * its own start and end. Words are kept only where they spell the line.
 */
object TranscriptLyrics {
    const val MAX_REPEATS = 4
    const val MAX_LINE_CHARS = 64

    /** The shortest a line lasts, in microseconds. */
    const val MIN_LINE_US = 100_000L

    private val labels = Regex("""\[[^\]]*]|\([^)]*\)|\*[^*]*\*|[♪♫♬]""")
    private val signOffs = listOf(
        "thank you for watching", "thanks for watching", "thank you for listening", "thanks for listening",
        "please subscribe", "subscribe to my channel", "like and subscribe", "subtitles by", "subtitled by",
        "translated by", "captions by", "transcribed by", "see you next time", "bye bye",
    )

    fun lines(segments: List<TranscriptSegment>): List<LyricLine> {
        val kept = mutableListOf<LyricLine>()
        var repeats = 0
        for (segment in segments.sortedBy { it.startUs }) {
            for (piece in split(clean(segment) ?: continue)) {
                val previous = kept.lastOrNull()
                repeats = if (previous != null && normal(previous.text) == normal(piece.text)) repeats + 1 else 0
                if (repeats >= MAX_REPEATS) continue
                kept += toLine(piece)
            }
        }
        return kept
    }

    /** A segment with its labels taken out, or null if nothing that is lyrics is left. */
    internal fun clean(s: TranscriptSegment): TranscriptSegment? {
        // The segment's own text is what was heard; its words are kept only where they spell it (toLine).
        val words = s.words.map { it.copy(text = it.text.replace(labels, "")) }.filter { it.text.isNotBlank() }
        val text = s.text.replace(labels, "").replace(Regex("""\s+"""), " ").trim()
        if (text.isEmpty() || text.none { it.isLetterOrDigit() }) return null
        if (signOffs.any { normal(text).startsWith(it) }) return null
        return s.copy(text = text, words = words)
    }

    /** Lowercase letters and digits only: how two lines are compared. */
    private fun normal(text: String) = text.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim().replace(Regex(" +"), " ")

    private fun split(s: TranscriptSegment): List<TranscriptSegment> {
        if (s.text.length <= MAX_LINE_CHARS) return listOf(s)
        val middle = s.text.length / 2
        val spaces = s.text.indices.filter { s.text[it] == ' ' }
        val cut = spaces.minByOrNull { kotlin.math.abs(it - middle) } ?: return listOf(s)
        val head = s.text.substring(0, cut).trim()
        val tail = s.text.substring(cut).trim()
        val timed = wordsFit(s)
        val time = if (timed) {
            var chars = 0
            s.words.firstOrNull { w -> (chars >= cut).also { chars += w.text.length } }?.startUs
        } else {
            null
        } ?: (s.startUs + (s.endUs - s.startUs) * cut / s.text.length)
        val (a, b) = if (timed) s.words.partition { it.startUs < time } else emptyList<TranscriptWord>() to emptyList()
        return split(TranscriptSegment(s.startUs, time, head, a)) + split(TranscriptSegment(time, s.endUs, tail, b))
    }

    private fun wordsFit(s: TranscriptSegment) =
        s.words.isNotEmpty() && s.words.joinToString("") { it.text }.replace(Regex("""\s+"""), " ").trim() == s.text

    /**
     * A segment as a lyric line. Words are kept only if they spell the line
     * exactly and fall within it in order; otherwise the line is timed as a
     * whole.
     */
    private fun toLine(s: TranscriptSegment): LyricLine {
        val start = s.startUs.coerceAtLeast(0)
        val end = s.endUs.coerceAtLeast(start + MIN_LINE_US)
        val heard = s.words.filter { it.text.isNotBlank() }
        val words = if (wordsFit(s) && heard.isNotEmpty()) {
            heard.map { w ->
                val from = w.startUs.coerceIn(start, end - 1)
                LyricWord(startMs = from / 1000, endMs = w.endUs.coerceIn(from, end) / 1000, text = w.text.trim())
            }
        } else {
            emptyList()
        }
        val ordered = words.zipWithNext().all { (a, b) -> a.startMs <= b.startMs }
        return LyricLine(timeMs = start / 1000, text = s.text, words = if (ordered) words else emptyList())
    }
}
