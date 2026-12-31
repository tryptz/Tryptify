package tf.tryptify.jvm

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.nio.checkBounds

/** kotlin.text.Charsets, which Kotlin has on the JVM only. */
object Charsets {
    val UTF_8: Charset get() = StandardCharsets.UTF_8
    val UTF_16: Charset get() = StandardCharsets.UTF_16
    val UTF_16BE: Charset get() = StandardCharsets.UTF_16BE
    val UTF_16LE: Charset get() = StandardCharsets.UTF_16LE
    val US_ASCII: Charset get() = StandardCharsets.US_ASCII
    val ISO_8859_1: Charset get() = StandardCharsets.ISO_8859_1
}

fun charset(charsetName: String): Charset = Charset.forName(charsetName)

fun String.toByteArray(charset: Charset): ByteArray = charset.bytesOf(this)

fun ByteArray.toString(charset: Charset): String = charset.string(this, 0, size)

// Written as constructors on the JVM. Those without a charset are in java-base.

fun String(bytes: ByteArray, charset: Charset): String = charset.string(bytes, 0, bytes.size)
fun String(bytes: ByteArray, offset: Int, length: Int, charset: Charset): String {
    checkBounds(offset, length, bytes.size)
    return charset.string(bytes, offset, length)
}
