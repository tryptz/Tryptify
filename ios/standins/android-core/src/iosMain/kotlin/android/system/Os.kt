package android.system

import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import platform.posix.errno
import platform.posix.stat
import platform.posix.strerror
import tf.tryptify.jvm.FilePaths

class ErrnoException(val functionName: String, val errno: Int) :
    Exception("$functionName failed: ${strerror(errno)?.toKString()}")

class StructStat internal constructor(
    val st_dev: Long, val st_ino: Long, val st_mode: Int, val st_nlink: Long, val st_uid: Int, val st_gid: Int,
    val st_size: Long, val st_atime: Long, val st_mtime: Long, val st_ctime: Long, val st_blksize: Long, val st_blocks: Long,
)

object Os {
    fun stat(path: String): StructStat = memScoped {
        val s = alloc<stat>()
        if (stat(FilePaths.real(path), s.ptr) != 0) throw ErrnoException("stat", errno)
        StructStat(
            s.st_dev.convert(), s.st_ino.convert(), s.st_mode.convert(), s.st_nlink.convert(), s.st_uid.convert(), s.st_gid.convert(),
            s.st_size, s.st_atimespec.tv_sec, s.st_mtimespec.tv_sec, s.st_ctimespec.tv_sec, s.st_blksize.convert(), s.st_blocks.convert(),
        )
    }

    fun getpid(): Int = platform.posix.getpid()
    fun gettid(): Int = platform.posix.getpid()
}

object OsConstants {
    private const val S_IFMT = 0xF000
    val ENOENT: Int get() = platform.posix.ENOENT
    val EACCES: Int get() = platform.posix.EACCES
    val EPERM: Int get() = platform.posix.EPERM
    val ENOSPC: Int get() = platform.posix.ENOSPC
    fun S_ISDIR(mode: Int): Boolean = mode and S_IFMT == 0x4000
    fun S_ISREG(mode: Int): Boolean = mode and S_IFMT == 0x8000
    fun S_ISLNK(mode: Int): Boolean = mode and S_IFMT == 0xA000
    fun errnoName(errno: Int): String? = when (errno) {
        ENOENT -> "ENOENT"
        EACCES -> "EACCES"
        EPERM -> "EPERM"
        ENOSPC -> "ENOSPC"
        else -> null
    }
}
