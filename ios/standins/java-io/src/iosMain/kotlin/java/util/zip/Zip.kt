package java.util.zip

import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.nio.charset.StandardCharsets
import java.nio.checkBounds
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Enumeration
import tf.tryptify.io.Lock

open class ZipEntry(val name: String) {
    init { require(name.length <= 0xFFFF) { "entry name too long" } }

    constructor(e: ZipEntry) : this(e.name) {
        size = e.size
        compressedSize = e.compressedSize
        crc = e.crc
        method = e.method
        time = e.time
        extra = e.extra
        comment = e.comment
    }

    /** -1 while it is not known: a streamed entry says its size after its data. */
    var size: Long = -1
    var compressedSize: Long = -1
    var crc: Long = -1

    /** [STORED], [DEFLATED], or -1 when it was not said. */
    var method: Int = -1

    /** Milliseconds since 1970, -1 when it was not said. A ZIP keeps the clock's time, to two seconds. */
    var time: Long = -1
    var extra: ByteArray? = null
    var comment: String? = null
    val isDirectory: Boolean get() = name.endsWith("/")

    internal var flags = 0
    internal var offset = 0L

    override fun toString(): String = name
    override fun hashCode(): Int = name.hashCode()

    companion object {
        const val STORED = 0
        const val DEFLATED = 8
    }
}

private const val LOCAL = 0x04034b50
private const val CENTRAL = 0x02014b50
private const val END = 0x06054b50
private const val END64 = 0x06064b50
private const val LOCATOR64 = 0x07064b50
private const val DESCRIPTOR = 0x08074b50
private const val FOUR_GB = 0xFFFFFFFFL

private fun u16(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
private fun s32(b: ByteArray, i: Int): Int = u16(b, i) or (u16(b, i + 2) shl 16)
private fun u32(b: ByteArray, i: Int): Long = s32(b, i).toLong() and FOUR_GB
private fun s64(b: ByteArray, i: Int): Long = u32(b, i) or (u32(b, i + 4) shl 32)

private fun fromDos(stamp: Long): Long {
    val d = (stamp shr 16).toInt()
    val t = (stamp and 0xFFFF).toInt()
    return try {
        LocalDateTime.of(1980 + (d shr 9), (d shr 5) and 15, d and 31, t shr 11, (t shr 5) and 63, minOf((t and 31) * 2, 59))
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    } catch (_: java.time.DateTimeException) {
        -1
    }
}

private fun toDos(time: Long): Long {
    val t = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(time), ZoneId.systemDefault())
    if (t.year < 1980) return (1L shl 21) or (1L shl 16)
    return (((t.year - 1980).toLong() shl 25) or (t.monthValue.toLong() shl 21) or (t.dayOfMonth.toLong() shl 16) or
        (t.hour.toLong() shl 11) or (t.minute.toLong() shl 5) or (t.second.toLong() shr 1)) and FOUR_GB
}

/** Sizes of 4 GB and more are in an extra field of their own, each only where the short one is full. */
private fun readZip64(e: ZipEntry, extra: ByteArray, withOffset: Boolean) {
    var i = 0
    while (i + 4 <= extra.size) {
        val tag = u16(extra, i)
        val end = i + 4 + u16(extra, i + 2)
        if (end > extra.size) return
        if (tag == 1) {
            var p = i + 4
            if (e.size == FOUR_GB && p + 8 <= end) { e.size = s64(extra, p); p += 8 }
            if (e.compressedSize == FOUR_GB && p + 8 <= end) { e.compressedSize = s64(extra, p); p += 8 }
            if (withOffset && e.offset == FOUR_GB && p + 8 <= end) e.offset = s64(extra, p)
        }
        i = end
    }
}

private fun nameOf(bytes: ByteArray, flags: Int, charset: Charset): String {
    val named = if (flags and 0x800 != 0) StandardCharsets.UTF_8 else charset
    // Text in no known charset is still a file: Android refuses it in UTF-8, as is done here.
    return try {
        val out = StringBuilder(bytes.size)
        named.decode(bytes, 0, bytes.size, true, out, java.nio.charset.OnError(java.nio.charset.CodingErrorAction.REPORT, java.nio.charset.CodingErrorAction.REPORT, ""))
        out.toString()
    } catch (e: CharacterCodingException) {
        throw ZipException("invalid LOC header (bad entry name)")
    }
}

