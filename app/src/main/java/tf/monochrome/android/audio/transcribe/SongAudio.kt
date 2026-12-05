// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import tf.monochrome.android.audio.sampler.PcmDecoder
import tf.monochrome.android.data.cache.DeezerStreamCacheManager
import tf.monochrome.android.data.cache.QobuzStreamCacheManager
import tf.monochrome.android.domain.model.AudioQuality
import tf.monochrome.android.domain.model.PlaybackSource
import tf.monochrome.android.domain.model.Track
import tf.monochrome.android.player.MediaDataSources
import tf.monochrome.android.player.StreamResolver
import tf.monochrome.android.player.UnifiedTrackRegistry
import tf.monochrome.android.player.preview.SongPreview

/**
 * A song as the speech model hears it: the whole of it, 16 kHz mono
 * ([SpeechResampler]), in native memory ([PcmBuffer]).
 *
 * The song is found as the player finds it ([StreamResolver], asked as for a
 * track coming up: never about another service), so a copy on the phone wins
 * over any stream. What it finds is read in one of two ways:
 *  - **A file or content URI** (the library, downloads, a YouTube song's
 *    cached file) is decoded where it lies ([PcmDecoder]).
 *  - **A stream** (TIDAL, Qobuz, Deezer, SoundCloud, a music server) is
 *    fetched whole into the cache first, through the player's own way to the
 *    bytes ([MediaDataSources]: home-only http, a server's password, the
 *    Qobuz and Deezer caches), then decoded and deleted. It is asked for at
 *    the song preview's 320 kbps, unless the Qobuz or Deezer cache already has
 *    it whole: plenty for a voice, and a few megabytes rather than a
 *    lossless file's tens.
 *
 * Not read: a DASH stream (TIDAL's hi-res: many pieces and a manifest, no
 * one file), and a stream with no length (live radio, which never ends).
 * Both are [TranscribeError.Reason.NOT_READABLE]; a download of the song can
 * be heard.
 */
