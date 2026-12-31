package java.nio

/** Text, as a decoder gives it. The chars are its own: nothing here is over native memory. */
class CharBuffer internal constructor(
    private val chars: CharArray,
    private val offset: Int,
    private val cap: Int,
) : CharSequence, Comparable<CharBuffer>, Appendable {
    private var pos = 0
    private var lim = cap
    private var marked = -1

    fun capacity(): Int = cap
    fun position(): Int = pos
    fun limit(): Int = lim
    fun remaining(): Int = lim - pos
    fun hasRemaining(): Boolean = pos < lim
    fun position(newPosition: Int): CharBuffer {
        if (newPosition !in 0..lim) throw IllegalArgumentException("newPosition > limit: ($newPosition > $lim)")
        pos = newPosition
        if (marked > pos) marked = -1
        return this
    }
    fun limit(newLimit: Int): CharBuffer {
        if (newLimit !in 0..cap) throw IllegalArgumentException("newLimit > capacity: ($newLimit > $cap)")
        lim = newLimit
        if (pos > lim) pos = lim
        if (marked > lim) marked = -1
        return this
    }
    fun mark(): CharBuffer { marked = pos; return this }
    fun reset(): CharBuffer { if (marked < 0) throw InvalidMarkException(); pos = marked; return this }
    fun clear(): CharBuffer { pos = 0; lim = cap; marked = -1; return this }
    fun flip(): CharBuffer { lim = pos; pos = 0; marked = -1; return this }
    fun rewind(): CharBuffer { pos = 0; marked = -1; return this }

    fun hasArray(): Boolean = true
    fun array(): CharArray = chars
    fun arrayOffset(): Int = offset

    fun get(): Char { if (pos >= lim) throw BufferUnderflowException(); return chars[offset + pos++] }
    fun put(c: Char): CharBuffer { if (pos >= lim) throw BufferOverflowException(); chars[offset + pos++] = c; return this }
    fun put(s: String): CharBuffer { if (s.length > remaining()) throw BufferOverflowException(); s.forEach { put(it) }; return this }
    fun get(dst: CharArray): CharBuffer = get(dst, 0, dst.size)
    fun get(dst: CharArray, at: Int, length: Int): CharBuffer {
        checkBounds(at, length, dst.size)
        if (length > remaining()) throw BufferUnderflowException()
        chars.copyInto(dst, at, offset + pos, offset + pos + length)
        pos += length
        return this
    }

    /** Counted from the position, as a CharSequence; the JDK's absolute get(int) is `array()`. */
    override fun get(index: Int): Char {
        if (index < 0 || index >= remaining()) throw IndexOutOfBoundsException("index $index, remaining ${remaining()}")
        return chars[offset + pos + index]
    }
    override val length: Int get() = remaining()
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        checkBounds(startIndex, endIndex - startIndex, remaining())
        return CharBuffer(chars, offset, cap).also { it.lim = pos + endIndex; it.pos = pos + startIndex }
    }
    override fun append(value: Char): CharBuffer = put(value)
    override fun append(value: CharSequence?): CharBuffer = put(value.toString())
    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): CharBuffer =
        put((value ?: "null").subSequence(startIndex, endIndex).toString())

    override fun toString(): String = chars.concatToString(offset + pos, offset + lim)
    override fun equals(other: Any?): Boolean = other is CharBuffer && toString() == other.toString()
    override fun hashCode(): Int = toString().hashCode()
    override fun compareTo(other: CharBuffer): Int = toString().compareTo(other.toString())

    companion object {
        fun allocate(capacity: Int): CharBuffer = CharBuffer(CharArray(capacity), 0, capacity)
        fun wrap(array: CharArray): CharBuffer = CharBuffer(array, 0, array.size)
        fun wrap(text: CharSequence): CharBuffer = wrap(text.toString().toCharArray())
    }
}
