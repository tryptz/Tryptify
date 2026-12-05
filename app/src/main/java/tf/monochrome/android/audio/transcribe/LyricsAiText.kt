// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import android.content.res.Resources
import tf.monochrome.android.R

/**
 * Lyrics by AI's words, for the editor's page and the notification alike,
 * so a job that ends while the listener is away says what it would have
 * said on the page.
 */
object LyricsAiText {
    fun modelLabel(model: WhisperModel): Int = when (model) {
        WhisperModel.TINY -> R.string.lyrics_ai_model_tiny
        WhisperModel.BASE -> R.string.lyrics_ai_model_base
        WhisperModel.SMALL -> R.string.lyrics_ai_model_small
        WhisperModel.LARGE_TURBO -> R.string.lyrics_ai_model_large
    }

    fun stage(stage: LyricsTranscriber.Stage): Int = when (stage) {
        LyricsTranscriber.Stage.FETCHING -> R.string.lyrics_ai_stage_fetching
        LyricsTranscriber.Stage.HEARING -> R.string.lyrics_ai_stage_hearing
        LyricsTranscriber.Stage.LISTENING -> R.string.lyrics_ai_stage_listening
    }

    /** Whether [note] is a failure or a warning, shown in the error colour. */
    fun isTrouble(note: AiNote): Boolean = when (note) {
        is AiNote.ModelFailed, is AiNote.Failed, AiNote.HeardNothing, AiNote.SyncedNothing, is AiNote.Doubtful -> true
        is AiNote.Saved -> isTrouble(note.what)
        else -> false
    }

    fun note(res: Resources, note: AiNote): String = when (note) {
        AiNote.ModelReady -> res.getString(R.string.lyrics_ai_model_ready)
        is AiNote.ModelFailed -> res.getString(
            when (note.reason) {
                WhisperModelStore.Reason.NETWORK -> R.string.lyrics_ai_error_download
                WhisperModelStore.Reason.CHECKSUM -> R.string.lyrics_ai_error_checksum
                WhisperModelStore.Reason.SPACE -> R.string.lyrics_ai_error_space
                WhisperModelStore.Reason.NOT_A_MODEL -> R.string.lyrics_ai_error_not_model
            },
        )
        is AiNote.Heard -> res.getQuantityString(R.plurals.lyrics_ai_heard, note.lines, note.lines)
        AiNote.HeardNothing -> res.getString(R.string.lyrics_ai_heard_nothing)
        is AiNote.Synced -> res.getQuantityString(R.plurals.lyrics_ai_synced, note.lines, note.lines, note.percent)
        is AiNote.Doubtful -> res.getString(R.string.lyrics_ai_sync_doubtful, note.percent)
        AiNote.SyncedNothing -> res.getString(R.string.lyrics_ai_sync_nothing)
        is AiNote.Saved -> res.getString(R.string.lyrics_ai_saved_for, note(res, note.what), note.title)
        is AiNote.Failed -> res.getString(
            when (note.reason) {
                TranscribeError.Reason.NOT_FOUND -> R.string.lyrics_ai_error_not_found
                TranscribeError.Reason.NOT_READABLE -> R.string.lyrics_ai_error_not_readable
                TranscribeError.Reason.NETWORK -> R.string.lyrics_ai_error_fetch
                TranscribeError.Reason.SPACE -> R.string.lyrics_ai_error_space
                TranscribeError.Reason.NO_SOUND -> R.string.lyrics_ai_error_no_sound
                TranscribeError.Reason.TOO_LONG -> R.string.lyrics_ai_error_too_long
                TranscribeError.Reason.BAD_MODEL -> R.string.lyrics_ai_error_not_model
                TranscribeError.Reason.NO_ENGINE -> R.string.lyrics_ai_error_engine
                TranscribeError.Reason.FAILED -> R.string.lyrics_ai_error_failed
            },
        )
    }
}
