package tf.tryptify.jvm

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.PrintStream
import java.io.PrintWriter
import java.io.Reader
import java.io.StringReader
import java.io.StringWriter
import java.io.Writer
import java.net.URL
import java.nio.charset.Charset

// What kotlin.io gives the JVM on files and streams without an import, with
// the JVM library's own behaviour. port.py star-imports this package.

const val DEFAULT_BUFFER_SIZE: Int = 8 * 1024
private const val DEFAULT_BLOCK_SIZE = 4096

// --- Streams

fun InputStream.buffered(bufferSize: Int = DEFAULT_BUFFER_SIZE): BufferedInputStream =
    if (this is BufferedInputStream) this else BufferedInputStream(this, bufferSize)

fun OutputStream.buffered(bufferSize: Int = DEFAULT_BUFFER_SIZE): BufferedOutputStream =
    if (this is BufferedOutputStream) this else BufferedOutputStream(this, bufferSize)

fun Reader.buffered(bufferSize: Int = DEFAULT_BUFFER_SIZE): BufferedReader =
    if (this is BufferedReader) this else BufferedReader(this, bufferSize)

fun Writer.buffered(bufferSize: Int = DEFAULT_BUFFER_SIZE): BufferedWriter =
    if (this is BufferedWriter) this else BufferedWriter(this, bufferSize)

fun InputStream.reader(charset: Charset = Charsets.UTF_8): InputStreamReader = InputStreamReader(this, charset)
fun InputStream.bufferedReader(charset: Charset = Charsets.UTF_8): BufferedReader = reader(charset).buffered()
fun OutputStream.writer(charset: Charset = Charsets.UTF_8): OutputStreamWriter = OutputStreamWriter(this, charset)
fun OutputStream.bufferedWriter(charset: Charset = Charsets.UTF_8): BufferedWriter = writer(charset).buffered()

fun String.byteInputStream(charset: Charset = Charsets.UTF_8): ByteArrayInputStream = ByteArrayInputStream(toByteArray(charset))
fun String.reader(): StringReader = StringReader(this)
fun ByteArray.inputStream(): ByteArrayInputStream = ByteArrayInputStream(this)
fun ByteArray.inputStream(offset: Int, length: Int): ByteArrayInputStream = ByteArrayInputStream(this, offset, length)

/** Copies to the end and leaves both open. */
fun InputStream.copyTo(out: OutputStream, bufferSize: Int = DEFAULT_BUFFER_SIZE): Long {
    var total = 0L
    val buffer = ByteArray(bufferSize)
    var n = read(buffer)
    while (n >= 0) {
        out.write(buffer, 0, n)
        total += n
        n = read(buffer)
    }
    return total
}

fun InputStream.readBytes(): ByteArray {
    val buffer = ByteArrayOutputStream(maxOf(DEFAULT_BUFFER_SIZE, available()))
    copyTo(buffer)
    return buffer.toByteArray()
}

fun Reader.copyTo(out: Writer, bufferSize: Int = DEFAULT_BUFFER_SIZE): Long {
    var total = 0L
    val buffer = CharArray(bufferSize)
    var n = read(buffer)
    while (n >= 0) {
        out.write(buffer, 0, n)
        total += n
        n = read(buffer)
    }
    return total
}

fun Reader.readText(): String {
    val buffer = StringWriter()
    copyTo(buffer)
    return buffer.toString()
}

fun Reader.forEachLine(action: (String) -> Unit): Unit = useLines { it.forEach(action) }

inline fun <T> Reader.useLines(block: (Sequence<String>) -> T): T = buffered().use { block(it.lineSequence()) }

fun Reader.readLines(): List<String> {
    val result = ArrayList<String>()
    forEachLine { result.add(it) }
    return result
}

/** Lines to be read once; the reader stays the caller's to close. */
fun BufferedReader.lineSequence(): Sequence<String> = generateSequence { readLine() }.constrainOnce()

fun URL.readBytes(): ByteArray = openStream().use { it.readBytes() }
fun URL.readText(charset: Charset = Charsets.UTF_8): String = readBytes().toString(charset)

