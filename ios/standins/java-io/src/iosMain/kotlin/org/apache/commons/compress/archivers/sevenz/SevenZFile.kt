package org.apache.commons.compress.archivers.sevenz

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import tf.tryptify.io.Lzma2InputStream
import tf.tryptify.io.LzmaInputStream
import tf.tryptify.io.PlainCrc32

class PasswordRequiredException(fileName: String) :
    IOException("Cannot read encrypted content from $fileName without a password.")

class SevenZArchiveEntry internal constructor() {
    var name: String = ""
        internal set
    var isDirectory: Boolean = false
        internal set
    var size: Long = 0
        internal set
    internal var stream = false
    internal var crc: Int? = null

    fun hasStream(): Boolean = stream
}

/**
 * A 7z archive read in order: files that are stored, or packed with LZMA,
 * LZMA2 or Deflate, with or without Delta, which covers what 7-Zip makes of
 * anything but programs. Any other method, and a password, is an IOException
 * that names it.
 */
class SevenZFile private constructor(file: File) : Closeable {
    class Builder internal constructor() {
        private var file: File? = null
        fun setFile(file: File): Builder { this.file = file; return this }
        fun setPath(path: String): Builder = setFile(File(path))
        fun get(): SevenZFile = SevenZFile(file ?: throw IllegalStateException("no file was set"))
    }

    private class Coder(val method: Long, val properties: ByteArray)
    private class Folder(val coders: List<Coder>, val binds: Map<Int, Int>, val packedStream: Int) {
        var sizes = LongArray(0)
        var crc: Int? = null
        var parts = 1

        /** The coder whose output no other reads: the last one to run. */
        val last: Int get() = coders.indices.first { it !in binds.values }
        val size: Long get() = if (coders.isEmpty()) 0 else sizes[last]
    }
    private class Streams(
        var packedAt: Long = 0,
        var packed: LongArray = LongArray(0),
        var folders: List<Folder> = emptyList(),
        var sizes: List<Long> = emptyList(),
        var crcs: List<Int?> = emptyList(),
    )

    private val fileName = file.path
    private val data = RandomAccessFile(file, "r")
    private val length = data.length()
    private var streams = Streams()
    private val list = ArrayList<SevenZArchiveEntry>()

    private var at = -1
    private var folder = -1
    private var partsLeft = 0
    private var unpacked: InputStream? = null
    private var entry: InputStream? = null

    init {
        try {
            open()
        } catch (e: Throwable) {
            data.close()
            if (e is IOException) throw e
            // A length or number that makes no sense runs past an array.
            throw IOException("${file.path} is not a readable 7z archive", e)
        }
    }

    val entries: Iterable<SevenZArchiveEntry> get() = list

    /** The next file or folder, or null after the last. What was not read of the one before is passed over. */
    val nextEntry: SevenZArchiveEntry?
        get() {
            entry?.let { while (it.read(skipped, 0, skipped.size) >= 0) Unit }
            entry = null
            if (at + 1 >= list.size) return null
            val next = list[++at]
            if (next.stream) {
                while (partsLeft == 0) {
                    folder++
                    if (folder >= streams.folders.size) throw IOException("7z: more files than the archive holds")
                    partsLeft = streams.folders[folder].parts
                    if (partsLeft > 0) unpacked = unpack(folder)
                }
                partsLeft--
                entry = Part(unpacked!!, next.size, next.crc)
            }
            return next
        }
    private val skipped = ByteArray(8192)

    /** The entry's next byte, -1 at its end. */
    fun read(): Int = entry?.read() ?: -1
    fun read(b: ByteArray): Int = read(b, 0, b.size)
    fun read(b: ByteArray, off: Int, len: Int): Int = if (len == 0) 0 else entry?.read(b, off, len) ?: -1

    override fun close() {
        entry = null
        unpacked = null
        data.close()
    }

