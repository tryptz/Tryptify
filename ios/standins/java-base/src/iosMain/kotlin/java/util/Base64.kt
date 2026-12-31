package java.util

object Base64 {
    fun getEncoder(): Encoder = Encoder(STANDARD, true)
    fun getUrlEncoder(): Encoder = Encoder(URL, true)
    fun getDecoder(): Decoder = Decoder(STANDARD, false)
    fun getUrlDecoder(): Decoder = Decoder(URL, false)

    /** Skips whatever is not Base64, line breaks above all. */
    fun getMimeDecoder(): Decoder = Decoder(STANDARD, true)

    private const val SHARED = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private const val STANDARD = "$SHARED+/"
    private const val URL = "$SHARED-_"

    class Encoder internal constructor(private val alphabet: String, private val padding: Boolean) {
        fun withoutPadding(): Encoder = Encoder(alphabet, false)
        fun encodeToString(src: ByteArray): String {
            val out = StringBuilder((src.size + 2) / 3 * 4)
            var i = 0
            while (i < src.size) {
                val count = minOf(3, src.size - i)
                var bits = 0
                for (k in 0 until 3) bits = (bits shl 8) or (if (k < count) src[i + k].toInt() and 0xFF else 0)
                out.append(alphabet[bits ushr 18]).append(alphabet[(bits ushr 12) and 63])
                if (count > 1) out.append(alphabet[(bits ushr 6) and 63]) else if (padding) out.append('=')
                if (count > 2) out.append(alphabet[bits and 63]) else if (padding) out.append('=')
                i += 3
            }
            return out.toString()
        }
        fun encode(src: ByteArray): ByteArray = encodeToString(src).encodeToByteArray()
    }

    /** As strict as Java's and no stricter: the "=" at the end may be missing, a foreign character may not be there. */
    class Decoder internal constructor(alphabet: String, private val lenient: Boolean) {
        private val values = IntArray(128) { alphabet.indexOf(it.toChar()) }

        fun decode(src: ByteArray): ByteArray = decode(src.size) { src[it].toInt() and 0xFF }
        fun decode(src: String): ByteArray = decode(src.length) { src[it].code }

        private inline fun decode(length: Int, at: (Int) -> Int): ByteArray {
            val out = ByteArray(length / 4 * 3 + 3)
            var size = 0
            var bits = 0
            var held = 0
            var i = 0
            while (i < length) {
                val c = at(i++)
                val value = if (c < 128) values[c] else -1
                if (value < 0) {
                    if (c == '='.code) {
                        // "==" after two characters, "=" after three, and nothing more.
                        val right = when (held) {
                            2 -> {
                                if (lenient) while (i < length && at(i) != '='.code) i++
                                i < length && at(i++) == '='.code
                            }
                            3 -> true
                            else -> false
                        }
                        require(right) { "Input byte array has wrong 4-byte ending unit" }
                        if (!lenient) require(i == length) { "Input byte array has incorrect ending byte at $i" }
                        break
                    }
                    if (lenient) continue
                    throw IllegalArgumentException("Illegal base64 character ${c.toString(16)}")
                }
                bits = (bits shl 6) or value
                if (++held == 4) {
                    out[size++] = (bits shr 16).toByte()
                    out[size++] = (bits shr 8).toByte()
                    out[size++] = bits.toByte()
                    bits = 0
                    held = 0
                }
            }
            when (held) {
                1 -> throw IllegalArgumentException("Last unit does not have enough valid bits")
                2 -> out[size++] = (bits shr 4).toByte()
                3 -> {
                    out[size++] = (bits shr 10).toByte()
                    out[size++] = (bits shr 2).toByte()
                }
            }
            return out.copyOf(size)
        }
    }
}
