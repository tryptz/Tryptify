// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import java.io.File
import java.io.RandomAccessFile
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tf.monochrome.android.domain.model.LyricLine
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.Track

/** Why a song could not be transcribed. */
class TranscribeError(val reason: Reason) : Exception(reason.name) {
    enum class Reason {
        /** The song could not be found to play. */
        NOT_FOUND,
        /** A stream that cannot be read whole: DASH, or live with no end. */
        NOT_READABLE,
        NETWORK,
        SPACE,
        /** Nothing could be decoded from it. */
        NO_SOUND,
        TOO_LONG,
        BAD_MODEL,
        /** whisper.cpp's library did not load on this phone. */
        NO_ENGINE,
        FAILED,
    }
}

/**
 * Writes a song's lyrics by listening to it, on the phone, in one pass: the
 * song made 16 kHz mono ([SongAudio]), heard by a Whisper model through
 * whisper.cpp ([WhisperNative]) that writes the words and times each one by
 * where it listened ([WhisperRules.alignmentHeads], [WordTiming]), and turned
 * into timed lines with word times ([TranscriptLyrics]). Only a stream's own
 * audio is fetched, as the player would fetch it; the song and its words
 * never leave the phone.
 *
 * Ported from TrypT-Recorder's lyrics editor, where it hears a video's mix.
 */
@Singleton
class LyricsTranscriber @Inject constructor(
    private val songAudio: SongAudio,
) {
    /** What it is doing: fetching a stream, reading the song, the model listening. */
    enum class Stage { FETCHING, HEARING, LISTENING }

    /** The song's lyrics as the model hears them: lines with their words' times. */
    suspend fun transcribe(track: Track, model: File, language: String, onProgress: (Stage, Float) -> Unit): List<LyricLine> {
        val (segments, _) = hear(track, model, language, onProgress)
        return withContext(Dispatchers.Default) { TranscriptLyrics.lines(segments) }
    }

    /**
     * [lyrics], word for word as they are, timed — lines and words — by where
     * the model heard them in the song ([LyricAligner]).
     */
    suspend fun sync(track: Track, lyrics: Lyrics, model: File, language: String, onProgress: (Stage, Float) -> Unit): LyricAligner.Result {
        val (segments, durationUs) = hear(track, model, language, onProgress)
        return withContext(Dispatchers.Default) { LyricAligner.align(lyrics, segments, durationUs) }
    }

    /**
     * What the model hears in the song, and the song's length. Reports each
     * stage's progress (0..1, -1 when unknown) to [onProgress]; throws
     * [TranscribeError], or cancels — the model then stops within moments.
     */
    private suspend fun hear(track: Track, model: File, language: String, onProgress: (Stage, Float) -> Unit): Pair<List<TranscriptSegment>, Long> {
        // The engine first: a phone that cannot load it is told so before the song is fetched.
        // The library failing to load is an UnsatisfiedLinkError the first
        // time and a NoClassDefFoundError every time after: both LinkageErrors.
        val native = try {
            WhisperNative
        } catch (e: LinkageError) {
            throw TranscribeError(TranscribeError.Reason.NO_ENGINE)
        }

        // 1. The song, as the model hears sound.
        val song = songAudio.hear(track, onProgress)

        // 2. Heard by the model, off the main thread.
        val handle = withContext(Dispatchers.IO) {
            // Which heads time its words: told from the file's first bytes. A
            // file that cannot be read fails to load below, as a bad model.
            val header = runCatching {
                RandomAccessFile(model, "r").use { f ->
                    ByteArray(minOf(f.length(), WhisperRules.HEADER_BYTES.toLong()).toInt()).also { f.readFully(it) }
                }
            }.getOrDefault(ByteArray(0))
            native.load(model.absolutePath, WhisperRules.alignmentHeads(header).code)
        }
        if (handle == 0L) throw TranscribeError(TranscribeError.Reason.BAD_MODEL)
        val job = native.newJob()
        try {
            onProgress(Stage.LISTENING, 0f)
            val bytes = coroutineScope {
                // Reads the model's progress; on cancellation, tells it to stop.
                val watcher = launch {
                    try {
                        while (true) {
                            delay(PROGRESS_MS)
                            onProgress(Stage.LISTENING, native.progress(job) / 100f)
                        }
                    } finally {
                        native.cancel(job)
                    }
                }
                val threads = WhisperRules.threads(Runtime.getRuntime().availableProcessors())
                val heard = withContext(Dispatchers.Default) {
                    native.transcribe(handle, job, song.pcm.samples, song.pcm.size, language, threads)
                }
                watcher.cancel()
                heard
            }
            when (native.status(job)) {
                0 -> Unit
                1 -> throw CancellationException("transcription cancelled")
                else -> throw TranscribeError(TranscribeError.Reason.FAILED)
            }
            onProgress(Stage.LISTENING, 1f)
            return WordTiming.settle(WhisperTranscript.parse(bytes)) to song.durationUs
        } finally {
            native.freeJob(job)
            withContext(Dispatchers.IO + NonCancellable) { native.free(handle) }
        }
    }

    private companion object {
        const val PROGRESS_MS = 250L
    }
}