/** A ZIP read from front to back, each file as it comes. */
open class ZipInputStream(source: InputStream, private val charset: Charset = StandardCharsets.UTF_8) :
    InflaterInputStream(PushbackInputStream(source, 8192), Inflater(true), 8192) {
    init { ownsInflater = true }

    private val source: PushbackInputStream get() = `in` as PushbackInputStream
    private val crc = CRC32()
    private var entry: ZipEntry? = null
    private var entryDone = true
    private var storedLeft = 0L
    private val head = ByteArray(30)

    val nextEntry: ZipEntry?
        get() {
            ensureOpen()
            if (entry != null) closeEntry()
            crc.reset()
            inf.reset()
            val e = header()
            entry = e
            entryDone = e == null
            if (e != null && e.method == ZipEntry.STORED) storedLeft = e.size
            return e
        }

    fun closeEntry() {
        ensureOpen()
        val b = ByteArray(8192)
        while (read(b, 0, b.size) != -1) Unit
        entryDone = true
    }

    override fun available(): Int { ensureOpen(); return if (entryDone) 0 else 1 }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        ensureOpen()
        checkBounds(off, len, b.size)
        if (len == 0) return 0
        val e = entry ?: return -1
        if (entryDone) return -1
        if (e.method == ZipEntry.DEFLATED) {
            val n = super.read(b, off, len)
            if (n > 0) { crc.update(b, off, n); return n }
            finishDeflated(e)
        } else {
            if (storedLeft > 0) {
                val n = source.read(b, off, minOf(storedLeft, len.toLong()).toInt())
                if (n < 0) throw EOFException("unexpected EOF")
                storedLeft -= n
                crc.update(b, off, n)
                if (storedLeft == 0L && crc.value != e.crc) {
                    throw ZipException("invalid entry CRC (expected 0x${e.crc.toString(16)} but got 0x${crc.value.toString(16)})")
                }
                return n
            }
        }
        entryDone = true
        entry = null
        return -1
    }

    private fun finishDeflated(e: ZipEntry) {
        // What was read past the end of the data belongs to what follows.
        val left = inf.remaining
        if (left > 0) source.unread(buf, this.len - left, left)
        if (e.flags and 8 != 0) {
            val d = ByteArray(24)
            fully(d, 0, 4)
            var at = 0
            // The mark before a descriptor may be left out.
            if (s32(d, 0) == DESCRIPTOR) { fully(d, 4, 4); at = 4 }
            e.crc = u32(d, at)
            val wide = inf.bytesRead > FOUR_GB || inf.bytesWritten > FOUR_GB
            if (wide) {
                fully(d, at + 4, 16)
                e.compressedSize = s64(d, at + 4)
                e.size = s64(d, at + 12)
            } else {
                fully(d, at + 4, 8)
                e.compressedSize = u32(d, at + 4)
                e.size = u32(d, at + 8)
            }
        }
        if (e.size != inf.bytesWritten) throw ZipException("invalid entry size (expected ${e.size} but got ${inf.bytesWritten} bytes)")
        if (e.compressedSize != inf.bytesRead) {
            throw ZipException("invalid entry compressed size (expected ${e.compressedSize} but got ${inf.bytesRead} bytes)")
        }
        if (e.crc != crc.value) throw ZipException("invalid entry CRC (expected 0x${e.crc.toString(16)} but got 0x${crc.value.toString(16)})")
    }

    private fun fully(b: ByteArray, off: Int, len: Int) {
        if (source.readNBytes(b, off, len) < len) throw EOFException()
    }

    private fun header(): ZipEntry? {
        if (source.readNBytes(head, 0, 30) < 30 || s32(head, 0) != LOCAL) return null
        val flags = u16(head, 6)
        if (flags and 1 != 0) throw ZipException("encrypted ZIP entry not supported")
        val name = ByteArray(u16(head, 26))
        fully(name, 0, name.size)
        val extra = ByteArray(u16(head, 28))
        fully(extra, 0, extra.size)
        val e = ZipEntry(nameOf(name, flags, charset))
        e.flags = flags
        e.method = u16(head, 8)
        e.time = fromDos(u32(head, 10))
        if (extra.isNotEmpty()) e.extra = extra
        if (e.method != ZipEntry.DEFLATED && e.method != ZipEntry.STORED) throw ZipException("invalid compression method")
        if (flags and 8 != 0) {
            // The sizes come after the data, and only deflated data shows where it ends.
            if (e.method != ZipEntry.DEFLATED) throw ZipException("only DEFLATED entries can have EXT descriptor")
        } else {
            e.crc = u32(head, 14)
            e.compressedSize = u32(head, 18)
            e.size = u32(head, 22)
            readZip64(e, extra, withOffset = false)
        }
        return e
    }
}

