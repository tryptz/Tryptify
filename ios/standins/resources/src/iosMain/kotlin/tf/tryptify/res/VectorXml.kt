package tf.tryptify.res

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** An element of a drawable's XML. Names keep their prefix, which in these files is always `android:`. */
internal class XmlElement(val name: String, val attributes: Map<String, String>) {
    val children = ArrayList<XmlElement>()

    operator fun get(attribute: String): String? = attributes["android:$attribute"]
}

/**
 * Reads a drawable's XML: elements and attributes, which is all it holds. The
 * files are the app's own, checked by generate.py --check, so this is a
 * reader of good XML and not a judge of bad.
 */
internal fun parseXml(text: String): XmlElement {
    val open = ArrayList<XmlElement>()
    var root: XmlElement? = null
    var i = 0
    fun until(end: String): Int = text.indexOf(end, i).also { require(it >= 0) { "XML cut short" } }
    while (true) {
        i = text.indexOf('<', i)
        if (i < 0) break
        when {
            text.startsWith("<!--", i) -> i = until("-->") + 3
            text.startsWith("<?", i) || text.startsWith("<!", i) -> i = until(">") + 1
            text.startsWith("</", i) -> {
                open.removeAt(open.lastIndex)
                i = until(">") + 1
            }
            else -> {
                i++
                val from = i
                while (!text[i].isWhitespace() && text[i] != '>' && text[i] != '/') i++
                val name = text.substring(from, i)
                val attributes = HashMap<String, String>()
                while (true) {
                    while (text[i].isWhitespace()) i++
                    if (text[i] == '>' || text[i] == '/') break
                    val equals = until("=")
                    val key = text.substring(i, equals).trim()
                    i = equals + 1
                    while (text[i].isWhitespace()) i++
                    val quote = text[i++]
                    val end = until(quote.toString())
                    attributes[key] = unescapeXml(text.substring(i, end))
                    i = end + 1
                }
                val element = XmlElement(name, attributes)
                if (open.isEmpty()) root = root ?: element else open.last().children += element
                if (text[i] == '/') i++ else open += element
                i++
            }
        }
    }
    return requireNotNull(root) { "no element in the XML" }
}

private fun unescapeXml(text: String): String =
    if ('&' !in text) text
    else text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

/**
 * A vector drawable as Compose draws it: Compose's own reader of the same XML
 * on Android (XmlVectorParser), with its defaults.
 */
internal fun parseVector(text: String): ImageVector {
    val root = parseXml(text)
    require(root.name == "vector") { "Only vectors and pictures can be painted, not <${root.name}>" }
    val width = root.float("viewportWidth", 0f)
    val height = root.float("viewportHeight", 0f)
    require(width > 0f && height > 0f) { "<vector> requires a viewport above 0" }
    val builder = ImageVector.Builder(
        defaultWidth = root.dp("width"),
        defaultHeight = root.dp("height"),
        viewportWidth = width,
        viewportHeight = height,
        tintColor = root["tint"]?.let(::parseColor) ?: Color.Unspecified,
        tintBlendMode = when (root["tintMode"]) {
            "src_over" -> BlendMode.SrcOver
            "src_atop" -> BlendMode.SrcAtop
            "multiply" -> BlendMode.Modulate
            "screen" -> BlendMode.Screen
            "add" -> BlendMode.Plus
            else -> BlendMode.SrcIn
        },
        autoMirror = root["autoMirrored"] == "true",
    )
    builder.addChildren(root)
    return builder.build()
}

