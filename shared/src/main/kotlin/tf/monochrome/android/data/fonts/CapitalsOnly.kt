package tf.monochrome.android.data.fonts

import java.nio.ByteBuffer

/**
 * Fonts that have capital letters and no small ones.
 *
 * Text drawn in such a font has its lowercase letters drawn by another font
 * (the system's fallback), mid-word: "BIG" in the font and "ger" in
 * something else. Drawn in capitals only, it reads as the font means it to.
 * Compose has no text-transform, and the text is everywhere (titles, rows,
 * lyrics), so the font itself is changed instead: its character map is
 * given the small letters, each pointing at its capital's glyph
 * ([withLowercaseAsCapitals]). A font that has its small letters is never
 * touched.
 *
 * Only the `cmap` table is rebuilt; every other table is copied as it is,
 * and the file's checksums are made again. A collection (`.ttc`) or a font
 * whose map cannot be read is left alone.
 */
object CapitalsOnly {

    /** Whether [font] has the capitals (most of A to Z) and none of a to z. */
    fun isCapitalsOnly(font: ByteArray): Boolean = readCmap(font)?.let(::isCapitalsOnly) ?: false

    fun isCapitalsOnly(map: Map<Int, Int>): Boolean {
        val capitals = ('A'..'Z').count { (map[it.code] ?: 0) != 0 }
        val small = ('a'..'z').count { (map[it.code] ?: 0) != 0 }
        return capitals >= 20 && small == 0
    }

    /**
     * [font] with every small letter it lacks drawn as its capital (a to z,
     * and the accented and Latin Extended ones whose capital it has: é as É,
     * ı as I), or null when the font is not capitals-only or cannot be read.
     */
    fun withLowercaseAsCapitals(font: ByteArray): ByteArray? {
        val map = readCmap(font) ?: return null
        if (!isCapitalsOnly(map)) return null
        val added = HashMap(map)
        for (small in 0x61..0x24F) {
            if (!Character.isLowerCase(small) || (map[small] ?: 0) != 0) continue
            val capital = Character.toUpperCase(small)
            if (capital == small) continue
            val glyph = map[capital] ?: continue
            if (glyph != 0) added[small] = glyph
        }
        return replaceTable(font, CMAP, writeCmap(added))
    }

    // ── Reading ──────────────────────────────────────────────────────────

    private const val CMAP = "cmap"
    private const val HEAD = "head"

    private class Table(val tag: String, val offset: Int, val length: Int)

    private fun tables(font: ByteArray): List<Table>? = runCatching {
        val b = ByteBuffer.wrap(font)
        val version = b.getInt(0)
        // TrueType outlines (0x00010000, 'true') or CFF ('OTTO'); not a collection ('ttcf').
        if (version != 0x00010000 && version != 0x74727565 && version != 0x4F54544F) return null
        val count = b.getShort(4).toInt() and 0xFFFF
        if (count == 0 || 12 + count * 16 > font.size) return null
        (0 until count).map { i ->
            val at = 12 + i * 16
            val tag = String(font, at, 4, Charsets.ISO_8859_1)
            val offset = b.getInt(at + 8)
            val length = b.getInt(at + 12)
            require(offset >= 0 && length >= 0 && offset.toLong() + length <= font.size)
            Table(tag, offset, length)
        }
    }.getOrNull()

    /** The font's Unicode character map: code point to glyph, from its format 12 or format 4 subtable. */
    fun readCmap(font: ByteArray): Map<Int, Int>? = runCatching {
        val table = tables(font)?.firstOrNull { it.tag == CMAP } ?: return null
        val b = ByteBuffer.wrap(font)
        val base = table.offset
        val count = b.getShort(base + 2).toInt() and 0xFFFF
        class Sub(val platform: Int, val encoding: Int, val offset: Int, val format: Int)
        val subs = (0 until count).map { i ->
            val at = base + 4 + i * 8
            val platform = b.getShort(at).toInt() and 0xFFFF
            val encoding = b.getShort(at + 2).toInt() and 0xFFFF
            val offset = base + b.getInt(at + 4)
            Sub(platform, encoding, offset, b.getShort(offset).toInt() and 0xFFFF)
        }
        val unicode = subs.filter { (it.platform == 3 && (it.encoding == 1 || it.encoding == 10)) || it.platform == 0 }
        val best = unicode.firstOrNull { it.format == 12 } ?: unicode.firstOrNull { it.format == 4 } ?: return null
        if (best.format == 12) readFormat12(b, best.offset) else readFormat4(b, best.offset)
    }.getOrNull()

