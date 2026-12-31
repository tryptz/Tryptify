package tf.tryptify.io

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** The last [size] bytes unpacked, which a match copies from. */
internal class LzWindow(size: Int) {
    private val buffer = ByteArray(maxOf(size, 4096))
    private var head = 0

    /** How far back a match may reach: what was written since the last reset, at most the window. */
    private var full = 0

    /** Written and not given out yet. */
    private var pending = 0
    private var pendingLength = 0
    private var pendingDistance = 0

    val waiting: Int get() = pending
    val room: Int get() = buffer.size - pending
    val repeating: Boolean get() = pendingLength > 0

    fun reset() { full = 0 }
    fun isEmpty() = full == 0

    fun byteAt(distance: Int): Int {
        var i = head - distance - 1
        if (i < 0) i += buffer.size
        return buffer[i].toInt() and 0xFF
    }

    fun put(b: Int) {
        buffer[head] = b.toByte()
        if (++head == buffer.size) head = 0
        if (full < buffer.size) full++
        pending++
    }

    fun put(from: ByteArray, off: Int, len: Int) {
        var done = 0
        while (done < len) {
            val n = minOf(len - done, buffer.size - head)
            from.copyInto(buffer, head, off + done, off + done + n)
            head += n
            if (head == buffer.size) head = 0
            done += n
        }
        full = minOf(buffer.size.toLong(), full.toLong() + len).toInt()
        pending += len
    }

    /** Copies [length] bytes from [distance] back, as many as [limit] allows; the rest wait for [goOn]. */
    fun repeat(distance: Int, length: Int, limit: Int): Int {
        if (distance < 0 || distance >= full) throw IOException("LZMA: a match from before the start")
        pendingLength = length
        pendingDistance = distance
        return goOn(limit)
    }

    fun goOn(limit: Int): Int {
        val n = minOf(pendingLength, limit)
        var from = head - pendingDistance - 1
        if (from < 0) from += buffer.size
        for (i in 0 until n) {
            buffer[head] = buffer[from]
            if (++head == buffer.size) head = 0
            if (++from == buffer.size) from = 0
        }
        if (full < buffer.size) full = minOf(buffer.size, full + n)
        pending += n
        pendingLength -= n
        return n
    }

    fun take(out: ByteArray, off: Int, len: Int): Int {
        val n = minOf(len, pending)
        var from = head - pending
        if (from < 0) from += buffer.size
        val first = minOf(n, buffer.size - from)
        buffer.copyInto(out, off, from, from + first)
        if (first < n) buffer.copyInto(out, off + first, 0, n - first)
        pending -= n
        return n
    }
}

/** Where the range coder's bytes come from. */
internal interface ByteFeed {
    fun next(): Int
}

/** A stream read a block at a time, for a feed that must be fast. */
internal class StreamFeed(private val source: InputStream) : ByteFeed {
    private val buffer = ByteArray(8192)
    private var pos = 0
    private var count = 0

    override fun next(): Int {
        if (pos == count) {
            count = source.read(buffer, 0, buffer.size)
            pos = 0
            if (count <= 0) { count = 0; throw EOFException("LZMA: the data ends early") }
        }
        return buffer[pos++].toInt() and 0xFF
    }
}

/** One LZMA2 chunk, whole in memory. */
internal class ArrayFeed : ByteFeed {
    var bytes = ByteArray(0)
    var pos = 0
    var end = 0

    override fun next(): Int {
        if (pos >= end) throw IOException("LZMA2: a chunk ends early")
        return bytes[pos++].toInt() and 0xFF
    }
}

/**
 * The LZMA decoder: Igor Pavlov's specification, written out plainly. It
 * decodes into [window] and stops where it is told, so both a raw stream
 * (7z) and LZMA2's chunks (xz) use it.
 */
internal class LzmaDecoder(private val feed: ByteFeed, private val window: LzWindow) {
    private var range = 0
    private var code = 0

    private var lc = 0
    private var lpMask = 0
    private var pbMask = 0
    private var state = 0
    private var rep0 = 0
    private var rep1 = 0
    private var rep2 = 0
    private var rep3 = 0

    /** Bytes unpacked since the state was reset: what the position bits count. */
    private var position = 0

    /** Set at the marker that ends a stream of unknown length. */
    var ended = false
        private set

    private val isMatch = ShortArray(STATES shl 4)
    private val isRep = ShortArray(STATES)
    private val isRepG0 = ShortArray(STATES)
    private val isRepG1 = ShortArray(STATES)
    private val isRepG2 = ShortArray(STATES)
    private val isRep0Long = ShortArray(STATES shl 4)
    private var literals = ShortArray(0)
    private val slots = ShortArray(4 shl 6)
    private val special = ShortArray(115)
    private val align = ShortArray(16)
    private val lengths = Lengths()
    private val repLengths = Lengths()

