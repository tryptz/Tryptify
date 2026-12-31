package androidx.palette.graphics

import android.graphics.Color
import androidx.core.graphics.ColorUtils
import kotlin.math.floor
import kotlin.math.min

/**
 * androidx's quantizer, step for step: a median cut over a histogram of five
 * bits a channel, always splitting the box that covers the most colours. The
 * app's colours come from its answers, ties included, so the queue is Java's
 * heap and the boxes are read back in the heap's own order.
 */
internal class ColorCutQuantizer(pixels: IntArray, maxColors: Int, private val filters: List<Palette.Filter>) {
    private val histogram = IntArray(1 shl (WIDTH * 3))
    private val colors: IntArray
    private val hsl = FloatArray(3)
    val quantizedColors: List<Palette.Swatch>

    init {
        for (pixel in pixels) histogram[quantized(pixel)]++
        var distinct = 0
        for (color in histogram.indices) {
            if (histogram[color] > 0 && isIgnored(color)) histogram[color] = 0
            if (histogram[color] > 0) distinct++
        }
        colors = IntArray(distinct)
        var index = 0
        for (color in histogram.indices) if (histogram[color] > 0) colors[index++] = color
        quantizedColors = if (distinct <= maxColors) {
            colors.map { Palette.Swatch(approximate(it), histogram[it]) }
        } else {
            val queue = Heap(maxColors)
            queue.offer(Box(0, colors.size - 1))
            split(queue, maxColors)
            queue.inOrder().map { it.average() }.filterNot { isIgnored(it.rgb, it.hsl) }
        }
    }

    private fun split(queue: Heap, maxSize: Int) {
        while (queue.size < maxSize) {
            val box = queue.poll()
            // A box of one colour ends it, and is gone: androidx loses it too.
            if (box == null || !box.canSplit()) return
            queue.offer(box.split())
            queue.offer(box)
        }
    }

    private inner class Box(private val lower: Int, private var upper: Int) {
        private var population = 0
        private var minRed = 0
        private var maxRed = 0
        private var minGreen = 0
        private var maxGreen = 0
        private var minBlue = 0
        private var maxBlue = 0

        init {
            fit()
        }

        val volume: Int get() = (maxRed - minRed + 1) * (maxGreen - minGreen + 1) * (maxBlue - minBlue + 1)
        fun canSplit(): Boolean = 1 + upper - lower > 1

        private fun fit() {
            minRed = Int.MAX_VALUE
            minGreen = Int.MAX_VALUE
            minBlue = Int.MAX_VALUE
            maxRed = Int.MIN_VALUE
            maxGreen = Int.MIN_VALUE
            maxBlue = Int.MIN_VALUE
            var count = 0
            for (i in lower..upper) {
                val color = colors[i]
                count += histogram[color]
                val r = red(color)
                val g = green(color)
                val b = blue(color)
                if (r > maxRed) maxRed = r
                if (r < minRed) minRed = r
                if (g > maxGreen) maxGreen = g
                if (g < minGreen) minGreen = g
                if (b > maxBlue) maxBlue = b
                if (b < minBlue) minBlue = b
            }
            population = count
        }

        /** The upper part as a new box; this one keeps the lower. */
        fun split(): Box {
            val at = splitPoint()
            val other = Box(at + 1, upper)
            upper = at
            fit()
            return other
        }

        private fun splitPoint(): Int {
            val redLength = maxRed - minRed
            val greenLength = maxGreen - minGreen
            val blueLength = maxBlue - minBlue
            val longest = when {
                redLength >= greenLength && redLength >= blueLength -> RED
                greenLength >= redLength && greenLength >= blueLength -> GREEN
                else -> BLUE
            }
            // Sorted by the longest side: it is made the top bits, and put back.
            lead(longest)
            colors.sort(lower, upper + 1)
            lead(longest)
            val middle = population / 2
            var count = 0
            for (i in lower..upper) {
                count += histogram[colors[i]]
                if (count >= middle) return min(upper - 1, i)
            }
            return lower
        }

        private fun lead(side: Int) {
            if (side == RED) return
            for (i in lower..upper) {
                val c = colors[i]
                colors[i] = if (side == GREEN) {
                    (green(c) shl (2 * WIDTH)) or (red(c) shl WIDTH) or blue(c)
                } else {
                    (blue(c) shl (2 * WIDTH)) or (green(c) shl WIDTH) or red(c)
                }
            }
        }

        fun average(): Palette.Swatch {
            var redSum = 0
            var greenSum = 0
            var blueSum = 0
            var total = 0
            for (i in lower..upper) {
                val color = colors[i]
                val count = histogram[color]
                total += count
                redSum += count * red(color)
                greenSum += count * green(color)
                blueSum += count * blue(color)
            }
            fun mean(sum: Int): Int = floor(sum / total.toFloat() + 0.5f).toInt()
            return Palette.Swatch(approximate(mean(redSum), mean(greenSum), mean(blueSum)), total)
        }
    }

    /** java.util.PriorityQueue as far as it is used here: largest volume first. */
    private inner class Heap(capacity: Int) {
        private val boxes = ArrayList<Box>(capacity)
        val size: Int get() = boxes.size

        private fun compare(a: Box, b: Box): Int = b.volume - a.volume

        fun offer(box: Box) {
            boxes.add(box)
            var k = boxes.size - 1
            while (k > 0) {
                val parent = (k - 1) ushr 1
                val above = boxes[parent]
                if (compare(box, above) >= 0) break
                boxes[k] = above
                k = parent
            }
            boxes[k] = box
        }

        fun poll(): Box? {
            if (boxes.isEmpty()) return null
            val first = boxes[0]
            val last = boxes.removeAt(boxes.size - 1)
            val n = boxes.size
            if (n > 0) {
                var k = 0
                val half = n ushr 1
                while (k < half) {
                    var child = 2 * k + 1
                    var c = boxes[child]
                    val right = child + 1
                    if (right < n && compare(c, boxes[right]) > 0) {
                        child = right
                        c = boxes[child]
                    }
                    if (compare(last, c) <= 0) break
                    boxes[k] = c
                    k = child
                }
                boxes[k] = last
            }
            return first
        }

        fun inOrder(): List<Box> = boxes
    }

    private fun isIgnored(color: Int): Boolean {
        val rgb = approximate(color)
        ColorUtils.colorToHSL(rgb, hsl)
        return isIgnored(rgb, hsl)
    }

    private fun isIgnored(rgb: Int, hsl: FloatArray): Boolean = filters.any { !it.isAllowed(rgb, hsl) }

    private companion object {
        const val WIDTH = 5
        const val MASK = (1 shl WIDTH) - 1
        const val RED = -3
        const val GREEN = -2
        const val BLUE = -1

        fun quantized(color: Int): Int =
            (width(Color.red(color), 8, WIDTH) shl (2 * WIDTH)) or
                (width(Color.green(color), 8, WIDTH) shl WIDTH) or
                width(Color.blue(color), 8, WIDTH)

        fun approximate(r: Int, g: Int, b: Int): Int = Color.rgb(width(r, WIDTH, 8), width(g, WIDTH, 8), width(b, WIDTH, 8))
        fun approximate(color: Int): Int = approximate(red(color), green(color), blue(color))
        fun red(color: Int): Int = (color shr (2 * WIDTH)) and MASK
        fun green(color: Int): Int = (color shr WIDTH) and MASK
        fun blue(color: Int): Int = color and MASK

        fun width(value: Int, now: Int, wanted: Int): Int =
            (if (wanted > now) value shl (wanted - now) else value shr (now - wanted)) and ((1 shl wanted) - 1)
    }
}
