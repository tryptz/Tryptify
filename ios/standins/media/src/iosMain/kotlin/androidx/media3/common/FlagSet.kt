package androidx.media3.common

/** A set of small numbers, kept in order. */
class FlagSet private constructor(private val flags: IntArray) {
    class Builder {
        private val flags = LinkedHashSet<Int>()

        fun add(flag: Int): Builder = apply { flags += flag }
        fun addIf(flag: Int, condition: Boolean): Builder = apply { if (condition) flags += flag }
        fun addAll(vararg flags: Int): Builder = apply { flags.forEach { this.flags += it } }
        fun addAll(flags: FlagSet): Builder = apply { flags.flags.forEach { this.flags += it } }
        fun remove(flag: Int): Builder = apply { flags -= flag }
        fun build(): FlagSet = FlagSet(flags.toIntArray().also { it.sort() })
    }

    fun contains(flag: Int): Boolean = flags.contains(flag)
    fun containsAny(vararg flags: Int): Boolean = flags.any { it in this.flags }
    fun size(): Int = flags.size
    fun get(index: Int): Int = flags[index]
    override fun equals(other: Any?): Boolean = other is FlagSet && other.flags.contentEquals(flags)
    override fun hashCode(): Int = flags.contentHashCode()
}
