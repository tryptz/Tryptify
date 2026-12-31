package tf.tryptify.tags

import tf.tryptify.jvm.*
import java.io.File
import java.io.RandomAccessFile
import org.jaudiotagger.audio.CannotReadException
import org.jaudiotagger.audio.CannotWriteException
import org.jaudiotagger.tag.FieldKey

/** The items of an MP4's `moov.udta.meta.ilst`, each kept as the bytes it is. */
internal class Mp4Items(list: List<Pair<String, ByteArray>>) {
    val all = ArrayList(list)

    fun has(atom: String) = all.any { it.first == atom }

    fun set(key: FieldKey, value: String) {
        when (key) {
            FieldKey.TITLE -> text("\u00A9nam", value)
            FieldKey.ARTIST -> text("\u00A9ART", value)
            FieldKey.ALBUM -> text("\u00A9alb", value)
            FieldKey.ALBUM_ARTIST -> text("aART", value)
            FieldKey.YEAR -> text("\u00A9day", value)
            FieldKey.GENRE -> { all.removeAll { it.first == "gnre" }; text("\u00A9gen", value) }
            FieldKey.COMMENT -> text("\u00A9cmt", value)
            FieldKey.COMPOSER -> text("\u00A9wrt", value)
            FieldKey.LYRICS -> text("\u00A9lyr", value)
            // Two zero bytes, the number, the total it had, and two more for a track.
            FieldKey.TRACK -> number("trkn", value, 8)
            FieldKey.DISC_NO -> number("disk", value, 6)
            else -> throw UnsupportedOperationException("$key is not written into an MP4 file")
        }
    }

    /** 13 is JPEG and 14 PNG, by iTunes' count. */
    fun setCover(bytes: ByteArray) = put("covr", if (bytes.isNotEmpty() && bytes[0] == 0x89.toByte()) 14 else 13, bytes)

    private fun text(atom: String, value: String) = put(atom, 1, value.encodeToByteArray())

    private fun number(atom: String, value: String, size: Int) {
        val n = value.trim().toIntOrNull()?.takeIf { it in 0..0xFFFF } ?: throw UnsupportedOperationException("$atom is a number: $value")
        val data = ByteArray(size)
        val before = all.firstOrNull { it.first == atom }?.second
        // data atom: 8 of head, 4 of type, 4 of locale, then the value.
        if (before != null && before.size >= 22) before.copyInto(data, 4, 20, 22)
        data[2] = (n shr 8).toByte()
        data[3] = n.toByte()
        put(atom, 0, data)
    }

    private fun put(atom: String, type: Int, value: ByteArray) {
        val inside = Mp4File.atom("data", ByteArray(8).also { it[3] = type.toByte() } + value)
        val at = all.indexOfFirst { it.first == atom }
        all.removeAll { it.first == atom }
        all.add(if (at < 0) all.size else at, atom to inside)
    }
}

/**
 * An MP4 file's tags, read and written. Only `moov` is changed; what lies
 * after it moves, and the tables that say where the sound is are told so.
 */
internal object Mp4File {
    private const val MOST_MOOV = 128L shl 20

    private class Atom(val type: String, val start: Long, val end: Long)

    /** The atoms on the way to the items, and those that hold the tables of offsets. */
    private val HOLDERS = setOf("trak", "mdia", "minf", "stbl")

    fun read(file: File): Mp4Items = RandomAccessFile(file, "r").use { f ->
        val (_, moov) = moov(f)
        val udta = inside(moov, 8).firstOrNull { it.first == "udta" }?.second
        val meta = udta?.let { inside(it, 8).firstOrNull { a -> a.first == "meta" }?.second }
        val ilst = meta?.let { inside(it, metaHead(it)).firstOrNull { a -> a.first == "ilst" }?.second }
        Mp4Items(ilst?.let { list -> inside(list, 8).map { (type, bytes) -> type to bytes.copyOfRange(8, bytes.size) } }.orEmpty())
    }

    fun write(file: File, items: Mp4Items) = replace(file) { from, to ->
        val (place, old) = moov(from)
        val ilst = atom("ilst", items.all.map { (type, bytes) -> atom(type, bytes) }.joined())
        val fresh = withItems(old, ilst)
        val moved = fresh.size.toLong() - old.size
        moveOffsets(fresh, 8, fresh.size, place.end, moved)
        copy(from, 0, place.start, to)
        to.write(fresh)
        copy(from, place.end, from.length(), to)
    }

