package java.nio.file

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import platform.posix.errno
import platform.posix.strerror
import platform.posix.rename
import kotlinx.cinterop.toKString

open class FileSystemException(val file: String?, val otherFile: String? = null, val reason: String? = null) :
    IOException(listOfNotNull(file, otherFile?.let { "-> $it" }, reason?.let { ": $it" }).joinToString(" ").replace(" : ", ": "))

class NoSuchFileException(file: String?, other: String? = null, reason: String? = null) : FileSystemException(file, other, reason)
class FileAlreadyExistsException(file: String?, other: String? = null, reason: String? = null) : FileSystemException(file, other, reason)
class DirectoryNotEmptyException(directory: String?) : FileSystemException(directory)
class AtomicMoveNotSupportedException(source: String?, target: String?, reason: String?) : FileSystemException(source, target, reason)

interface CopyOption
interface OpenOption

enum class StandardCopyOption : CopyOption { REPLACE_EXISTING, COPY_ATTRIBUTES, ATOMIC_MOVE }
enum class StandardOpenOption : OpenOption { READ, WRITE, APPEND, TRUNCATE_EXISTING, CREATE, CREATE_NEW, DELETE_ON_CLOSE, SPARSE, SYNC, DSYNC }

class Path private constructor(private val file: File) : Comparable<Path> {
    val fileName: Path? get() = file.name.takeIf { it.isNotEmpty() }?.let { of(it) }
    val parent: Path? get() = file.parent?.let { of(it) }
    val isAbsolute: Boolean get() = file.isAbsolute
    fun toFile(): File = file
    fun toAbsolutePath(): Path = Path(file.absoluteFile)
    fun toUri(): java.net.URI = file.toURI()
    fun resolve(other: String): Path = if (other.startsWith("/")) of(other) else if (other.isEmpty()) this else Path(File(file, other))
    fun resolve(other: Path): Path = resolve(other.toString())
    fun resolveSibling(other: String): Path = parent?.resolve(other) ?: of(other)
    fun normalize(): Path {
        val plain = File.lexical(file.absolutePath)
        return of(if (isAbsolute) plain else plain.removePrefix("/"))
    }
    fun startsWith(other: Path): Boolean = toString() == other.toString() || toString().startsWith(other.toString().trimEnd('/') + "/")
    override fun compareTo(other: Path): Int = file.compareTo(other.file)
    override fun equals(other: Any?): Boolean = other is Path && other.file == file
    override fun hashCode(): Int = file.hashCode()
    override fun toString(): String = file.path

    companion object {
        fun of(first: String, vararg more: String): Path = Path(File((listOf(first) + more).filter { it.isNotEmpty() }.joinToString("/")))
    }
}

object Paths {
    fun get(first: String, vararg more: String): Path = Path.of(first, *more)
}

object Files {
    fun exists(path: Path): Boolean = path.toFile().exists()
    fun notExists(path: Path): Boolean = !exists(path)
    fun isDirectory(path: Path): Boolean = path.toFile().isDirectory
    fun isRegularFile(path: Path): Boolean = path.toFile().isFile
    fun size(path: Path): Long = there(path).length()

    private fun there(path: Path): File = path.toFile().also { if (!it.exists()) throw NoSuchFileException(path.toString()) }

    fun createDirectory(path: Path): Path {
        if (!path.toFile().mkdir()) {
            if (exists(path)) throw FileAlreadyExistsException(path.toString())
            throw NoSuchFileException(path.toString())
        }
        return path
    }
    fun createDirectories(path: Path): Path {
        if (!path.toFile().mkdirs() && !isDirectory(path)) throw FileAlreadyExistsException(path.toString())
        return path
    }
    fun createFile(path: Path): Path {
        if (!path.toFile().createNewFile()) throw FileAlreadyExistsException(path.toString())
        return path
    }
    fun createTempFile(dir: Path?, prefix: String?, suffix: String?): Path =
        Path.of(File.createTempFile((prefix ?: "").padEnd(3, '_'), suffix, dir?.toFile()).path)

    fun delete(path: Path) {
        val file = there(path)
        if (!file.delete()) {
            if (!file.list().isNullOrEmpty()) throw DirectoryNotEmptyException(path.toString())
            throw FileSystemException(path.toString(), null, "could not be deleted")
        }
    }
    fun deleteIfExists(path: Path): Boolean {
        if (!exists(path)) return false
        delete(path)
        return true
    }

    /** A rename, which replaces the target in one step; across volumes a copy, unless ATOMIC_MOVE was asked. */
    fun move(source: Path, target: Path, vararg options: CopyOption): Path {
        val from = there(source)
        val to = target.toFile()
        val atomic = StandardCopyOption.ATOMIC_MOVE in options
        if (!atomic && StandardCopyOption.REPLACE_EXISTING !in options && to.exists()) throw FileAlreadyExistsException(target.toString())
        if (rename(from.real, to.real) == 0) return target
        val error = errno
        if (error == platform.posix.EXDEV) {
            if (atomic) throw AtomicMoveNotSupportedException(source.toString(), target.toString(), strerror(error)?.toKString())
            copy(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            delete(source)
            return target
        }
        throw FileSystemException(source.toString(), target.toString(), strerror(error)?.toKString())
    }

    fun copy(source: Path, target: Path, vararg options: CopyOption): Path {
        val from = there(source)
        val to = target.toFile()
        if (to.exists()) {
            if (StandardCopyOption.REPLACE_EXISTING !in options) throw FileAlreadyExistsException(target.toString())
            delete(target)
        }
        if (from.isDirectory) return createDirectory(target)
        newInputStream(source).use { input -> java.io.FileOutputStream(to).use { input.transferTo(it) } }
        if (StandardCopyOption.COPY_ATTRIBUTES in options) to.setLastModified(from.lastModified())
        return target
    }
    fun copy(source: InputStream, target: Path, vararg options: CopyOption): Long {
        if (exists(target)) {
            if (StandardCopyOption.REPLACE_EXISTING !in options) throw FileAlreadyExistsException(target.toString())
            delete(target)
        }
        return java.io.FileOutputStream(target.toFile()).use { source.transferTo(it) }
    }

    fun newInputStream(path: Path): InputStream = java.io.FileInputStream(there(path))
    fun newOutputStream(path: Path, vararg options: OpenOption): OutputStream {
        if (StandardOpenOption.CREATE_NEW in options && exists(path)) throw FileAlreadyExistsException(path.toString())
        return java.io.FileOutputStream(path.toFile(), StandardOpenOption.APPEND in options)
    }
    fun readAllBytes(path: Path): ByteArray = newInputStream(path).use { it.readAllBytes() }
    fun readString(path: Path, charset: Charset = StandardCharsets.UTF_8): String = readAllBytes(path).let { charset.string(it, 0, it.size) }
    fun write(path: Path, bytes: ByteArray, vararg options: OpenOption): Path {
        newOutputStream(path, *options).use { it.write(bytes) }
        return path
    }
    fun writeString(path: Path, text: CharSequence, vararg options: OpenOption): Path =
        write(path, StandardCharsets.UTF_8.bytesOf(text.toString()), *options)
}
