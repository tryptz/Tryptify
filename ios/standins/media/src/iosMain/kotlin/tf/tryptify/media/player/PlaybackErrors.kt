package tf.tryptify.media.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.DataSourceException
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.MediaSource
import java.io.FileNotFoundException
import java.io.IOException
import tf.tryptify.media.PcmDecodeException

/** Puts Media3's name to what went wrong. */
internal object PlaybackErrors {
    fun of(e: Throwable, format: Format?, id: MediaSource.MediaPeriodId?): ExoPlaybackException = when (e) {
        is ExoPlaybackException -> e
        is AudioSink.ConfigurationException, is AudioSink.InitializationException ->
            ExoPlaybackException.createForRenderer(e, format, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED, id)
        is AudioSink.WriteException ->
            ExoPlaybackException.createForRenderer(e, format, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED, id)
        is PcmDecodeException -> ExoPlaybackException.createForRenderer(
            e,
            format,
            if (e.unsupported) PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED else PlaybackException.ERROR_CODE_DECODING_FAILED,
            id,
        )
        is ParserException -> ExoPlaybackException.createForSource(e, parserCode(e), id)
        is DataSourceException -> ExoPlaybackException.createForSource(e, e.reason, id)
        is FileNotFoundException -> ExoPlaybackException.createForSource(e, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, id)
        is IOException -> ExoPlaybackException.createForSource(e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, id)
        is IllegalStateException, is IllegalArgumentException ->
            ExoPlaybackException.createForUnexpected(e as RuntimeException, PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK)
        is RuntimeException -> ExoPlaybackException.createForUnexpected(e)
        else -> ExoPlaybackException.createForUnexpected(RuntimeException(e.message, e))
    }

    private fun parserCode(e: ParserException): Int = when {
        e.dataType == C.DATA_TYPE_MEDIA && e.contentIsMalformed -> PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
        e.dataType == C.DATA_TYPE_MEDIA -> PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        e.dataType == C.DATA_TYPE_MANIFEST && e.contentIsMalformed -> PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED
        e.dataType == C.DATA_TYPE_MANIFEST -> PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED
        else -> PlaybackException.ERROR_CODE_UNSPECIFIED
    }
}
