package tf.monochrome.android.ui.player

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.audio.eq.SpectrumAnalyzerTap
import tf.monochrome.android.domain.model.Spectrogram3DSettings
import tf.monochrome.android.domain.model.ThemePack
import tf.monochrome.android.domain.model.ThemePackCodec
import tf.monochrome.android.domain.model.ThemeVisualizer
import kotlin.math.abs

/**
 * The cover's 3D spectrogram ([Spectrogram3DScene]): it keeps time by the
 * clock, not by frames; bass is at the front and the newest sound at the
 * right; quiet lies low and silence is flat; its textures say what its
 * history holds; the mesh is drawn back to front within drawVertices' limits;
 * and its settings travel with a theme without the listener's own quality.
 */
class Spectrogram3DSceneTest {
    private val settings = Spectrogram3DSettings()
    private val palette = SpectrogramPalette.of(0xFF6A6CFF.toInt(), 0xFFE5334F.toInt())
    private val silence = FloatArray(SpectrumAnalyzerTap.OUTPUT_BINS) { -140f }

    private fun hzOf(bin: Int) = 20f * Math.pow(1000.0, bin / (SpectrumAnalyzerTap.OUTPUT_BINS - 1.0)).toFloat()

    /** [level] dB below [hz] and silent above it, in the feed's units. */
    private fun bassOnly(level: Float = -30f, hz: Float = 120f) =
        FloatArray(SpectrumAnalyzerTap.OUTPUT_BINS) { i -> if (hzOf(i) < hz) level else -140f }

    /**
     * A sound every row reads as [level]: the scene takes back some of the
     * feed's tilt (bass counts for more than treble), so the feed is given
     * that much tilt here.
     */
    private fun flat(level: Float) = FloatArray(SpectrumAnalyzerTap.OUTPUT_BINS) { i ->
        level + Spectrogram3DScene.TILT_BACK_DB_PER_OCTAVE * (Math.log(hzOf(i) / 1000.0) / Math.log(2.0)).toFloat()
    }

    @Test
    fun `heights are flat by the floor and level off at a full peak`() {
        assertEquals(0f, Spectrogram3DScene.heightOf(-1f), 0f)
        assertEquals(0f, Spectrogram3DScene.heightOf(0f), 0f)
        assertEquals(1f, Spectrogram3DScene.heightOf(1f), 0f)
        assertEquals(1f, Spectrogram3DScene.heightOf(3f), 0f)
        assertTrue(Spectrogram3DScene.heightOf(0.2f) < 0.11f)
        assertTrue(Spectrogram3DScene.heightOf(0.9f) > 0.97f)
        var last = -1f
        for (i in 0..100) {
            val h = Spectrogram3DScene.heightOf(i / 100f)
            assertTrue(h >= last)
            last = h
        }
        // A sample that is not a number lies on the floor, never in the mesh.
        val scene = Spectrogram3DScene()
        repeat(30) { scene.advance(FloatArray(SpectrumAnalyzerTap.OUTPUT_BINS) { Float.NaN }, settings, 1f / 60) }
        for (j in 0 until scene.texRows) assertEquals(0f, scene.liveHeight(j), 0f)
    }

    @Test
    fun `it keeps time by the clock, so every frame rate scrolls alike`() {
        val seconds = 3f
        val pushed = listOf(30f, 60f, 120f, 165f).map { fps ->
            val scene = Spectrogram3DScene()
            repeat((seconds * fps).toInt()) { scene.advance(silence, settings, 1f / fps) }
            scene.pushes
        }
        val expected = (seconds / Spectrogram3DScene().apply { prepare(settings) }.columnSeconds(settings)).toLong()
        pushed.forEach { assertTrue("$pushed against $expected", abs(it - expected) <= 1) }
        // And the speed setting is seconds across the front edge.
        val scene = Spectrogram3DScene().apply { prepare(settings) }
        assertEquals(settings.secondsAcross, scene.columnSeconds(settings) * scene.frontColumns, 1e-4f)
    }

    @Test
    fun `a long gap is not caught up on`() {
        val scene = Spectrogram3DScene()
        scene.advance(silence, settings, 60f)
        val perStep = (Spectrogram3DScene.MAX_STEP_SECONDS / scene.columnSeconds(settings)).toInt()
        assertTrue(scene.pushes <= perStep + 1)
    }

    @Test
    fun `the fastest speed is a tenth of a second across, at any frame rate and with no stairs`() {
        assertEquals(0.1f, Spectrogram3DSettings.MIN_SECONDS, 0f)
        assertEquals(0.1f, Spectrogram3DSettings(secondsAcross = 0.01f).clamped().secondsAcross, 0f)
        val fast = settings.copy(secondsAcross = Spectrogram3DSettings.MIN_SECONDS, attackMs = 0f, releaseMs = 0f)
        // A second of it is ten screens of columns, whatever the frame rate.
        listOf(30f, 60f, 120f, 165f).forEach { fps ->
            val scene = Spectrogram3DScene()
            repeat(fps.toInt()) { scene.advance(silence, fast, 1f / fps) }
            val expected = 10L * scene.frontColumns
            assertTrue("${scene.pushes} against $expected at $fps", abs(scene.pushes - expected) <= 1)
        }
        // One frame at 60 a second is a sixth of the screen. A sound that
        // starts in it is a slope across those columns, up to the live one,
        // never one stair a sixth of the screen wide.
        val scene = Spectrogram3DScene()
        repeat(30) { scene.advance(silence, fast, 1f / 60) }
        val pushedBefore = scene.pushes
        scene.advance(flat(-20f), fast, 1f / 60)
        val due = (scene.pushes - pushedBefore).toInt()
        assertEquals(scene.frontColumns / 6f, due.toFloat(), 1.5f)
        val row = scene.apronRows
        val top = scene.liveHeight(row)
        assertTrue("the sound stands up: $top", top > 0.3f)
        assertEquals(top, scene.historyHeight(0, row), 1e-4f)
        for (k in 0 until due - 1) {
            val rise = scene.historyHeight(k, row) - scene.historyHeight(k + 1, row)
            assertEquals("column $k", top / due, rise, top / due * 0.05f)
        }
        // A whole screen in one step is the most a step pushes, and the ring holds it.
        val whole = Spectrogram3DScene()
        whole.advance(silence, fast, Spectrogram3DScene.MAX_STEP_SECONDS)
        assertTrue(whole.pushes <= whole.frontColumns + 1L)
        assertTrue(whole.frontColumns < whole.texColumns)
    }

