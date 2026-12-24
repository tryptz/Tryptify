package tf.monochrome.android.ui.discover.flat

import androidx.compose.ui.graphics.Color
import java.io.File
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreGraphData
import tf.monochrome.android.ui.theme.MATERIAL_YOU_KEY
import tf.monochrome.android.ui.theme.contrastRatio
import tf.monochrome.android.ui.theme.getColorScheme
import tf.monochrome.android.ui.theme.relativeLuminance
import tf.monochrome.android.ui.theme.themeDisplayNames

/** The flat genre map on small screens: its shape, its three steps, and that its names never pile up. */
class FlatMapTest {
    private val map by lazy {
        val json = Json { ignoreUnknownKeys = true }
        FlatMap(GenreGraph(json.decodeFromString(GenreGraphData.serializer(), File("src/main/assets/genre_graph.json").readText()), emptyMap()))
    }

    /** A phone of [w] by [h] dp with the title bar over the map and the player and tabs under it. */
    private fun phone(w: Int, h: Int, density: Float = 2.75f, bottom: Float = 150f) =
        FlatView(w * density, h * density, 120f * density, bottom * density, 150f * density, density)

    private val phones = listOf(phone(320, 640), phone(360, 740), phone(393, 852), phone(412, 915), phone(600, 960), phone(840, 1280))

    private fun textWidth(name: String, view: FlatView, font: Float) = name.length * 7f * font * view.density

    @Test fun theRingIsNeverStretched() {
        val camera = FlatCamera()
        for (view in phones + phone(852, 393)) {
            val across = camera.screenX(1000f, view) - camera.screenX(0f, view)
            val down = camera.screenY(1000f, view) - camera.screenY(0f, view)
            assertEquals(across, down, 0.01f)
        }
    }

    @Test fun theWholeRingFitsBetweenTheBars() {
        val camera = FlatCamera()
        for (view in phones) for (i in map.nodes.indices) {
            assertTrue(camera.screenX(map.x[i], view) in 0f..view.width)
            assertTrue(camera.screenY(map.y[i], view) in view.top..view.height - view.bottom)
        }
    }

    @Test fun allTwelveFamiliesAreNamedOnEveryPhoneAndTextSize() {
        val camera = FlatCamera()
        assertEquals(12, map.families.size)
        for (view in phones) for (font in listOf(1f, 1.3f)) {
            val labels = FlatLabels(view)
            for (f in map.families.sortedByDescending { textWidth(it.name, view, font) }) {
                assertTrue(
                    "${f.name} has no room at ${view.width / view.density} dp, text $font",
                    labels.family(
                        map.families.indexOf(f), camera.screenX(f.x, view), camera.screenY(f.y, view),
                        textWidth(f.name, view, font) + 18f * view.density, (16f * font + 10f) * view.density,
                    ),
                )
            }
            apart(labels.placed, view)
        }
    }

    @Test fun aFamilyFillsTheScreenAndNamesAHandful() {
        for (view in phones) for (family in map.families) {
            val pose = FlatCamera.family(family, map, view)
            val camera = FlatCamera().apply { x = pose.x; y = pose.y; zoom = pose.zoom }
            assertFalse(camera.overview)
            for (i in family.members) {
                assertTrue(family.name, camera.screenX(map.x[i], view) in 0f..view.width)
                assertTrue(family.name, camera.screenY(map.y[i], view) in view.top..view.height - view.bottom)
            }
            val labels = FlatLabels(view)
            for (i in family.members) {
                if (labels.placed.size >= labels.limit()) break
                labels.genre(
                    i, camera.screenX(map.x[i], view), camera.screenY(map.y[i], view),
                    textWidth(map.nodes[i].name, view, 1f) + 14f * view.density, 24f * view.density,
                )
            }
            assertTrue("${family.name}: ${labels.placed.size}", labels.placed.size >= 3)
            // About ten on a phone: more is a wall of words.
            if (view.width / view.density < 420) assertTrue(labels.placed.size <= 12)
            apart(labels.placed, view)
        }
    }

    @Test fun aGenreSitsInTheMiddleOfWhatItsDockLeaves() {
        val view = phone(360, 740, bottom = 290f)
        val i = map.index.getValue("hardstyle")
        val pose = FlatCamera.genre(i, map, view, 1f)
        val camera = FlatCamera().apply { x = pose.x; y = pose.y; zoom = pose.zoom }
        assertEquals(view.width / 2f, camera.screenX(map.x[i], view), 0.5f)
        assertEquals(view.top + (view.height - view.top - view.bottom) / 2f, camera.screenY(map.y[i], view), 0.5f)
        // The dock opening moves the map up. It does not resize it.
        assertEquals(phone(360, 740).scale, view.scale, 0.0001f)
        // Looked at from close by, it is not backed away from.
        assertEquals(11f, FlatCamera.genre(i, map, view, 20f).zoom, 0f)
        assertTrue(FlatCamera.genre(i, map, view, 9f).zoom >= 9f)
    }