fun Throwable.printStackTrace(writer: PrintWriter) = writer.println(stackTraceToString().trimEnd('\n'))
fun Throwable.printStackTrace(stream: PrintStream) = stream.println(stackTraceToString().trimEnd('\n'))

// --- Files: reading and writing

fun File.inputStream(): FileInputStream = FileInputStream(this)
fun File.outputStream(): FileOutputStream = FileOutputStream(this)
fun File.reader(charset: Charset = Charsets.UTF_8): InputStreamReader = inputStream().reader(charset)
fun File.writer(charset: Charset = Charsets.UTF_8): OutputStreamWriter = outputStream().writer(charset)
fun File.bufferedReader(charset: Charset = Charsets.UTF_8, bufferSize: Int = DEFAULT_BUFFER_SIZE): BufferedReader =
    reader(charset).buffered(bufferSize)
fun File.bufferedWriter(charset: Charset = Charsets.UTF_8, bufferSize: Int = DEFAULT_BUFFER_SIZE): BufferedWriter =
    writer(charset).buffered(bufferSize)
fun File.printWriter(charset: Charset = Charsets.UTF_8): PrintWriter = PrintWriter(bufferedWriter(charset))

fun File.readBytes(): ByteArray = inputStream().use { input ->
    val length = length()
    if (length > Int.MAX_VALUE) throw OutOfMemoryError("File $this is too big ($length bytes) to fit in memory.")
    var bytes = ByteArray(length.toInt())
    var n = 0
    while (n < bytes.size) {
        val got = input.read(bytes, n, bytes.size - n)
        if (got < 0) break
        n += got
    }
    // Cut short while it was read, or grown.
    if (n < bytes.size) return@use bytes.copyOf(n)
    val more = input.readBytes()
    if (more.isNotEmpty()) bytes += more
    bytes
}

fun File.writeBytes(array: ByteArray): Unit = FileOutputStream(this).use { it.write(array) }
fun File.appendBytes(array: ByteArray): Unit = FileOutputStream(this, true).use { it.write(array) }
fun File.readText(charset: Charset = Charsets.UTF_8): String = readBytes().toString(charset)
fun File.writeText(text: String, charset: Charset = Charsets.UTF_8): Unit = writeBytes(text.toByteArray(charset))
fun File.appendText(text: String, charset: Charset = Charsets.UTF_8): Unit = appendBytes(text.toByteArray(charset))

fun File.forEachBlock(action: (buffer: ByteArray, bytesRead: Int) -> Unit): Unit = forEachBlock(DEFAULT_BLOCK_SIZE, action)
fun File.forEachBlock(blockSize: Int, action: (buffer: ByteArray, bytesRead: Int) -> Unit) {
    val buffer = ByteArray(maxOf(blockSize, 512))
    inputStream().use { input ->
        while (true) {
            val n = input.read(buffer)
            if (n <= 0) break
            action(buffer, n)
        }
    }
}

fun File.forEachLine(charset: Charset = Charsets.UTF_8, action: (line: String) -> Unit): Unit =
    bufferedReader(charset).forEachLine(action)

fun File.readLines(charset: Charset = Charsets.UTF_8): List<String> {
    val result = ArrayList<String>()
    forEachLine(charset) { result.add(it) }
    return result
}

inline fun <T> File.useLines(charset: Charset = Charsets.UTF_8, block: (Sequence<String>) -> T): T =
    bufferedReader(charset).use { block(it.lineSequence()) }

// --- Files: names

val File.extension: String get() = name.substringAfterLast('.', "")
val File.nameWithoutExtension: String get() = name.substringBeforeLast(".")
val File.invariantSeparatorsPath: String get() = path
val File.isRooted: Boolean get() = path.startsWith('/')

private fun File.parts(): List<String> = path.split('/').filter { it.isNotEmpty() }

