package tf.monochrome.android.ui.discover

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.WorldRadioData

/** The glass globe's shapes, cut from the real map. */
class GlobeMeshTest {

    private val data = Json { ignoreUnknownKeys = true }
        .decodeFromString<WorldRadioData>(File("src/main/assets/world_radio.json").readText())
    private val mesh = GlobeMesh.build(data)

    private fun degrees(a: FloatArray, i: Int): Pair<Double, Double> =
        Math.toDegrees(kotlin.math.atan2(a[i].toDouble(), a[i + 2].toDouble())) to
            Math.toDegrees(kotlin.math.asin(a[i + 1].toDouble().coerceIn(-1.0, 1.0)))

    /** Even-odd over every ring, as the flat globe fills them. */
    private fun isLand(lon: Double, lat: Double): Boolean {
        var odd = false
        for (r in data.land) {
            var j = r.size / 2 - 1
            for (i in 0 until r.size / 2) {
                val yi = r[i * 2 + 1] / 100.0
                val yj = r[j * 2 + 1] / 100.0
                if ((yi > lat) != (yj > lat) && lon < (r[j * 2] - r[i * 2]) / 100.0 * (lat - yi) / (yj - yi) + r[i * 2] / 100.0) odd = !odd
                j = i
            }
        }
        return odd
    }

    /** Whether the ray from the centre through [p] meets a triangle. */
    private fun covered(p: FloatArray): Int {
        val m = mesh.land
        var hits = 0
        for (t in 0 until m.size / 9) {
            val o = t * 9
            if (m[o] * p[0] + m[o + 1] * p[1] + m[o + 2] * p[2] < 0.9) continue
            fun side(a: Int, b: Int): Double {
                val ax = m[o + a].toDouble(); val ay = m[o + a + 1].toDouble(); val az = m[o + a + 2].toDouble()
                val bx = m[o + b].toDouble(); val by = m[o + b + 1].toDouble(); val bz = m[o + b + 2].toDouble()
                return (ay * bz - az * by) * p[0] + (az * bx - ax * bz) * p[1] + (ax * by - ay * bx) * p[2]
            }
            val a = side(0, 3); val b = side(3, 6); val c = side(6, 0)
            if (a > 0 && b > 0 && c > 0 || a < 0 && b < 0 && c < 0) hits++
        }
        return hits
    }

    @Test
    fun `the triangles cover the land once, and the sea not at all`() {
        var wrong = 0
        var asked = 0
        val n = 6000
        for (i in 0 until n) {
            val y = 1 - 2 * (i + 0.5) / n
            val r = sqrt(1 - y * y)
            val a = i * 2.399963
            val p = floatArrayOf((r * kotlin.math.sin(a)).toFloat(), y.toFloat(), (r * kotlin.math.cos(a)).toFloat())
            val (lon, lat) = degrees(p, 0)
            asked++
            if (covered(p) != (if (isLand(lon, lat)) 1 else 0)) wrong++
        }
        // A point within a hair of a coast may fall either side: a straight line
        // on the map is not quite one on the sphere.
        assertTrue("$wrong of $asked points are wrong", wrong <= asked / 200)
    }

    @Test
    fun `the Caspian is sea and its shores are land`() {
        fun at(lon: Double, lat: Double) = GlobeLandClip.project((lat * 100).toInt(), (lon * 100).toInt(), 100, 0f, 0f)
            .let { covered(floatArrayOf(it.x, it.y, it.z)) }
        assertEquals(0, at(51.0, 41.5))
        assertEquals(1, at(45.0, 42.0))
        assertEquals(1, at(58.0, 41.0))
    }

    @Test
    fun `every corner is on the sphere, and no triangle is big enough to sink into the ball`() {
        val m = mesh.land
        assertEquals(0, m.size % 9)
        for (i in 0 until m.size / 3) {
            val r = sqrt(m[i * 3] * m[i * 3] + m[i * 3 + 1] * m[i * 3 + 1] + m[i * 3 + 2] * m[i * 3 + 2])
            assertEquals(1f, r, 1e-4f)
        }
        for (t in 0 until m.size / 9) {
            var d = 0f
            for (k in 0..2) { val c = (m[t * 9 + k] + m[t * 9 + 3 + k] + m[t * 9 + 6 + k]) / 3; d += c * c }
            assertTrue(sqrt(d) > 0.997f)
        }
        assertTrue("${m.size / 9} triangles", m.size / 9 in 5_000..90_000)
    }

    @Test
    fun `the coast has no line down the date line or round the pole`() {
        for (i in 0 until mesh.coast.size / 6) {
            val (alon, alat) = degrees(mesh.coast, i * 6)
            val (blon, blat) = degrees(mesh.coast, i * 6 + 3)
            assertTrue(!(abs(alon) > 179.9 && abs(blon) > 179.9 && abs(alat - blat) > 0.2))
            assertTrue(!(alat < -89.4 && blat < -89.4))
        }
    }

    @Test
    fun `the matrix the GPU turns by is the camera's own turn`() {
        for (yaw in listOf(-2.7f, 0f, 1.1f)) for (pitch in listOf(-1.4f, 0.35f, 1.2f)) {
            val m = GlobeLandClip.Turn(yaw, pitch).matrix()
            for (c in data.cities.indices step 97) {
                val v = GlobeLandClip.project(data.cities[c].lat, data.cities[c].lon, 100, yaw, pitch)
                val x = mesh.cities[c * 4]; val y = mesh.cities[c * 4 + 1]; val z = mesh.cities[c * 4 + 2]
                assertEquals(v.x, m[0] * x + m[3] * y + m[6] * z, 1e-5f)
                assertEquals(v.y, m[1] * x + m[4] * y + m[7] * z, 1e-5f)
                assertEquals(v.z, m[2] * x + m[5] * y + m[8] * z, 1e-5f)
            }
        }
    }

    /** For tools/globe_shader/check.js: the mesh as the app would hand it to the GPU. */
    @Test
    fun `written out when asked for`() {
        val dir = System.getenv("GLOBE_MESH_OUT") ?: return
        File(dir).mkdirs()
        for ((name, a) in listOf("land" to mesh.land, "walls" to mesh.walls, "coast" to mesh.coast, "borders" to mesh.borders, "cities" to mesh.cities)) {
            val b = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            a.forEach(b::putFloat)
            File(dir, "$name.bin").writeBytes(b.array())
        }
        File(dir, "glow.bin").writeBytes(mesh.glow)
    }
}