    private class Lengths {
        val choice = ShortArray(2)
        val low = ShortArray(16 shl 3)
        val mid = ShortArray(16 shl 3)
        val high = ShortArray(256)
        fun reset() { choice.fill(HALF); low.fill(HALF); mid.fill(HALF); high.fill(HALF) }
    }

    /** The properties byte: (pb * 5 + lp) * 9 + lc. */
    fun properties(value: Int, lzma2: Boolean) {
        if (value !in 0..224) throw IOException("LZMA: bad properties")
        val rest = value / 9
        lc = value % 9
        val lp = rest % 5
        if (lzma2 && lc + lp > 4) throw IOException("LZMA2: bad properties")
        lpMask = (1 shl lp) - 1
        pbMask = (1 shl (rest / 5)) - 1
        val size = 0x300 shl (lc + lp)
        if (literals.size != size) literals = ShortArray(size)
        resetState()
    }

    fun resetState() {
        state = 0
        rep0 = 0; rep1 = 0; rep2 = 0; rep3 = 0
        position = 0
        isMatch.fill(HALF); isRep.fill(HALF); isRepG0.fill(HALF); isRepG1.fill(HALF); isRepG2.fill(HALF)
        isRep0Long.fill(HALF); literals.fill(HALF); slots.fill(HALF); special.fill(HALF); align.fill(HALF)
        lengths.reset()
        repLengths.reset()
        ended = false
    }

    /** The five bytes every range coded run starts with. */
    fun startRange() {
        if (feed.next() != 0) throw IOException("LZMA: corrupt data")
        range = -1
        code = 0
        repeat(4) { code = (code shl 8) or feed.next() }
    }

    fun rangeIsDone() = code == 0

    /** Counts bytes that went to the window without this decoder (LZMA2's stored chunks). */
    fun passed(count: Int) { position += count }

    private fun bit(probs: ShortArray, i: Int): Int {
        if (range ushr 24 == 0) { code = (code shl 8) or feed.next(); range = range shl 8 }
        val p = probs[i].toInt()
        val bound = (range ushr 11) * p
        return if (code xor Int.MIN_VALUE < bound xor Int.MIN_VALUE) {
            range = bound
            probs[i] = (p + ((2048 - p) ushr 5)).toShort()
            0
        } else {
            range -= bound
            code -= bound
            probs[i] = (p - (p ushr 5)).toShort()
            1
        }
    }

    private fun tree(probs: ShortArray, from: Int, bits: Int): Int {
        var m = 1
        repeat(bits) { m = (m shl 1) or bit(probs, from + m) }
        return m - (1 shl bits)
    }

    private fun reverseTree(probs: ShortArray, from: Int, bits: Int): Int {
        var m = 1
        var out = 0
        for (i in 0 until bits) {
            val b = bit(probs, from + m)
            m = (m shl 1) or b
            out = out or (b shl i)
        }
        return out
    }

    private fun direct(bits: Int): Int {
        var out = 0
        repeat(bits) {
            if (range ushr 24 == 0) { code = (code shl 8) or feed.next(); range = range shl 8 }
            range = range ushr 1
            // The sign of the difference says which half: no branch to guess wrong.
            val t = (code - range) ushr 31
            code -= range and (t - 1)
            out = (out shl 1) or (1 - t)
        }
        return out
    }

    private fun length(l: Lengths, posState: Int): Int = when {
        bit(l.choice, 0) == 0 -> tree(l.low, posState shl 3, 3)
        bit(l.choice, 1) == 0 -> 8 + tree(l.mid, posState shl 3, 3)
        else -> 16 + tree(l.high, 0, 8)
    }

    private fun literal() {
        val previous = if (window.isEmpty()) 0 else window.byteAt(0)
        val from = 0x300 * (((position and lpMask) shl lc) + (previous ushr (8 - lc)))
        var symbol = 1
        if (state >= 7) {
            var match = window.byteAt(rep0)
            do {
                val m = (match ushr 7) and 1
                match = match shl 1
                val b = bit(literals, from + ((1 + m) shl 8) + symbol)
                symbol = (symbol shl 1) or b
                if (m != b) break
            } while (symbol < 0x100)
        }
        while (symbol < 0x100) symbol = (symbol shl 1) or bit(literals, from + symbol)
        window.put(symbol and 0xFF)
        state = if (state < 4) 0 else if (state < 10) state - 3 else state - 6
    }

    private fun distance(length: Int): Int {
        val slot = tree(slots, minOf(length, 3) shl 6, 6)
        if (slot < 4) return slot
        val bits = (slot ushr 1) - 1
        val base = (2 or (slot and 1)) shl bits
        return if (slot < 14) {
            base + reverseTree(special, base - slot, bits)
        } else {
            base + (direct(bits - 4) shl 4) + reverseTree(align, 0, 4)
        }
    }

