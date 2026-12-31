package java.util.stream

/** What a String's codePoints() and chars() are read with. */
class IntStream private constructor(private val values: IntArray) {
    fun allMatch(predicate: (Int) -> Boolean): Boolean = values.all(predicate)
    fun anyMatch(predicate: (Int) -> Boolean): Boolean = values.any(predicate)
    fun noneMatch(predicate: (Int) -> Boolean): Boolean = values.none(predicate)
    fun filter(predicate: (Int) -> Boolean): IntStream = IntStream(values.filter(predicate).toIntArray())
    fun map(mapper: (Int) -> Int): IntStream = IntStream(IntArray(values.size) { mapper(values[it]) })
    fun forEach(action: (Int) -> Unit) = values.forEach(action)
    fun count(): Long = values.size.toLong()
    fun sum(): Int = values.sum()
    fun toArray(): IntArray = values.copyOf()
    fun iterator(): Iterator<Int> = values.iterator()

    companion object {
        fun of(vararg values: Int): IntStream = IntStream(values)
    }
}