    private fun readFormat4(b: ByteBuffer, at: Int): Map<Int, Int> {
        val segments = (b.getShort(at + 6).toInt() and 0xFFFF) / 2
        val ends = at + 14
        val starts = ends + segments * 2 + 2
        val deltas = starts + segments * 2
        val ranges = deltas + segments * 2
        val map = HashMap<Int, Int>()
        for (s in 0 until segments) {
            val end = b.getShort(ends + s * 2).toInt() and 0xFFFF
            val start = b.getShort(starts + s * 2).toInt() and 0xFFFF
            val delta = b.getShort(deltas + s * 2).toInt() and 0xFFFF
            val rangeAt = ranges + s * 2
            val range = b.getShort(rangeAt).toInt() and 0xFFFF
            if (start > end) continue
            for (c in start..minOf(end, 0xFFFE)) {
                val glyph = if (range == 0) {
                    (c + delta) and 0xFFFF
                } else {
                    val g = b.getShort(rangeAt + range + (c - start) * 2).toInt() and 0xFFFF
                    if (g == 0) 0 else (g + delta) and 0xFFFF
                }
                if (glyph != 0) map[c] = glyph
            }
        }
        return map
    }

    private fun readFormat12(b: ByteBuffer, at: Int): Map<Int, Int> {
        val groups = b.getInt(at + 12)
        require(groups in 0..200_000)
        val map = HashMap<Int, Int>()
        for (g in 0 until groups) {
            val p = at + 16 + g * 12
            val start = b.getInt(p)
            val end = b.getInt(p + 4)
            val glyph = b.getInt(p + 8)
            require(start in 0..end && end <= 0x10FFFF && end - start <= 0x10FFFF)
            for (c in start..end) map[c] = glyph + (c - start)
        }
        return map
    }

    // ── Writing ──────────────────────────────────────────────────────────

    /** A cmap of [map]: format 4 for the Basic Multilingual Plane (3,1) and format 12 for all of it (3,10). */
    internal fun writeCmap(map: Map<Int, Int>): ByteArray {
        val entries = map.entries.filter { it.value in 1..0xFFFF && it.key in 0..0x10FFFF }.sortedBy { it.key }
        val format12 = format12(entries)
        val format4 = format4(entries.filter { it.key < 0xFFFF })
        val subtables = listOfNotNull(format4?.let { Triple(3, 1, it) }, Triple(3, 10, format12))
        val header = 4 + subtables.size * 8
        val out = ByteBuffer.allocate(header + subtables.sumOf { it.third.size })
        out.putShort(0).putShort(subtables.size.toShort())
        var offset = header
        for ((platform, encoding, data) in subtables) {
            out.putShort(platform.toShort()).putShort(encoding.toShort()).putInt(offset)
            offset += data.size
        }
        for ((_, _, data) in subtables) out.put(data)
        return out.array()
    }

    /** Runs of code points whose glyphs run alongside them. */
    private fun runs(entries: List<Map.Entry<Int, Int>>): List<Triple<Int, Int, Int>> {
        val runs = ArrayList<Triple<Int, Int, Int>>()
        for ((c, g) in entries) {
            val last = runs.lastOrNull()
            if (last != null && c == last.second + 1 && g == last.third + (c - last.first)) {
                runs[runs.size - 1] = Triple(last.first, c, last.third)
            } else {
                runs += Triple(c, c, g)
            }
        }
        return runs
    }

