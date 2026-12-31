package tf.tryptify.jvm

import java.lang.Class as JavaClass
import kotlin.reflect.KClass
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO as NativeIO

// What Kotlin on the JVM gives without an import. port.py star-imports this
// package into every one of the phone's files, where its names win over
// Kotlin's own default ones: nothing here may have the name of a Kotlin type,
// but for those meant to take its place (LinkedHashMap, Throws).

typealias System = java.lang.System
typealias Math = java.lang.Math
typealias Runtime = java.lang.Runtime
typealias Integer = java.lang.Integer
typealias Object = java.lang.Object
typealias Class<T> = java.lang.Class<T>
typealias StringBuffer = kotlin.text.StringBuilder

typealias ArrayIndexOutOfBoundsException = java.lang.ArrayIndexOutOfBoundsException
typealias InterruptedException = java.lang.InterruptedException
typealias SecurityException = java.lang.SecurityException
typealias IllegalMonitorStateException = java.lang.IllegalMonitorStateException
typealias ReflectiveOperationException = java.lang.ReflectiveOperationException
typealias ClassNotFoundException = java.lang.ClassNotFoundException
typealias NoSuchMethodException = java.lang.NoSuchMethodException
typealias NoSuchFieldException = java.lang.NoSuchFieldException
typealias LinkageError = java.lang.LinkageError
typealias UnsatisfiedLinkError = java.lang.UnsatisfiedLinkError
typealias NoClassDefFoundError = java.lang.NoClassDefFoundError
typealias VirtualMachineError = java.lang.VirtualMachineError
typealias StackOverflowError = java.lang.StackOverflowError

val <T : Any> KClass<T>.java: JavaClass<T> get() = JavaClass(this)

@Suppress("UNCHECKED_CAST")
val <T : Any> T.javaClass: JavaClass<T> get() = JavaClass(this::class as KClass<T>)

/** On Native this is an extension that needs an import of its own; the phone's files have none. */
val Dispatchers.IO: CoroutineDispatcher get() = Dispatchers.NativeIO

// kotlin.jvm's annotations: all but Volatile only say how Java sees the code.

typealias Volatile = kotlin.concurrent.Volatile

annotation class JvmStatic
annotation class JvmField
annotation class JvmOverloads
annotation class JvmInline
annotation class JvmDefault
annotation class JvmRecord
annotation class Synchronized
annotation class Strictfp

@Target(
    AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY_GETTER, AnnotationTarget.PROPERTY_SETTER, AnnotationTarget.FILE,
)
annotation class JvmName(val name: String)

@Target(AnnotationTarget.FILE)
annotation class JvmMultifileClass

@Target(
    AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.TYPE,
)
annotation class JvmSuppressWildcards(val suppress: Boolean = true)

@Target(AnnotationTarget.TYPE)
annotation class JvmWildcard

/** In place of Kotlin's, whose Native rules (an override must name the same exceptions) the JVM does not have. */
@Target(
    AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY_GETTER, AnnotationTarget.PROPERTY_SETTER, AnnotationTarget.CONSTRUCTOR,
)
annotation class Throws(vararg val exceptionClasses: KClass<out Throwable>)