    @Test
    fun `the speed slider is even by the ratio, so the fast end has room`() {
        val s = Spectrogram3DSettings
        assertEquals(s.MIN_SECONDS, s.speedAt(0f), 0f)
        assertEquals(s.MAX_SECONDS, s.speedAt(1f), 0f)
        assertEquals(0f, s.speedPosition(s.MIN_SECONDS), 0f)
        assertEquals(1f, s.speedPosition(s.MAX_SECONDS), 0f)
        // Under half a second is three tenths of the track; by the second it was a fiftieth.
        assertEquals(0.30f, s.speedPosition(0.5f), 0.01f)
        assertEquals(0.70f, s.speedPosition(s.DEFAULT.secondsAcross), 0.01f)
        // Always upward, and there and back.
        var last = 0f
        for (i in 0..200) {
            val position = i / 200f
            val seconds = s.speedAt(position)
            assertTrue("upward at $position", seconds > last)
            assertEquals(position, s.speedPosition(seconds), 1e-4f)
            last = seconds
        }
        // Off the track is its ends, and a speed out of range stands at one.
        assertEquals(s.MIN_SECONDS, s.speedAt(-3f), 0f)
        assertEquals(s.MAX_SECONDS, s.speedAt(9f), 0f)
        assertEquals(0f, s.speedPosition(0.001f), 0f)
        assertEquals(1f, s.speedPosition(500f), 0f)
        // Hundredths under a second, where a tenth is a big step.
        assertEquals("0.10 s", s.speedLabel(0.1f))
        assertEquals("0.25 s", s.speedLabel(0.25f))
        assertEquals("1.0 s", s.speedLabel(0.999f))
        assertEquals("4.0 s", s.speedLabel(4f))
        assertEquals("20.0 s", s.speedLabel(20f))
    }

    @Test
    fun `the front edge slopes down to the floor, never a wall, however loud the bass`() {
        for (quality in 1..4) {
            val s = settings.copy(quality = quality, attackMs = 0f, releaseMs = 0f)
            val scene = Spectrogram3DScene()
            repeat(30) { scene.advance(bassOnly(level = -6f, hz = 200f), s, 1f / 60) }
            val a = scene.apronRows
            assertTrue("quality $quality: an apron of $a rows", a >= 3)
            assertEquals(Spectrogram3DScene.APRON * (scene.texRows - 1), a.toFloat(), 1f)
            // At the edge, the floor; at the first pitch, the bass standing.
            assertEquals(0f, scene.liveHeight(0), 0f)
            val top = scene.liveHeight(a)
            assertTrue("quality $quality: the bass stands, $top", top > 0.5f)
            // Up all the way, and in even steps: no step much more than the
            // apron's own slope at its steepest (a smoothstep: 1.5 times the mean).
            for (j in 1..a) {
                val step = scene.liveHeight(j) - scene.liveHeight(j - 1)
                assertTrue("quality $quality row $j: $step", step >= -1e-4f)
                assertTrue("quality $quality row $j: $step", step <= 1.6f * top / a)
            }
            // The textures the shader reads say the same.
            val newest = scene.historyHeight(0, 0)
            assertEquals(0f, newest, 0f)
        }
        // The apron is its own: the pitch mapping across the rest is unchanged.
        assertEquals(0f, Spectrogram3DScene.smoothStep(0f), 0f)
        assertEquals(1f, Spectrogram3DScene.smoothStep(1f), 0f)
        assertEquals(0.5f, Spectrogram3DScene.smoothStep(0.5f), 1e-6f)
    }

    @Test
    fun `Bend curves the sheet round like half a record, and 0 is the straight sheet as it was`() {
        val out = FloatArray(3)
        val half = 1.7f
        val front = 0.9f
        // 0 is straight: every point where it was.
        val straight = Spectrogram3DScene.fanFor(0f, half, front)
        assertEquals(0f, straight.k, 0f)
        straight.place(0.8f, 0.03f, 0.4f, out)
        assertEquals(0.8f, out[0], 0f); assertEquals(0.03f, out[1], 0f); assertEquals(0.4f, out[2], 0f)
        for (deg in listOf(30f, 90f, 180f)) {
            val fan = Spectrogram3DScene.fanFor(deg, half, front)
            // The whole field spans the angle.
            assertEquals(Math.toRadians(deg.toDouble()), (fan.k * 2f * half).toDouble(), 1e-5)
            // Every row is a groove: a circle round the label, in front of the field.
            val label = floatArrayOf(0f, 0f, fan.s * (fan.shift - 1f / fan.k))
            for (z in listOf(0f, 0.5f, 1f)) {
                val radius = fan.s * (1f / fan.k + z)
                for (x in listOf(-half, -0.3f, 0f, 0.6f, half)) {
                    fan.place(x, 0f, z, out)
                    assertEquals("$deg $z $x", radius, kotlin.math.hypot(out[0] - label[0], out[2] - label[2]), 1e-4f)
                }
            }
            // The newest sound (the right end) on the right, the oldest on the left.
            fan.place(half, 0f, 0f, out); assertTrue(out[0] > 0f)
            fan.place(-half, 0f, 0f, out); assertTrue(out[0] < 0f)
            // Its near edge at the front of the field and all of it inside the field's depth.
            var nearest = Float.MAX_VALUE
            var farthest = -Float.MAX_VALUE
            for (x in listOf(-half, -1f, 0f, 1f, half)) for (z in listOf(0f, 1f)) {
                fan.place(x, 0f, z, out)
                nearest = minOf(nearest, out[2]); farthest = maxOf(farthest, out[2])
            }
            assertEquals(0f, nearest, 1e-4f)
            assertTrue("$deg: $farthest", farthest <= 1f + 1e-4f)
            // A height stands straight up, scaled with the rest.
            fan.place(0.4f, 0.05f, 0.3f, out)
            assertEquals(fan.s * 0.05f, out[1], 1e-6f)
        }
        // At the full half record the field's two ends lie on one line, the
        // record's diameter, at the front, and the width fits the front's view.
        val halfRecord = Spectrogram3DScene.fanFor(180f, half, front)
        val a = FloatArray(3); val b = FloatArray(3)
        halfRecord.place(half, 0f, 1f, a)
        halfRecord.place(-half, 0f, 1f, b)
        assertEquals(a[2], b[2], 1e-4f); assertEquals(-a[0], b[0], 1e-4f)
        assertEquals(Spectrogram3DScene.FAN_WIDTH_FILL * front, a[0], 1e-3f)
        // Past it nothing more bends: the ends would curl in toward the camera.
        assertEquals(halfRecord.k, Spectrogram3DScene.fanFor(300f, half, front).k, 0f)
    }

