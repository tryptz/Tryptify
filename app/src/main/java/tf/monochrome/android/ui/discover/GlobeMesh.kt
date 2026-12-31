package tf.monochrome.android.ui.discover

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.sin
import tf.monochrome.android.domain.model.WorldRadioData

/**
 * The Earth as shapes a GPU can draw: the continents as triangles, their sides
 * as walls, the coasts and borders as line pieces, the cities as points.
 *
 * Every position is on the unit sphere, unspun, by the same convention as
 * [GlobeLandClip]: the camera only ever turns it. Plain arrays and no Android,
 * so a test can weigh the triangles against the rings they came from.
 */
internal class GlobeMesh(
    /** The continents' tops: x, y, z a corner, three corners a triangle. */
    val land: FloatArray,
    /** Their sides, six corners a piece of coast: x, y, z and 0 at the sea or 1 at the top. */
    val walls: FloatArray,
    /** Pieces of coast, x, y, z of one end and then of the other. */
    val coast: FloatArray,
    /** Pieces of border, the same way. */
    val borders: FloatArray,
    /** x, y, z and how much radio (0 to 1), a city, in the dataset's order. */
    val cities: FloatArray,
    /** [GLOW_W] by [GLOW_H] of longitude and latitude: how brightly the cities light the far side. */
    val glow: ByteArray,
) {
    companion object {
        const val GLOW_W = 512
        const val GLOW_H = 256

        /** ln(1 + 2294): the busiest city in the dataset. The dots' sizes use the same ceiling. */
        private const val LOG_CEILING = 7.74f

        /** No edge is longer than this many degrees, so flat triangles hug the sphere. */
        private const val STEP = 5.0

        fun weight(stations: Int): Float = (ln(1f + stations) / LOG_CEILING).coerceIn(0f, 1f)

        fun build(data: WorldRadioData): GlobeMesh {
            val scale = (data.scale.takeIf { it > 0 } ?: 100).toDouble()
            val rings = data.land.map { ring(it, scale) }.filter { it.size >= 6 }
            val land = Floats(200_000)
            for (polygon in withHolesCut(rings)) {
                triangulate(polygon) { ax, ay, bx, by, cx, cy -> split(land, ax, ay, bx, by, cx, cy, 0) }
            }
            val walls = Floats(200_000)
            val coast = Floats(80_000)
            for (r in rings) for (i in 0 until r.size / 2) {
                val j = (i + 1) % (r.size / 2)
                val x = r[i * 2]; val y = r[i * 2 + 1]; val u = r[j * 2]; val v = r[j * 2 + 1]
                // Where the map is cut, at the date line and round the pole, there is no coast.
                if ((abs(x) > 179.99 && abs(u) > 179.99) || (y < -89.5 && v < -89.5)) continue
                pieces(x, y, u, v) { a, b, c, d ->
                    coast.at(a, b); coast.at(c, d)
                    walls.at(a, b, 0f); walls.at(c, d, 0f); walls.at(a, b, 1f)
                    walls.at(c, d, 0f); walls.at(c, d, 1f); walls.at(a, b, 1f)
                }
            }
            val borders = Floats(80_000)
            for (run in data.borders) for (i in 0 until run.size / 2 - 1) {
                pieces(run[i * 2] / scale, run[i * 2 + 1] / scale, run[i * 2 + 2] / scale, run[i * 2 + 3] / scale) { a, b, c, d ->
                    borders.at(a, b); borders.at(c, d)
                }
            }
            val cities = Floats(data.cities.size * 4 + 4)
            for (c in data.cities) cities.at(c.lon / scale, c.lat / scale, weight(c.stations))
            return GlobeMesh(land.done(), walls.done(), coast.done(), borders.done(), cities.done(), glow(data, scale))
        }

        /** Degrees, without the point that repeats the first. */
        private fun ring(raw: List<Int>, scale: Double): DoubleArray {
            var n = raw.size / 2
            while (n > 1 && raw[0] == raw[n * 2 - 2] && raw[1] == raw[n * 2 - 1]) n--
            return DoubleArray(n * 2) { raw[it] / scale }
        }

        private fun area(r: DoubleArray): Double {
            var sum = 0.0
            val n = r.size / 2
            for (i in 0 until n) {
                val j = (i + 1) % n
                sum += r[i * 2] * r[j * 2 + 1] - r[j * 2] * r[i * 2 + 1]
            }
            return sum / 2
        }

        private fun inside(x: Double, y: Double, r: DoubleArray): Boolean {
            var odd = false
            val n = r.size / 2
            var j = n - 1
            for (i in 0 until n) {
                val yi = r[i * 2 + 1]
                val yj = r[j * 2 + 1]
                if ((yi > y) != (yj > y) && x < (r[j * 2] - r[i * 2]) * (y - yi) / (yj - yi) + r[i * 2]) odd = !odd
                j = i
            }
            return odd
        }

        private fun turned(r: DoubleArray, anticlockwise: Boolean): DoubleArray {
            if (area(r) > 0 == anticlockwise) return r
            val n = r.size / 2
            return DoubleArray(r.size) { r[(n - 1 - it / 2) * 2 + it % 2] }
        }

        /** Each landmass wound one way, and an inland sea (the Caspian) joined to its shore by a cut. */
        private fun withHolesCut(rings: List<DoubleArray>): List<DoubleArray> {
            val owner = IntArray(rings.size) { h ->
                rings.indices.firstOrNull { it != h && inside(rings[h][0], rings[h][1], rings[it]) } ?: -1
            }
            return rings.indices.filter { owner[it] < 0 }.map { i ->
                rings.indices.filter { owner[it] == i }
                    .fold(turned(rings[i], true)) { outer, h -> joined(outer, turned(rings[h], false)) }
            }
        }

        /** [hole] let into [outer] along the shortest line between them, which can cross neither. */
        private fun joined(outer: DoubleArray, hole: DoubleArray): DoubleArray {
            var best = Double.MAX_VALUE
            var o = 0
            var h = 0
            for (i in 0 until outer.size / 2) for (j in 0 until hole.size / 2) {
                val d = hypot(outer[i * 2] - hole[j * 2], outer[i * 2 + 1] - hole[j * 2 + 1])
                if (d < best) { best = d; o = i; h = j }
            }
            val out = ArrayList<Double>(outer.size + hole.size + 4)
            for (i in 0..o) { out += outer[i * 2]; out += outer[i * 2 + 1] }
            val n = hole.size / 2
            for (k in 0..n) { val j = (h + k) % n; out += hole[j * 2]; out += hole[j * 2 + 1] }
            for (i in o until outer.size / 2) { out += outer[i * 2]; out += outer[i * 2 + 1] }
            return out.toDoubleArray()
        }

        /** Cuts ears off an anticlockwise [r] until nothing is left. */
        private inline fun triangulate(r: DoubleArray, emit: (Double, Double, Double, Double, Double, Double) -> Unit) {
            val n = r.size / 2
            val next = IntArray(n) { (it + 1) % n }
            val prev = IntArray(n) { (it + n - 1) % n }
            var left = n
            var at = 0
            var missed = 0
            while (left > 2) {
                val a = prev[at]
                val b = next[at]
                val turn = cross(r, a, at, b)
                // Past a full lap without an ear only slivers are left: take the corner as it is.
                if (turn <= 0.0 && missed <= left || turn > 0.0 && missed <= left && !clear(r, a, at, b, next)) {
                    // A corner on a straight line has no area and can simply go.
                    if (turn == 0.0) {
                        next[a] = b; prev[b] = a; left--; missed = 0; at = b
                    } else {
                        missed++
                        at = b
                    }
                    continue
                }
                if (turn > 0.0) emit(r[a * 2], r[a * 2 + 1], r[at * 2], r[at * 2 + 1], r[b * 2], r[b * 2 + 1])
                next[a] = b
                prev[b] = a
                left--
                missed = 0
                at = next[b]
            }
        }

        private fun cross(r: DoubleArray, a: Int, b: Int, c: Int): Double =
            (r[b * 2] - r[a * 2]) * (r[c * 2 + 1] - r[a * 2 + 1]) - (r[b * 2 + 1] - r[a * 2 + 1]) * (r[c * 2] - r[a * 2])

        /** Whether no other corner of what is left lies in the triangle a, b, c. */
        private fun clear(r: DoubleArray, a: Int, b: Int, c: Int, next: IntArray): Boolean {
            var p = next[c]
            while (p != a) {
                val x = r[p * 2]
                val y = r[p * 2 + 1]
                val corner = same(r, p, a) || same(r, p, b) || same(r, p, c)
                if (!corner && x >= minOf(r[a * 2], r[b * 2], r[c * 2]) && x <= maxOf(r[a * 2], r[b * 2], r[c * 2]) &&
                    y >= minOf(r[a * 2 + 1], r[b * 2 + 1], r[c * 2 + 1]) && y <= maxOf(r[a * 2 + 1], r[b * 2 + 1], r[c * 2 + 1]) &&
                    cross(r, a, b, p) >= 0 && cross(r, b, c, p) >= 0 && cross(r, c, a, p) >= 0
                ) return false
                p = next[p]
            }
            return true
        }

        private fun same(r: DoubleArray, a: Int, b: Int) = r[a * 2] == r[b * 2] && r[a * 2 + 1] == r[b * 2 + 1]

        /**
         * Halves long edges until none is over [STEP]. Whether an edge is cut
         * depends on that edge alone, so two triangles that share it agree and
         * no crack opens between them.
         */
        private fun split(out: Floats, ax: Double, ay: Double, bx: Double, by: Double, cx: Double, cy: Double, deep: Int) {
            val ab = hypot(ax - bx, ay - by) > STEP
            val bc = hypot(bx - cx, by - cy) > STEP
            val ca = hypot(cx - ax, cy - ay) > STEP
            if (deep > 12 || !ab && !bc && !ca) {
                out.at(ax, ay); out.at(bx, by); out.at(cx, cy)
                return
            }
            // Turned until the first edge is cut and, where only one is not, it is the last.
            if (!ab || (ca && !bc)) return split(out, bx, by, cx, cy, ax, ay, deep)
            val px = (ax + bx) / 2; val py = (ay + by) / 2
            if (!bc) {
                split(out, ax, ay, px, py, cx, cy, deep + 1)
                split(out, px, py, bx, by, cx, cy, deep + 1)
                return
            }
            val qx = (bx + cx) / 2; val qy = (by + cy) / 2
            split(out, px, py, bx, by, qx, qy, deep + 1)
            if (!ca) {
                split(out, ax, ay, px, py, qx, qy, deep + 1)
                split(out, ax, ay, qx, qy, cx, cy, deep + 1)
                return
            }
            val sx = (cx + ax) / 2; val sy = (cy + ay) / 2
            split(out, ax, ay, px, py, sx, sy, deep + 1)
            split(out, px, py, qx, qy, sx, sy, deep + 1)
            split(out, sx, sy, qx, qy, cx, cy, deep + 1)
        }

        /** A line in pieces halved as [split] halves an edge, so walls and coast lie on the land's own rim. */
        private fun pieces(ax: Double, ay: Double, bx: Double, by: Double, emit: (Double, Double, Double, Double) -> Unit) {
            val length = hypot(ax - bx, ay - by)
            if (length == 0.0) return
            var n = 1
            while (length / n > STEP) n *= 2
            for (k in 0 until n) {
                val s = k.toDouble() / n
                val t = (k + 1.0) / n
                emit(ax + (bx - ax) * s, ay + (by - ay) * s, ax + (bx - ax) * t, ay + (by - ay) * t)
            }
        }

        private fun glow(data: WorldRadioData, scale: Double): ByteArray {
            val sum = FloatArray(GLOW_W * GLOW_H)
            for (c in data.cities) {
                val x = (c.lon / scale / 360 + 0.5) * GLOW_W
                val y = (0.5 - c.lat / scale / 180) * GLOW_H
                val w = weight(c.stations)
                for (j in -5..5) for (i in -5..5) {
                    val px = floor(x).toInt() + i
                    val py = floor(y).toInt() + j
                    if (py !in 0 until GLOW_H) continue
                    val dx = px + 0.5 - x
                    val dy = py + 0.5 - y
                    sum[py * GLOW_W + Math.floorMod(px, GLOW_W)] += w * exp(-(dx * dx + dy * dy) / 2.6).toFloat()
                }
            }
            return ByteArray(sum.size) { (sum[it].coerceAtMost(1f) * 255).toInt().toByte() }
        }
    }

    /** A growing FloatArray that takes places in degrees. */
    private class Floats(room: Int) {
        private var a = FloatArray(room.coerceAtLeast(16))
        private var n = 0

        fun at(lon: Double, lat: Double) {
            if (n + 4 > a.size) a = a.copyOf(a.size * 2)
            val la = lat * PI / 180
            val lo = lon * PI / 180
            a[n++] = (cos(la) * sin(lo)).toFloat()
            a[n++] = sin(la).toFloat()
            a[n++] = (cos(la) * cos(lo)).toFloat()
        }

        fun at(lon: Double, lat: Double, w: Float) {
            at(lon, lat)
            a[n++] = w
        }

        fun done(): FloatArray = a.copyOf(n)
    }
}
