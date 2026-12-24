package tf.monochrome.android.ui.discover.flat

import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import tf.monochrome.android.ui.theme.reduceMotion
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/** Which step of the map is showing, and what asks it to move. Kept by the screen, so its title can follow. */
@Stable
internal class FlatMapState(family: String? = null) {
    /** The family being looked into; null for the whole ring. */
    var family by mutableStateOf(family)

    val camera = FlatCamera()

    internal sealed interface Goal {
        data object Whole : Goal
        data class Family(val id: String) : Goal
        data class Genre(val id: String) : Goal

        /** A finger is on the map: it goes where the finger takes it. */
        data object Held : Goal
    }

    // The last one is kept: asked for before the map is on screen, it is where the map opens.
    internal val goals = MutableSharedFlow<Goal>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    internal fun go(goal: Goal) { goals.tryEmit(goal) }

    fun openFamily(id: String) { family = id; go(Goal.Family(id)) }

    fun openWhole() { family = null; go(Goal.Whole) }

    companion object {
        val Saver = Saver<FlatMapState, String>(save = { it.family.orEmpty() }, restore = { FlatMapState(it.ifEmpty { null }) })
    }
}

/**
 * All the genres on one flat ring: the web player's map, for a phone.
 *
 * Two thousand genres are too many to read or to hit on a small screen, so the map is
 * taken one step at a time and names only what the step is about:
 *
 * 1. **The whole ring** names its twelve families. A tap means the family.
 * 2. **A family** fills the screen, its genres lit and the biggest named, about
 *    ten at a time; closer in, the smaller ones get their names. A tap means a
 *    genre.
 * 3. **A genre** is named with the ones it is tied to, over the dock the galaxy
 *    has too.
 *
 * Back goes one step up. Nothing here moves by itself, so a map left on screen
 * draws no frames.
 */