    @Test
    fun `bent, what faces away is left out, and straight everything is drawn`() {
        fun built(bendDeg: Float, angle: Float = 18f): Spectrogram3DScene {
            val scene = Spectrogram3DScene()
            val s = settings.copy(bendDeg = bendDeg, angleDeg = angle)
            repeat(90) { scene.advance(bassOnly(), s, 1f / 60) }
            scene.build(1080f, 432f, s, palette, lit = true)
            return scene
        }
        // Straight: every quad of the surface and of the front wall, as before.
        val flat = built(0f)
        assertEquals(0f, flat.bend, 0f)
        val rows = (flat.surfaceIndexCount / 6) / (flat.meshColumns - 1) + 1
        assertEquals(((flat.meshColumns - 1) * (rows - 1) + (flat.meshColumns - 1)) * 6, flat.indexCount)
        // Bent: every triangle drawn faces the camera, at any camera angle.
        for (bend in listOf(45f, 120f, 180f)) for (angle in listOf(5f, 18f, 60f)) {
            val fan = built(bend, angle)
            assertTrue(fan.bend != 0f)
            assertTrue("$bend $angle: most of it is drawn", fan.indexCount > flat.indexCount / 3)
            for (i in 0 until fan.indexCount step 3) {
                val a = fan.indices[i].toInt(); val b = fan.indices[i + 1].toInt(); val c = fan.indices[i + 2].toInt()
                val v = fan.verts
                val cross = (v[b * 2] - v[a * 2]) * (v[c * 2 + 1] - v[a * 2 + 1]) - (v[c * 2] - v[a * 2]) * (v[b * 2 + 1] - v[a * 2 + 1])
                assertTrue("$bend $angle: triangle at $i faces away", cross <= 0f)
            }
        }
        // The settings hold it between straight and half a record.
        assertEquals(Spectrogram3DSettings.MAX_BEND_DEG, Spectrogram3DSettings(bendDeg = 999f).clamped().bendDeg, 0f)
        assertEquals(0f, Spectrogram3DSettings(bendDeg = -40f).clamped().bendDeg, 0f)
        assertEquals(0f, Spectrogram3DSettings(bendDeg = Float.NaN).clamped().bendDeg, 0f)
        assertEquals(0f, Spectrogram3DSettings.DEFAULT.bendDeg, 0f)
    }

    @Test
    fun `a hand on the record slides the landscape, and letting go drops what comes again`() {
        val scene = Spectrogram3DScene()
        repeat(240) { i -> scene.advance(if (i % 40 < 20) bassOnly() else silence, settings, 1f / 60) }
        scene.build(1080f, 432f, settings, palette, lit = false)
        val still = scene.verts.copyOf(scene.vertexCount * 2)
        val dx = scene.worldPerColumn
        val origin = scene.originX
        // Pulled back ten columns: the same sound, ten columns to the right.
        scene.build(1080f, 432f, settings, palette, lit = false, scrubColumns = 10f)
        assertEquals(origin + 10f * dx, scene.originX, 1e-5f)
        // Pushed on: to the left, and the live column with it.
        scene.build(1080f, 432f, settings, palette, lit = false, scrubColumns = -6f)
        assertEquals(origin - 6f * dx, scene.originX, 1e-5f)
        scene.build(1080f, 432f, settings, palette, lit = false)
        assertTrue(still.contentEquals(scene.verts.copyOf(scene.vertexCount * 2)))
        // Let go: the newest columns are dropped, as if never pushed.
        val pushes = scene.pushes
        // The first pitch: the front row is the apron's edge, always the floor.
        val row = scene.apronRows
        val before = (0 until 60).map { scene.historyHeight(it + 25, row) }
        scene.rewind(25)
        assertEquals(pushes - 25, scene.pushes)
        (0 until 60).forEach { assertEquals(before[it], scene.historyHeight(it, row), 0f) }
        // Never more than there is.
        scene.rewind(1_000_000)
        assertTrue(scene.pushes >= 0)
    }

    @Test
    fun `bass stands at the front, and the newest sound enters at the right`() {
        val scene = Spectrogram3DScene()
        repeat(60) { scene.advance(bassOnly(), settings, 1f / 60) }
        val bass = scene.apronRows
        assertTrue(scene.liveHeight(bass) > 0.5f)
        assertTrue(scene.liveHeight(scene.texRows - 1) < 0.02f)
        // Then silence (a second: a note is held as it dies): the bass moves
        // into the history, older the further left.
        repeat(60) { scene.advance(silence, settings, 1f / 60) }
        assertTrue(scene.liveHeight(bass) < 0.2f)
        val newest = scene.historyHeight(0, bass)
        val older = (1..60).maxOf { scene.historyHeight(it, bass) }
        assertTrue(older > newest)
    }

