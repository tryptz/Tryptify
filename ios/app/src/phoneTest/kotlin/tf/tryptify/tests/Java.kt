package tf.tryptify.jvm

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

// Java that the phone's tests use and the app does not.

fun Files.createTempDirectory(prefix: String?): Path {
    val file = File.createTempFile((prefix ?: "").padEnd(3, '_'), "")
    if (!file.delete() || !file.mkdir()) throw IOException("no folder at $file")
    return file.toPath()
}

fun Files.createSymbolicLink(link: Path, target: Path): Path {
    if (platform.posix.symlink(target.toString(), link.toString()) != 0) throw IOException("no link at $link")
    return link
}

/** Java's is the same to the last bit on every machine; the system's may be one bit off, which no test asks about. */
object StrictMath {
    const val PI = kotlin.math.PI
    fun sin(a: Double) = kotlin.math.sin(a)
    fun exp(a: Double) = kotlin.math.exp(a)
    fun log(a: Double) = kotlin.math.ln(a)
    fun abs(a: Double) = kotlin.math.abs(a)
}