    @Test fun aPinchKeepsWhatIsUnderTheFingers() {
        val view = phone(393, 852)
        val i = map.index.getValue("techno")
        val pose = FlatCamera.genre(i, map, view, 1f)
        val camera = FlatCamera().apply { x = pose.x; y = pose.y; zoom = pose.zoom }
        val x = camera.screenX(map.x[i], view)
        val y = camera.screenY(map.y[i], view)
        camera.move(1.4f, x, y, x + 40f, y - 25f, view, map)
        assertEquals(x + 40f, camera.screenX(map.x[i], view), 1f)
        assertEquals(y - 25f, camera.screenY(map.y[i], view), 1f)
    }

    @Test fun noDragLeavesAnEmptyMap() {
        val view = phone(360, 740)
        val camera = FlatCamera()
        camera.move(12f, view.centreX, view.centreY, view.centreX, view.centreY, view, map)
        repeat(60) { step ->
            camera.move(1f, 0f, 0f, if (step % 3 == 0) -900f else 700f, if (step % 2 == 0) 800f else -650f, view, map)
            assertTrue(map.nodes.indices.any {
                camera.screenX(map.x[it], view) in 0f..view.width && camera.screenY(map.y[it], view) in view.top..view.height - view.bottom
            })
        }
        camera.move(0.001f, 0f, 0f, 0f, 0f, view, map)
        assertEquals(1f, camera.zoom, 0f)
        assertEquals(FlatMap.CENTRE_X, camera.x, 0f)
    }

    @Test fun aGlideEndsWhereItIsGoing() {
        val camera = FlatCamera()
        val to = FlatCamera.Pose(400f, -300f, 5f)
        FlatCamera.between(FlatCamera.WHOLE, to, 1f, camera)
        assertEquals(5f, camera.zoom, 0.001f)
        assertEquals(400f, camera.x, 0.01f)
        assertEquals(-300f, camera.y, 0.01f)
        FlatCamera.between(to, FlatCamera.Pose(-700f, 200f, 5f), 0.5f, camera)
        assertEquals(-150f, camera.x, 0.01f)
    }

    @Test fun everyNameReadsInEveryThemeAndCover() {
        assertEquals(map.families.map { it.id }.toSet(), FLAT_FAMILY_HUES.keys)
        val accents = (0 until 360 step 30).map { Color.hsl(it.toFloat(), 0.8f, 0.5f) } + listOf(Color.Black, Color.White, Color(0xFF14143C))
        val themes = themeDisplayNames.keys.filter { it != "system" && it != MATERIAL_YOU_KEY }.map { getColorScheme(it) }
        for (scheme in themes) for (accent in accents + scheme.primary) {
            val c = FlatColors.of(scheme.background, accent, scheme.onBackground)
            assertTrue(contrastRatio(c.ink, c.ground) >= 4.5 && contrastRatio(c.ink, c.middle) >= 4.5)
            for ((family, color) in c.families) {
                for (under in listOf(c.name, c.middle, c.ground)) assertTrue(family, contrastRatio(color, under) >= 4.49)
                assertTrue(family, contrastRatio(c.on(color), color) >= 4.49)
            }
            // The cover moves the colours. It must not make two families one.
            assertEquals(12, c.families.values.toSet().size)
        }
    }

    @Test fun theMapFollowsTheThemeAndTheCover() {
        val dark = FlatColors.of(Color.Black, Color(0xFFFF9800), Color.White)
        val blue = FlatColors.of(Color.Black, Color(0xFF2B59FF), Color.White)
        assertTrue(dark.middle != blue.middle && dark.families != blue.families)
        assertTrue(relativeLuminance(FlatColors.of(Color.White, Color(0xFF2B59FF), Color.Black).ground) > 0.9)
    }

    private fun apart(labels: List<FlatLabel>, view: FlatView) {
        for (a in labels) {
            assertTrue(a.left >= 0f && a.top >= view.top && a.top + a.height <= view.height - view.bottom)
            for (b in labels) if (a !== b) assertFalse(a.hits(b.left, b.top, b.width, b.height, 0f))
        }
    }
}
