package java.io

/** Ktor's and kotlinx.io's own on iOS, so a phone file's `catch (e: IOException)` catches theirs. */
typealias IOException = kotlinx.io.IOException

/** What kotlinx.io throws at the end of a source, and what a DataInputStream does. */
typealias EOFException = kotlinx.io.EOFException

class FileNotFoundException(message: String? = null) : IOException(message)

open class InterruptedIOException(message: String? = null) : IOException(message) {
    var bytesTransferred: Int = 0
}

class UnsupportedEncodingException(message: String? = null) : IOException(message)
class UTFDataFormatException(message: String? = null) : IOException(message)
open class ObjectStreamException(message: String? = null) : IOException(message)
class NotSerializableException(message: String? = null) : ObjectStreamException(message)
class UncheckedIOException(message: String?, cause: IOException) : RuntimeException(message, cause) {
    constructor(cause: IOException) : this(cause.toString(), cause)
}

/** `use {}` comes from Kotlin's own AutoCloseable, which this is. */
interface Closeable : AutoCloseable {
    override fun close()
}

interface Flushable {
    fun flush()
}

interface Serializable
