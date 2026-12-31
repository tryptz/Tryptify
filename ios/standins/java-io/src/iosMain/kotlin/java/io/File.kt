package java.io

import java.net.URI
import java.net.URL
import java.nio.file.Path
import kotlin.random.Random
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.toKStringFromUtf8
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSFileSystemSize
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey
import platform.posix.EEXIST
import platform.posix.EINTR
import platform.posix.F_OK
import platform.posix.O_CLOEXEC
import platform.posix.O_CREAT
import platform.posix.O_EXCL
import platform.posix.O_RDWR
import platform.posix.PATH_MAX
import platform.posix.R_OK
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.W_OK
import platform.posix.X_OK
import platform.posix.access
import platform.posix.chmod
import platform.posix.closedir
import platform.posix.errno
import platform.posix.mkdir
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.remove
import platform.posix.rename
import platform.posix.stat
import platform.posix.strerror
import platform.posix.timeval
import platform.posix.utimes
import tf.tryptify.io.ExitFiles
import tf.tryptify.jvm.FilePaths

fun interface FileFilter {
    fun accept(pathname: File): Boolean
}

fun interface FilenameFilter {
    fun accept(dir: File, name: String): Boolean
}

/**
 * A path, as the JDK's File: nothing is looked up until it is asked about.
 * The name kept is the one given; [FilePaths] turns it into the real one at
 * each call to the system.
 */
class File private constructor(private val clean: String, @Suppress("UNUSED_PARAMETER") tag: Unit) : Comparable<File>, Serializable {
    constructor(pathname: String) : this(normalized(pathname), Unit)
    constructor(parent: String?, child: String) : this(if (parent == null) normalized(child) else joined(normalized(parent), child), Unit)
    constructor(parent: File?, child: String) : this(if (parent == null) normalized(child) else joined(parent.clean, child), Unit)
    constructor(uri: URI) : this(pathOf(uri))

    val path: String get() = clean
    val name: String get() = clean.substringAfterLast('/')
    val parent: String?
        get() {
            val slash = clean.lastIndexOf('/')
            return when {
                slash < 0 || clean == "/" -> null
                slash == 0 -> "/"
                else -> clean.substring(0, slash)
            }
        }
    val parentFile: File? get() = parent?.let { File(it, Unit) }
    val isAbsolute: Boolean get() = clean.startsWith('/')

    /** The current folder of an app is the root, on Android as here. */
    val absolutePath: String get() = if (isAbsolute) clean else if (clean.isEmpty()) "/" else "/$clean"
    val absoluteFile: File get() = File(absolutePath, Unit)

    /** The path the system knows. */
    internal val real: String get() = FilePaths.real(absolutePath)

    /**
     * Without "." and "..", and with links followed, where the path is the
     * system's own. A path that only stands for one ([FilePaths]) keeps its
     * name, so that a file in a folder still starts with the folder.
     */
    val canonicalPath: String
        get() {
            if (absolutePath.any { it == '\u0000' }) throw IOException("Invalid file path")
            val plain = lexical(absolutePath)
            if (FilePaths.real(plain) != plain) return plain
            // The part that is there is asked for; the rest is as written.
            var head = plain
            var tail = ""
            while (true) {
                val found = resolved(head)
                if (found != null) return if (tail.isEmpty()) found else if (found == "/") "/$tail" else "$found/$tail"
                if (head == "/") return plain
                val slash = head.lastIndexOf('/')
                tail = if (tail.isEmpty()) head.substring(slash + 1) else head.substring(slash + 1) + "/" + tail
                head = if (slash == 0) "/" else head.substring(0, slash)
            }
        }
    val canonicalFile: File get() = File(canonicalPath, Unit)

    fun getName(): String = name
    fun getPath(): String = path
    fun getParent(): String? = parent
    fun getParentFile(): File? = parentFile
    fun getAbsolutePath(): String = absolutePath
    fun getAbsoluteFile(): File = absoluteFile
    fun getCanonicalPath(): String = canonicalPath
    fun getCanonicalFile(): File = canonicalFile

    // What is there.
    private class Facts(val kind: Int, val size: Long, val modified: Long, val accessedSec: Long, val accessedUsec: Int)

    private fun facts(): Facts? {
        if (clean.isEmpty()) return null
        return memScoped {
            val st = alloc<stat>()
            if (stat(real, st.ptr) != 0) return@memScoped null
            Facts(
                kind = st.st_mode.toInt() and S_IFMT.toInt(),
                size = st.st_size,
                modified = st.st_mtimespec.tv_sec * 1000L + st.st_mtimespec.tv_nsec / 1_000_000L,
                accessedSec = st.st_atimespec.tv_sec,
                accessedUsec = (st.st_atimespec.tv_nsec / 1000L).toInt(),
            )
        }
    }