/** A ZIP opened by its table of contents, for files wanted in any order. */
class ZipFile(file: File, private val charset: Charset = StandardCharsets.UTF_8) : Closeable {
    constructor(name: String) : this(File(name))

    val name: String = file.path
    private val data = RandomAccessFile(file, "r")
    private val lock = Lock()
    private var closed = false
    private val all = LinkedHashMap<String, ZipEntry>()

    /** What stands before the ZIP itself, in a file with something put in front. */
    private var before = 0L

    init {
        try {
            open()
        } catch (e: Throwable) {
            data.close()
            if (e is IOException) throw e
            throw ZipException("${file.path} is not a readable ZIP file")
        }
    }

    private fun open() {
        val length = data.length()
        if (length < 22) throw ZipException("zip END header not found")
        val tail = ByteArray(minOf(length, 22L + 0xFFFF).toInt())
        val tailAt = length - tail.size
        data.seek(tailAt)
        data.readFully(tail)
        var i = tail.size - 22
        while (i >= 0 && !(s32(tail, i) == END && i + 22 + u16(tail, i + 20) <= tail.size)) i--
        if (i < 0) throw ZipException("zip END header not found")
        val endAt = tailAt + i
        var count = u16(tail, i + 10).toLong()
        var size = u32(tail, i + 12)
        var offset = u32(tail, i + 16)
        var directoryEnd = endAt
        if ((count == 0xFFFFL || size == FOUR_GB || offset == FOUR_GB) && endAt >= 20) {
            val locator = at(endAt - 20, 20)
            if (s32(locator, 0) == LOCATOR64) {
                val end64At = s64(locator, 8)
                val end = at(end64At, 56)
                if (s32(end, 0) == END64) {
                    count = s64(end, 32)
                    size = s64(end, 40)
                    offset = s64(end, 48)
                    directoryEnd = end64At
                }
            }
        }
        val start = directoryEnd - size
        if (size < 0 || start < 0) throw ZipException("invalid END header (bad central directory size)")
        before = start - offset
        if (before < 0) throw ZipException("invalid END header (bad central directory offset)")
        if (size > Int.MAX_VALUE) throw ZipException("invalid END header (central directory size too large)")
        val table = at(start, size.toInt())
        var p = 0
        while (p + 46 <= table.size) {
            if (s32(table, p) != CENTRAL) throw ZipException("invalid CEN header (bad signature)")
            val flags = u16(table, p + 8)
            val nameEnd = p + 46 + u16(table, p + 28)
            val extraEnd = nameEnd + u16(table, p + 30)
            val commentEnd = extraEnd + u16(table, p + 32)
            if (commentEnd > table.size) throw ZipException("invalid CEN header (bad header size)")
            val e = ZipEntry(nameOf(table.copyOfRange(p + 46, nameEnd), flags, charset))
            e.flags = flags
            e.method = u16(table, p + 10)
            e.time = fromDos(u32(table, p + 12))
            e.crc = u32(table, p + 16)
            e.compressedSize = u32(table, p + 20)
            e.size = u32(table, p + 24)
            e.offset = u32(table, p + 42)
            if (extraEnd > nameEnd) e.extra = table.copyOfRange(nameEnd, extraEnd).also { readZip64(e, it, withOffset = true) }
            if (commentEnd > extraEnd) e.comment = StandardCharsets.UTF_8.string(table, extraEnd, commentEnd - extraEnd)
            if (e.name !in all) all[e.name] = e
            p = commentEnd
        }
        if (p != table.size) throw ZipException("invalid END header (bad central directory size)")
    }

    private fun at(position: Long, size: Int): ByteArray {
        if (position < 0) throw ZipException("invalid offset")
        data.seek(position)
        val b = ByteArray(size)
        try {
            data.readFully(b)
        } catch (_: EOFException) {
            throw ZipException("the file ends early")
        }
        return b
    }

    private fun ensureOpen() { if (closed) throw IllegalStateException("zip file closed") }

