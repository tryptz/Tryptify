package java.util

interface Enumeration<out E> {
    fun hasMoreElements(): Boolean
    fun nextElement(): E
}