    fun exists(): Boolean = clean.isNotEmpty() && access(real, F_OK) == 0
    val isFile: Boolean get() = facts()?.kind == S_IFREG.toInt()
    val isDirectory: Boolean get() = facts()?.kind == S_IFDIR.toInt()
    val isHidden: Boolean get() = name.startsWith('.')
    fun length(): Long = facts()?.size ?: 0L
    fun lastModified(): Long = facts()?.modified ?: 0L
    fun canRead(): Boolean = clean.isNotEmpty() && access(real, R_OK) == 0
    fun canWrite(): Boolean = clean.isNotEmpty() && access(real, W_OK) == 0
    fun canExecute(): Boolean = clean.isNotEmpty() && access(real, X_OK) == 0

    // What changes it.
    fun setLastModified(time: Long): Boolean {
        require(time >= 0) { "Negative time" }
        val now = facts() ?: return false
        return memScoped {
            val times = allocArray<timeval>(2)
            times[0].tv_sec = now.accessedSec
            times[0].tv_usec = now.accessedUsec
            times[1].tv_sec = time / 1000
            times[1].tv_usec = ((time % 1000) * 1000).toInt()
            utimes(real, times) == 0
        }
    }

    private fun mode(bits: Int, ownerOnly: Boolean, on: Boolean): Boolean = memScoped {
        val st = alloc<stat>()
        if (stat(real, st.ptr) != 0) return@memScoped false
        val mask = if (ownerOnly) bits shl 6 else (bits shl 6) or (bits shl 3) or bits
        val old = st.st_mode.toInt() and 0xFFF
        chmod(real, (if (on) old or mask else old and mask.inv()).convert()) == 0
    }

    fun setReadOnly(): Boolean = mode(2, ownerOnly = false, on = false)
    fun setWritable(writable: Boolean, ownerOnly: Boolean = true): Boolean = mode(2, ownerOnly, writable)
    fun setReadable(readable: Boolean, ownerOnly: Boolean = true): Boolean = mode(4, ownerOnly, readable)
    fun setExecutable(executable: Boolean, ownerOnly: Boolean = true): Boolean = mode(1, ownerOnly, executable)

    /** True when this call made it, false when it was there already. */
    fun createNewFile(): Boolean {
        val fd = openFd(real, O_RDWR or O_CREAT or O_EXCL or O_CLOEXEC, 438)
        if (fd >= 0) {
            platform.posix.close(fd)
            return true
        }
        val error = errno
        if (error == EEXIST) return false
        throw IOException(systemError(error))
    }

    fun delete(): Boolean = clean.isNotEmpty() && remove(real) == 0
    fun deleteOnExit() = ExitFiles.add(real)
    fun mkdir(): Boolean = clean.isNotEmpty() && mkdir(real, 511.convert()) == 0
    fun mkdirs(): Boolean {
        if (exists()) return false
        if (mkdir()) return true
        val above = absoluteFile.parentFile ?: return false
        return (above.mkdirs() || above.exists()) && mkdir()
    }
    fun renameTo(dest: File): Boolean = clean.isNotEmpty() && dest.clean.isNotEmpty() && rename(real, dest.real) == 0

