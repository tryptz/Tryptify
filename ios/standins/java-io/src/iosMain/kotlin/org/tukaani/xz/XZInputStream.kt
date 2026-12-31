package org.tukaani.xz

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import tf.tryptify.io.Lzma2InputStream
import tf.tryptify.io.PlainCrc32

open class XZIOException(message: String? = null) : IOException(message)
class XZFormatException(message: String = "Input is not in the XZ format") : XZIOException(message)
class CorruptedInputException(message: String = "Compressed data is corrupt") : XZIOException(message)
class UnsupportedOptionsException(message: String? = null) : XZIOException(message)
class MemoryLimitException(val memoryNeeded: Int, val memoryLimit: Int) :
    XZIOException("$memoryNeeded KiB of memory would be needed; limit was $memoryLimit KiB")

/**
 * An .xz file unpacked as it is read, for files packed with LZMA2 alone, which
 * is what `xz` and the app's build write. The checks in the file (CRC32,
 * CRC64 or SHA-256) are verified. [memoryLimit] is in KiB, -1 for none.
 */
class XZInputStream(source: InputStream, private val memoryLimit: Int = -1) : InputStream() {
    private var input: InputStream? = source
    private val counted = Counted(source)
    private var check = 0
    private var block: Block? = null
    private var ended = false
    private val records = ArrayList<Pair<Long, Long>>()

    init { header(first = true) }

    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (input == null) throw XZIOException("Stream closed")
        if (len == 0) return 0
        while (!ended) {
            val now = block ?: open() ?: continue
            val n = now.read(b, off, len)
            if (n > 0) return n
            records.add(now.unpaddedSize to now.size)
            block = null
        }
        return -1
    }

    override fun close() {
        input?.close()
        input = null
    }

    /** The next block, or null when the index came instead and the file was finished with. */
    private fun open(): Block? {
        val start = counted.count
        val size = counted.byte()
        if (size == 0) {
            index(start)
            // Another file may follow the first, after padding in fours.
            var zeros = 0
            while (true) {
                val c = counted.source.read()
                if (c < 0) { if (zeros % 4 != 0) throw CorruptedInputException(); ended = true; return null }
                if (c != 0) {
                    if (zeros % 4 != 0 || c != MAGIC[0].toInt() and 0xFF) throw CorruptedInputException("Garbage after a valid XZ Stream")
                    records.clear()
                    header(first = false)
                    return null
                }
                zeros++
            }
        }
        val head = ByteArray((size + 1) * 4)
        head[0] = size.toByte()
        counted.fully(head, 1, head.size - 1)
        checkCrc(head, head.size - 4)
        val fields = Fields(head, 1, head.size - 4)
        val flags = fields.byte()
        if (flags and 0x3C != 0) throw UnsupportedOptionsException("Unsupported options in XZ Block Header")
        val packed = if (flags and 0x40 != 0) fields.number() else -1L
        val plain = if (flags and 0x80 != 0) fields.number() else -1L
        if (flags and 3 != 0) throw UnsupportedOptionsException("Only LZMA2 without a filter before it is supported")
        val filter = fields.number()
        val length = fields.number()
        if (filter != 0x21L || length != 1L) throw UnsupportedOptionsException("Unknown Filter ID $filter")
        val bits = fields.byte()
        if (bits > 40) throw UnsupportedOptionsException("Unsupported LZMA2 properties")
        val dictionary = if (bits == 40) 0xFFFFFFFFL else (2L or (bits.toLong() and 1)) shl (bits / 2 + 11)
        if (dictionary > Int.MAX_VALUE - 15) throw UnsupportedOptionsException("LZMA2 dictionary is too big")
        val needed = (dictionary / 1024 + 104).toInt()
        if (memoryLimit in 0 until needed) throw MemoryLimitException(needed, memoryLimit)
        while (fields.left() > 0) if (fields.byte() != 0) throw UnsupportedOptionsException("Unsupported options in XZ Block Header")
        return Block(head.size, dictionary.toInt(), packed, plain).also { block = it }
    }

    private inner class Block(headerSize: Int, dictionary: Int, private val packed: Long, private val plain: Long) {
        private val start = counted.count - headerSize
        private val dataStart = counted.count
        private val data = Lzma2InputStream(counted, dictionary)
        private val sum = Check.of(check)
        var size = 0L
        var unpaddedSize = 0L

        fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = data.read(b, off, len)
            if (n > 0) {
                size += n
                if (plain in 0 until size) throw CorruptedInputException()
                sum?.update(b, off, n)
                return n
            }
            val packedSize = counted.count - dataStart
            if (packed >= 0 && packed != packedSize || plain >= 0 && plain != size) throw CorruptedInputException()
            while ((counted.count - dataStart) % 4 != 0L) if (counted.byte() != 0) throw CorruptedInputException()
            val stored = ByteArray(CHECK_SIZES[check])
            counted.fully(stored, 0, stored.size)
            if (sum != null && !sum.finish().contentEquals(stored)) throw CorruptedInputException("Integrity check (${sum.name}) does not match")
            unpaddedSize = dataStart - start + packedSize + stored.size
            return -1
        }
    }

    private fun header(first: Boolean) {
        val head = ByteArray(12)
        val from = if (first) 0 else 1
        head[0] = MAGIC[0]
        try {
            counted.fully(head, from, 12 - from)
        } catch (e: EOFException) {
            throw if (first) XZFormatException() else CorruptedInputException()
        }
        for (i in MAGIC.indices) if (head[i] != MAGIC[i]) throw XZFormatException()
        if (PlainCrc32.of(head, 6, 2) != little(head, 8)) throw CorruptedInputException("XZ Stream Header is corrupt")
        if (head[6].toInt() != 0 || head[7].toInt() !in 0..15) throw UnsupportedOptionsException("Unsupported options in XZ Stream Header")
        check = head[7].toInt()
        counted.count = 0
    }

    /** The list of blocks at the end, which must say what was read, and the footer after it. */
    private fun index(start: Long) {
        val crc = PlainCrc32()
        crc.update(0)
        fun byte(): Int = counted.byte().also { crc.update(it) }
        fun number(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                val b = byte()
                value = value or ((b.toLong() and 0x7F) shl shift)
                if (b and 0x80 == 0) return value
                shift += 7
                if (shift > 56) throw CorruptedInputException("XZ Index is corrupt")
            }
        }
        if (number() != records.size.toLong()) throw CorruptedInputException("XZ Index is corrupt")
        for ((packed, plain) in records) {
            if (number() != packed || number() != plain) throw CorruptedInputException("XZ Index is corrupt")
        }
        while ((counted.count - start) % 4 != 0L) if (byte() != 0) throw CorruptedInputException("XZ Index is corrupt")
        val four = ByteArray(4)
        counted.fully(four, 0, 4)
        if (little(four, 0) != crc.value) throw CorruptedInputException("XZ Index is corrupt")
        val indexSize = counted.count - start
        val foot = ByteArray(12)
        counted.fully(foot, 0, 12)
        if (foot[10] != 'Y'.code.toByte() || foot[11] != 'Z'.code.toByte() || PlainCrc32.of(foot, 4, 6) != little(foot, 0) ||
            (little(foot, 4).toLong() and 0xFFFFFFFFL) * 4 + 4 != indexSize || foot[8].toInt() != 0 || foot[9].toInt() != check
        ) {
            throw CorruptedInputException("XZ Stream Footer is corrupt")
        }
    }

    private class Fields(private val b: ByteArray, private var pos: Int, private val end: Int) {
        fun left() = end - pos
        fun byte(): Int { if (pos >= end) throw CorruptedInputException("XZ Block Header is corrupt"); return b[pos++].toInt() and 0xFF }
        fun number(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                val x = byte()
                value = value or ((x.toLong() and 0x7F) shl shift)
                if (x and 0x80 == 0) return value
                shift += 7
                if (shift > 56) throw CorruptedInputException("XZ Block Header is corrupt")
            }
        }
    }

    private class Counted(val source: InputStream) : InputStream() {
        var count = 0L
        fun byte(): Int { val c = read(); if (c < 0) throw EOFException(); return c }
        fun fully(b: ByteArray, off: Int, len: Int) { if (readNBytes(b, off, len) < len) throw EOFException() }
        override fun read(): Int { val c = source.read(); if (c >= 0) count++; return c }
        override fun read(b: ByteArray, off: Int, len: Int): Int { val n = source.read(b, off, len); if (n > 0) count += n; return n }
    }

    private companion object {
        val MAGIC = byteArrayOf(0xFD.toByte(), '7'.code.toByte(), 'z'.code.toByte(), 'X'.code.toByte(), 'Z'.code.toByte(), 0)
        val CHECK_SIZES = intArrayOf(0, 4, 4, 4, 8, 8, 8, 16, 16, 16, 32, 32, 32, 64, 64, 64)

        fun little(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
            ((b[i + 2].toInt() and 0xFF) shl 16) or (b[i + 3].toInt() shl 24)

        fun checkCrc(b: ByteArray, size: Int) {
            if (PlainCrc32.of(b, 0, size) != little(b, size)) throw CorruptedInputException("XZ Block Header is corrupt")
        }
    }
}