    @Test
    fun `quiet lies low, silence is flat, and the level is found again after either`() {
        val scene = Spectrogram3DScene()
        fun run(bins: FloatArray, seconds: Float) = repeat((seconds * 60).toInt()) { scene.advance(bins, settings, 1f / 60) }
        run(flat(-30f), 2f)
        // The loudest row sets the reference: the level, within the dB a
        // row's own width of tilt adds.
        val loudest = scene.referenceDb
        assertEquals(-30f, loudest, 1f)
        assertTrue(scene.liveHeight(40) > 0.95f)
        // 14 dB quieter, once the held note has died: part of the height.
        // The reference has drifted 3 dB down meanwhile, so the sound is
        // about 11 dB under it, 12 over the floor, of the 20.5 between floor
        // and full peak.
        run(flat(-44f), 1.5f)
        assertEquals(loudest - 3f, scene.referenceDb, 0.3f)
        val under = scene.referenceDb - (-44f)
        val t = (Spectrogram3DScene.RANGE_DB - under) / (Spectrogram3DScene.RANGE_DB - Spectrogram3DScene.HEADROOM_DB)
        val expected = Spectrogram3DScene.RIPPLE + (1f - Spectrogram3DScene.RIPPLE) * Spectrogram3DScene.heightOf(t)
        assertEquals(expected, scene.liveHeight(40), 0.05f)
        assertTrue("$expected", expected in 0.3f..0.85f)
        // Under the floor it is a ripple, no more.
        run(flat(-70f), 1.5f)
        assertTrue(scene.liveHeight(40) in 0.02f..Spectrogram3DScene.RIPPLE)
        // Silence: flat, and a rest only lets the reference drift (2 dB a second).
        val beforeRest = scene.referenceDb
        run(silence, 3f)
        assertTrue(scene.liveHeight(40) < 0.01f)
        assertEquals(beforeRest - 6f, scene.referenceDb, 0.2f)
        // Never under the bottom: silence stays flat for ever.
        run(silence, 40f)
        assertEquals(Spectrogram3DScene.MIN_REFERENCE_DB, scene.referenceDb, 0.01f)
        assertTrue(scene.liveHeight(40) < 0.01f)
        // And the first sound after it sets the level at once.
        scene.advance(flat(-20f), settings, 1f / 60)
        assertEquals(-20f, scene.referenceDb, 1f)
        // Sound far under the reference pulls it down faster than the drift: a
        // far quieter song is found in seconds.
        run(flat(-20f), 1f)
        run(flat(-70f), 1f)
        assertTrue(scene.referenceDb < -25f)
    }

    @Test
    fun `a note is there as fast as attack says and stands as long as release says`() {
        fun heightAfter(s: Spectrogram3DSettings, vararg steps: Pair<FloatArray, Int>): Float {
            val scene = Spectrogram3DScene()
            for ((bins, frames) in steps) repeat(frames) { scene.advance(bins, s, 1f / 60) }
            return scene.liveHeight(40)
        }
        // As shipped: a tenth of a second after it stopped, about half of it still stands...
        val held = heightAfter(settings, flat(-30f) to 60, silence to 6)
        assertTrue("$held", held in 0.4f..0.7f)
        // ...and a tenth of a second after it starts again it is back.
        assertTrue(heightAfter(settings, flat(-30f) to 60, silence to 120, flat(-31f) to 6) > 0.9f)
        // Release 0 drops it in a frame; a long release holds it.
        val instant = settings.copy(attackMs = 0f, releaseMs = 0f)
        assertTrue(heightAfter(instant, flat(-30f) to 60, silence to 1) < 0.02f)
        assertTrue(heightAfter(settings.copy(releaseMs = Spectrogram3DSettings.MAX_RELEASE_MS), flat(-30f) to 60, silence to 6) > 0.9f)
        // Attack 0 has it at full height in a frame; the slowest attack is still rising then.
        assertTrue(heightAfter(instant, flat(-30f) to 30, silence to 30, flat(-30f) to 1) > 0.95f)
        val slow = settings.copy(attackMs = Spectrogram3DSettings.MAX_ATTACK_MS, releaseMs = 0f)
        assertTrue(heightAfter(slow, flat(-30f) to 30, silence to 30, flat(-30f) to 1) < 0.3f)
        assertEquals(1f, Spectrogram3DScene.follow(1f / 120, 0f), 0f)
    }

    @Test
    fun `pitch is spread near evenly in Hz in the bass and by the octave above`() {
        val lo = 30f; val hi = 5000f
        assertEquals(lo, Spectrogram3DScene.rowHz(0f, lo, hi), 0.01f)
        assertEquals(hi, Spectrogram3DScene.rowHz(1f, lo, hi), 0.5f)
        var last = 0f
        for (i in 0..20) {
            val hz = Spectrogram3DScene.rowHz(i / 20f, lo, hi)
            assertTrue(hz > last)
            last = hz
        }
        // Three harmonics of 110 Hz are near evenly spaced in depth...
        fun depth(hz: Float): Float {
            var a = 0f; var b = 1f
            repeat(40) { val m = (a + b) / 2f; if (Spectrogram3DScene.rowHz(m, lo, hi) < hz) a = m else b = m }
            return a
        }
        val d1 = depth(220f) - depth(110f)
        val d2 = depth(330f) - depth(220f)
        assertTrue(d2 / d1 in 0.7f..1f)
        // ...where by the octave the second gap would be 0.58 of the first.
        // And the top octave takes far less room than an even spread would give it.
        assertTrue(depth(5000f) - depth(2500f) < 0.35f)
    }

    @Test
    fun `the textures hold the history, 16 bits a height, with the live column and its copy at the right`() {
        val scene = Spectrogram3DScene()
        repeat(90) { scene.advance(bassOnly(-30f, 400f), settings, 1f / 60) }
        assertEquals(scene.texColumns * scene.texRows, scene.texHi.size)
        assertEquals(0, scene.texColumns % 4)
        val live = scene.liveSlot
        val copy = (live - 1 + scene.texColumns) % scene.texColumns
        val newest = (live + 1) % scene.texColumns
        for (j in 0 until scene.texRows) {
            assertEquals(scene.liveHeight(j), scene.textureHeight(live, j), 1f / 65535f)
            assertEquals(scene.liveHeight(j), scene.textureHeight(copy, j), 1f / 65535f)
            assertEquals(scene.historyHeight(0, j), scene.textureHeight(newest, j), 1f / 65535f)
        }
        // The shader's decode is linear in the two bytes, so the GPU's
        // filtering between two texels is the mean of their heights.
        val a = 0x12F0; val b = 0x1310
        val mean = ((a shr 8) + (b shr 8)) / 2f * 256f + ((a and 255) + (b and 255)) / 2f
        assertEquals((a + b) / 2f, mean, 0f)
    }