    /** Unpacks up to [limit] bytes into the window; fewer only at the end marker. */
    fun decode(limit: Int): Int {
        var left = limit
        if (window.repeating) left -= advance(window.goOn(left))
        while (left > 0 && !ended) {
            val posState = position and pbMask
            if (bit(isMatch, (state shl 4) + posState) == 0) {
                literal()
                position++
                left--
                continue
            }
            var length: Int
            if (bit(isRep, state) != 0) {
                if (window.isEmpty()) throw IOException("LZMA: corrupt data")
                if (bit(isRepG0, state) == 0) {
                    if (bit(isRep0Long, (state shl 4) + posState) == 0) {
                        state = if (state < 7) 9 else 11
                        window.repeat(rep0, 1, 1)
                        position++
                        left--
                        continue
                    }
                } else {
                    val d: Int
                    if (bit(isRepG1, state) == 0) {
                        d = rep1
                    } else {
                        if (bit(isRepG2, state) == 0) {
                            d = rep2
                        } else {
                            d = rep3
                            rep3 = rep2
                        }
                        rep2 = rep1
                    }
                    rep1 = rep0
                    rep0 = d
                }
                length = length(repLengths, posState)
                state = if (state < 7) 8 else 11
            } else {
                rep3 = rep2
                rep2 = rep1
                rep1 = rep0
                length = length(lengths, posState)
                state = if (state < 7) 7 else 10
                rep0 = distance(length)
                if (rep0 == -1) {
                    ended = true
                    break
                }
            }
            left -= advance(window.repeat(rep0, length + 2, left))
        }
        return limit - left
    }

    private fun advance(n: Int): Int { position += n; return n }

    /** Pulls in the bytes the coder still owes, as the end of a chunk must. */
    fun finishRange() {
        if (range ushr 24 == 0) { code = (code shl 8) or feed.next(); range = range shl 8 }
    }

    private companion object {
        const val STATES = 12
        const val HALF: Short = 1024
    }
}

/** A raw LZMA stream, as a 7z holds it: [size] bytes, or to its end marker when that is negative. */
internal class LzmaInputStream(source: InputStream, properties: Int, dictionary: Int, private var size: Long) : InputStream() {
    private val window = LzWindow(dictionary)
    private val decoder = LzmaDecoder(StreamFeed(source), window)

    init {
        decoder.properties(properties, lzma2 = false)
        decoder.startRange()
    }

    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (window.waiting == 0) {
            if (size == 0L || decoder.ended) return -1
            var want = minOf(len, window.room, 65536)
            if (size in 0..want.toLong()) want = size.toInt()
            val n = decoder.decode(want)
            if (size > 0) {
                if (n < want) throw EOFException("LZMA: the data ends early")
                size -= n
            }
            if (n == 0) return -1
        }
        return window.take(b, off, len)
    }
}

/** LZMA2: chunks, each stored or LZMA, each saying what it resets. */
internal class Lzma2InputStream(private val source: InputStream, dictionary: Int) : InputStream() {
    private val window = LzWindow(dictionary)
    private val feed = ArrayFeed()
    private val decoder = LzmaDecoder(feed, window)
    private var left = 0
    private var stored = false
    private var needDictionary = true
    private var needProperties = true
    private var done = false
    private val copy = ByteArray(8192)

    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (window.waiting == 0) {
            if (left == 0) {
                chunk()
                if (done) return -1
            }
            if (stored) {
                val n = source.read(copy, 0, minOf(left, copy.size, window.room))
                if (n < 0) throw EOFException("LZMA2: the data ends early")
                window.put(copy, 0, n)
                left -= n
            } else {
                left -= decoder.decode(minOf(left, window.room, 65536))
                if (left == 0) {
                    decoder.finishRange()
                    if (window.repeating || !decoder.rangeIsDone() || feed.pos != feed.end) throw IOException("LZMA2: corrupt data")
                }
            }
        }
        return window.take(b, off, len)
    }

    private fun byte(): Int { val c = source.read(); if (c < 0) throw EOFException("LZMA2: the data ends early"); return c }
    private fun two(): Int = (byte() shl 8) or byte()

    private fun chunk() {
        val control = byte()
        if (control == 0) { done = true; return }
        if (control >= 0xE0 || control == 1) {
            needProperties = true
            needDictionary = false
            window.reset()
        } else if (needDictionary) {
            throw IOException("LZMA2: corrupt data")
        }
        if (control >= 0x80) {
            stored = false
            left = ((control and 0x1F) shl 16) + two() + 1
            val packed = two() + 1
            if (control >= 0xC0) {
                needProperties = false
                decoder.properties(byte(), lzma2 = true)
            } else if (needProperties) {
                throw IOException("LZMA2: corrupt data")
            } else if (control >= 0xA0) {
                decoder.resetState()
            }
            if (feed.bytes.size < packed) feed.bytes = ByteArray(maxOf(packed, 65536))
            if (source.readNBytes(feed.bytes, 0, packed) < packed) throw EOFException("LZMA2: the data ends early")
            feed.pos = 0
            feed.end = packed
            decoder.startRange()
        } else {
            if (control > 2) throw IOException("LZMA2: corrupt data")
            stored = true
            left = two() + 1
        }
    }
}
