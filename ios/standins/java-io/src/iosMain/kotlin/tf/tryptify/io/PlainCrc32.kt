package tf.tryptify.io

/** The CRC-32 of ZIP and gzip, in Kotlin: for short runs of bytes and for tests anywhere. java.util.zip.CRC32 is zlib's. */
internal class PlainCrc32 {
    private var crc = -1
    val value: Int get() = crc.inv()

    fun update(b: Int) { crc = TABLE[(crc xor b) and 0xFF] xor (crc ushr 8) }
    fun update(b: ByteArray, off: Int, len: Int) {
        var c = crc
        for (i in off until off + len) c = TABLE[(c xor b[i].toInt()) and 0xFF] xor (c ushr 8)
        crc = c
    }

    companion object {
        private val TABLE = IntArray(256) { n ->
            var c = n
            repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
            c
        }

        fun of(b: ByteArray, off: Int, len: Int): Int = PlainCrc32().apply { update(b, off, len) }.value
    }
}