/** What a block's bytes are checked with; null for none, and for one the JDK library does not know either. */
private abstract class Check(val name: String) {
    abstract fun update(b: ByteArray, off: Int, len: Int)
    abstract fun finish(): ByteArray

    companion object {
        fun of(type: Int): Check? = when (type) {
            1 -> object : Check("CRC32") {
                private val crc = PlainCrc32()
                override fun update(b: ByteArray, off: Int, len: Int) = crc.update(b, off, len)
                override fun finish() = ByteArray(4) { (crc.value ushr (8 * it)).toByte() }
            }
            4 -> object : Check("CRC64") {
                private var crc = -1L
                override fun update(b: ByteArray, off: Int, len: Int) {
                    var c = crc
                    for (i in off until off + len) c = CRC64[(b[i].toInt() xor c.toInt()) and 0xFF] xor (c ushr 8)
                    crc = c
                }
                override fun finish() = ByteArray(8) { (crc.inv() ushr (8 * it)).toByte() }
            }
            10 -> object : Check("SHA-256") {
                private val sha = java.security.MessageDigest.getInstance("SHA-256")
                override fun update(b: ByteArray, off: Int, len: Int) = sha.update(b, off, len)
                override fun finish() = sha.digest()
            }
            else -> null
        }

        private val CRC64 = LongArray(256) { n ->
            var c = n.toLong()
            repeat(8) { c = if (c and 1L != 0L) (c ushr 1) xor -0x3693a86a2878f0beL else c ushr 1 }
            c
        }
    }
}
