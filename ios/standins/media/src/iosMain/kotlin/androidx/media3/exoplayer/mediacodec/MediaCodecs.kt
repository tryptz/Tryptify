/*
 * The phone's codec hooks. An iPhone's sound is decoded by its own code
 * (tf.tryptify.media.decode), so nothing here is ever asked to decode; the
 * types are here because the phone's player sets its preferences through them.
 */
package androidx.media3.exoplayer.mediacodec

import android.media.MediaFormat
import androidx.media3.common.Format

class MediaCodecInfo internal constructor(val name: String, val mimeType: String, val codecMimeType: String)

fun interface MediaCodecSelector {
    fun getDecoderInfos(mimeType: String, requiresSecureDecoder: Boolean, requiresTunnelingDecoder: Boolean): List<MediaCodecInfo>

    companion object {
        /** No system decoder to choose from. */
        val DEFAULT: MediaCodecSelector = MediaCodecSelector { _, _, _ -> emptyList() }
    }
}

interface MediaCodecAdapter {
    class Configuration(val codecInfo: MediaCodecInfo, val mediaFormat: MediaFormat, val format: Format)

    interface Factory {
        fun createAdapter(configuration: Configuration): MediaCodecAdapter
    }

    fun release()
}

class DefaultMediaCodecAdapterFactory : MediaCodecAdapter.Factory {
    override fun createAdapter(configuration: MediaCodecAdapter.Configuration): MediaCodecAdapter =
        throw java.io.IOException("No MediaCodec on an iPhone: ${configuration.codecInfo.name}")
}
