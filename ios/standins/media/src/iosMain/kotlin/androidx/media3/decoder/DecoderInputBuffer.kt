package androidx.media3.decoder

import androidx.media3.common.C
import androidx.media3.common.Format
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** One undecoded piece of a stream on its way to a decoder. */
open class DecoderInputBuffer(private val bufferReplacementMode: Int) {
    var format: Format? = null
    var data: ByteBuffer? = null
    var timeUs: Long = 0
    private var flags = 0

    val isEndOfStream: Boolean get() = isEndOfStream()
    fun isEndOfStream(): Boolean = getFlag(C.BUFFER_FLAG_END_OF_STREAM)
    fun isKeyFrame(): Boolean = getFlag(C.BUFFER_FLAG_KEY_FRAME)
    fun isEncrypted(): Boolean = false
    fun setFlags(flags: Int) { this.flags = flags }
    fun addFlag(flag: Int) { flags = flags or flag }
    fun getFlag(flag: Int): Boolean = flags and flag == flag

    /** Room for [length] more bytes after what is written, at the write place. */
    fun ensureSpaceForWrite(length: Int) {
        val now = data
        if (now != null && now.capacity() >= now.position() + length) {
            now.limit(now.capacity())
            return
        }
        if (now != null && bufferReplacementMode == BUFFER_REPLACEMENT_MODE_DISABLED) {
            throw IllegalStateException("Buffer too small (${now.capacity()} < ${now.position() + length})")
        }
        val fresh = ByteBuffer.allocateDirect((now?.position() ?: 0) + length).order(ByteOrder.nativeOrder())
        if (now != null) {
            now.flip()
            fresh.put(now)
        }
        data = fresh
    }

    fun flip() { data?.flip() }

    open fun clear() {
        flags = 0
        data?.clear()
    }

    companion object {
        const val BUFFER_REPLACEMENT_MODE_DISABLED: Int = 0
        const val BUFFER_REPLACEMENT_MODE_NORMAL: Int = 1
        const val BUFFER_REPLACEMENT_MODE_DIRECT: Int = 2

        fun newNoDataInstance(): DecoderInputBuffer = DecoderInputBuffer(BUFFER_REPLACEMENT_MODE_DISABLED)
    }
}
