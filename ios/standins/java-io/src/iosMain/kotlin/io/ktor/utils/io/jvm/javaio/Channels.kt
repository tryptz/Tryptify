package io.ktor.utils.io.jvm.javaio

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import java.io.IOException
import java.io.InputStream
import java.nio.checkBounds
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.runBlocking

// The two bridges Ktor has on the JVM only, between its channels and Java's streams.

/** The stream read on an IO thread as the channel is; it is closed when the channel is done or dropped. */
fun InputStream.toByteReadChannel(context: CoroutineContext = Dispatchers.IO): ByteReadChannel {
    val source = this
    return CoroutineScope(context).writer(context) {
        source.use {
            val buffer = ByteArray(16384)
            while (true) {
                val n = it.read(buffer, 0, buffer.size)
                if (n < 0) break
                channel.writeFully(buffer, 0, n)
                channel.flush()
            }
        }
    }.channel
}

/** The channel as a stream: a read waits for bytes, so never on the main thread. */
fun ByteReadChannel.toInputStream(): InputStream = object : InputStream() {
    private var closed = false
    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        checkBounds(off, len, b.size)
        if (closed) throw IOException("Stream closed")
        if (len == 0) return 0
        while (true) {
            val n = runBlocking { readAvailable(b, off, len) }
            if (n != 0) return n
        }
    }
    override fun close() {
        if (closed) return
        closed = true
        this@toInputStream.cancel()
    }
}
