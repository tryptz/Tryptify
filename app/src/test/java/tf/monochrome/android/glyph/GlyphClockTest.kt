package tf.monochrome.android.glyph

import java.io.File
import kotlin.math.abs
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.glyph.engine.GlyphClock

/**
 * How evenly the notes move, on readings as uneven as a player's own: the
 * clock used to jump by 12 ms whenever they disagreed that much, forward and
 * back, and the field moved in bursts.
 */
class GlyphClockTest {
    private val second = 1_000_000_000L
    private fun nanos(seconds: Double) = (seconds * second).toLong()

    /** A song heard from [SILENT] seconds in, ticked every 8 ms or so and drawn at 120 Hz. */
    private class Run(val reading: (Double) -> Double) {
        val clock = GlyphClock()
        val drawn = ArrayList<Pair<Double, Double>>()
        fun play(seconds: Double, hz: Int = 120, random: Random = Random(4)) {
            clock.sync(0f, 0L)
            clock.startWithSound(0L)
            var tick = 0.0
            for (frame in 0 until (seconds * hz).toInt()) {
                val at = frame.toDouble() / hz
                while (tick <= at) {
                    clock.syncSmooth(reading(tick).toFloat(), (tick * 1e9).toLong())
                    tick += 0.008 + random.nextDouble(0.003)
                }
                drawn += at to clock.positionAt((at * 1e9).toLong()).toDouble()
            }
        }
        fun steps(from: Double) = drawn.zipWithNext().filter { it.first.first >= from }.map { (a, b) -> b.second - a.second }
    }

    private fun heard(at: Double) = (at - SILENT).coerceAtLeast(0.0)

    @Test fun unevenReadingsNeverMakeTheNotesJump() {
        val random = Random(11)
        // A player that sleeps between looks at its output and guesses meanwhile.
        val looks = generateSequence(0.0) { it + random.nextDouble(0.1, 0.25) }.takeWhile { it < 61 }.toList()
        val error = looks.map { random.nextDouble(-0.012, 0.012) }
        val run = Run { at ->
            val i = looks.indexOfLast { it <= at }
            (heard(looks[i]) + error[i] + (at - looks[i])).coerceAtLeast(0.0)
        }
        run.play(60.0)
        for (step in run.steps(from = 1.0)) assertEquals("a frame's step", 1.0 / 120, step, 0.0012)
        for ((at, position) in run.drawn.filter { it.first > 2 }) assertEquals("off the music at $at", heard(at), position, 0.012)
    }

    @Test fun aSteadyDifferenceIsMadeUpAndNotIgnored() {
        val clock = GlyphClock()
        clock.sync(0f, 0L)
        clock.start(0L)
        // The audio is 9 ms ahead of the clock all along: under the old 12 ms, for good.
        for (tick in 1..400) clock.syncSmooth(tick * 0.008f + 0.009f, tick * 8_000_000L)
        assertEquals(3.2f + 0.009f, clock.positionAt(nanos(3.2)), 0.001f)
    }

    @Test fun nothingMovesUntilTheSoundDoes() {
        // Told to play, the player counts on by the wall clock and goes back, until its output starts.
        val run = Run { at -> if (at < SILENT) (at * 1000 % 10) / 1000 else heard(at) }
        run.play(1.0)
        assertTrue("backwards while starting", run.steps(from = 0.0).all { it >= 0 })
        assertTrue("ran ahead of the silence", run.drawn.filter { it.first < SILENT }.all { it.second <= 0.0101 })
        for ((at, position) in run.drawn.filter { it.first > SILENT + 0.05 }) assertEquals("at $at", heard(at), position, 0.004)
    }

    @Test fun aSeekWaitsForTheSoundToFollow() {
        val clock = GlyphClock()
        clock.sync(50f, 0L)
        clock.start(0L)
        clock.seekTo(20f, second)
        assertTrue(clock.isWaiting)
        for (tick in 1..10) clock.syncSmooth(20f, second + tick * 8_000_000L)
        assertEquals(20f, clock.positionAt(second + 90_000_000L), 0f)
        for (tick in 1..5) clock.syncSmooth(20f + tick * 0.008f, second + (10 + tick) * 8_000_000L)
        assertFalse(clock.isWaiting)
        assertEquals(20.048f, clock.positionAt(second + 128_000_000L), 0.001f)
    }

    @Test fun soundThatStopsIsWaitedForOnce() {
        // The output stands still for a second: the field stops with it, and does not run on and snap back over and over.
        val run = Run { at -> if (at < 2) heard(at) else (heard(2.0) + (at - 3).coerceAtLeast(0.0)) }
        run.play(4.0)
        assertTrue(run.steps(from = 0.5).count { it < 0 } <= 1)
        val held = run.drawn.filter { it.first in 2.2..2.99 }.map { it.second }
        assertTrue(held.max() - held.min() < 1e-6)
        assertTrue(abs(run.drawn.last().second - (heard(2.0) + run.drawn.last().first - 3)) < 0.005)
    }

    /** Media3 1.11's sleep makes every picture a player's sound or position drives move in steps (docs/agents/playback.md). */
    @Test fun noneOfTheGamesPlayersSleepsBetweenLooksAtItsOutput() {
        val root = File("src/main/java/tf/monochrome/android/glyph")
        var players = 0
        for (file in root.walk().filter { it.extension == "kt" }) {
            val text = file.readText()
            for (at in Regex("""ExoPlayer\.Builder\(""").findAll(text).map { it.range.first }) {
                players++
                val until = text.indexOf(".build()", at).let { if (it < 0) text.length else it }
                assertTrue(
                    "${file.relativeTo(root)}: experimentalSetDynamicSchedulingEnabled(false)",
                    "experimentalSetDynamicSchedulingEnabled(false)" in text.substring(at, until),
                )
            }
        }
        assertTrue("the run's and the preview's", players >= 2)
    }

    private companion object {
        /** How long an output takes to make its first sound. */
        const val SILENT = 0.09
    }
}
