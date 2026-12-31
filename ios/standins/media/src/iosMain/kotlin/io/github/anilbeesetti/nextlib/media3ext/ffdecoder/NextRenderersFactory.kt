package io.github.anilbeesetti.nextlib.media3ext.ffdecoder

import android.content.Context
import androidx.media3.exoplayer.DefaultRenderersFactory

/** NextLib's factory adds FFmpeg to Android's decoders. The iPhone's decoding side knows those formats already. */
open class NextRenderersFactory(context: Context) : DefaultRenderersFactory(context)