private fun ImageVector.Builder.addChildren(parent: XmlElement) {
    // A clip holds for what comes after it in the same group: each opens a
    // group of its own, which ends with this one.
    var clips = 0
    for (child in parent.children) {
        when (child.name) {
            "group" -> {
                addGroup(
                    name = child["name"] ?: "",
                    rotate = child.float("rotation", 0f),
                    pivotX = child.float("pivotX", 0f),
                    pivotY = child.float("pivotY", 0f),
                    scaleX = child.float("scaleX", 1f),
                    scaleY = child.float("scaleY", 1f),
                    translationX = child.float("translateX", 0f),
                    translationY = child.float("translateY", 0f),
                )
                addChildren(child)
                clearGroup()
            }
            "clip-path" -> {
                addGroup(name = child["name"] ?: "", clipPathData = addPathNodes(child["pathData"]))
                clips++
            }
            "path" -> addPath(
                pathData = addPathNodes(requireNotNull(child["pathData"]) { "No path data available" }),
                pathFillType = if (child["fillType"] == "evenOdd") PathFillType.EvenOdd else PathFillType.NonZero,
                name = child["name"] ?: "",
                fill = child.brush("fillColor"),
                fillAlpha = child.float("fillAlpha", 1f),
                stroke = child.brush("strokeColor"),
                strokeAlpha = child.float("strokeAlpha", 1f),
                strokeLineWidth = child.float("strokeWidth", 1f),
                strokeLineCap = when (child["strokeLineCap"]) {
                    "round" -> StrokeCap.Round
                    "square" -> StrokeCap.Square
                    else -> StrokeCap.Butt
                },
                // A corner with nothing said is a bevel in Compose's reader,
                // where Android's own drawable has a miter.
                strokeLineJoin = when (child["strokeLineJoin"]) {
                    "miter" -> StrokeJoin.Miter
                    "round" -> StrokeJoin.Round
                    else -> StrokeJoin.Bevel
                },
                strokeLineMiter = child.float("strokeMiterLimit", 1f),
                trimPathStart = child.float("trimPathStart", 0f),
                trimPathEnd = child.float("trimPathEnd", 1f),
                trimPathOffset = child.float("trimPathOffset", 0f),
            )
        }
    }
    repeat(clips) { clearGroup() }
}

private fun XmlElement.float(attribute: String, default: Float): Float = this[attribute]?.toFloat() ?: default

private fun XmlElement.dp(attribute: String): Dp {
    val value = requireNotNull(this[attribute]) { "<$name> requires a $attribute" }
    return value.removeSuffix("dp").removeSuffix("dip").toFloat().dp
}

/** A colour, or the gradient written inside the path as `<aapt:attr name="android:fillColor">`. */
private fun XmlElement.brush(attribute: String): Brush? {
    this[attribute]?.let { return SolidColor(parseColor(it)) }
    return children.firstOrNull { it.name == "aapt:attr" && it.attributes["name"] == "android:$attribute" }
        ?.children?.firstOrNull { it.name == "gradient" }?.gradient()
}

private fun XmlElement.gradient(): Brush {
    val items = children.filter { it.name == "item" }
    val stops: Array<Pair<Float, Color>> = if (items.isNotEmpty()) {
        Array(items.size) { items[it].float("offset", 0f) to parseColor(items[it]["color"] ?: "#00000000") }
    } else {
        // A colour left out is see-through, as Android's reader takes it.
        val start = parseColor(this["startColor"] ?: "#00000000")
        val end = parseColor(this["endColor"] ?: "#00000000")
        val center = this["centerColor"]?.let(::parseColor)
        if (center != null) arrayOf(0f to start, 0.5f to center, 1f to end) else arrayOf(0f to start, 1f to end)
    }
    val tile = when (this["tileMode"]) {
        "repeat" -> TileMode.Repeated
        "mirror" -> TileMode.Mirror
        else -> TileMode.Clamp
    }
    val center = Offset(float("centerX", 0f), float("centerY", 0f))
    return when (this["type"]) {
        "radial" -> {
            val radius = float("gradientRadius", 0f)
            require(radius > 0f) { "<gradient> requires a gradientRadius above 0 for a radial type" }
            Brush.radialGradient(*stops, center = center, radius = radius, tileMode = tile)
        }
        "sweep" -> Brush.sweepGradient(*stops, center = center)
        else -> Brush.linearGradient(
            *stops,
            start = Offset(float("startX", 0f), float("startY", 0f)),
            end = Offset(float("endX", 0f), float("endY", 0f)),
            tileMode = tile,
        )
    }
}

/** `#RGB`, `#ARGB`, `#RRGGBB` or `#AARRGGBB`; generate.py has written every `@color` out. */
internal fun parseColor(value: String): Color {
    var digits = value.removePrefix("#")
    if (digits.length < 6) digits = buildString { for (c in digits) append(c).append(c) }
    require(value.startsWith("#") && (digits.length == 6 || digits.length == 8)) { "not a colour: $value" }
    return Color(digits.padStart(8, 'F').toLong(16).toInt())
}
