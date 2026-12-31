package java.lang

// The exceptions of java.lang that Kotlin/Native has no class for, and the
// names of those it has.

open class InterruptedException(message: String? = null) : Exception(message)
open class SecurityException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause)
open class IllegalMonitorStateException(message: String? = null) : RuntimeException(message)
open class IllegalThreadStateException(message: String? = null) : IllegalArgumentException(message)
open class CloneNotSupportedException(message: String? = null) : Exception(message)
open class NegativeArraySizeException(message: String? = null) : RuntimeException(message)
open class ArrayStoreException(message: String? = null) : RuntimeException(message)
open class StringIndexOutOfBoundsException(message: String? = null) : IndexOutOfBoundsException(message)

open class ReflectiveOperationException(message: String? = null, cause: Throwable? = null) : Exception(message, cause)
open class ClassNotFoundException(message: String? = null, cause: Throwable? = null) : ReflectiveOperationException(message, cause)
open class NoSuchMethodException(message: String? = null) : ReflectiveOperationException(message)
open class NoSuchFieldException(message: String? = null) : ReflectiveOperationException(message)
open class InstantiationException(message: String? = null) : ReflectiveOperationException(message)
open class IllegalAccessException(message: String? = null) : ReflectiveOperationException(message)

open class LinkageError(message: String? = null, cause: Throwable? = null) : Error(message, cause)
open class UnsatisfiedLinkError(message: String? = null) : LinkageError(message)
open class NoClassDefFoundError(message: String? = null) : LinkageError(message)
open class ExceptionInInitializerError(message: String? = null, cause: Throwable? = null) : LinkageError(message, cause)

/** Kotlin/Native's OutOfMemoryError is not one of these: it derives from Error itself. */
open class VirtualMachineError(message: String? = null, cause: Throwable? = null) : Error(message, cause)
open class InternalError(message: String? = null, cause: Throwable? = null) : VirtualMachineError(message, cause)
open class StackOverflowError(message: String? = null) : VirtualMachineError(message)

typealias Throwable = kotlin.Throwable
typealias Exception = kotlin.Exception
typealias Error = kotlin.Error
typealias RuntimeException = kotlin.RuntimeException
typealias NullPointerException = kotlin.NullPointerException
typealias IllegalArgumentException = kotlin.IllegalArgumentException
typealias IllegalStateException = kotlin.IllegalStateException
typealias UnsupportedOperationException = kotlin.UnsupportedOperationException
typealias IndexOutOfBoundsException = kotlin.IndexOutOfBoundsException
typealias ArrayIndexOutOfBoundsException = kotlin.IndexOutOfBoundsException
typealias ClassCastException = kotlin.ClassCastException
typealias ArithmeticException = kotlin.ArithmeticException
typealias NumberFormatException = kotlin.NumberFormatException
typealias AssertionError = kotlin.AssertionError
typealias OutOfMemoryError = kotlin.OutOfMemoryError