    fun size(): Int { ensureOpen(); return all.size }
    fun entries(): Enumeration<ZipEntry> {
        ensureOpen()
        val each = all.values.toList().iterator()
        return object : Enumeration<ZipEntry> {
            override fun hasMoreElements(): Boolean { ensureOpen(); return each.hasNext() }
            override fun nextElement(): ZipEntry { ensureOpen(); return each.next() }
        }
    }

    /** A folder is found by its name without the "/" too. */
    fun getEntry(name: String): ZipEntry? { ensureOpen(); return all[name] ?: all["$name/"] }

    fun getInputStream(entry: ZipEntry): InputStream {
        ensureOpen()
        // The JDK gives null, which no caller here is ready for.
        val e = all[entry.name] ?: throw ZipException("no entry ${entry.name}")
        if (e.flags and 1 != 0) throw ZipException("encrypted ZIP entry not supported")
        val head = lock.with { at(before + e.offset, 30) }
        if (s32(head, 0) != LOCAL) throw ZipException("invalid LOC header (bad signature)")
        val raw = Raw(before + e.offset + 30 + u16(head, 26) + u16(head, 28), e.compressedSize)
        return when (e.method) {
            ZipEntry.STORED -> raw
            ZipEntry.DEFLATED -> InflaterInputStream(raw, Inflater(true), 16384).also { it.ownsInflater = true }
            else -> throw ZipException("invalid compression method")
        }
    }

    /** One file's bytes as they are in the ZIP. Several may be read in turn: each knows its own place. */
    private inner class Raw(private var position: Long, private var left: Long) : InputStream() {
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            checkBounds(off, len, b.size)
            if (len == 0) return 0
            if (left <= 0) return -1
            val n = lock.with {
                if (closed) throw IOException("ZipFile closed")
                data.seek(position)
                data.read(b, off, minOf(left, len.toLong()).toInt())
            }
            if (n < 0) throw EOFException("Unexpected end of ZIP file")
            position += n
            left -= n
            return n
        }
        override fun available(): Int = minOf(left, Int.MAX_VALUE.toLong()).toInt()
        override fun skip(n: Long): Long { val k = n.coerceIn(0, left); position += k; left -= k; return k }
    }

    override fun close() = lock.with {
        if (!closed) { closed = true; data.close() }
    }
}

