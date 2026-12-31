package androidx.media3.datasource

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.common.util.BitmapLoader
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** Pictures through a [DataSource], one at a time and off the caller's thread. */
class DataSourceBitmapLoader(
    private val executor: Executor,
    private val dataSourceFactory: DataSource.Factory,
) : BitmapLoader {
    constructor(context: Context) : this(shared, DefaultDataSource.Factory(context))

    override fun supportsMimeType(mimeType: String): Boolean = mimeType.startsWith("image/")

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> = work { decode(data) }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> = work {
        val source = dataSourceFactory.createDataSource()
        try {
            source.open(DataSpec(uri))
            val all = ByteArrayOutputStream()
            val buffer = ByteArray(32 * 1024)
            while (true) {
                val n = source.read(buffer, 0, buffer.size)
                if (n == C.RESULT_END_OF_INPUT) break
                all.write(buffer, 0, n)
                if (all.size() > MOST) throw IOException("A picture too large to show")
            }
            decode(all.toByteArray())
        } finally {
            try { source.close() } catch (_: IOException) {}
        }
    }

    private fun decode(data: ByteArray): Bitmap =
        BitmapFactory.decodeByteArray(data, 0, data.size)
            ?: throw ParserException.createForMalformedContainer("Could not decode image data", IllegalStateException())

    private fun work(make: () -> Bitmap): ListenableFuture<Bitmap> {
        val future = SettableFuture.create<Bitmap>()
        executor.execute {
            try {
                future.set(make())
            } catch (e: Exception) {
                future.setException(e)
            }
        }
        return future
    }

    private companion object {
        const val MOST = 32 * 1024 * 1024
        val shared: Executor by lazy { Executors.newSingleThreadExecutor() }
    }
}