    @Test
    fun `the mesh is drawn back to front, a point rides its column, and it fits drawVertices`() {
        for (quality in 1..4) {
            val s = settings.copy(quality = quality, angleDeg = Spectrogram3DSettings.MIN_ANGLE_DEG)
            val scene = Spectrogram3DScene()
            repeat(600) { scene.advance(bassOnly(), s, 1f / 60) }
            for (lit in listOf(false, true)) {
                scene.build(1080f, 432f, s, palette, lit)
                // drawVertices reads its indices as unsigned 16-bit numbers:
                // up to 65,535 points, the upper half of them negative as
                // Kotlin sees a Short.
                fun index(i: Int) = scene.indices[i].toInt() and 0xFFFF
                assertTrue("$quality: ${scene.vertexCount}", scene.vertexCount in 1 until 65_536)
                assertEquals(0, scene.indexCount % 3)
                for (i in 0 until scene.indexCount) assertTrue(index(i) in 0 until scene.vertexCount)
                val rows = (scene.vertexCount - scene.meshColumns * 2) / scene.meshColumns
                val surface = scene.meshColumns * rows
                // The first triangle is on the back strip, the surface's last on
                // the front one, and the front wall comes after all of it.
                val end = scene.surfaceIndexCount
                assertEquals(setOf(rows - 2, rows - 1), (0 until 3).map { index(it) % rows }.toSet())
                assertEquals(setOf(0, 1), (end - 3 until end).map { index(it) % rows }.toSet())
                for (i in end until scene.indexCount) assertTrue(index(i) >= surface)
                // Every point says where in the history it is: a row's middle,
                // and for the wall's foot a place under the front row.
                for (v in 0 until surface) {
                    val row = scene.texs[v * 2 + 1]
                    assertEquals(0.5f, row - row.toInt(), 0f)
                    assertTrue(row < scene.texRows)
                }
                assertTrue(scene.texs[(surface + 1) * 2 + 1] < 0f)
            }
        }
        // A point rides its column of sound: after a push, the columns of
        // the history that were mesh columns are mesh columns still (but for
        // the ends), so nothing swims as the landscape scrolls.
        val scene = Spectrogram3DScene()
        val s = settings.copy(quality = 3)
        repeat(300) { scene.advance(silence, s, 1f / 60) }
        fun slots(): Set<Int> {
            scene.build(1080f, 432f, s, palette, lit = false)
            val rows = (scene.vertexCount - scene.meshColumns * 2) / scene.meshColumns
            return (2 until scene.meshColumns - 2).map { c ->
                (scene.texs[c * rows * 2] - 0.5f).toInt() % scene.texColumns
            }.toSet()
        }
        val before = slots()
        val pushes = scene.pushes
        while (scene.pushes == pushes) scene.advance(silence, s, 1f / 480)
        val after = slots()
        assertTrue((before intersect after).size >= before.size - 3)
    }

    @Test
    fun `the ground starts at the box's bottom, fills it side to side, and takes more of it the higher the camera`() {
        var lastBack = 432f
        for (angle in listOf(5f, 18f, 35f, 60f)) {
            val cam = Spectrogram3DScene.Camera.of(angle, 1080f, 432f)
            val out = FloatArray(2)
            cam.project(0f, 0f, 0f, out, 0)
            assertEquals(432f * Spectrogram3DScene.FRONT_EDGE, out[1], 0.5f)
            cam.project(cam.frontHalfWidth, 0f, 0f, out, 0)
            assertEquals(1080f, out[0], 1f)
            cam.project(cam.fieldHalfWidth, 0f, 1f, out, 0)
            assertTrue("$angle", out[0] >= 1079f)
            // The back of the ground climbs with the angle: the slider is a
            // camera that moves, not one fitted back to the same picture.
            cam.project(0f, 0f, 1f, out, 0)
            assertEquals(432f * (Spectrogram3DScene.FRONT_EDGE - Spectrogram3DScene.groundShare(angle)), out[1], 0.5f)
            assertTrue("$angle: ${out[1]} is not well above $lastBack", out[1] < lastBack - 15f)
            assertTrue("$angle", out[1] > 0f)
            lastBack = out[1]
            assertTrue(cam.fieldHalfWidth / cam.frontHalfWidth < Spectrogram3DScene.MAX_EXTENT)
        }
    }

    @Test
    fun `without the shader, haze fades the back into the cover and leaves the front solid`() {
        val scene = Spectrogram3DScene()
        val hazy = settings.copy(haze = 1f, quality = 1)
        repeat(120) { scene.advance(bassOnly(), hazy, 1f / 60) }
        scene.build(1080f, 432f, hazy, palette, lit = true)
        val rows = (scene.vertexCount - scene.meshColumns * 2) / scene.meshColumns
        assertEquals(255, scene.colors[0] ushr 24)
        assertTrue((scene.colors[rows - 1] ushr 24) < 8)
        scene.build(1080f, 432f, hazy.copy(haze = 0f), palette, lit = true)
        assertEquals(255, scene.colors[rows - 1] ushr 24)
    }

