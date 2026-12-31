package javax.crypto

/**
 * GCM's hash (NIST SP 800-38D), in Kotlin: CommonCrypto offers GCM to Swift
 * only. Four bits at a time from a table made for the key. The table's index
 * is secret data, as in any table GHASH; what is hashed here is the app's own
 * on its own phone.
 */
internal class Ghash(h: ByteArray) {
    private val high = LongArray(16)
    private val low = LongArray(16)
    private var x = 0L
    private var y = 0L
    private val partial = ByteArray(16)
    private var held = 0

    init {
        var a = word(h, 0)
        var b = word(h, 8)
        high[8] = a
        low[8] = b
        var i = 4
        while (i > 0) {
            // Times x: a shift right in GCM's bit order.
            val carry = b and 1L
            b = (b ushr 1) or (a shl 63)
            a = (a ushr 1) xor (if (carry != 0L) -0x1f00000000000000L else 0L)
            high[i] = a
            low[i] = b
            i = i shr 1
        }
        i = 2
        while (i < 16) {
            for (j in 1 until i) {
                high[i + j] = high[i] xor high[j]
                low[i + j] = low[i] xor low[j]
            }
            i = i shl 1
        }
    }

    private fun multiply() {
        var a = 0L
        var b = 0L
        for (half in 1 downTo 0) {
            val w = if (half == 1) y else x
            for (n in 0 until 16) {
                val dropped = (b and 15L).toInt()
                b = (b ushr 4) or (a shl 60)
                a = (a ushr 4) xor (REDUCE[dropped] shl 48)
                val nibble = ((w ushr (4 * n)) and 15L).toInt()
                a = a xor high[nibble]
                b = b xor low[nibble]
            }
        }
        x = a
        y = b
    }

    private fun block(data: ByteArray, at: Int) {
        x = x xor word(data, at)
        y = y xor word(data, at + 8)
        multiply()
    }

    fun update(data: ByteArray, off: Int, len: Int) {
        var p = off
        var n = len
        if (held > 0) {
            val take = minOf(16 - held, n)
            data.copyInto(partial, held, p, p + take)
            held += take
            p += take
            n -= take
            if (held < 16) return
            block(partial, 0)
            held = 0
        }
        while (n >= 16) {
            block(data, p)
            p += 16
            n -= 16
        }
        if (n > 0) {
            data.copyInto(partial, 0, p, p + n)
            held = n
        }
    }

    /** Zeros up to a whole block, as between the parts. */
    fun pad() {
        if (held == 0) return
        partial.fill(0, held, 16)
        block(partial, 0)
        held = 0
    }

    fun lengths(first: Long, second: Long) {
        pad()
        x = x xor first
        y = y xor second
        multiply()
    }

    fun value(): ByteArray = ByteArray(16) { i -> ((if (i < 8) x else y) ushr (56 - 8 * (i and 7))).toByte() }

    private companion object {
        fun word(b: ByteArray, i: Int): Long {
            var v = 0L
            for (k in i until i + 8) v = (v shl 8) or (b[k].toLong() and 0xFF)
            return v
        }

        /** What the four bits shifted out add back at the top. */
        val REDUCE = longArrayOf(
            0x0000, 0x1c20, 0x3840, 0x2460, 0x7080, 0x6ca0, 0x48c0, 0x54e0,
            0xe100, 0xfd20, 0xd940, 0xc560, 0x9180, 0x8da0, 0xa9c0, 0xb5e0,
        )
    }
}

/** One message sealed or opened: [ecb] enciphers whole blocks with the key, as many as it is given. */
internal class GcmMessage(private val ecb: (ByteArray) -> ByteArray, iv: ByteArray, private val aad: ByteArray) {
    private val h = ecb(ByteArray(16))
    private val first: ByteArray = if (iv.size == 12) {
        iv.copyOf(16).also { it[15] = 1 }
    } else {
        Ghash(h).run {
            update(iv, 0, iv.size)
            lengths(0, iv.size * 8L)
            value()
        }
    }

    /** AES in counter mode from the block after [first]; the same both ways. */
    fun crypt(data: ByteArray, off: Int, len: Int): ByteArray {
        val out = ByteArray(len)
        var counter = (12..15).fold(0) { a, i -> (a shl 8) or (first[i].toInt() and 0xFF) }
        var done = 0
        while (done < len) {
            val size = minOf(len - done, 16384)
            val blocks = ByteArray((size + 15) / 16 * 16)
            var b = 0
            while (b < blocks.size) {
                counter++
                first.copyInto(blocks, b, 0, 12)
                for (k in 0 until 4) blocks[b + 12 + k] = (counter ushr (24 - 8 * k)).toByte()
                b += 16
            }
            val stream = ecb(blocks)
            for (i in 0 until size) out[done + i] = (data[off + done + i].toInt() xor stream[i].toInt()).toByte()
            done += size
        }
        return out
    }

    fun tag(sealed: ByteArray, off: Int, len: Int, size: Int): ByteArray {
        val hash = Ghash(h)
        hash.update(aad, 0, aad.size)
        hash.pad()
        hash.update(sealed, off, len)
        hash.lengths(aad.size * 8L, len * 8L)
        val s = hash.value()
        val mask = ecb(first)
        return ByteArray(size) { (s[it].toInt() xor mask[it].toInt()).toByte() }
    }
}
