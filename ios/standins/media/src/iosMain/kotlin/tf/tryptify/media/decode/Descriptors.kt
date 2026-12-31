package tf.tryptify.media.decode

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.F_GETPATH
import platform.posix.fcntl

/** The path of the open file [fd], or null. */
internal fun pathOfDescriptor(fd: Int): String? {
    val room = ByteArray(1025)  // MAXPATHLEN and a 0
    val said = room.usePinned { fcntl(fd, F_GETPATH, it.addressOf(0)) }
    return if (said == -1) null else room.toKString()
}
