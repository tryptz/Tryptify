package androidx.media3.common.util

import android.graphics.Bitmap
import android.net.Uri
import androidx.media3.common.MediaMetadata
import com.google.common.util.concurrent.ListenableFuture

/** Turns a song's picture into a bitmap for the lock screen. */
interface BitmapLoader {
    fun supportsMimeType(mimeType: String): Boolean
    fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap>
    fun loadBitmap(uri: Uri): ListenableFuture<Bitmap>

    fun loadBitmapFromMetadata(metadata: MediaMetadata): ListenableFuture<Bitmap>? {
        metadata.artworkData?.let { return decodeBitmap(it) }
        metadata.artworkUri?.let { return loadBitmap(it) }
        return null
    }
}