private fun normalizedParts(parts: List<String>): List<String> {
    val out = ArrayList<String>(parts.size)
    for (part in parts) when (part) {
        "." -> Unit
        ".." -> if (out.isNotEmpty() && out.last() != "..") out.removeAt(out.lastIndex) else out.add(part)
        else -> out.add(part)
    }
    return out
}

fun File.normalize(): File = File((if (isRooted) "/" else "") + normalizedParts(parts()).joinToString("/"))

fun File.resolve(relative: File): File = when {
    relative.isRooted -> relative
    path.isEmpty() || path.endsWith('/') -> File(path + relative.path)
    else -> File(path + "/" + relative.path)
}
fun File.resolve(relative: String): File = resolve(File(relative))
fun File.resolveSibling(relative: File): File {
    val parts = parts()
    val folder = if (parts.isEmpty()) ".." else parts.dropLast(1).joinToString("/")
    return File(if (isRooted) "/" else "").resolve(folder).resolve(relative)
}
fun File.resolveSibling(relative: String): File = resolveSibling(File(relative))

private fun File.relativePathOrNull(base: File): String? {
    if (isRooted != base.isRooted) return null
    val mine = normalizedParts(parts())
    val theirs = normalizedParts(base.parts())
    var same = 0
    while (same < minOf(mine.size, theirs.size) && mine[same] == theirs[same]) same++
    // What goes up from a ".." cannot be written.
    if (theirs.drop(same).any { it == ".." }) return null
    return (List(theirs.size - same) { ".." } + mine.drop(same)).joinToString("/")
}

fun File.toRelativeString(base: File): String =
    relativePathOrNull(base) ?: throw IllegalArgumentException("this and base files have different roots: $this and $base.")
fun File.relativeTo(base: File): File = File(toRelativeString(base))
fun File.relativeToOrSelf(base: File): File = relativePathOrNull(base)?.let { File(it) } ?: this
fun File.relativeToOrNull(base: File): File? = relativePathOrNull(base)?.let { File(it) }

fun File.startsWith(other: File): Boolean =
    isRooted == other.isRooted && parts().let { mine -> other.parts().let { mine.size >= it.size && mine.subList(0, it.size) == it } }
fun File.startsWith(other: String): Boolean = startsWith(File(other))
fun File.endsWith(other: File): Boolean {
    if (other.isRooted) return this == other
    val mine = parts()
    val theirs = other.parts()
    return mine.size >= theirs.size && mine.subList(mine.size - theirs.size, mine.size) == theirs
}
fun File.endsWith(other: String): Boolean = endsWith(File(other))

// --- Files: whole folders

open class FileSystemException(val file: File, val other: File? = null, val reason: String? = null) :
    IOException(buildString { append(file); other?.let { append(" -> $it") }; reason?.let { append(": $it") } })

class FileAlreadyExistsException(file: File, other: File? = null, reason: String? = null) : FileSystemException(file, other, reason)
class AccessDeniedException(file: File, other: File? = null, reason: String? = null) : FileSystemException(file, other, reason)
class NoSuchFileException(file: File, other: File? = null, reason: String? = null) : FileSystemException(file, other, reason)

fun File.copyTo(target: File, overwrite: Boolean = false, bufferSize: Int = DEFAULT_BUFFER_SIZE): File {
    if (!exists()) throw NoSuchFileException(this, reason = "The source file doesn't exist.")
    if (target.exists()) {
        if (!overwrite) throw FileAlreadyExistsException(this, target, "The destination file already exists.")
        if (!target.delete()) throw FileAlreadyExistsException(this, target, "Tried to overwrite the destination, but failed to delete it.")
    }
    if (isDirectory) {
        if (!target.mkdirs()) throw FileSystemException(this, target, "Failed to create target directory.")
    } else {
        target.parentFile?.mkdirs()
        inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output, bufferSize) } }
    }
    return target
}

enum class OnErrorAction { SKIP, TERMINATE }

private class Stopped : Exception()