@Singleton
@OptIn(UnstableApi::class)
class SongAudio @Inject constructor(
    @ApplicationContext private val context: Context,
    private val resolver: StreamResolver,
    private val registry: UnifiedTrackRegistry,
    private val qobuzCache: QobuzStreamCacheManager,
    private val deezerCache: DeezerStreamCacheManager,
    private val dataSources: MediaDataSources,
) {
    /** The song heard: [pcm]'s first [PcmBuffer.size] samples, [durationUs] long. */
    class Heard(val pcm: PcmBuffer, val durationUs: Long)

    /** Where the song's sound is, as the player would play it, or why it cannot be read. */
    sealed interface Source {
        data class Local(val uri: Uri) : Source
        data class Stream(val uri: Uri) : Source
        data class Unreadable(val reason: TranscribeError.Reason) : Source
    }

    suspend fun hear(track: Track, onProgress: (LyricsTranscriber.Stage, Float) -> Unit): Heard {
        if (track.duration.toLong() * 1_000_000 > WhisperRules.MAX_SONG_US) throw TranscribeError(TranscribeError.Reason.TOO_LONG)
        val source = withContext(Dispatchers.IO) { find(track) }
        return when (source) {
            is Source.Unreadable -> throw TranscribeError(source.reason)
            is Source.Local -> decode(source.uri, onProgress)
            is Source.Stream -> {
                if (track.duration <= 0) throw TranscribeError(TranscribeError.Reason.NOT_READABLE)
                val file = fetch(source.uri, onProgress)
                try {
                    decode(Uri.fromFile(file), onProgress)
                } finally {
                    file.delete()
                }
            }
        }
    }

    /** The song as the player would play it, at the preview's quality. */
    private fun sourceOf(uri: Uri?, mimeType: String?): Source = when (wayOf(uri?.toString(), mimeType)) {
        Way.LOCAL -> Source.Local(requireNotNull(uri))
        Way.STREAM -> Source.Stream(requireNotNull(uri))
        Way.NOT_FOUND -> Source.Unreadable(TranscribeError.Reason.NOT_FOUND)
        Way.NOT_READABLE -> Source.Unreadable(TranscribeError.Reason.NOT_READABLE)
    }

    private suspend fun find(track: Track): Source {
        val unified = registry[track.id]
        if (unified != null) {
            val quality = when (val s = unified.source) {
                is PlaybackSource.QobuzCached -> cheapest(s.qobuzId, null)
                is PlaybackSource.DeezerPreview -> cheapest(null, s.deezerId)
                else -> SongPreview.PREVIEW_QUALITY
            }
            val resolved = resolver.resolveUnifiedTrack(unified, askForOtherService = false, quality = quality)
            return when {
                !resolved.isPlayable -> Source.Unreadable(TranscribeError.Reason.NOT_FOUND)
                resolved.isDash || resolved.isEncrypted -> Source.Unreadable(TranscribeError.Reason.NOT_READABLE)
                else -> sourceOf(resolved.mediaItem.localConfiguration?.uri, resolved.mediaItem.localConfiguration?.mimeType)
            }
        }
        val (item, _) = resolver.resolveMediaItem(track, askForOtherService = false, quality = cheapest(track.id, track.deezerId))
        return sourceOf(item?.localConfiguration?.uri, item?.localConfiguration?.mimeType)
    }

    /**
     * What the song preview streams at, unless the Qobuz or Deezer cache has
     * the song whole at any quality: that is read from the phone (null asks
     * for no quality, and the resolver finds it first).
     */
    private fun cheapest(qobuzId: Long?, deezerId: Long?): AudioQuality? {
        for (quality in AudioQuality.entries) {
            if (qobuzId != null && runCatching { qobuzCache.peekCached(qobuzId, quality) }.getOrNull() != null) return null
            if (deezerId != null && runCatching { deezerCache.peekCached(deezerId, quality) }.getOrNull() != null) return null
        }
        return SongPreview.PREVIEW_QUALITY
    }

    /**
     * Copies the stream at [uri] into the cache, reporting [LyricsTranscriber.Stage.FETCHING]
     * (-1 while its length is unknown). Throws [TranscribeError] and leaves nothing behind.
     */
    private suspend fun fetch(uri: Uri, onProgress: (LyricsTranscriber.Stage, Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, TEMP_DIR)
        // A copy left by a run the app did not live to finish goes first.
        dir.deleteRecursively()
        dir.mkdirs()
        val file = File(dir, "song")
        val source = dataSources.factory(USER_AGENT).createDataSource()
        var done = false
        try {
            val length = source.open(DataSpec(uri))
            val known = length != C.LENGTH_UNSET.toLong()
            if (known && length > MAX_FETCH_BYTES) throw TranscribeError(TranscribeError.Reason.TOO_LONG)
            ensureRoom(dir, if (known) length else UNKNOWN_LENGTH_ROOM)
            onProgress(LyricsTranscriber.Stage.FETCHING, if (known) 0f else -1f)
            file.outputStream().buffered(BUFFER).use { out ->
                val buffer = ByteArray(BUFFER)
                var written = 0L
                var reported = 0f
                while (true) {
                    coroutineContext.ensureActive()
                    val count = source.read(buffer, 0, buffer.size)
                    if (count == C.RESULT_END_OF_INPUT) break
                    out.write(buffer, 0, count)
                    written += count
                    if (written > MAX_FETCH_BYTES) throw TranscribeError(TranscribeError.Reason.TOO_LONG)
                    if (known) {
                        val share = (written.toFloat() / length).coerceAtMost(1f)
                        if (share - reported >= 0.01f) {
                            reported = share
                            onProgress(LyricsTranscriber.Stage.FETCHING, share)
                        }
                    }
                }
            }
            onProgress(LyricsTranscriber.Stage.FETCHING, 1f)
            done = true
            file
        } catch (e: CancellationException) {
            throw e
        } catch (e: TranscribeError) {
            throw e
        } catch (e: IOException) {
            // Never the address in a log or a note: a music server's has its sign-in in it.
            throw TranscribeError(TranscribeError.Reason.NETWORK)
        } finally {
            runCatching { source.close() }
            if (!done) file.delete()
        }
    }

    /** [uri] decoded and made 16 kHz mono, reporting [LyricsTranscriber.Stage.HEARING]. */
    private suspend fun decode(uri: Uri, onProgress: (LyricsTranscriber.Stage, Float) -> Unit): Heard = withContext(Dispatchers.Default) {
        val job = coroutineContext
        var pcm: PcmBuffer? = null
        var resampler: SpeechResampler? = null
        var rate = 0
        var expected = 0L
        var frames = 0L
        var reported = 0f
        onProgress(LyricsTranscriber.Stage.HEARING, 0f)
        try {
            PcmDecoder.stream(
                context = context,
                uri = uri,
                isActive = { job.isActive },
                onFormat = { format ->
                    if (format.durationUs > WhisperRules.MAX_SONG_US) throw TranscribeError(TranscribeError.Reason.TOO_LONG)
                    rate = format.sampleRate
                    expected = format.estimatedFrames
                    val seconds = if (format.durationUs > 0) format.durationUs / 1_000_000 + 1 else GUESSED_SECONDS
                    val buffer = PcmBuffer((seconds * SpeechResampler.RATE).toInt())
                    pcm = buffer
                    resampler = SpeechResampler(format.sampleRate, buffer)
                },
            ) { left, right, count ->
                resampler?.feed(left, right, count)
                frames += count
                // A file that runs on past what it said, or never said.
                if (frames > WhisperRules.MAX_SONG_US / 1_000_000 * rate) throw TranscribeError(TranscribeError.Reason.TOO_LONG)
                if (expected > 0) {
                    val share = (frames.toFloat() / expected).coerceAtMost(1f)
                    if (share - reported >= 0.01f) {
                        reported = share
                        onProgress(LyricsTranscriber.Stage.HEARING, share)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TranscribeError) {
            throw e
        } catch (e: Exception) {
            // No audio track, or no decoder on this phone for it.
            throw TranscribeError(TranscribeError.Reason.NO_SOUND)
        }
        job.ensureActive()
        val heard = pcm
        if (frames == 0L || heard == null || rate <= 0) throw TranscribeError(TranscribeError.Reason.NO_SOUND)
        resampler?.finish()
        onProgress(LyricsTranscriber.Stage.HEARING, 1f)
        Heard(heard, frames * 1_000_000 / rate)
    }

    private fun ensureRoom(dir: File, bytes: Long) {
        val storage = context.getSystemService(StorageManager::class.java)
        val available = runCatching { storage.getAllocatableBytes(storage.getUuidForPath(dir)) }.getOrDefault(dir.usableSpace)
        if (available < bytes + SPARE_BYTES) throw TranscribeError(TranscribeError.Reason.SPACE)
    }

    companion object {
        /** The cache folder a stream is copied into while it is heard. */
        const val TEMP_DIR = "lyrics-ai"
        private const val USER_AGENT = "Tryptify/1.0 ( https://github.com/tryptz/tryptify )"
        private const val BUFFER = 256 * 1024
        /** More than half an hour of the largest lossless stream. */
        private const val MAX_FETCH_BYTES = 2L shl 30
        /** Room asked for a stream that does not say its length: half an hour of hi-res FLAC. */
        private const val UNKNOWN_LENGTH_ROOM = 600L shl 20
        private const val SPARE_BYTES = 200L shl 20
        /** Room first made for a file that does not say its length; it grows past it. */
        private const val GUESSED_SECONDS = 300L

        /** How a resolved song is read: where it lies, fetched first, or not at all (and why). */
        enum class Way { LOCAL, STREAM, NOT_FOUND, NOT_READABLE }

        /**
         * The way to read a song resolved to [uri] of [mimeType]. A DASH
         * manifest (as a link, or inline as a data: URI) has no one file to
         * read; files and content URIs are read where they are; anything else
         * (http, qobuz://, deezer://) is a stream. Pure, for SongAudioTest.
         */
        internal fun wayOf(uri: String?, mimeType: String?): Way {
            if (uri.isNullOrBlank()) return Way.NOT_FOUND
            val scheme = uri.substringBefore(':', "").lowercase()
            return when {
                mimeType == MimeTypes.APPLICATION_MPD || scheme == "data" -> Way.NOT_READABLE
                scheme == "file" || scheme == "content" -> Way.LOCAL
                scheme.isEmpty() -> Way.NOT_FOUND
                else -> Way.STREAM
            }
        }
    }
}