    private fun format12(entries: List<Map.Entry<Int, Int>>): ByteArray {
        val runs = runs(entries)
        val out = ByteBuffer.allocate(16 + runs.size * 12)
        out.putShort(12).putShort(0).putInt(16 + runs.size * 12).putInt(0).putInt(runs.size)
        for ((start, end, glyph) in runs) out.putInt(start).putInt(end).putInt(glyph)
        return out.array()
    }

    /** Null when the map has more runs than format 4's 16-bit length can hold: format 12 alone then. */
    private fun format4(entries: List<Map.Entry<Int, Int>>): ByteArray? {
        // Each run is a segment with a delta; the last segment is the 0xFFFF one the format asks for.
        val segments = runs(entries).map { (start, end, glyph) -> Triple(start, end, (glyph - start) and 0xFFFF) } +
            Triple(0xFFFF, 0xFFFF, 1)
        val n = segments.size
        val length = 16 + n * 8
        if (length > 0xFFFF) return null
        val log = 31 - Integer.numberOfLeadingZeros(n)
        val searchRange = 2 * (1 shl log)
        val out = ByteBuffer.allocate(length)
        out.putShort(4).putShort(length.toShort()).putShort(0)
            .putShort((n * 2).toShort()).putShort(searchRange.toShort()).putShort(log.toShort())
            .putShort((n * 2 - searchRange).toShort())
        for ((_, end, _) in segments) out.putShort(end.toShort())
        out.putShort(0)
        for ((start, _, _) in segments) out.putShort(start.toShort())
        for ((_, _, delta) in segments) out.putShort(delta.toShort())
        repeat(n) { out.putShort(0) }
        return out.array()
    }

    /** [font] with its [tag] table replaced by [data], the table directory and checksums made again. */
    internal fun replaceTable(font: ByteArray, tag: String, data: ByteArray): ByteArray? {
        val old = tables(font) ?: return null
        // A signature no longer signs the changed font: it goes, as font tools drop it.
        val kept = old.filter { it.tag != "DSIG" }
        val bodies = kept.map { t ->
            t.tag to if (t.tag == tag) data else font.copyOfRange(t.offset, t.offset + t.length)
        }.sortedBy { it.first }
        val n = bodies.size
        val directory = 12 + n * 16
        val size = directory + bodies.sumOf { (it.second.size + 3) and 3.inv() }
        val out = ByteBuffer.allocate(size)
        val log = 31 - Integer.numberOfLeadingZeros(n)
        val searchRange = 16 * (1 shl log)
        out.putInt(ByteBuffer.wrap(font).getInt(0)).putShort(n.toShort()).putShort(searchRange.toShort())
            .putShort(log.toShort()).putShort((n * 16 - searchRange).toShort())
        var offset = directory
        var headAt = -1
        for ((name, body) in bodies) {
            if (name == HEAD) {
                // The whole-file adjustment is worked out below, with this field at 0.
                if (body.size >= 12) ByteBuffer.wrap(body).putInt(8, 0)
                headAt = offset
            }
            out.put(name.toByteArray(Charsets.ISO_8859_1)).putInt(checksum(body)).putInt(offset).putInt(body.size)
            offset += (body.size + 3) and 3.inv()
        }
        for ((_, body) in bodies) {
            out.put(body)
            repeat(((body.size + 3) and 3.inv()) - body.size) { out.put(0) }
        }
        val bytes = out.array()
        if (headAt >= 0) ByteBuffer.wrap(bytes).putInt(headAt + 8, (0xB1B0AFBAL - (checksum(bytes).toLong() and 0xFFFFFFFFL)).toInt())
        return bytes
    }

    private fun checksum(data: ByteArray): Int {
        var sum = 0
        val b = ByteBuffer.wrap(data)
        var i = 0
        while (i + 4 <= data.size) {
            sum += b.getInt(i)
            i += 4
        }
        if (i < data.size) {
            var last = 0
            for (k in 0 until 4) last = (last shl 8) or (if (i + k < data.size) data[i + k].toInt() and 0xFF else 0)
            sum += last
        }
        return sum
    }
}