    @Test
    fun `the lyric lamp stands where the words are across the picture, and Low walks for no shadows`() {
        val scene = Spectrogram3DScene()
        repeat(60) { scene.advance(flat(-30f), settings, 1f / 60) }
        val lamp = SpectrogramLamp()
        fun lampAt(x: Float, width: Float): Float {
            lamp.x = x; lamp.width = width; lamp.strength = 1f
            scene.build(1080f, 432f, settings, palette, lit = false, lamp = lamp)
            return scene.lampX
        }
        // The middle of the picture is the middle of the field; left is left.
        assertEquals(0f, lampAt(540f, 200f), 1e-4f)
        assertTrue(lampAt(200f, 200f) < -0.1f)
        assertEquals(-lampAt(200f, 200f), lampAt(880f, 200f), 1e-4f)
        // A point of the world at the lamp's height and depth is drawn back where the words are.
        val cam = Spectrogram3DScene.Camera.of(settings.angleDeg, 1080f, 432f)
        val out = FloatArray(2)
        cam.project(lampAt(310f, 200f), Spectrogram3DScene.LAMP_Y, Spectrogram3DScene.LAMP_Z, out, 0)
        assertEquals(310f, out[0], 0.5f)
        // A wider word is a wider lamp, and a single letter is never a pin.
        lampAt(540f, 600f)
        val wide = scene.lampHalfWidth
        lampAt(540f, 4f)
        assertTrue(wide > scene.lampHalfWidth)
        assertEquals(Spectrogram3DScene.MIN_LAMP_HALF_WIDTH, scene.lampHalfWidth, 0f)
        // No lamp given: the middle, as the sun alone lights it.
        scene.build(1080f, 432f, settings, palette, lit = false)
        assertEquals(0f, scene.lampX, 0f)
        // The walk toward the light: none at Low (which the shader does not draw), longer with quality, within the shader's loop.
        assertEquals(0f, Spectrogram3DScene.shadowSteps(1), 0f)
        assertTrue(Spectrogram3DScene.shadowSteps(2) < Spectrogram3DScene.shadowSteps(3))
        assertTrue(Spectrogram3DScene.shadowSteps(4) <= 16f)
        assertTrue(SPECTROGRAM_3D_SHADER.contains("i < 16;"))
        // The sun is a direction: behind the field, above it.
        val sun = Spectrogram3DScene.SUN
        assertEquals(1f, sun[0] * sun[0] + sun[1] * sun[1] + sun[2] * sun[2], 0.01f)
        assertTrue(sun[1] > 0.2f && sun[2] > 0.5f)
    }

    @Test
    fun `the grid is fine enough for a phone's width, and the app can say which way it draws`() {
        // At Medium, as shipped, on a phone 1440 px wide: a column of the
        // history is under 4 px at the front and a mesh column under 8, and
        // a row of the history under 5 px on average. The first sizes were a
        // third of these and drew blocks.
        val scene = Spectrogram3DScene()
        repeat(60) { scene.advance(flat(-30f), settings, 1f / 60) }
        scene.build(1440f, 576f, settings, palette, lit = false)
        assertEquals(2, settings.quality)
        assertTrue(1440f / scene.frontColumns < 4f)
        assertTrue(576f * Spectrogram3DScene.groundShare(settings.angleDeg) / scene.texRows < 5f)
        var lastRows = 0
        var lastColumns = 0
        for (quality in 1..4) {
            val s = settings.copy(quality = quality)
            scene.build(1440f, 576f, s, palette, lit = false)
            assertTrue(scene.texRows >= lastRows && scene.frontColumns >= lastColumns)
            assertTrue(scene.texRows <= Spectrogram3DScene.MAX_ROWS)
            lastRows = scene.texRows
            lastColumns = scene.frontColumns
        }
        // Which way a phone draws it: the shader from Android 13 unless
        // Quality is Low or the phone refused it, and the reason otherwise.
        assertEquals(SpectrogramRenderer.SHADER, SpectrogramRenderer.of(2, 33, shaderCompiled = true))
        assertEquals(SpectrogramRenderer.SHADER, SpectrogramRenderer.of(4, 36, shaderCompiled = true))
        assertEquals(SpectrogramRenderer.MESH_QUALITY_LOW, SpectrogramRenderer.of(1, 36, shaderCompiled = true))
        assertEquals(SpectrogramRenderer.MESH_SHADER_REFUSED, SpectrogramRenderer.of(3, 36, shaderCompiled = false))
        assertEquals(SpectrogramRenderer.MESH_ANDROID_BELOW_13, SpectrogramRenderer.of(3, 32, shaderCompiled = false))
    }

    @Test
    fun `sliders saved for the first renderer start again from the look as shipped`() {
        val json = Json { ignoreUnknownKeys = true }
        // What the owner's phone had saved when it looked nothing like the demo: no "look" in it.
        val old = """{"secondsAcross":2.79,"angleDeg":16.4,"peakHeight":1.85,"gloss":0.09,"smoothness":0.99,""" +
            """"shadows":0.22,"minHz":20.0,"maxHz":19999.992,"quality":4,"preview":false}"""
        assertTrue(Spectrogram3DSettings.savedForAnOlderLook(old))
        val now = Spectrogram3DSettings.fromSaved(old, json.decodeFromString<Spectrogram3DSettings>(old)).clamped()
        assertEquals(Spectrogram3DSettings.DEFAULT.copy(quality = 4, preview = false), now)
        // Whatever is saved from now on says which look it is for, defaults included, and is kept as it is.
        val mine = Spectrogram3DSettings(smoothness = 0.9f, gloss = 0.1f)
        val saved = json.encodeToString(mine)
        assertTrue(saved, saved.contains("\"look\":${Spectrogram3DSettings.LOOK}"))
        assertTrue(json.encodeToString(Spectrogram3DSettings.DEFAULT).contains("\"look\""))
        assertFalse(Spectrogram3DSettings.savedForAnOlderLook(saved))
        assertEquals(mine, Spectrogram3DSettings.fromSaved(saved, json.decodeFromString<Spectrogram3DSettings>(saved)))
    }

    @Test
    fun `the band under the lyrics is drawn across a margin to the screen's edge, never across what stands beside it`() {
        // Expanded lyrics: 18 px of page margin either side, a navigation bar under it.
        assertEquals(18, EdgeBleed.gap(18f, 144))
        assertEquals(96, EdgeBleed.gap(96.4f, 144))
        // Already at the edge, or past it while the player slides: nothing.
        assertEquals(0, EdgeBleed.gap(0f, 144))
        assertEquals(0, EdgeBleed.gap(-30f, 144))
        // The controls beside it in the side-by-side layout, or under it in the ordinary one: not a margin.
        assertEquals(0, EdgeBleed.gap(900f, 144))
        assertEquals(0, EdgeBleed.gap(145f, 144))
    }