    /** The whole `moov` atom, and where it is. */
    private fun moov(f: RandomAccessFile): Pair<Atom, ByteArray> {
        var found: Atom? = null
        var at = 0L
        val length = f.length()
        while (at + 8 <= length) {
            f.seek(at)
            var size = f.readInt().toLong() and 0xFFFFFFFFL
            val name = ByteArray(4).also { f.readFully(it) }.latin1()
            if (size == 1L) size = f.readLong() else if (size == 0L) size = length - at
            if (size < 8 || at + size > length) {
                if (found != null) break
                throw CannotReadException("the atom $name at $at does not fit the file")
            }
            // Pieces with tables of their own, each counted from somewhere else.
            if (name == "moof") throw CannotReadException("a fragmented MP4 file is not tagged")
            if (name == "moov") found = Atom(name, at, at + size)
            at += size
        }
        val moov = found ?: throw CannotReadException("no moov atom")
        if (moov.end - moov.start > MOST_MOOV) throw CannotReadException("a moov atom of ${moov.end - moov.start} bytes")
        val bytes = ByteArray((moov.end - moov.start).toInt())
        f.seek(moov.start)
        f.readFully(bytes)
        if (int(bytes, 0) == 1 || int(bytes, 0) == 0) throw CannotReadException("a moov atom of an unusual shape")
        return moov to bytes
    }

    private fun withItems(moov: ByteArray, ilst: ByteArray): ByteArray {
        val parts = inside(moov, 8)
        val udta = parts.firstOrNull { it.first == "udta" }?.second
        val udtaParts = udta?.let { inside(it, 8) }.orEmpty()
        val meta = udtaParts.firstOrNull { it.first == "meta" }?.second
        val freshMeta = if (meta == null) {
            // Version and flags, then the handler that says these are iTunes' items.
            val handler = ByteArray(25).also { "mdirappl".encodeToByteArray().copyInto(it, 8) }
            atom("meta", ByteArray(4) + atom("hdlr", handler) + ilst)
        } else {
            val head = metaHead(meta)
            val list = inside(meta, head)
            // Room kept behind the items by whoever wrote them is not needed.
            val others = list.filter { it.first != "ilst" && it.first != "free" }.map { it.second }
            atom("meta", meta.copyOfRange(8, head) + (others + ilst).joined())
        }
        val freshUdta = atom("udta", (udtaParts.filter { it.first != "meta" }.map { it.second } + freshMeta).joined())
        return atom("moov", (parts.filter { it.first != "udta" }.map { it.second } + freshUdta).joined())
    }

    /** `meta` has four bytes of version before its atoms, except in QuickTime's files. */
    private fun metaHead(meta: ByteArray): Int = if (meta.size >= 16 && meta.latin1(12, 16) == "hdlr") 8 else 12

    /** The atoms in [bytes] from [from] on, whole. */
    private fun inside(bytes: ByteArray, from: Int): List<Pair<String, ByteArray>> {
        val out = ArrayList<Pair<String, ByteArray>>()
        var at = from
        while (at + 8 <= bytes.size) {
            val size = int(bytes, at)
            // udta may end in four zero bytes.
            if (size == 0) break
            if (size < 8 || at + size > bytes.size) throw CannotReadException("an atom inside moov does not fit it")
            out += bytes.latin1(at + 4, at + 8) to bytes.copyOfRange(at, at + size)
            at += size
        }
        return out
    }

    /** Every chunk that lies past [after] is [by] bytes further on. */
    private fun moveOffsets(moov: ByteArray, from: Int, to: Int, after: Long, by: Long) {
        var at = from
        while (at + 8 <= to) {
            val size = int(moov, at)
            if (size < 8 || at + size > to) return
            when (val type = moov.latin1(at + 4, at + 8)) {
                in HOLDERS -> moveOffsets(moov, at + 8, at + size, after, by)
                "stco", "co64" -> {
                    val wide = type == "co64"
                    val each = if (wide) 8 else 4
                    val count = int(moov, at + 12)
                    if (count < 0 || 16L + count.toLong() * each > size) throw CannotReadException("a table of offsets is cut short")
                    for (i in 0 until count) {
                        val p = at + 16 + i * each
                        val offset = if (wide) (int(moov, p).toLong() shl 32) or (int(moov, p + 4).toLong() and 0xFFFFFFFFL)
                        else int(moov, p).toLong() and 0xFFFFFFFFL
                        if (offset < after) continue
                        val moved = offset + by
                        if (wide) {
                            put(moov, p, (moved ushr 32).toInt())
                            put(moov, p + 4, moved.toInt())
                        } else {
                            if (moved > 0xFFFFFFFFL) throw CannotWriteException("the file is too large for its table of offsets")
                            put(moov, p, moved.toInt())
                        }
                    }
                }
            }
            at += size
        }
    }

    fun atom(type: String, inside: ByteArray): ByteArray {
        val out = ByteArray(8 + inside.size)
        put(out, 0, out.size)
        for (i in 0..3) out[4 + i] = type[i].code.toByte()
        inside.copyInto(out, 8)
        return out
    }

    private fun int(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun put(b: ByteArray, at: Int, value: Int) {
        for (i in 0..3) b[at + i] = (value ushr (24 - 8 * i)).toByte()
    }

    /** Atom names are bytes; the © in some of them is Latin-1's. */
    private fun ByteArray.latin1(from: Int = 0, to: Int = size): String =
        buildString(to - from) { for (i in from until to) append((this@latin1[i].toInt() and 0xFF).toChar()) }

    private fun List<ByteArray>.joined(): ByteArray {
        val out = ByteArray(sumOf { it.size })
        var at = 0
        for (part in this) { part.copyInto(out, at); at += part.size }
        return out
    }
}
