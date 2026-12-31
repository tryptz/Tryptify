package java.lang

import kotlin.reflect.KClass

/** What the app asks of a class: its name, and to be told apart from another. There is no reflection here. */
class Class<T : Any>(val kotlin: KClass<T>) {
    /** Java's name for it: the exceptions Kotlin shares with Java are in java.lang there. */
    val name: String
        get() {
            val own = kotlin.qualifiedName ?: return kotlin.simpleName ?: "anonymous"
            return if (own.startsWith("kotlin.") && (own.endsWith("Exception") || own.endsWith("Error")) && own.count { it == '.' } == 1) {
                "java.lang." + own.substring(7)
            } else {
                own
            }
        }
    val simpleName: String get() = kotlin.simpleName ?: ""
    val canonicalName: String? get() = kotlin.qualifiedName

    fun isInstance(obj: Any?): kotlin.Boolean = kotlin.isInstance(obj)

    @Suppress("UNCHECKED_CAST")
    fun cast(obj: Any?): T? {
        if (obj != null && !isInstance(obj)) throw ClassCastException("Cannot cast ${obj::class.qualifiedName} to $name")
        return obj as T?
    }

    override fun equals(other: Any?): kotlin.Boolean = other is Class<*> && other.kotlin == kotlin
    override fun hashCode(): Int = kotlin.hashCode()
    override fun toString(): String = "class $name"

    companion object {
        fun forName(className: String): Class<*> = throw ClassNotFoundException(className)
    }
}