    @Test
    fun `the shader has nothing in it a phone's compiler refuses for a half`() {
        // The owner's phone refused the whole shader, in every build that
        // had one, for `(uHi.eval(p).a * 65280.0 + ...) / 65535.0`: "value is
        // out of range for type 'half': 65535". A child's sample is a half
        // and a literal beside it is typed as one. The desktop Skia the
        // check tool compiles with let it pass, so the phone drew the simple
        // version and nobody knew. Comments aside: no literal a half cannot
        // hold, and every sample goes into a float before it is used.
        val code = SPECTROGRAM_3D_SHADER.lines().joinToString("\n") { it.substringBefore("//") }
        for (number in Regex("""(?<![\w.])\d+(?:\.\d+)?""").findAll(code)) {
            assertTrue("a literal a half cannot hold: ${number.value}", number.value.toDouble() < 32_768.0)
        }
        val samples = code.lines().filter { ".eval(" in it }
        assertTrue(samples.isNotEmpty())
        for (line in samples) {
            assertTrue(
                "a sample used before it is a float: ${line.trim()}",
                Regex("""\s*float \w+ = u\w+\.eval\(\w+\)\.a;""").matches(line),
            )
        }
        // The two bytes' weights are 65280 and 255 over 65535, and add up to one.
        assertTrue(code.contains("hi * 0.99610895 + lo * 0.0038910506"))
        assertEquals(1.0, 0.99610895 + 0.0038910506, 1e-8)
        assertEquals(65280.0 / 65535.0, 0.99610895, 1e-8)
    }

    @Test
    fun `motion blur is as long as the surface moves while the picture is exposed`() {
        fun sigma(amount: Float, width: Float, seconds: Float) = Spectrogram3DScene.motionBlurSigmaPx(amount, width, seconds)
        // Off, and nothing to blur without a picture.
        assertEquals(0f, sigma(0f, 1080f, 4f), 0f)
        assertEquals(0f, sigma(0.5f, 0f, 4f), 0f)
        // As shipped, at the shipped speed on a phone 1080 px wide: the front
        // moves 270 px a second, the exposure is a forty-eighth of a second,
        // so the middle smears about 4 px, a Gaussian of 1.2.
        val shipped = sigma(Spectrogram3DSettings.DEFAULT.motionBlur, 1080f, Spectrogram3DSettings.DEFAULT.secondsAcross)
        assertEquals(1.22f, shipped, 0.05f)
        assertTrue(shipped >= Spectrogram3DScene.MIN_BLUR_SIGMA_PX)
        // Twice the speed, twice the streak; twice the exposure too; a wider picture moves more px.
        assertEquals(2f * shipped, sigma(0.5f, 1080f, 2f), 0.01f)
        assertEquals(2f * shipped, sigma(1f, 1080f, 4f), 0.01f)
        assertEquals(2f * shipped, sigma(0.5f, 2160f, 4f), 0.01f)
        // At the fastest speed it is a long streak, and never past the cap.
        assertTrue(sigma(0.5f, 1080f, Spectrogram3DSettings.MIN_SECONDS) > 8f)
        assertEquals(Spectrogram3DScene.MAX_BLUR_SIGMA_PX, sigma(1f, 4000f, 0.5f), 0f)
        assertEquals(sigma(1f, 1080f, 4f), sigma(7f, 1080f, 4f), 0f)
        // Android's radius for a sigma: sigma = radius * 0.57735 + 0.5.
        val radius = Spectrogram3DScene.blurRadiusFor(9f)
        assertEquals(9f, radius * 0.57735f + 0.5f, 1e-3f)
        assertEquals(0f, Spectrogram3DScene.blurRadiusFor(0.2f), 0f)
        // Clamped like the rest, and part of the look.
        assertEquals(1f, Spectrogram3DSettings(motionBlur = 9f).clamped().motionBlur, 0f)
        assertEquals(Spectrogram3DSettings.DEFAULT.motionBlur, Spectrogram3DSettings(motionBlur = Float.NaN).clamped().motionBlur, 0f)
    }

    @Test
    fun `the palette keeps the album's hues and makes them fit to draw with`() {
        // A pale pastel and a near-black: a saturated floor, tops at full strength.
        val pale = SpectrogramPalette.of(0xFFD0BCFF.toInt(), 0xFF140A0A.toInt())
        val floor = pale.base
        assertTrue(floor.max() - floor.min() > 0.3f)
        assertTrue(floor.max() in 0.6f..0.88f)
        assertEquals(1f, pale.glow.max(), 1e-4f)
        // A grey second colour has no hue: the tops take one apart from the floor's.
        val grey = SpectrogramPalette.of(0xFF3355FF.toInt(), 0xFF202020.toInt())
        assertTrue(grey.glow[0] > grey.glow[2] || grey.glow[1] > grey.glow[2])
        // A red stays red.
        val red = SpectrogramPalette.of(0xFF3355FF.toInt(), 0xFFE5334F.toInt())
        assertTrue(red.glow[0] > red.glow[1] && red.glow[0] > red.glow[2])
    }

    @Test
    fun `a new song clears the landscape`() {
        val scene = Spectrogram3DScene()
        repeat(120) { scene.advance(bassOnly(), settings, 1f / 60) }
        scene.clear()
        assertEquals(0L, scene.pushes)
        assertEquals(0f, scene.liveHeight(0), 0f)
        assertEquals(0f, scene.historyHeight(3, 0), 0f)
        assertEquals(Spectrogram3DScene.MIN_REFERENCE_DB, scene.referenceDb, 0f)
        assertTrue(scene.texHi.all { it == 0.toByte() })
    }

    @Test
    fun `the cover lists Spectrum, Wave Candy and the 3D spectrogram in one order, leaving out what cannot show`() {
        // One fixed list whatever is on: the views are picked by name and
        // never move (a button that walked them changed under the finger).
        assertEquals(
            listOf(CoverVisual.SPECTRUM, CoverVisual.WAVE_CANDY, CoverVisual.SPECTROGRAM_3D),
            CoverVisual.offered(waveAvailable = true, spectrogramAvailable = true),
        )
        assertEquals(listOf(CoverVisual.SPECTRUM, CoverVisual.SPECTROGRAM_3D), CoverVisual.offered(false, true))
        assertEquals(listOf(CoverVisual.SPECTRUM, CoverVisual.WAVE_CANDY), CoverVisual.offered(true, false))
        assertEquals(listOf(CoverVisual.SPECTRUM), CoverVisual.offered(false, false))
        // The view the listener left on is saved by its name and read back;
        // nothing saved, or a name from another build, is the first view.
        for (visual in CoverVisual.entries) assertEquals(visual, CoverVisual.named(visual.name))
        assertEquals(CoverVisual.SPECTRUM, CoverVisual.named(null))
        assertEquals(CoverVisual.SPECTRUM, CoverVisual.named("HOLOGRAM"))
    }

