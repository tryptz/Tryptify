package tf.tryptify.tags

import tf.tryptify.jvm.*
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import org.jaudiotagger.audio.CannotReadException
import org.jaudiotagger.audio.CannotWriteException
import org.jaudiotagger.tag.flac.FlacTag

/** A FLAC file's metadata blocks, read and written. The audio is never touched. */
internal object FlacFile {
    private const val PADDING = 1
    private const val COMMENTS = 4
    private const val PICTURE = 6

    /** Room left behind the tags, so the next change need not move the audio. */
    private const val ROOM = 4096
    private const val MOST = 0xFFFFFF

    private class Block(val type: Int, val data: ByteArray)

    /** [start]: "fLaC". [audio]: the first byte after the last block. */
    private class Layout(val start: Long, val audio: Long, val blocks: List<Block>)

    fun read(file: File, cover: ByteArray?): FlacTag = RandomAccessFile(file, "r").use { f ->
        val layout = layout(f)
        val (vendor, comments) = layout.blocks.firstOrNull { it.type == COMMENTS }?.let { comments(it.data) } ?: ("" to emptyList())
        FlacTag(comments, vendor, layout.blocks.filter { it.type == PICTURE }.map { it.data }, cover)
    }

    fun write(file: File, tag: FlacTag) {
        val layout = RandomAccessFile(file, "r").use(::layout)
        val kept = layout.blocks.filter { it.type != PADDING && it.type != COMMENTS && it.type != PICTURE }
        val blocks = kept + Block(COMMENTS, comments(tag.vendor, tag.texts)) + tag.images.map { Block(PICTURE, it.bytes) }
        blocks.firstOrNull { it.data.size > MOST }?.let { throw CannotWriteException("a block of ${it.data.size} bytes is more than FLAC takes") }
        val size = 4L + blocks.sumOf { 4L + it.data.size }
        val there = layout.audio - layout.start
        val spare = there - size
        if (spare == 0L || spare in 4L..(MOST + 4L)) {
            // It fits before the audio: only the head is written.
            val head = head(blocks, if (spare == 0L) -1 else (spare - 4).toInt())
            RandomAccessFile(file, "rw").use { f ->
                f.seek(layout.start)
                f.write(head)
            }
            return
        }
        replace(file) { from, to ->
            copy(from, 0, layout.start, to)
            to.write(head(blocks, ROOM))
            copy(from, layout.audio, from.length(), to)
        }
    }

    /** [padding] below zero: none. */
    private fun head(blocks: List<Block>, padding: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".encodeToByteArray())
        val all = if (padding < 0) blocks else blocks + Block(PADDING, ByteArray(padding))
        all.forEachIndexed { i, block ->
            out.write(block.type or (if (i == all.lastIndex) 0x80 else 0))
            for (shift in intArrayOf(16, 8, 0)) out.write(block.data.size ushr shift and 0xFF)
            out.write(block.data)
        }
        return out.toByteArray()
    }

    private fun layout(f: RandomAccessFile): Layout {
        val head = ByteArray(10)
        f.seek(0)
        if (f.length() < 42) throw CannotReadException("too short for a FLAC file")
        f.readFully(head)
        // Some taggers put an ID3 tag in front, which players step over.
        var start = 0L
        if (head[0] == 'I'.code.toByte() && head[1] == 'D'.code.toByte() && head[2] == '3'.code.toByte()) {
            start = 10L + (6..9).fold(0) { sum, i -> (sum shl 7) or (head[i].toInt() and 0x7F) } + if (head[5].toInt() and 0x10 != 0) 10 else 0
        }
        val magic = ByteArray(4)
        f.seek(start)
        f.readFully(magic)
        if (!magic.contentEquals("fLaC".encodeToByteArray())) throw CannotReadException("Flac Header not found, not a flac file")
        val blocks = ArrayList<Block>()
        var at = start + 4
        val top = ByteArray(4)
        while (true) {
            f.seek(at)
            f.readFully(top)
            val size = (top[1].toInt() and 0xFF shl 16) or (top[2].toInt() and 0xFF shl 8) or (top[3].toInt() and 0xFF)
            val type = top[0].toInt() and 0x7F
            if (type == 0x7F || at + 4 + size > f.length()) throw CannotReadException("a metadata block runs past the end of the file")
            if (blocks.isEmpty() && type != 0) throw CannotReadException("the first metadata block is not STREAMINFO")
            blocks += Block(type, if (type == PADDING) ByteArray(0) else ByteArray(size).also { f.readFully(it) })
            at += 4 + size
            if (top[0].toInt() and 0x80 != 0) return Layout(start, at, blocks)
        }
    }

    // --- Vorbis comments: little-endian, unlike the rest of the file

    internal fun comments(data: ByteArray): Pair<String, List<Pair<String, String>>> {
        var at = 0
        fun number(): Int {
            if (at + 4 > data.size) throw CannotReadException("the comments are cut short")
            val n = (0..3).fold(0) { sum, i -> sum or ((data[at + i].toInt() and 0xFF) shl (8 * i)) }
            at += 4
            return n
        }
        fun text(): String {
            val size = number()
            if (size < 0 || at + size > data.size) throw CannotReadException("a comment runs past its block")
            return data.decodeToString(at, at + size).also { at += size }
        }
        val vendor = text()
        val list = ArrayList<Pair<String, String>>()
        repeat(number().coerceAtLeast(0)) {
            val comment = text()
            val equals = comment.indexOf('=')
            if (equals > 0) list += comment.substring(0, equals) to comment.substring(equals + 1)
        }
        return vendor to list
    }

    internal fun comments(vendor: String, list: List<Pair<String, String>>): ByteArray {
        val out = ByteArrayOutputStream()
        fun number(n: Int) { for (shift in intArrayOf(0, 8, 16, 24)) out.write(n ushr shift and 0xFF) }
        fun text(s: String) { val bytes = s.encodeToByteArray(); number(bytes.size); out.write(bytes) }
        text(vendor.ifEmpty { "Tryptify" })
        number(list.size)
        for ((name, value) in list) text("$name=$value")
        return out.toByteArray()
    }
}

/** [write]s a new file beside [file] and puts it in its place in one step. The old one stays if anything fails. */
internal fun replace(file: File, write: (RandomAccessFile, java.io.OutputStream) -> Unit) {
    val fresh = File(file.parentFile, file.name + ".tagging")
    try {
        RandomAccessFile(file, "r").use { from ->
            java.io.BufferedOutputStream(java.io.FileOutputStream(fresh), 1 shl 16).use { to -> write(from, to) }
        }
        if (!fresh.renameTo(file)) throw CannotWriteException("could not put the tagged ${file.name} in place")
    } finally {
        if (fresh.exists()) fresh.delete()
    }
}

internal fun copy(from: RandomAccessFile, start: Long, end: Long, to: java.io.OutputStream) {
    val buffer = ByteArray(1 shl 16)
    var left = end - start
    from.seek(start)
    while (left > 0) {
        val n = from.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
        if (n < 0) throw java.io.EOFException("the file ended while it was copied")
        to.write(buffer, 0, n)
        left -= n
    }
}
