package tf.tryptify.desktop.visualizer

import tf.tryptify.desktop.touch.NativeLibraries
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A place for MilkDrop to draw with no window of its own: an OpenGL context
 * whose picture is read back, so the window can draw it under its glass like
 * anything else (`desktop/native/visualizer/stage.h`).
 *
 * It belongs to the thread that opened it. Everything here, and every call
 * of projectM's that draws, is made on that thread.
 */
internal class GlStage private constructor(private var handle: Long, width: Int, height: Int) : AutoCloseable {

    var width: Int = width
        private set
    var height: Int = height
        private set

    private val thread = Thread.currentThread()

    /** The machine's OpenGL, for the log: "renderer | version". */
    val description: String = nativeDescribe(handle)

    private fun here() = check(Thread.currentThread() === thread) { "a stage is used on the thread that opened it" }

    /** Another size. False, with nothing changed, when the machine could not make it. */
    fun resize(width: Int, height: Int): Boolean {
        here()
        if (width == this.width && height == this.height) return true
        if (handle == 0L || !nativeResize(handle, width, height)) return false
        this.width = width
        this.height = height
        return true
    }

    /**
     * The picture as it stands, RGBA, into [into]: `width * height * 4`
     * bytes, the bottom row first, as OpenGL keeps it.
     */
    fun read(into: ByteBuffer): Boolean {
        here()
        require(into.isDirect && into.capacity() >= width * height * 4) { "the buffer is ${into.capacity()} bytes for ${width}x$height" }
        return handle != 0L && nativeRead(handle, into, width, height)
    }

    override fun close() {
        here()
        if (handle != 0L) nativeClose(handle)
        handle = 0L
    }

    companion object {
        /** A buffer for a picture of this size, as [read] fills it. */
        fun buffer(width: Int, height: Int): ByteBuffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())

        /**
         * A stage of this size, current on this thread; or why there is none:
         * the library is not in this build, or the machine has no OpenGL
         * that will do (3.3 on Windows).
         */
        fun open(width: Int, height: Int): Result<GlStage> = runCatching {
            NativeLibraries.loadVisualizer().getOrThrow()
            val handle = nativeOpen(width, height)
            if (handle == 0L) throw UnsupportedOperationException(nativeLastError().ifBlank { "no OpenGL context could be made" })
            GlStage(handle, width, height)
        }

        @JvmStatic private external fun nativeOpen(width: Int, height: Int): Long
        @JvmStatic private external fun nativeLastError(): String
        @JvmStatic private external fun nativeResize(handle: Long, width: Int, height: Int): Boolean
        @JvmStatic private external fun nativeRead(handle: Long, buffer: ByteBuffer, width: Int, height: Int): Boolean
        @JvmStatic private external fun nativeDescribe(handle: Long): String
        @JvmStatic private external fun nativeClose(handle: Long)
    }
}