    @Test
    fun `the 3D switch is on only where the view can show, and it is not drawn under the full-screen visualizer`() {
        /** Whether the player draws it, and so feeds it, runs its links and holds its stake in the analyzer. */
        fun drawn(analyzer: Boolean, saved: Boolean, supported: Boolean, fullScreen: Boolean) =
            spectrogramBehindPlayer(spectrogramSwitchOn(analyzer, saved, supported), fullScreen)

        assertTrue(drawn(analyzer = true, saved = true, supported = true, fullScreen = false))
        assertFalse("the switch off", drawn(analyzer = true, saved = false, supported = true, fullScreen = false))
        // Settings › Show Spectrum Analyzer off: nothing of it runs, and the
        // row's 3D is not lit, whatever is saved.
        assertFalse(spectrogramSwitchOn(analyzerEnabled = false, saved = true, supported = true))
        assertFalse(drawn(analyzer = false, saved = true, supported = true, fullScreen = false))
        // A phone that cannot draw it (below Android 10), the switch on by
        // sync from one that can: it used to hold the analyzer for nothing.
        assertFalse(spectrogramSwitchOn(analyzerEnabled = true, saved = true, supported = false))
        assertFalse(drawn(analyzer = true, saved = true, supported = false, fullScreen = false))
        // Under the full-screen visualizer it is not drawn, but the switch
        // is still on: back on the cover the row's 3D is lit.
        assertTrue(spectrogramSwitchOn(analyzerEnabled = true, saved = true, supported = true))
        assertFalse(drawn(analyzer = true, saved = true, supported = true, fullScreen = true))
        // No combination draws it with the switch off.
        for (analyzer in listOf(false, true)) for (supported in listOf(false, true)) for (fullScreen in listOf(false, true)) {
            assertFalse(drawn(analyzer, saved = false, supported = supported, fullScreen = fullScreen))
        }
    }

    @Test
    fun `settings are clamped, and a pitch range keeps two octaves`() {
        val wild = Spectrogram3DSettings(
            secondsAcross = 999f, angleDeg = -5f, peakHeight = Float.NaN, gloss = 7f,
            subsurface = -1f, smoothness = Float.POSITIVE_INFINITY, haze = 2f,
            minHz = 1500f, maxHz = 1600f, quality = 9,
            attackMs = -3f, releaseMs = 1e9f, ripples = 4f, shadows = Float.NaN, lyricLight = -2f,
        ).clamped()
        assertEquals(0f, wild.attackMs, 0f)
        assertEquals(Spectrogram3DSettings.MAX_RELEASE_MS, wild.releaseMs, 0f)
        assertEquals(1f, wild.ripples, 0f)
        assertEquals(Spectrogram3DSettings.DEFAULT.shadows, wild.shadows, 0f)
        assertEquals(0f, wild.lyricLight, 0f)
        assertEquals(Spectrogram3DSettings.MAX_SECONDS, wild.secondsAcross, 0f)
        assertEquals(Spectrogram3DSettings.MIN_ANGLE_DEG, wild.angleDeg, 0f)
        assertEquals(Spectrogram3DSettings.DEFAULT.peakHeight, wild.peakHeight, 0f)
        assertEquals(1f, wild.gloss, 0f)
        assertEquals(0f, wild.subsurface, 0f)
        assertEquals(Spectrogram3DSettings.DEFAULT.smoothness, wild.smoothness, 0f)
        assertEquals(1f, wild.haze, 0f)
        assertTrue(wild.maxHz >= wild.minHz * Spectrogram3DSettings.MIN_RANGE_RATIO)
        assertEquals(Spectrogram3DSettings.MAX_QUALITY, wild.quality)
        assertEquals(Spectrogram3DSettings.DEFAULT, Spectrogram3DSettings.DEFAULT.clamped())
    }

    @Test
    fun `the look travels with a theme, the quality and the preview switch stay on the phone`() {
        val mine = Spectrogram3DSettings(
            angleDeg = 40f, gloss = 0.9f, subsurface = 0.2f, quality = 4, preview = false,
            attackMs = 0f, releaseMs = 40f, ripples = 0.1f, shadows = 0.3f, lyricLight = 0.25f, secondsAcross = 0.5f, bendDeg = 120f,
            fftSize = 512, overlapPct = 80f, rangeDb = 40f, background = true,
        )
        val json = Json { ignoreUnknownKeys = true }
        assertEquals(mine, json.decodeFromString<Spectrogram3DSettings>(json.encodeToString(mine)))
        assertEquals(Spectrogram3DSettings.DEFAULT, json.decodeFromString<Spectrogram3DSettings>("{}"))
        // Behind the player whenever its own switch is on, in both layouts,
        // whatever a saved look's old switch says (the gating has a test of
        // its own, below).
        assertTrue(spectrogramBehindPlayer(on = spectrogramSwitchOn(analyzerEnabled = true, saved = true, supported = true), fullScreenVisualizer = false))
        assertTrue(SPECTROGRAM_BACKGROUND_SHARE in 0.3f..0.5f)
        val pack = ThemePack(name = "Wax", visualizer = ThemeVisualizer(spectrogram3d = mine))
        val shared = ThemePackCodec.decode(ThemePackCodec.encode(ThemePackCodec.forSharing(pack)))!!
        val look = shared.visualizer!!.spectrogram3d!!
        assertEquals(40f, look.angleDeg, 0f)
        assertEquals(0.9f, look.gloss, 0f)
        // The response, the water, the shadows and the lyrics' light are the look too.
        assertEquals(mine.copy(quality = look.quality, preview = look.preview), look)
        assertEquals(Spectrogram3DSettings.DEFAULT.quality, look.quality)
        assertTrue(look.preview)
        val theirs = Spectrogram3DSettings(quality = 1, preview = false)
        val applied = look.withPersonalFrom(theirs).clamped()
        assertEquals(40f, applied.angleDeg, 0f)
        assertEquals(1, applied.quality)
        assertFalse(applied.preview)
    }
}
