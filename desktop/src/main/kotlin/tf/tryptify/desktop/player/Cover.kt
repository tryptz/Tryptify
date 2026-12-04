package tf.tryptify.desktop.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import tf.monochrome.android.ui.player.AlbumColors
import tf.tryptify.desktop.audio.TrackTags
import java.io.File
import java.net.URI
import java.nio.file.Paths
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A song's picture, and the two colours the player is tinted with from it. */
class Cover(val image: ImageBitmap, val colors: AlbumColors)

/**
 * The colours of a cover: the one most of it is, and its most vivid one.
 *
 * The phone asks Android's Palette for these (`AlbumColorsLoad.kt`), which
 * no desktop has, so this is a plain count of its own: the picture at 48
 * pixels a side, its colours sorted into 4,096 boxes. They are the same two
 * ideas and not the same numbers; a cover can come out a shade apart on the
 * two.
 */
object CoverColors {
    private const val SIDE = 48

    fun of(image: Image): AlbumColors {
        val small = Bitmap()
        small.allocN32Pixels(SIDE, SIDE)
        Canvas(small).use { it.drawImageRect(image, Rect.makeWH(SIDE.toFloat(), SIDE.toFloat())) }
        val pixels = IntArray(SIDE * SIDE) { small.getColor(it % SIDE, it / SIDE) }
        small.close()
        return of(pixels)
    }

    /** From ARGB pixels. */
    fun of(pixels: IntArray): AlbumColors {
        val count = IntArray(4096)
        val red = LongArray(4096)
        val green = LongArray(4096)
        val blue = LongArray(4096)
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val box = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            count[box]++
            red[box] += r
            green[box] += g
            blue[box] += b
        }
        fun colour(box: Int): Color = Color(
            (red[box] / count[box]).toInt(), (green[box] / count[box]).toInt(), (blue[box] / count[box]).toInt(),
        )
        var most = -1
        for (box in 0 until 4096) if (count[box] > 0 && (most < 0 || count[box] > count[most])) most = box
        if (most < 0) return AlbumColors(Color(0xFF1B1B1B), Color(0xFF7EB6FF))
        val dominant = colour(most)
        val dominantHue = hueOf(dominant.red, dominant.green, dominant.blue)
        var vivid = -1
        var vividScore = 0f
        // A box holding less than this is a speck: a logo's edge, a compression stain.
        val enough = max(2, pixels.size / 200)
        for (box in 0 until 4096) {
            val n = count[box]
            if (n < enough) continue
            val r = red[box] / n / 255f
            val g = green[box] / n / 255f
            val b = blue[box] / n / 255f
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            val saturation = if (hi <= 0f) 0f else (hi - lo) / hi
            if (saturation < 0.3f || hi < 0.25f) continue
            // Vivid, bright but not washed out, enough of it to matter, and
            // not the dominant colour again: the two are used side by side.
            val apart = if (dominantHue < 0f) 1f else {
                val d = abs(hueOf(r, g, b) - dominantHue)
                min(1f, min(d, 360f - d) / 60f)
            }
            val score = saturation * (1f - abs(hi - 0.8f)) * (0.5f + 0.5f * min(1f, n / (pixels.size / 20f))) * (0.5f + 0.5f * apart)
            if (score > vividScore) {
                vividScore = score
                vivid = box
            }
        }
        return AlbumColors(dominant, if (vivid >= 0) colour(vivid) else dominant)
    }

    /** The hue in degrees, or -1 for a grey, which has none. */
    private fun hueOf(r: Float, g: Float, b: Float): Float {
        val hi = max(r, max(g, b))
        val lo = min(r, min(g, b))
        val span = hi - lo
        if (span < 0.08f) return -1f
        val h = when (hi) {
            r -> (g - b) / span
            g -> 2f + (b - r) / span
            else -> 4f + (r - g) / span
        } * 60f
        return if (h < 0f) h + 360f else h
    }
}

/** Covers read lately, so the bar, the panel and the page do not each decode the same file. */
private object Covers {
    private const val KEPT = 6
    private val kept = object : LinkedHashMap<String, Cover?>(KEPT, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Cover?>): Boolean = size > KEPT
    }

    fun of(file: File): Cover? {
        val key = file.path + ":" + file.lastModified()
        synchronized(kept) { if (kept.containsKey(key)) return kept[key] }
        val cover = runCatching {
            val bytes = TrackTags.cover(file) ?: return@runCatching null
            val image = Image.makeFromEncoded(bytes)
            Cover(image.toComposeImageBitmap(), CoverColors.of(image)).also { image.close() }
        }.getOrNull()
        synchronized(kept) { kept[key] = cover }
        return cover
    }
}

/**
 * A music file as a cover's address, for the shared code's `Track.coverUrl`:
 * a `file:` address, which the shared models keep as it is. A bare Windows
 * path would not be (`buildCoverUrl` takes `C:\\...` for a catalogue id).
 */
fun coverAddress(file: File): String = file.toPath().toUri().toString()

/** The music file a cover's address names: a `file:` address, or a bare path as the lyric view passes one. */
fun coverFile(address: String): File =
    if (address.startsWith("file:")) Paths.get(URI(address)).toFile() else File(address)

/**
 * The cover in [file]'s tags, or null where it has none. The last song's is
 * held until the next one's is read, as the phone holds its colours: a
 * change of song is one move, not picture, nothing, picture.
 */
@Composable
fun rememberCover(file: File?): Cover? {
    var cover by remember { mutableStateOf<Cover?>(null) }
    LaunchedEffect(file) {
        cover = if (file == null) null else withContext(Dispatchers.IO) { Covers.of(file) }
    }
    return cover
}