fun File.copyRecursively(
    target: File,
    overwrite: Boolean = false,
    onError: (File, IOException) -> OnErrorAction = { _, e -> throw e },
): Boolean {
    if (!exists()) return onError(this, NoSuchFileException(this, reason = "The source file doesn't exist.")) != OnErrorAction.TERMINATE
    try {
        for (src in walkTopDown().onFail { f, e -> if (onError(f, e) == OnErrorAction.TERMINATE) throw Stopped() }) {
            if (!src.exists()) {
                if (onError(src, NoSuchFileException(src, reason = "The source file doesn't exist.")) == OnErrorAction.TERMINATE) return false
                continue
            }
            val to = File(target, src.toRelativeString(this))
            if (to.exists() && !(src.isDirectory && to.isDirectory)) {
                val inTheWay = if (!overwrite) true else if (to.isDirectory) !to.deleteRecursively() else !to.delete()
                if (inTheWay) {
                    val e = FileAlreadyExistsException(to, src, "The destination file already exists.")
                    if (onError(to, e) == OnErrorAction.TERMINATE) return false
                    continue
                }
            }
            if (src.isDirectory) {
                to.mkdirs()
            } else {
                val size = src.copyTo(to, overwrite).length()
                if (size != src.length()) {
                    val e = IOException("Source file wasn't copied completely, length of destination file differs.")
                    if (onError(src, e) == OnErrorAction.TERMINATE) return false
                }
            }
        }
        return true
    } catch (_: Stopped) {
        return false
    }
}

fun File.deleteRecursively(): Boolean =
    walkBottomUp().fold(true) { ok, file -> (file.delete() || !file.exists()) && ok }

enum class FileWalkDirection { TOP_DOWN, BOTTOM_UP }

/** The files under [start], [start] among them, read folder by folder as the sequence is walked. */
class FileTreeWalk internal constructor(
    private val start: File,
    private val direction: FileWalkDirection = FileWalkDirection.TOP_DOWN,
    private val onEnter: ((File) -> Boolean)? = null,
    private val onLeave: ((File) -> Unit)? = null,
    private val onFail: ((File, IOException) -> Unit)? = null,
    private val maxDepth: Int = Int.MAX_VALUE,
) : Sequence<File> {
    override fun iterator(): Iterator<File> = iterator { visit(start, 0) }

    private suspend fun SequenceScope<File>.visit(file: File, depth: Int) {
        if (!file.isDirectory) {
            // A folder that is not there gives nothing; the start itself, when it is a file, is given.
            if (depth > 0 || file.exists()) yield(file)
            return
        }
        if (onEnter?.invoke(file) == false) return
        if (direction == FileWalkDirection.TOP_DOWN) yield(file)
        if (depth < maxDepth) {
            val children = file.listFiles()
            if (children == null) {
                onFail?.invoke(file, AccessDeniedException(file, reason = "Cannot list files in a directory"))
            } else {
                for (child in children) visit(child, depth + 1)
            }
        }
        if (direction == FileWalkDirection.BOTTOM_UP) yield(file)
        onLeave?.invoke(file)
    }

    fun onEnter(function: (File) -> Boolean): FileTreeWalk = FileTreeWalk(start, direction, function, onLeave, onFail, maxDepth)
    fun onLeave(function: (File) -> Unit): FileTreeWalk = FileTreeWalk(start, direction, onEnter, function, onFail, maxDepth)
    fun onFail(function: (File, IOException) -> Unit): FileTreeWalk = FileTreeWalk(start, direction, onEnter, onLeave, function, maxDepth)
    fun maxDepth(depth: Int): FileTreeWalk {
        require(depth > 0) { "depth must be positive, but was $depth." }
        return FileTreeWalk(start, direction, onEnter, onLeave, onFail, depth)
    }
}

fun File.walk(direction: FileWalkDirection = FileWalkDirection.TOP_DOWN): FileTreeWalk = FileTreeWalk(this, direction)
fun File.walkTopDown(): FileTreeWalk = walk(FileWalkDirection.TOP_DOWN)
fun File.walkBottomUp(): FileTreeWalk = walk(FileWalkDirection.BOTTOM_UP)
