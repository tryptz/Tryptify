package tf.monochrome.android.ui.discover.flat

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import tf.monochrome.android.domain.model.GenreGraph
import tf.monochrome.android.domain.model.GenreNode
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * The flat genre map's genres: the web player's 2D map (`js/wp-genre-map.js` in
 * the website's repository), from the same baked positions the galaxy uses, so
 * a genre lies in the same place on all three.
 *
 * Nodes are in order of reach, most listened first: that is the order names are
 * given room in, and the order dots are drawn over each other.
 */
internal class FlatMap(graph: GenreGraph) {
    val nodes: List<GenreNode> = graph.allGenres.sortedByDescending { it.reach ?: 0 }
    val index: Map<String, Int> = nodes.withIndex().associate { (i, n) -> n.id to i }
    val x = FloatArray(nodes.size) { nodes[it].x }
    val y = FloatArray(nodes.size) { nodes[it].y }

    /** Each dot's radius in dp, before the zoom's share. */
    val radius = FloatArray(nodes.size) { 1.2f + ln(1f + (nodes[it].reach ?: 0)) * 0.18f }

    /** What each genre is tied to: its parents, and the genres it sounds like. */
    val links: List<IntArray> = nodes.map { n ->
        (n.parents + n.nearEdges().map { it.first }).mapNotNull { index[it] }.distinct().toIntArray()
    }

    /**
     * The ties short enough to draw for every genre at once, as index pairs.
     * Not the ones to a genre so many come from that they are a white web and
     * say nothing: what belongs to Global is in its cluster already.
     */
    val edges: IntArray = buildList {
        val children = IntArray(nodes.size)
        for (n in nodes) for (p in n.parents) index[p]?.let { children[it]++ }
        for (i in nodes.indices) for (j in links[i]) {
            if (children[j] <= MAX_SPOKES && hypot(x[i] - x[j], y[i] - y[j]) < MAX_EDGE) { add(i); add(j) }
        }
    }.toIntArray()

    /** One of the twelve families: the first thing the map offers to tap. */
    class Family(val id: String, val name: String, val members: IntArray, val x: Float, val y: Float)

    val families: List<Family> = nodes.indices.groupBy { nodes[it].family }.map { (id, members) ->
        Family(
            id = id,
            name = graph.family(id)?.name ?: id,
            members = members.toIntArray(),
            x = members.map { x[it] }.average().toFloat(),
            y = members.map { y[it] }.average().toFloat(),
        )
    }
    val familyOf: IntArray = IntArray(nodes.size) { i -> families.indexOfFirst { it.id == nodes[i].family } }

    companion object {
        private const val MAX_EDGE = 285f
        private const val MAX_SPOKES = 50

        /** The middle of the drawn genres, a little off the ring's own. */
        const val CENTRE_X = 45f
        const val CENTRE_Y = -29f

        /** How much room the ring takes, in the map's units. */
        const val WIDTH = 2440f
        const val HEIGHT = 2370f
    }
}

/** The screen the map is drawn on: its size, and what the bars at its top and bottom leave free, px. */
internal class FlatView(
    val width: Float,
    val height: Float,
    val top: Float,
    /** Under the map as it is now, panels included: where the middle is measured from. */
    val bottom: Float,
    /** Under the map with no panel open: what the ring is sized for, so a panel never resizes the map. */
    val restBottom: Float = bottom,
    val density: Float = 1f,
) {
    val centreX: Float get() = width / 2f
    val centreY: Float get() = top + max(height - top - bottom, MIN_ROOM * density) / 2f

    /** Px per map unit at zoom 1. One for both axes: the map is a ring, and stays one on any screen. */
    val scale: Float
        get() = min(
            (width - 2 * MARGIN * density) / FlatMap.WIDTH,
            (max(height - top - restBottom, MIN_ROOM * density) - 2 * MARGIN * density) / FlatMap.HEIGHT,
        ).coerceAtLeast(0.01f)

    private companion object {
        const val MARGIN = 14f
        const val MIN_ROOM = 160f
    }
}

/** Where the flat map is looked at from: the point in the middle of the free part of the screen, and how close. */
@Stable
internal class FlatCamera {
    var x by mutableFloatStateOf(FlatMap.CENTRE_X)
    var y by mutableFloatStateOf(FlatMap.CENTRE_Y)
    var zoom by mutableFloatStateOf(1f)

    /** The whole ring, near enough: families are what a tap means here, and the only names. */
    val overview: Boolean get() = zoom < OVERVIEW_ZOOM

    fun screenX(at: Float, view: FlatView): Float = (at - x) * view.scale * zoom + view.centreX
    fun screenY(at: Float, view: FlatView): Float = (at - y) * view.scale * zoom + view.centreY

    /**
     * A drag or a pinch: what was under ([fromX], [fromY]) is now under
     * ([toX], [toY]), [factor] times closer. Never so far off that no genre is
     * in view: the space between the families is mostly empty.
     */
    fun move(factor: Float, fromX: Float, fromY: Float, toX: Float, toY: Float, view: FlatView, map: FlatMap) {
        val s = view.scale
        val next = (zoom * factor).coerceIn(1f, MAX_ZOOM)
        x = (x + ((fromX - view.centreX) / zoom - (toX - view.centreX) / next) / s).coerceIn(-1300f, 1300f)
        y = (y + ((fromY - view.centreY) / zoom - (toY - view.centreY) / next) / s).coerceIn(-1250f, 1250f)
        zoom = next
        if (zoom <= 1f) {
            x = FlatMap.CENTRE_X
            y = FlatMap.CENTRE_Y
            return
        }
        val dx = view.width * 0.39f / (s * zoom)
        val dy = max(view.height - view.top - view.bottom, 1f) * 0.36f / (s * zoom)
        var nearest = -1
        var distance = Float.MAX_VALUE
        for (i in map.nodes.indices) {
            val d = max(abs(map.x[i] - x) / dx, abs(map.y[i] - y) / dy)
            if (d < distance) { nearest = i; distance = d }
            if (distance <= 1f) return
        }
        if (nearest < 0) return
        x = x.coerceIn(map.x[nearest] - dx, map.x[nearest] + dx)
        y = y.coerceIn(map.y[nearest] - dy, map.y[nearest] + dy)
    }

    /** Where a glide ends. */
    class Pose(val x: Float, val y: Float, val zoom: Float)

    companion object {
        const val MAX_ZOOM = 40f
        const val OVERVIEW_ZOOM = 1.35f
        private const val MIN_GENRE_ZOOM = 4f
        private const val MAX_GENRE_ZOOM = 11f
        private const val MAX_FAMILY_ZOOM = 6f

        val WHOLE = Pose(FlatMap.CENTRE_X, FlatMap.CENTRE_Y, 1f)

        /** All of a family in view, as large as it fits. */
        fun family(f: FlatMap.Family, map: FlatMap, view: FlatView): Pose {
            val left = f.members.minOf { map.x[it] }
            val right = f.members.maxOf { map.x[it] }
            val top = f.members.minOf { map.y[it] }
            val bottom = f.members.maxOf { map.y[it] }
            val room = max(view.height - view.top - view.restBottom, 1f)
            val zoom = min(
                view.width * 0.82f / ((right - left + 60f) * view.scale),
                room * 0.8f / ((bottom - top + 60f) * view.scale),
            ).coerceIn(OVERVIEW_ZOOM + 0.15f, MAX_FAMILY_ZOOM)
            return Pose((left + right) / 2f, (top + bottom) / 2f, zoom)
        }

        /**
         * One genre in the middle, with the genres it is tied to spread out
         * round it, and no further out than it is already being looked at.
         */
        fun genre(i: Int, map: FlatMap, view: FlatView, zoom: Float): Pose {
            val across = (map.links[i].maxOfOrNull { abs(map.x[it] - map.x[i]) } ?: 0f) + 20f
            val down = (map.links[i].maxOfOrNull { abs(map.y[it] - map.y[i]) } ?: 0f) + 20f
            val fit = min(view.width * 0.36f / (across * view.scale), (view.centreY - view.top) * 0.7f / (down * view.scale))
            return Pose(map.x[i], map.y[i], max(fit.coerceIn(MIN_GENRE_ZOOM, MAX_GENRE_ZOOM), min(zoom, MAX_GENRE_ZOOM)))
        }

        /**
         * [p] of the way from [a] to [b], written to this camera. The zoom is
         * even in steps of closeness, and the point follows it, so the place
         * being flown to moves straight to the middle instead of swinging past.
         */
        fun between(a: Pose, b: Pose, p: Float, camera: FlatCamera) {
            val zoom = a.zoom * Math.pow((b.zoom / a.zoom).toDouble(), p.toDouble()).toFloat()
            val along = 1f / a.zoom - 1f / b.zoom
            val t = if (abs(along) < 0.02f) p else (1f / a.zoom - 1f / zoom) / along
            camera.x = a.x + (b.x - a.x) * t
            camera.y = a.y + (b.y - a.y) * t
            camera.zoom = zoom
        }
    }
}

/** A name on the map, where it is drawn. */
internal class FlatLabel(val index: Int, val left: Float, val top: Float, val width: Float, val height: Float) {
    fun near(x: Float, y: Float, slack: Float): Boolean =
        x >= left - slack && x <= left + width + slack && y >= top - slack && y <= top + height + slack

    fun hits(l: Float, t: Float, w: Float, h: Float, gap: Float): Boolean =
        l < left + width + gap && l + w > left - gap && t < top + height + gap && t + h > top - gap
}

/**
 * Finds each name a place that covers no other name, first come first served,
 * and leaves out the ones there is no room for.
 */
internal class FlatLabels(private val view: FlatView) {
    val placed = ArrayList<FlatLabel>()
    private val gap = 4f * view.density
    private val edge = 8f * view.density

    private fun put(index: Int, x: Float, top: Float, width: Float, height: Float): Boolean {
        val left = (x - width / 2f).coerceIn(edge, max(edge, view.width - width - edge))
        if (top < view.top + gap || top + height > view.height - view.bottom - gap) return false
        if (placed.any { it.hits(left, top, width, height, gap) }) return false
        placed += FlatLabel(index, left, top, width, height)
        return true
    }

    /** A genre's name: over its dot, or under it, or beside it. */
    fun genre(index: Int, x: Float, y: Float, width: Float, height: Float): Boolean {
        val off = 9f * view.density
        val aside = off + width / 2f
        return put(index, x, y - off - height, width, height) || put(index, x, y + off, width, height) ||
            put(index, x - aside, y - height / 2f, width, height) || put(index, x + aside, y - height / 2f, width, height)
    }

    /** A family's name: on its genres, or as near to them as is free. Families are the way in, so they try harder. */
    fun family(index: Int, x: Float, y: Float, width: Float, height: Float): Boolean {
        val step = height * 0.5f
        for (k in 0..12) {
            if (put(index, x, y - height / 2f - k * step, width, height)) return true
            if (k > 0 && put(index, x, y - height / 2f + k * step, width, height)) return true
        }
        return false
    }

    /** How many genre names a map this size has room for before it is a wall of words: about ten on a phone. */
    fun limit(): Int {
        val room = view.width * max(view.height - view.top - view.bottom, 0f) / (view.density * view.density)
        return (room / 21_000f).toInt().coerceIn(6, 26)
    }
}
