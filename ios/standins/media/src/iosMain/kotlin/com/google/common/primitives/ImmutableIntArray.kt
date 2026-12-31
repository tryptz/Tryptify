package com.google.common.primitives

class ImmutableIntArray private constructor(private val array: IntArray) {
    fun length(): Int = array.size
    fun isEmpty(): Boolean = array.isEmpty()
    fun get(index: Int): Int = array[index]
    fun contains(target: Int): Boolean = array.contains(target)
    fun toArray(): IntArray = array.copyOf()
    fun asList(): List<Int> = array.toList()
    override fun equals(other: Any?): Boolean = other is ImmutableIntArray && other.array.contentEquals(array)
    override fun hashCode(): Int = array.contentHashCode()
    override fun toString(): String = array.contentToString()

    companion object {
        private val EMPTY = ImmutableIntArray(IntArray(0))
        fun of(): ImmutableIntArray = EMPTY
        fun copyOf(values: IntArray): ImmutableIntArray = if (values.isEmpty()) EMPTY else ImmutableIntArray(values.copyOf())
    }
}
