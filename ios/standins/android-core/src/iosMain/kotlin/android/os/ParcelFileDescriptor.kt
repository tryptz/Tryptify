package android.os

import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.posix.O_APPEND
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.close
import platform.posix.errno
import platform.posix.fstat
import platform.posix.open
import platform.posix.stat
import platform.posix.strerror
import kotlinx.cinterop.toKString
import tf.tryptify.jvm.FilePaths

/** An open file, by its number. Its owner closes it. */
class ParcelFileDescriptor private constructor(private var number: Int) : Parcelable, Closeable {
    val fd: Int get() = number.also { check(it >= 0) { "Already closed" } }

    val statSize: Long
        get() = memScoped {
            val info = alloc<stat>()
            if (fstat(fd, info.ptr) == 0) info.st_size else -1L
        }

    /** The number, no longer this object's to close. */
    fun detachFd(): Int = fd.also { number = -1 }

    override fun close() {
        if (number >= 0) close(number)
        number = -1
    }

    companion object {
        const val MODE_READ_ONLY = 0x10000000
        const val MODE_WRITE_ONLY = 0x20000000
        const val MODE_READ_WRITE = 0x30000000
        const val MODE_CREATE = 0x08000000
        const val MODE_TRUNCATE = 0x04000000
        const val MODE_APPEND = 0x02000000

        fun open(file: File, mode: Int): ParcelFileDescriptor {
            var flags = when (mode and MODE_READ_WRITE) {
                MODE_READ_WRITE -> O_RDWR
                MODE_WRITE_ONLY -> O_WRONLY
                else -> O_RDONLY
            }
            if (mode and MODE_CREATE != 0) flags = flags or O_CREAT
            if (mode and MODE_TRUNCATE != 0) flags = flags or O_TRUNC
            if (mode and MODE_APPEND != 0) flags = flags or O_APPEND
            val fd = open(FilePaths.real(file.path), flags, 0x1A4)
            if (fd < 0) throw FileNotFoundException("${file.path}: open failed: ${strerror(errno)?.toKString()}")
            return ParcelFileDescriptor(fd)
        }

        fun adoptFd(fd: Int): ParcelFileDescriptor = ParcelFileDescriptor(fd)

        fun parseMode(mode: String): Int = when (mode) {
            "r" -> MODE_READ_ONLY
            "w", "wt" -> MODE_WRITE_ONLY or MODE_CREATE or MODE_TRUNCATE
            "wa" -> MODE_WRITE_ONLY or MODE_CREATE or MODE_APPEND
            "rw" -> MODE_READ_WRITE or MODE_CREATE
            "rwt" -> MODE_READ_WRITE or MODE_CREATE or MODE_TRUNCATE
            else -> throw IllegalArgumentException("Bad mode '$mode'")
        }
    }
}