    /** One file's bytes of a folder that holds several, checked at the end. */
    private class Part(private val source: InputStream, private var left: Long, private val expected: Int?) : InputStream() {
        private val crc = PlainCrc32()
        init { check() }
        private fun check() {
            if (left == 0L && expected != null && crc.value != expected) throw IOException("7z: checksum verification failed")
        }
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left == 0L) return -1
            val n = source.read(b, off, minOf(left, len.toLong()).toInt())
            if (n < 0) throw EOFException("7z: the archive ends early")
            crc.update(b, off, n)
            left -= n
            check()
            return n
        }
    }

    /** Some bytes of the file itself. */
    private inner class Slice(private var from: Long, private var left: Long) : InputStream() {
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            data.seek(from)
            val n = data.read(b, off, minOf(left, len.toLong()).toInt())
            if (n > 0) { from += n; left -= n }
            return n
        }
    }

    private class Delta(private val source: InputStream, private val distance: Int) : InputStream() {
        private val before = ByteArray(distance)
        private var i = 0
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = source.read(b, off, len)
            for (k in off until off + n) {
                b[k] = (b[k] + before[i]).toByte()
                before[i] = b[k]
                if (++i == distance) i = 0
            }
            return n
        }
    }

    private fun unpack(index: Int): InputStream {
        val f = streams.folders[index]
        // Every folder here reads one packed stream, so its number is the folder's own.
        var position = 32 + streams.packedAt
        for (i in 0 until index) position += streams.packed[i]
        return unpack(f, position, streams.packed[index])
    }

    private fun unpack(f: Folder, position: Long, size: Long): InputStream {
        fun output(coder: Int): InputStream {
            val from = f.binds[coder]
            val input = if (from != null) output(from) else BufferedInputStream(Slice(position, size), 65536)
            val c = f.coders[coder]
            val p = c.properties
            return when (c.method) {
                0L -> input
                0x03L -> Delta(input, (p.getOrElse(0) { 0 }.toInt() and 0xFF) + 1)
                0x21L -> {
                    val bits = p.firstOrNull()?.toInt()?.and(0xFF) ?: throw IOException("7z: LZMA2 without its properties")
                    if (bits > 40) throw IOException("7z: bad LZMA2 properties")
                    val dictionary = if (bits == 40) 0xFFFFFFFFL else (2L or (bits.toLong() and 1)) shl (bits / 2 + 11)
                    Lzma2InputStream(input, window(dictionary, f.sizes[coder]))
                }
                0x030101L -> {
                    if (p.size < 5) throw IOException("7z: LZMA without its properties")
                    val dictionary = (0..3).fold(0L) { a, i -> a or ((p[1 + i].toLong() and 0xFF) shl (8 * i)) }
                    LzmaInputStream(input, p[0].toInt() and 0xFF, window(dictionary, f.sizes[coder]), f.sizes[coder])
                }
                0x040108L -> InflaterInputStream(input, Inflater(true))
                0x06F10701L -> throw PasswordRequiredException(fileName)
                else -> throw IOException("7z: unsupported compression method ${methodName(c.method)}")
            }
        }
        return output(f.last)
    }

    /** No window need be larger than what is unpacked: 7-Zip asks for its level's size whatever the files' is. */
    private fun window(dictionary: Long, unpacked: Long): Int {
        val size = minOf(dictionary, maxOf(unpacked, 4096L))
        if (size > 512L * 1024 * 1024) throw IOException("7z: a dictionary of ${size / 1024 / 1024} MB is too large to unpack here")
        return size.toInt()
    }

    private fun methodName(method: Long) = when (method) {
        0x040202L -> "BZIP2"
        0x030401L -> "PPMD"
        0x04L, 0x03030103L -> "BCJ"
        0x0303011BL -> "BCJ2"
        else -> method.toString(16)
    }

    // --- The header

    private class Bytes(private val b: ByteArray) {
        var pos = 0
        fun left() = b.size - pos
        fun byte(): Int { if (pos >= b.size) throw IOException("7z: the header ends early"); return b[pos++].toInt() and 0xFF }
        fun bytes(n: Int): ByteArray {
            if (n < 0 || n > left()) throw IOException("7z: the header ends early")
            pos += n
            return b.copyOfRange(pos - n, pos)
        }
        fun int(): Int = byte() or (byte() shl 8) or (byte() shl 16) or (byte() shl 24)

        /** A number whose first byte says by its leading ones how many follow. */
        fun number(): Long {
            val first = byte()
            var mask = 0x80
            var value = 0L
            for (i in 0 until 8) {
                if (first and mask == 0) return value or ((first and (mask - 1)).toLong() shl (8 * i))
                value = value or (byte().toLong() shl (8 * i))
                mask = mask shr 1
            }
            return value
        }
        fun count(): Int {
            val n = number()
            if (n < 0 || n > 10_000_000) throw IOException("7z: corrupt header")
            return n.toInt()
        }
        fun bits(n: Int): BooleanArray {
            val out = BooleanArray(n)
            var mask = 0
            var cur = 0
            for (i in 0 until n) {
                if (mask == 0) { mask = 0x80; cur = byte() }
                out[i] = cur and mask != 0
                mask = mask shr 1
            }
            return out
        }
        fun allOrBits(n: Int): BooleanArray = if (byte() != 0) BooleanArray(n) { true } else bits(n)
        fun crcs(n: Int): List<Int?> = allOrBits(n).map { if (it) int() else null }
    }

    private fun open() {
        val head = ByteArray(32)
        if (length < 32) throw IOException("Bad 7z signature: the file is too short")
        data.readFully(head)
        if (!SIGNATURE.indices.all { head[it] == SIGNATURE[it] }) throw IOException("Bad 7z signature")
        val start = Bytes(head).apply { pos = 8 }
        val startCrc = start.int()
        if (PlainCrc32.of(head, 12, 20) != startCrc) throw IOException("7z: the start of the header is corrupt")
        fun long() = (start.int().toLong() and 0xFFFFFFFFL) or (start.int().toLong() shl 32)
        val offset = long()
        val size = long()
        val crc = start.int()
        if (size == 0L) return
        if (offset < 0 || size < 0 || size > Int.MAX_VALUE || offset > length - 32 - size) throw IOException("7z: the archive is cut short")
        data.seek(32 + offset)
        var header = ByteArray(size.toInt()).also { data.readFully(it) }
        if (PlainCrc32.of(header, 0, header.size) != crc) throw IOException("7z: the header is corrupt")
        var bytes = Bytes(header)
        var id = bytes.byte()
        while (id == ENCODED_HEADER) {
            val packed = streams(bytes)
            val f = packed.folders.firstOrNull() ?: throw IOException("7z: corrupt header")
            if (f.size > 256L * 1024 * 1024) throw IOException("7z: the header is too large")
            header = unpack(f, 32 + packed.packedAt, packed.packed[0]).readNBytes(f.size.toInt())
            if (header.size.toLong() != f.size || f.crc != null && PlainCrc32.of(header, 0, header.size) != f.crc) {
                throw IOException("7z: the header is corrupt")
            }
            bytes = Bytes(header)
            id = bytes.byte()
        }
        if (id != HEADER) throw IOException("Broken or unsupported archive: no Header")
        id = bytes.byte()
        if (id == ARCHIVE_PROPERTIES) {
            while (bytes.byte() != END) bytes.bytes(bytes.count())
            id = bytes.byte()
        }
        if (id == ADDITIONAL_STREAMS) throw IOException("Additional streams unsupported")
        if (id == MAIN_STREAMS) {
            streams = streams(bytes)
            id = bytes.byte()
        }
        if (id == FILES) files(bytes)
    }

    private fun streams(b: Bytes): Streams {
        val out = Streams()
        var id = b.byte()
        if (id == PACK_INFO) {
            out.packedAt = b.number()
            val n = b.count()
            id = b.byte()
            if (id == SIZE) {
                out.packed = LongArray(n) { b.number() }
                id = b.byte()
            }
            if (id == CRC) {
                b.crcs(n)
                id = b.byte()
            }
            if (id != END) throw IOException("Badly terminated PackInfo ($id)")
            id = b.byte()
        }
        if (id == UNPACK_INFO) {
            if (b.byte() != FOLDER) throw IOException("Expected kFolder")
            val n = b.count()
            if (b.byte() != 0) throw IOException("External unsupported")
            out.folders = List(n) { folder(b) }
            if (b.byte() != CODERS_UNPACK_SIZE) throw IOException("Expected kCodersUnpackSize")
            for (f in out.folders) f.sizes = LongArray(f.coders.size) { b.number() }
            id = b.byte()
            if (id == CRC) {
                b.crcs(n).forEachIndexed { i, crc -> out.folders[i].crc = crc }
                id = b.byte()
            }
            if (id != END) throw IOException("Badly terminated UnpackInfo")
            id = b.byte()
        }
        var parts: List<Long>? = null
        var crcs: List<Int?>? = null
        if (id == SUBSTREAMS_INFO) {
            id = b.byte()
            if (id == NUM_UNPACK_STREAM) {
                for (f in out.folders) f.parts = b.count()
                id = b.byte()
            }
            val sizes = ArrayList<Long>()
            for (f in out.folders) {
                if (f.parts == 0) continue
                var sum = 0L
                if (id == SIZE) repeat(f.parts - 1) { val s = b.number(); sizes.add(s); sum += s }
                if (sum < 0 || sum > f.size) throw IOException("7z: corrupt header")
                sizes.add(f.size - sum)
            }
            parts = sizes
            if (id == SIZE) id = b.byte()
            val missing = out.folders.sumOf { if (it.parts == 1 && it.crc != null) 0 else it.parts }
            var told: List<Int?> = List(missing) { null }
            while (id != END) {
                if (id == CRC) told = b.crcs(missing) else b.bytes(b.count())
                id = b.byte()
            }
            var next = 0
            crcs = out.folders.flatMap { f -> if (f.parts == 1 && f.crc != null) listOf(f.crc) else List(f.parts) { told[next++] } }
            id = b.byte()
        }
        out.sizes = parts ?: out.folders.map { it.size }
        out.crcs = crcs ?: out.folders.map { it.crc }
        if (id != END) throw IOException("Badly terminated StreamsInfo")
        if (out.packed.size < out.folders.size) throw IOException("7z: corrupt header")
        return out
    }

    private fun folder(b: Bytes): Folder {
        val coders = ArrayList<Coder>()
        repeat(b.count()) {
            val flags = b.byte()
            var method = 0L
            for (x in b.bytes(flags and 0xF)) method = (method shl 8) or (x.toLong() and 0xFF)
            if (flags and 0x10 != 0 && (b.number() != 1L || b.number() != 1L)) {
                throw IOException("7z: unsupported compression method ${methodName(method)}")
            }
            val properties = if (flags and 0x20 != 0) b.bytes(b.count()) else ByteArray(0)
            if (flags and 0x80 != 0) throw IOException("Alternative methods are unsupported, please report.")
            coders.add(Coder(method, properties))
        }
        if (coders.isEmpty()) throw IOException("7z: corrupt header")
        // Input of one coder, output of another: read in turn.
        val binds = HashMap<Int, Int>()
        repeat(coders.size - 1) {
            val input = b.count()
            val output = b.count()
            if (input !in coders.indices || output !in coders.indices || input == output) throw IOException("7z: corrupt header")
            binds[input] = output
        }
        if (binds.size != coders.size - 1 || binds.values.toSet().size != binds.size) throw IOException("7z: corrupt header")
        return Folder(coders, binds, coders.indices.first { it !in binds.keys })
    }

    private fun files(b: Bytes) {
        val n = b.count()
        val all = List(n) { SevenZArchiveEntry() }
        var emptyStream = BooleanArray(n)
        var emptyFile: BooleanArray? = null
        while (true) {
            val type = b.byte()
            if (type == END) break
            val size = b.count()
            val next = b.pos + size
            when (type) {
                EMPTY_STREAM -> emptyStream = b.bits(n)
                EMPTY_FILE -> emptyFile = b.bits(emptyStream.count { it })
                NAMES -> {
                    if (b.byte() != 0) throw IOException("Not implemented: external names")
                    val text = b.bytes(size - 1)
                    val name = StringBuilder()
                    var file = 0
                    for (i in 0 until text.size - 1 step 2) {
                        val c = (text[i].toInt() and 0xFF) or ((text[i + 1].toInt() and 0xFF) shl 8)
                        if (c != 0) { name.append(c.toChar()); continue }
                        if (file >= n) throw IOException("7z: corrupt header")
                        all[file++].name = name.toString()
                        name.setLength(0)
                    }
                    if (file != n) throw IOException("Error parsing file names")
                }
            }
            if (next < b.pos) throw IOException("7z: corrupt header")
            b.bytes(next - b.pos)
        }
        var stream = 0
        var empty = 0
        for ((i, e) in all.withIndex()) {
            if (emptyStream[i]) {
                e.isDirectory = emptyFile?.get(empty) != true
                empty++
            } else {
                if (stream >= streams.sizes.size) throw IOException("Archive contains file with streams but no subStreamsInfo")
                e.stream = true
                e.size = streams.sizes[stream]
                e.crc = streams.crcs[stream++]
            }
        }
        list.addAll(all)
    }

    companion object {
        fun builder(): Builder = Builder()

        fun matches(signature: ByteArray, length: Int): Boolean =
            length >= SIGNATURE.size && SIGNATURE.indices.all { signature[it] == SIGNATURE[it] }

        private val SIGNATURE = byteArrayOf('7'.code.toByte(), 'z'.code.toByte(), 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
        private const val END = 0
        private const val HEADER = 1
        private const val ARCHIVE_PROPERTIES = 2
        private const val ADDITIONAL_STREAMS = 3
        private const val MAIN_STREAMS = 4
        private const val FILES = 5
        private const val PACK_INFO = 6
        private const val UNPACK_INFO = 7
        private const val SUBSTREAMS_INFO = 8
        private const val SIZE = 9
        private const val CRC = 10
        private const val FOLDER = 11
        private const val CODERS_UNPACK_SIZE = 12
        private const val NUM_UNPACK_STREAM = 13
        private const val EMPTY_STREAM = 14
        private const val EMPTY_FILE = 15
        private const val NAMES = 17
        private const val ENCODED_HEADER = 23
    }
}