    // What is in it: null when it is no folder or cannot be read.
    fun list(): Array<String>? {
        if (clean.isEmpty()) return null
        val dir = opendir(real) ?: return null
        val names = ArrayList<String>()
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val name = entry.pointed.d_name.toKStringFromUtf8()
                if (name != "." && name != "..") names.add(name)
            }
        } finally {
            closedir(dir)
        }
        return names.toTypedArray()
    }

    fun list(filter: FilenameFilter?): Array<String>? =
        list()?.let { names -> if (filter == null) names else names.filter { filter.accept(this, it) }.toTypedArray() }

    private fun child(name: String) = File(joined(clean, name), Unit)

    fun listFiles(): Array<File>? = list()?.let { names -> Array(names.size) { child(names[it]) } }
    fun listFiles(filter: FileFilter?): Array<File>? =
        listFiles()?.let { files -> if (filter == null) files else files.filter { filter.accept(it) }.toTypedArray() }
    fun listFiles(filter: FilenameFilter?): Array<File>? =
        list(filter)?.let { names -> Array(names.size) { child(names[it]) } }

    // The disk.
    private fun disk(key: String?): Long =
        (NSFileManager.defaultManager.attributesOfFileSystemForPath(real, null)?.get(key) as? NSNumber)?.longLongValue ?: 0L

    val totalSpace: Long get() = disk(NSFileSystemSize)
    val freeSpace: Long get() = disk(NSFileSystemFreeSize)

    /** What iOS would clear room for, when it says; caches of other apps count as free to it. */
    val usableSpace: Long
        get() {
            val plain = freeSpace
            if (plain == 0L) return 0L
            val key = NSURLVolumeAvailableCapacityForImportantUsageKey ?: return plain
            val told = NSURL.fileURLWithPath(real).resourceValuesForKeys(listOf(key), null)?.get(key) as? NSNumber
            return maxOf(plain, told?.longLongValue ?: 0L)
        }

    fun getUsableSpace(): Long = usableSpace
    fun getFreeSpace(): Long = freeSpace
    fun getTotalSpace(): Long = totalSpace

    /** "file:/path", one slash, and a slash at the end of a folder that is there. */
    fun toURI(): URI {
        val p = absolutePath
        return URI("file", null, if (isDirectory && !p.endsWith('/')) "$p/" else p, null)
    }
    fun toURL(): URL = toURI().toURL()
    fun toPath(): Path = Path.of(clean)

    override fun compareTo(other: File): Int = clean.compareTo(other.clean)
    override fun equals(other: Any?): Boolean = other is File && other.clean == clean
    override fun hashCode(): Int = clean.hashCode() xor 1234321
    override fun toString(): String = clean

    companion object {
        const val separator: String = "/"
        const val separatorChar: Char = '/'
        const val pathSeparator: String = ":"
        const val pathSeparatorChar: Char = ':'

        /** An empty new file; [directory] null is the app's temporary folder. */
        fun createTempFile(prefix: String, suffix: String?, directory: File? = null): File {
            require(prefix.length >= 3) { "Prefix string \"$prefix\" too short: length must be at least 3" }
            val folder = directory ?: File(platform.Foundation.NSTemporaryDirectory())
            repeat(100) {
                val file = File(folder, prefix + Random.nextLong().toULong() + (suffix ?: ".tmp"))
                if (file.createNewFile()) return file
            }
            throw IOException("Unable to create temporary file in $folder")
        }

        fun listRoots(): Array<File> = arrayOf(File("/"))

        private fun normalized(path: String): String {
            if (path.isEmpty()) return path
            if (!path.contains("//") && (path.length == 1 || !path.endsWith('/'))) return path
            val out = StringBuilder(path.length)
            for (c in path) if (c != '/' || out.isEmpty() || out.last() != '/') out.append(c)
            if (out.length > 1 && out.last() == '/') out.setLength(out.length - 1)
            return out.toString()
        }

        private fun joined(parent: String, child: String): String {
            val name = normalized(child)
            return when {
                name.isEmpty() || name == "/" -> if (parent.isEmpty()) "/" else parent
                name.startsWith('/') -> if (parent == "/") name else parent + name
                parent == "/" || parent.isEmpty() -> "/$name"
                else -> "$parent/$name"
            }
        }

        private fun pathOf(uri: URI): String {
            require(uri.isAbsolute) { "URI is not absolute" }
            require(!uri.isOpaque) { "URI is not hierarchical" }
            require(uri.scheme.equals("file", ignoreCase = true)) { "URI scheme is not \"file\"" }
            require(uri.rawAuthority == null) { "URI has an authority component" }
            require(uri.rawFragment == null) { "URI has a fragment component" }
            require(uri.rawQuery == null) { "URI has a query component" }
            val p = uri.path.orEmpty()
            require(p.isNotEmpty()) { "URI path component is empty" }
            return p
        }

        /** [path] without ".", ".." and empty parts; above the root is the root. */
        internal fun lexical(path: String): String {
            val parts = ArrayList<String>()
            for (part in path.split('/')) when (part) {
                "", "." -> Unit
                ".." -> parts.removeLastOrNull()
                else -> parts.add(part)
            }
            return "/" + parts.joinToString("/")
        }

        private fun resolved(path: String): String? = memScoped {
            val out = allocArray<ByteVar>(PATH_MAX + 1)
            val found = realpath(path, out)?.toKStringFromUtf8()
            // iOS's own link: an app is told its folder is in /var, which is in /private.
            if (found != null && found.startsWith("/private/") && !path.startsWith("/private/")) found.removePrefix("/private") else found
        }
    }
}

internal fun openFd(path: String, flags: Int, mode: Int = 0): Int {
    while (true) {
        val fd = platform.posix.open(path, flags, mode)
        if (fd >= 0 || errno != EINTR) return fd
    }
}

/** "ENOENT (No such file or directory)" without the name: the text of [error]. */
internal fun systemError(error: Int): String = strerror(error)?.toKString() ?: "error $error"