/** Writes a ZIP from front to back. A deflated file's sizes come after its data, as the JDK writes them. */
open class ZipOutputStream(out: OutputStream, private val charset: Charset = StandardCharsets.UTF_8) :
    DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true), 8192) {
    init { ownsDeflater = true }

    private class Written(val e: ZipEntry, val name: ByteArray, val offset: Long, val stamp: Long)

    private val entries = ArrayList<Written>()
    private val names = HashSet<String>()
    private var current: Written? = null
    private val crc = CRC32()
    private var written = 0L
    private var total = 0L
    private var defaultMethod = ZipEntry.DEFLATED
    private var comment = ByteArray(0)
    private var ended = false

    fun setMethod(method: Int) {
        require(method == ZipEntry.DEFLATED || method == ZipEntry.STORED) { "invalid compression method" }
        defaultMethod = method
    }
    fun setLevel(level: Int) = def.setLevel(level)
    fun setComment(comment: String?) { this.comment = comment?.let { charset.bytesOf(it) } ?: ByteArray(0) }

    private fun send(b: ByteArray, off: Int = 0, len: Int = b.size) { out.write(b, off, len); total += len }

    private class Record {
        private val out = java.io.ByteArrayOutputStream(64)
        fun two(v: Int) = apply { out.write(v); out.write(v ushr 8) }
        fun four(v: Long) = apply { for (i in 0 until 4) out.write((v ushr (8 * i)).toInt()) }
        fun eight(v: Long) = apply { for (i in 0 until 8) out.write((v ushr (8 * i)).toInt()) }
        fun bytes(b: ByteArray) = apply { out.write(b) }
        fun done(): ByteArray = out.toByteArray()
    }

    fun putNextEntry(e: ZipEntry) {
        if (ended) throw IOException("Stream closed")
        closeEntry()
        if (e.time == -1L) e.time = java.lang.System.currentTimeMillis()
        if (e.method == -1) e.method = defaultMethod
        if (e.method == ZipEntry.STORED) {
            if (e.size == -1L) e.size = e.compressedSize else if (e.compressedSize == -1L) e.compressedSize = e.size
            if (e.size != e.compressedSize) throw ZipException("STORED entry where compressed != uncompressed size")
            if (e.size == -1L || e.crc == -1L) throw ZipException("STORED entry missing size, compressed size, or crc-32")
        }
        if (!names.add(e.name)) throw ZipException("duplicate entry: ${e.name}")
        val name = charset.bytesOf(e.name)
        // Bit 11 says the name is UTF-8, bit 3 that the sizes follow the data.
        e.flags = (if (e.method == ZipEntry.DEFLATED) 8 else 0) or
            (if (charset == StandardCharsets.UTF_8 && name.any { it < 0 }) 0x800 else 0)
        val w = Written(e, name, total, toDos(e.time))
        entries.add(w)
        current = w
        val stored = e.method == ZipEntry.STORED
        send(
            Record().four(LOCAL.toLong()).two(if (stored) 10 else 20).two(e.flags).two(e.method).four(w.stamp)
                .four(if (stored) e.crc else 0).four(if (stored) e.compressedSize else 0).four(if (stored) e.size else 0)
                .two(name.size).two(0).bytes(name).done(),
        )
        crc.reset()
        written = 0
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        checkBounds(off, len, b.size)
        if (ended) throw IOException("Stream closed")
        if (len == 0) return
        val e = current?.e ?: throw ZipException("no current ZIP entry")
        if (e.method == ZipEntry.DEFLATED) {
            super.write(b, off, len)
        } else {
            written += len
            if (written > e.size) throw ZipException("attempt to write past end of STORED entry")
            send(b, off, len)
        }
        crc.update(b, off, len)
    }

    override fun deflate() {
        val n = def.deflate(buf, 0, buf.size)
        if (n > 0) send(buf, 0, n)
    }

    fun closeEntry() {
        val e = current?.e ?: return
        if (e.method == ZipEntry.DEFLATED) {
            def.finish()
            while (!def.finished()) deflate()
            e.size = def.bytesRead
            e.compressedSize = def.bytesWritten
            e.crc = crc.value
            val r = Record().four(DESCRIPTOR.toLong()).four(e.crc)
            if (e.size >= FOUR_GB || e.compressedSize >= FOUR_GB) r.eight(e.compressedSize).eight(e.size)
            else r.four(e.compressedSize).four(e.size)
            send(r.done())
            def.reset()
        } else {
            if (written != e.size) throw ZipException("invalid entry size (expected ${e.size} but got $written bytes)")
            if (crc.value != e.crc) {
                throw ZipException("invalid entry crc-32 (expected 0x${e.crc.toString(16)} but got 0x${crc.value.toString(16)})")
            }
        }
        current = null
    }

    override fun finish() {
        if (ended) return
        closeEntry()
        ended = true
        val start = total
        for (w in entries) {
            val e = w.e
            val wide = Record()
            if (e.size >= FOUR_GB) wide.eight(e.size)
            if (e.compressedSize >= FOUR_GB) wide.eight(e.compressedSize)
            if (w.offset >= FOUR_GB) wide.eight(w.offset)
            val fields = wide.done()
            val extra = if (fields.isEmpty()) fields else Record().two(1).two(fields.size).bytes(fields).done()
            val comment = e.comment?.let { charset.bytesOf(it) } ?: ByteArray(0)
            val version = if (extra.isNotEmpty()) 45 else if (e.method == ZipEntry.STORED) 10 else 20
            send(
                Record().four(CENTRAL.toLong()).two(version).two(version).two(e.flags).two(e.method).four(w.stamp).four(e.crc)
                    .four(minOf(e.compressedSize, FOUR_GB)).four(minOf(e.size, FOUR_GB))
                    .two(w.name.size).two(extra.size).two(comment.size).two(0).two(0).four(0).four(minOf(w.offset, FOUR_GB))
                    .bytes(w.name).bytes(extra).bytes(comment).done(),
            )
        }
        val size = total - start
        if (entries.size >= 0xFFFF || size >= FOUR_GB || start >= FOUR_GB) {
            val at = total
            send(
                Record().four(END64.toLong()).eight(44).two(45).two(45).four(0).four(0).eight(entries.size.toLong())
                    .eight(entries.size.toLong()).eight(size).eight(start).done(),
            )
            send(Record().four(LOCATOR64.toLong()).four(0).eight(at).four(1).done())
        }
        val count = minOf(entries.size, 0xFFFF)
        send(
            Record().four(END.toLong()).two(0).two(0).two(count).two(count).four(minOf(size, FOUR_GB)).four(minOf(start, FOUR_GB))
                .two(comment.size).bytes(comment).done(),
        )
    }
}
