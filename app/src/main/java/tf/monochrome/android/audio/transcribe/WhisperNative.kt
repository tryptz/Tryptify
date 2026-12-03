// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import java.nio.FloatBuffer

/**
 * whisper.cpp, through `libmonochrome_whisper.so` (cpp/whisper, built from
 * third_party/whisper.cpp). The library is loaded the first time this object
 * is used — only when a song is transcribed — not when the app starts.
 *
 * Handles are native pointers owned by the caller: a model from [load] is
 * released with [free], a job from [newJob] with [freeJob]. [transcribe]
 * blocks until it is done or [cancel]led; [progress] and [status] may be read
 * from any thread meanwhile.
 */
internal object WhisperNative {
    init {
        System.loadLibrary("monochrome_whisper")
    }

    external fun systemInfo(): String

    /** The model at [path] with its alignment [heads] ([AlignmentHeads.code]), or 0 if it could not be read as one. */
    external fun load(path: String, heads: Int): Long

    external fun free(model: Long)

    external fun newJob(): Long

    external fun freeJob(job: Long)

    external fun cancel(job: Long)

    /** 0..100. */
    external fun progress(job: Long): Int

    /** 0 done, 1 cancelled, -1 failed. */
    external fun status(job: Long): Int

    /**
     * The first [count] samples of [pcm] — 16 kHz mono, a direct buffer
     * ([PcmBuffer]) — heard by [model]; the transcript's bytes ([WhisperTranscript]).
     */
    external fun transcribe(model: Long, job: Long, pcm: FloatBuffer, count: Int, language: String, threads: Int): ByteArray
}
