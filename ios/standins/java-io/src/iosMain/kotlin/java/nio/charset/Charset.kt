package java.nio.charset

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.CharBuffer

open class CharacterCodingException : IOException()

class MalformedInputException(val inputLength: Int) : CharacterCodingException() {
    override val message: String get() = "Input length = $inputLength"
}

class UnmappableCharacterException(val inputLength: Int) : CharacterCodingException() {
    override val message: String get() = "Input length = $inputLength"
}

class UnsupportedCharsetException(val charsetName: String) : IllegalArgumentException(charsetName)
class IllegalCharsetNameException(val charsetName: String) : IllegalArgumentException(charsetName)

class CodingErrorAction private constructor(private val name: String) {
    override fun toString(): String = name

    companion object {
        val IGNORE = CodingErrorAction("IGNORE")
        val REPLACE = CodingErrorAction("REPLACE")
        val REPORT = CodingErrorAction("REPORT")
    }
}

/** What becomes of bytes that are no character: the decoder's settings, in one place. */
internal class OnError(
    val malformed: CodingErrorAction,
    val unmappable: CodingErrorAction,
    val replacement: String,
) {
    fun malformed(out: StringBuilder, length: Int) {
        when (malformed) {
            CodingErrorAction.REPORT -> throw MalformedInputException(length)
            CodingErrorAction.REPLACE -> out.append(replacement)
        }
    }

    fun unmappable(out: StringBuilder, length: Int) {
        when (unmappable) {
            CodingErrorAction.REPORT -> throw UnmappableCharacterException(length)
            CodingErrorAction.REPLACE -> out.append(replacement)
        }
    }

    companion object {
        val REPLACE = OnError(CodingErrorAction.REPLACE, CodingErrorAction.REPLACE, "\uFFFD")
    }
}

abstract class Charset internal constructor(
    private val canonicalName: String,
    private val otherNames: Set<String>,
) : Comparable<Charset> {
    fun name(): String = canonicalName
    fun displayName(): String = canonicalName
    fun aliases(): Set<String> = otherNames
    open fun canEncode(): Boolean = true

    /**
     * Reads [bytes] from [from] up to [to] into [out] and returns where it
     * stopped: before a character whose last bytes are still to come, unless
     * this is the [end], when what is left is malformed.
     */
    internal abstract fun decode(bytes: ByteArray, from: Int, to: Int, end: Boolean, out: StringBuilder, onError: OnError): Int

    internal open fun string(bytes: ByteArray, offset: Int, length: Int): String {
        val out = StringBuilder(length)
        decode(bytes, offset, offset + length, true, out, OnError.REPLACE)
        return out.toString()
    }

    fun newDecoder(): CharsetDecoder = CharsetDecoder(this)
    fun newEncoder(): CharsetEncoder = CharsetEncoder(this)

    fun decode(buffer: ByteBuffer): CharBuffer {
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)
        return CharBuffer.wrap(string(bytes, 0, bytes.size))
    }

    fun encode(text: String): ByteBuffer = ByteBuffer.wrap(bytesOf(text))
    fun encode(text: CharBuffer): ByteBuffer {
        val s = text.toString()
        text.position(text.limit())
        return encode(s)
    }

    /** The bytes of [text]; a character this charset lacks is a "?", as String.getBytes writes it. */
    internal abstract fun bytesOf(text: String): ByteArray

    override fun compareTo(other: Charset): Int = canonicalName.compareTo(other.canonicalName, ignoreCase = true)
    override fun equals(other: Any?): Boolean = other is Charset && other.canonicalName == canonicalName
    override fun hashCode(): Int = canonicalName.hashCode()
    override fun toString(): String = canonicalName

    companion object {
        /** Throws [IllegalCharsetNameException] or [UnsupportedCharsetException]. */
        fun forName(charsetName: String): Charset {
            if (charsetName.isEmpty() || !charsetName[0].isAsciiLetterOrDigit() ||
                charsetName.any { !it.isAsciiLetterOrDigit() && it !in "-+.:_" }
            ) {
                throw IllegalCharsetNameException(charsetName)
            }
            return KnownCharsets.find(charsetName) ?: throw UnsupportedCharsetException(charsetName)
        }

        fun isSupported(charsetName: String): Boolean = try {
            forName(charsetName)
            true
        } catch (_: UnsupportedCharsetException) {
            false
        }

        fun defaultCharset(): Charset = StandardCharsets.UTF_8

        private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
    }
}

class CharsetDecoder internal constructor(private val charset: Charset) {
    private var malformed = CodingErrorAction.REPORT
    private var unmappable = CodingErrorAction.REPORT
    private var replacement = "\uFFFD"

    fun charset(): Charset = charset
    fun onMalformedInput(action: CodingErrorAction): CharsetDecoder { malformed = action; return this }
    fun onUnmappableCharacter(action: CodingErrorAction): CharsetDecoder { unmappable = action; return this }
    fun malformedInputAction(): CodingErrorAction = malformed
    fun unmappableCharacterAction(): CodingErrorAction = unmappable
    fun replaceWith(text: String): CharsetDecoder { replacement = text; return this }
    fun replacement(): String = replacement
    fun reset(): CharsetDecoder = this

    internal fun onError() = OnError(malformed, unmappable, replacement)

    /** All of [input]; throws a [CharacterCodingException] where the action is REPORT. */
    fun decode(input: ByteBuffer): CharBuffer {
        val bytes = ByteArray(input.remaining())
        input.get(bytes)
        val out = StringBuilder(bytes.size)
        charset.decode(bytes, 0, bytes.size, true, out, onError())
        return CharBuffer.wrap(out)
    }
}

class CharsetEncoder internal constructor(private val charset: Charset) {
    private var malformed = CodingErrorAction.REPORT
    private var unmappable = CodingErrorAction.REPORT

    fun charset(): Charset = charset
    fun onMalformedInput(action: CodingErrorAction): CharsetEncoder { malformed = action; return this }
    fun onUnmappableCharacter(action: CodingErrorAction): CharsetEncoder { unmappable = action; return this }

    fun canEncode(c: Char): Boolean = canEncode(c.toString())
    fun canEncode(text: CharSequence): Boolean {
        val s = text.toString()
        val bytes = charset.bytesOf(s)
        return charset.string(bytes, 0, bytes.size) == s
    }

    fun encode(input: CharBuffer): ByteBuffer {
        val s = input.toString()
        if (unmappable === CodingErrorAction.REPORT && !canEncode(s)) throw UnmappableCharacterException(1)
        input.position(input.limit())
        return ByteBuffer.wrap(charset.bytesOf(s))
    }
}

object StandardCharsets {
    val US_ASCII: Charset get() = KnownCharsets.ASCII
    val ISO_8859_1: Charset get() = KnownCharsets.LATIN1
    val UTF_8: Charset get() = KnownCharsets.UTF8
    val UTF_16BE: Charset get() = KnownCharsets.UTF16BE
    val UTF_16LE: Charset get() = KnownCharsets.UTF16LE
    val UTF_16: Charset get() = KnownCharsets.UTF16
}