@Composable
internal fun FlatGenreMap(
    map: FlatMap,
    state: FlatMapState,
    colors: FlatColors,
    explored: Set<String>,
    hearted: Set<String>,
    hereId: String?,
    selectedId: String?,
    /** The line in the ring's middle: how much of it has been explored. */
    centreText: String,
    description: String,
    topPx: Float,
    restBottomPx: Float,
    /** As the panels stand now; eased, so read where it is drawn. */
    bottomPx: () -> Float,
    /** Whether Back is this map's to answer: nothing open over it, and no genre selected. */
    ownsBack: Boolean,
    glassOver: Boolean,
    hazeState: HazeState,
    labelStyle: TextStyle,
    onSelect: (String?) -> Unit,
    onLongPress: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val instant = reduceMotion()
    val camera = state.camera
    var size by remember { mutableStateOf(IntSize.Zero) }
    val liveTop = rememberUpdatedState(topPx)
    val liveRest = rememberUpdatedState(restBottomPx)
    val liveBottom = rememberUpdatedState(bottomPx)
    fun view(bottom: Float = liveBottom.value()) =
        FlatView(size.width.toFloat(), size.height.toFloat(), liveTop.value, bottom, liveRest.value, density.density)

    val selected = selectedId?.let { map.index[it] } ?: -1
    val liveSelected = rememberUpdatedState(selected)
    val liveOnSelect = rememberUpdatedState(onSelect)
    val liveOnLongPress = rememberUpdatedState(onLongPress)

    // A genre picked anywhere — here, in the search, from the dock, by Surprise —
    // is flown to; put away, the map steps back to its family.
    LaunchedEffect(selectedId) {
        val family = state.family
        when {
            selected >= 0 -> {
                state.family = map.nodes[selected].family
                state.go(FlatMapState.Goal.Genre(map.nodes[selected].id))
            }
            family != null -> state.go(FlatMapState.Goal.Family(family))
            else -> state.go(FlatMapState.Goal.Whole)
        }
    }

    val measured = size != IntSize.Zero
    val opened = remember { BooleanArray(1) }
    val appear = remember { Animatable(if (instant) 1f else 0f) }
    LaunchedEffect(measured) { if (measured) appear.animateTo(1f, tween(APPEAR_MILLIS)) }
    // Keyed on the size too: a turned phone is another map, framed again.
    LaunchedEffect(measured, size, instant) {
        if (!measured) return@LaunchedEffect
        state.goals.collectLatest { goal ->
            val v = view(liveRest.value)
            val to = when (goal) {
                FlatMapState.Goal.Held -> return@collectLatest
                FlatMapState.Goal.Whole -> FlatCamera.WHOLE
                is FlatMapState.Goal.Family ->
                    map.families.firstOrNull { it.id == goal.id }?.let { FlatCamera.family(it, map, v) } ?: FlatCamera.WHOLE
                is FlatMapState.Goal.Genre ->
                    map.index[goal.id]?.let { FlatCamera.genre(it, map, v, camera.zoom) } ?: return@collectLatest
            }
            val from = FlatCamera.Pose(camera.x, camera.y, camera.zoom)
            if (instant || !opened[0]) {
                opened[0] = true
                FlatCamera.between(from, to, 1f, camera)
            } else {
                animate(0f, 1f, animationSpec = tween(GLIDE_MILLIS, easing = FastOutSlowInEasing)) { p, _ ->
                    FlatCamera.between(from, to, p, camera)
                }
            }
        }
    }

    BackHandler(enabled = ownsBack && (state.family != null || !camera.overview)) { state.openWhole() }

    val measurer = rememberTextMeasurer(cacheSize = 0)
    val style = remember(labelStyle) { labelStyle.copy(fontWeight = FontWeight.SemiBold, letterSpacing = labelStyle.letterSpacing * 0f) }
    val names = remember(map, style, density) { HashMap<Int, TextLayoutResult>() }
    val familyNames = remember(map, style, density) { HashMap<Int, TextLayoutResult>() }
    fun nameOf(i: Int) = names.getOrPut(i) { measurer.measure(map.nodes[i].name, style, maxLines = 1, softWrap = false) }
    fun familyNameOf(i: Int) = familyNames.getOrPut(i) { measurer.measure(map.families[i].name, style, maxLines = 1, softWrap = false) }

    val familyColors = remember(map, colors) { map.families.map { colors.families[it.id] ?: colors.ink } }
    val exploredMask = remember(map, explored) { BooleanArray(map.nodes.size) { map.nodes[it].id in explored } }
    val heartedMask = remember(map, hearted) { BooleanArray(map.nodes.size) { map.nodes[it].id in hearted } }
    val here = remember(map, hereId) { hereId?.let { map.index[it] } ?: -1 }
    val art = remember(map) { FlatArt(map) }
    val heart = remember(density) { heartPath(7f * density.density) }

    /** The genre a touch at [at] means, or -1: a name first, then the nearest dot, the lit ones before the rest. */
    fun genreAt(at: Offset): Int {
        art.place(camera, view())
        if (!art.namesFamilies) art.labels.firstOrNull { it.near(at.x, at.y, 6f * density.density) }?.let { return it.index }
        var best = -1
        var bestDistance = TOUCH_DP * density.density
        for (i in map.nodes.indices) {
            val d = hypot(art.px[i] - at.x, art.py[i] - at.y) * if (art.lit[i]) 1f else 1.7f
            if (d < bestDistance) { best = i; bestDistance = d }
        }
        return best
    }

    fun familyAt(at: Offset): Int {
        // Where everything is now, not where the last frame drew it.
        art.place(camera, view())
        if (art.namesFamilies) art.labels.firstOrNull { it.near(at.x, at.y, 8f * density.density) }?.let { return it.index }
        var best = -1
        var bestDistance = FAMILY_TOUCH_DP * density.density
        for (i in map.nodes.indices) {
            val d = hypot(art.px[i] - at.x, art.py[i] - at.y)
            if (d < bestDistance) { best = map.familyOf[i]; bestDistance = d }
        }
        return best
    }

    Canvas(
        modifier = modifier
            .hazeSource(hazeState)
            .graphicsLayer {
                alpha = appear.value
                compositingStrategy = if (glassOver) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .fillMaxSize()
            .onSizeChanged { size = it }
            .semantics {
                contentDescription = description
                // A canvas has nothing to swipe through: the families as actions, and the search for any genre.
                customActions = map.families.map { f -> CustomAccessibilityAction(f.name) { state.openFamily(f.id); true } }
            }
            .pointerInput(map) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    state.go(FlatMapState.Goal.Held)
                    var travelled = 0f
                    var spread = 0f
                    var moving = false
                    do {
                        val event = awaitPointerEvent()
                        val pan = event.calculatePan()
                        val zoom = event.calculateZoom()
                        travelled += pan.getDistance()
                        spread += abs(1f - zoom) * event.calculateCentroidSize(useCurrent = false)
                        if (travelled > viewConfiguration.touchSlop || spread > viewConfiguration.touchSlop) moving = true
                        if (moving && event.changes.any { it.pressed }) {
                            val to = event.calculateCentroid()
                            if (to != Offset.Unspecified) {
                                val from = to - pan
                                camera.move(zoom, from.x, from.y, to.x, to.y, view(), map)
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    // Pinched back out: the whole ring again, squarely.
                    if (moving && camera.overview) state.openWhole()
                }
            }
            .pointerInput(map) {
                detectTapGestures(
                    onLongPress = { at ->
                        if (!camera.overview) genreAt(at).takeIf { it >= 0 }?.let { liveOnLongPress.value(map.nodes[it].id) }
                    },
                ) { at ->
                    if (camera.overview) {
                        val family = familyAt(at)
                        if (family >= 0) {
                            if (liveSelected.value >= 0) liveOnSelect.value(null)
                            state.openFamily(map.families[family].id)
                        }
                    } else {
                        val genre = genreAt(at)
                        when {
                            genre < 0 -> if (liveSelected.value >= 0) liveOnSelect.value(null)
                            // The same one again is a way back to it after looking around.
                            genre == liveSelected.value -> state.go(FlatMapState.Goal.Genre(map.nodes[genre].id))
                            else -> liveOnSelect.value(map.nodes[genre].id)
                        }
                    }
                }
            },
    ) {
        val v = view()
        val dp = density.density
        val far = camera.overview
        val family = state.family?.takeIf { !far }?.let { id -> map.families.indexOfFirst { it.id == id } } ?: -1
        art.place(camera, v)
        art.light(selected, family)

        drawRect(
            Brush.radialGradient(
                0f to colors.middle, 1f to colors.ground,
                center = Offset(v.centreX, v.centreY), radius = maxOf(v.width, v.height) * 0.62f,
            ),
        )
        // The rings, and how much of the map has been explored, are the whole map's: they fade as it is entered.
        val ring = (1f - (camera.zoom - 1f) / 0.6f).coerceIn(0f, 1f)
        if (ring > 0f) drawMiddle(v, camera, colors.ring, ring, dp) {
            measurer.measure(
                centreText, style.copy(color = colors.ink.copy(alpha = 0.8f * ring), textAlign = TextAlign.Center),
                constraints = Constraints(maxWidth = (v.scale * 560f).toInt().coerceAtLeast(1)),
            )
        }

        art.drawEdges(this, colors.tie, dp)
        if (selected >= 0) {
            val line = familyColors[map.familyOf[selected]].copy(alpha = 0.75f)
            for (j in map.links[selected]) {
                drawLine(line, Offset(art.px[selected], art.py[selected]), Offset(art.px[j], art.py[j]), 1.2f * dp)
            }
        }

        val grow = (min(v.width, v.height) / dp / 600f * sqrt(camera.zoom)).coerceIn(0.64f, 1.9f) * dp
        val any = selected >= 0 || family >= 0
        // The smallest first, so a well-known genre is never under an obscure one.
        for (i in map.nodes.indices.reversed()) {
            if (!art.visible[i]) continue
            val color = familyColors[map.familyOf[i]]
            val at = Offset(art.px[i], art.py[i])
            val lit = art.lit[i]
            val r = map.radius[i] * grow * if (any && lit) 1.25f else 1f
            drawCircle(color.copy(alpha = if (lit) 1f else if (any) 0.26f else 0.85f), r, at)
            if (exploredMask[i] && (lit || !any)) drawCircle(color, r + 2.4f * dp, at, style = Stroke(1.2f * dp))
            if (i == here && !any) drawCircle(colors.ink, r + 5f * dp, at, style = Stroke(1.4f * dp))
            if (i == selected) drawCircle(colors.ink, r + 4.5f * dp, at, style = Stroke(1.8f * dp))
            if (heartedMask[i] && !far) translate(at.x + r + 1.5f * dp, at.y - r - 7f * dp) { drawPath(heart, colors.heart) }
        }

        // Names last, over everything, and only this step's.
        val labels = FlatLabels(v)
        if (far) {
            // The widest names first: they have the fewest places to go, and a short one goes nearly anywhere.
            for (f in map.families.indices.sortedByDescending { familyNameOf(it).size.width }) {
                val text = familyNameOf(f)
                val w = text.size.width + 18f * dp
                val h = text.size.height + 10f * dp
                if (labels.family(f, camera.screenX(map.families[f].x, v), camera.screenY(map.families[f].y, v), w, h)) {
                    drawName(labels.placed.last(), text, familyColors[f], colors.name, dp)
                }
            }
        } else {
            fun name(i: Int) {
                if (!art.visible[i]) return
                val text = nameOf(i)
                if (labels.genre(i, art.px[i], art.py[i], text.size.width + 14f * dp, text.size.height + 8f * dp)) {
                    val color = familyColors[map.familyOf[i]]
                    if (i == selected) drawName(labels.placed.last(), text, colors.on(color), color, dp)
                    else drawName(labels.placed.last(), text, color, colors.name, dp)
                }
            }
            if (selected >= 0) {
                name(selected)
                for (j in map.links[selected]) name(j)
            } else {
                val limit = labels.limit()
                for (i in map.nodes.indices) {
                    if (labels.placed.size >= limit) break
                    if (family < 0 || art.lit[i]) name(i)
                }
            }
        }
        art.labels = labels.placed
        art.namesFamilies = far
    }
}

/** What a frame works out once and the touches read back: where each genre is on screen, and which are lit. */
private class FlatArt(private val map: FlatMap) {
    val px = FloatArray(map.nodes.size)
    val py = FloatArray(map.nodes.size)
    val visible = BooleanArray(map.nodes.size)
    val lit = BooleanArray(map.nodes.size)
    var labels: List<FlatLabel> = emptyList()

    /** Whether [labels] are the families', and their indexes too. */
    var namesFamilies = true
    private val lines = FloatArray(map.edges.size * 2)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun place(camera: FlatCamera, view: FlatView) {
        val edge = 12f * view.density
        for (i in px.indices) {
            px[i] = camera.screenX(map.x[i], view)
            py[i] = camera.screenY(map.y[i], view)
            visible[i] = px[i] in -edge..view.width + edge && py[i] in -edge..view.height + edge
        }
    }

    fun light(selected: Int, family: Int) {
        lit.fill(false)
        if (selected >= 0) {
            lit[selected] = true
            for (j in map.links[selected]) lit[j] = true
        } else if (family >= 0) {
            for (j in map.families[family].members) lit[j] = true
        }
    }

    /** Every tie in one call: they are a texture under the dots, not things to look at. */
    fun drawEdges(scope: DrawScope, color: Color, dp: Float) {
        var n = 0
        for (e in map.edges.indices step 2) {
            val a = map.edges[e]
            val b = map.edges[e + 1]
            if (!visible[a] && !visible[b]) continue
            lines[n++] = px[a]; lines[n++] = py[a]; lines[n++] = px[b]; lines[n++] = py[b]
        }
        paint.color = color.toArgb()
        paint.strokeWidth = 0.8f * dp
        scope.drawIntoCanvas { it.nativeCanvas.drawLines(lines, 0, n, paint) }
    }
}

private fun DrawScope.drawMiddle(v: FlatView, camera: FlatCamera, ring: Color, alpha: Float, dp: Float, text: () -> TextLayoutResult) {
    val x = camera.screenX(0f, v)
    val y = camera.screenY(0f, v)
    for (radius in RINGS) {
        drawCircle(ring.copy(alpha = ring.alpha * alpha), 2670f * radius * v.scale * camera.zoom, Offset(x, y), style = Stroke(dp))
    }
    val layout = text()
    drawText(layout, topLeft = Offset(x - layout.size.width / 2f, y - layout.size.height / 2f))
}

private fun DrawScope.drawName(at: FlatLabel, text: TextLayoutResult, words: Color, pill: Color, dp: Float) {
    val round = CornerRadius(8f * dp)
    drawRoundRect(pill, Offset(at.left, at.top), Size(at.width, at.height), round)
    drawText(
        text,
        color = words,
        topLeft = Offset(at.left + (at.width - text.size.width) / 2f, at.top + (at.height - text.size.height) / 2f),
    )
}

/** A heart [s] px across, beside a genre that has been kept. */
private fun heartPath(s: Float) = Path().apply {
    moveTo(s / 2f, s)
    cubicTo(-s * 0.35f, s * 0.5f, s * 0.05f, -s * 0.15f, s / 2f, s * 0.25f)
    cubicTo(s * 0.95f, -s * 0.15f, s * 1.35f, s * 0.5f, s / 2f, s)
    close()
}

private val RINGS = floatArrayOf(0.16f, 0.25f, 0.34f, 0.43f)

private const val GLIDE_MILLIS = 480
private const val APPEAR_MILLIS = 220

/** How far from a dot a touch still means it, and from a family's nearest dot on the whole ring, dp. */
private const val TOUCH_DP = 26f
private const val FAMILY_TOUCH_DP = 44f
