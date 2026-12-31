package tf.tryptify.res

import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import kotlin.concurrent.Volatile
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.get
import platform.Foundation.NSBundle
import platform.Foundation.NSData
import platform.Foundation.NSDataReadingMappedIfSafe
import platform.Foundation.NSFileManager
import platform.Foundation.dataWithContentsOfFile
import platform.posix.memcpy

/** The tryptify folder of the app's bundle, which generate.py --bundle wrote. */
internal object Bundle {
    private val root: String by lazy { (NSBundle.mainBundle.resourcePath ?: NSBundle.mainBundle.bundlePath) + "/tryptify" }

    fun path(name: String): String = "$root/$name"

    /**
     * Throws [FileNotFoundException] when it is not there. Mapped, not read:
     * a big file (the visualizer's presets, a video) takes no memory of its own.
     */
    fun data(name: String): NSData {
        // Asset names are never above their folder; Android refuses it too.
        if (name.split('/').any { it == ".." }) throw FileNotFoundException(name)
        return NSData.dataWithContentsOfFile(path(name), NSDataReadingMappedIfSafe, null)
            ?: throw FileNotFoundException(name)
    }

    fun bytes(name: String): ByteArray {
        val data = data(name)
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return bytes
    }

    /** The names in a folder, sorted; none when it is a file or not there, as Android's list. */
    fun list(name: String): Array<String> {
        val folder = path(name).trimEnd('/')
        val names = NSFileManager.defaultManager.contentsOfDirectoryAtPath(folder, null) ?: return emptyArray()
        return names.map { it.toString() }.sorted().toTypedArray()
    }
}

/**
 * An asset as a stream. Like Android's, it knows its whole length
 * ([available]) and can go back to a mark however far it has read.
 */
internal class AssetStream(data: NSData) : InputStream() {
    @Volatile private var data: NSData? = data
    private val length = data.length.toLong()
    private var position = 0L
    private var mark = 0L

    private fun open(): NSData = data ?: throw IOException("Stream closed")

    override fun read(): Int {
        val data = open()
        if (position >= length) return -1
        val bytes: CPointer<ByteVar> = data.bytes!!.reinterpret()
        return bytes[position++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || len > b.size - off) {
            throw IndexOutOfBoundsException("offset $off, length $len of ${b.size}")
        }
        val data = open()
        if (len == 0) return 0
        if (position >= length) return -1
        val count = minOf(len.toLong(), length - position).toInt()
        val bytes: CPointer<ByteVar> = data.bytes!!.reinterpret()
        b.usePinned { memcpy(it.addressOf(off), bytes + position, count.toULong()) }
        position += count
        return count
    }

    override fun skip(n: Long): Long {
        open()
        val count = n.coerceIn(0L, length - position)
        position += count
        return count
    }

    override fun available(): Int {
        open()
        return (length - position).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    override fun markSupported(): Boolean = true

    override fun mark(readlimit: Int) {
        mark = position
    }

    override fun reset() {
        open()
        position = mark
    }

    override fun close() {
        data = null
    }
}
