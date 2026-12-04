package tf.monochrome.android.ui.player

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import tf.tryptify.desktop.player.coverFile
import tf.tryptify.desktop.player.rememberCover
import java.nio.ByteBuffer

// The Windows build's half of the glass's backdrop art. The phone's file of
// this name decodes the cover with Coil; here the cover is the one already
// read from the music file's tags (`player/Cover.kt`), made small.

/** The side of the thumbnail the glass lenses, as on the phone. */
private const val ART_SIZE = 128

/**
 * The current cover as a shader input, or null when there is nothing to lens.
 * [coverUrl] names the music file ([coverFile]), as everywhere on Windows. The last
 * song's art is held until the next one's is made, as on the phone.
 */
@Composable
internal fun rememberBackdropArt(coverUrl: String?, enabled: Boolean): BackdropArt? {
    val file = if (enabled && !coverUrl.isNullOrBlank()) coverFile(coverUrl) else null
    val cover = rememberCover(file)
    var art by remember { mutableStateOf<BackdropArt?>(null) }
    LaunchedEffect(cover, file) {
        art = if (file == null || cover == null) null else withContext(Dispatchers.Default) { artOf(cover.image) }
    }
    return art
}

/** The cover at [ART_SIZE] a side, premultiplied RGBA, as a bilinear shader: the phone's thumbnail. */
private fun artOf(cover: ImageBitmap): BackdropArt {
    val info = ImageInfo(ART_SIZE, ART_SIZE, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
    val small = org.jetbrains.skia.Bitmap()
    val bytes = try {
        small.allocPixels(info)
        Image.makeFromBitmap(cover.asSkiaBitmap()).use { image ->
            Canvas(small).use {
                it.drawImageRect(
                    image,
                    Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
                    Rect.makeWH(ART_SIZE.toFloat(), ART_SIZE.toFloat()),
                    FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                    null,
                    true,
                )
            }
        }
        small.readPixels(info, ART_SIZE * 4, 0, 0) ?: ByteArray(ART_SIZE * ART_SIZE * 4)
    } finally {
        small.close()
    }
    val bitmap = Bitmap.createBitmap(ART_SIZE, ART_SIZE, Bitmap.Config.ARGB_8888)
    bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
    return BackdropArt(
        // Bilinear, as the phone asks for it: the thumbnail stands in for a blur only when it is filtered.
        shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            filterMode = BitmapShader.FILTER_MODE_LINEAR
        },
        width = ART_SIZE,
        height = ART_SIZE,
    )
}
