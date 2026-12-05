// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import tf.monochrome.android.R
import tf.monochrome.android.data.api.LrcFormat
import tf.monochrome.android.data.repository.MusicRepository
import tf.monochrome.android.data.repository.TimedLyricsStore
import tf.monochrome.android.domain.model.Lyrics
import tf.monochrome.android.domain.model.Track

/**
 * Lyrics by AI's one job ([LyricsAiJobs]) as a background job: a model's
 * download, or a song heard and its lyrics written or synced.
 *
 * Hearing a song takes minutes on a big model, and it used to live in the
 * lyrics editor's view model: leave the page and it stopped. Here WorkManager
 * owns it, as it owns chart generation ([tf.monochrome.android.audio.stepmania.StepManiaGenerationWorker]):
 * a foreground job with its progress and a Cancel button in a notification,
 * the only way Android lets an app keep working that long out of sight.
 *
 * What a song's job hears goes to the editor when the editor is on screen
 * and shows that song ([LyricsAiJobs.page]); otherwise it is saved for the
 * song, as the editor's Save saves, and a notification says so.
 */
@HiltWorker
class LyricsAiWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val jobs: LyricsAiJobs,
    private val transcriber: LyricsTranscriber,
    private val models: WhisperModelStore,
    private val store: TimedLyricsStore,
    private val repository: MusicRepository,
) : CoroutineWorker(context, params) {

    private var lastShownAt = 0L
    private var lastShown: Pair<Int, Any?>? = null

    override suspend fun doWork(): Result {
        // Cancelled before it ran, or restarted after Android ended the app: nothing to do.
        val job = jobs.current() ?: return Result.success()
        // Best effort, as for charts: a job that only loses its notification
        // is better than one that never runs.
        runCatching { setForeground(foregroundInfo(job, jobs.state.value)) }

        var note: AiNote? = null
        try {
            note = when (job) {
                is LyricsAiJobs.Job.Download -> download(job)
                is LyricsAiJobs.Job.Listen -> listen(job)
            }
        } catch (e: CancellationException) {
            // Cancelled by the listener, it says nothing; stopped by Android, it says it did not finish.
            if (stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP && jobs.isCurrent(job)) {
                note = AiNote.Failed(TranscribeError.Reason.FAILED)
                if (jobs.page == null) notifyDone(note)
            }
            throw e
        } finally {
            withContext(NonCancellable) { jobs.finish(job, note) }
        }
        // Nobody is on the page to read it: say it where they are.
        if (jobs.page == null) notifyDone(note)
        return Result.success()
    }

    private suspend fun download(job: LyricsAiJobs.Job.Download): AiNote = try {
        models.download(job.model) { p -> report(job, LyricsAiJobs.State.Downloading(job.model, p)) }
        AiNote.ModelReady
    } catch (e: CancellationException) {
        throw e
    } catch (e: WhisperModelStore.ModelError) {
        AiNote.ModelFailed(e.reason)
    } catch (e: Exception) {
        AiNote.ModelFailed(WhisperModelStore.Reason.NETWORK)
    }

    private suspend fun listen(job: LyricsAiJobs.Job.Listen): AiNote {
        val model = job.model?.let { models.file(it) } ?: models.custom
        val onProgress = { stage: LyricsTranscriber.Stage, p: Float ->
            report(job, LyricsAiJobs.State.Working(job.track.id, job.track.title, stage, p))
        }
        val heard = try {
            when (job) {
                is LyricsAiJobs.Job.Write ->
                    LyricsAiJobs.Heard.Written(job.track.id, transcriber.transcribe(job.track, model, job.language, onProgress))
                is LyricsAiJobs.Job.Sync ->
                    LyricsAiJobs.Heard.Synced(job.track.id, transcriber.sync(job.track, job.lyrics, model, job.language, onProgress))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TranscribeError) {
            return AiNote.Failed(e.reason)
        } catch (e: Exception) {
            // The class only: a message can carry a stream's address.
            Log.w(TAG, "lyrics by AI failed: ${e.javaClass.name}")
            return AiNote.Failed(TranscribeError.Reason.FAILED)
        }
        // Nothing to put anywhere.
        when (heard) {
            is LyricsAiJobs.Heard.Written -> if (heard.lines.isEmpty()) return AiNote.HeardNothing
            is LyricsAiJobs.Heard.Synced -> if (heard.result.matched <= 0f) return AiNote.SyncedNothing
        }
        // The editor on that song takes it, one undo step for the listener to save.
        withContext(Dispatchers.Main.immediate) { jobs.page?.take(heard) }?.let { return it }

        // Otherwise it is kept for the song, as the editor's Save keeps it.
        val (lyrics, said) = when (heard) {
            is LyricsAiJobs.Heard.Written ->
                Lyrics(lines = heard.lines, isSynced = true) to AiNote.Heard(heard.lines.size)
            is LyricsAiJobs.Heard.Synced -> {
                val percent = (heard.result.matched * 100).roundToInt()
                heard.result.lyrics to
                    if (heard.result.matched < LyricAligner.TRUSTED_SHARE) AiNote.Doubtful(percent)
                    else AiNote.Synced(heard.result.timedLines, percent)
            }
        }
        withContext(NonCancellable) { save(job.track, lyrics) }
        return AiNote.Saved(job.track.title, said)
    }

    /** As the editor's Save: kept for good, shown in the player at once, and the `.lrc` beside the download. */
    private suspend fun save(track: Track, lyrics: Lyrics) {
        val sorted = lyrics.copy(lines = lyrics.lines.sortedBy { it.timeMs }, isSynced = true)
        val lrc = LrcFormat.write(sorted, track.title, track.artist?.name, track.duration.takeIf { it > 0 }?.let { it * 1000L })
        store.publish(track.id, sorted, lrc)
        repository.forgetLyrics(track.id)
        jobs.saved(track.id, sorted)
    }

    /**
     * Progress for the page, every time, and the notification at most a few
     * times a second and on a new whole percent or stage, since Android drops
     * updates that come faster.
     */
    private fun report(job: LyricsAiJobs.Job, state: LyricsAiJobs.State) {
        jobs.report(job, state)
        val shown = when (state) {
            is LyricsAiJobs.State.Downloading -> (state.progress * 100).toInt() to null
            is LyricsAiJobs.State.Working -> (state.progress * 100).toInt() to state.stage
            LyricsAiJobs.State.Idle -> return
        }
        val now = SystemClock.elapsedRealtime()
        synchronized(this) {
            if (shown == lastShown || now - lastShownAt < UPDATE_MS) return
            lastShown = shown
            lastShownAt = now
        }
        // The model's progress comes from its own threads, which do not suspend.
        runCatching { setForegroundAsync(foregroundInfo(job, state)) }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val job = jobs.current() ?: LyricsAiJobs.Job.Download(WhisperModel.DEFAULT)
        return foregroundInfo(job, jobs.state.value)
    }

    private fun foregroundInfo(job: LyricsAiJobs.Job, state: LyricsAiJobs.State): ForegroundInfo {
        val context = applicationContext
        val res = context.resources
        createChannel(context)
        val (title, text, progress) = when (state) {
            is LyricsAiJobs.State.Downloading -> Triple(
                res.getString(R.string.lyrics_ai_downloading, res.getString(LyricsAiText.modelLabel(state.model))),
                null,
                state.progress,
            )
            is LyricsAiJobs.State.Working -> Triple(state.title, res.getString(LyricsAiText.stage(state.stage)), state.progress)
            LyricsAiJobs.State.Idle -> when (job) {
                is LyricsAiJobs.Job.Download -> Triple(
                    res.getString(R.string.lyrics_ai_downloading, res.getString(LyricsAiText.modelLabel(job.model))),
                    null,
                    -1f,
                )
                is LyricsAiJobs.Job.Listen -> Triple(job.track.title, res.getString(R.string.lyrics_ai_stage_hearing), -1f)
            }
        }
        val notification: Notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText(res.getString(R.string.lyrics_ai_section))
            .setContentIntent(openApp())
            .addAction(0, res.getString(android.R.string.cancel), WorkManager.getInstance(context).createCancelPendingIntent(id))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, (progress * 100).roundToInt().coerceIn(0, 100), progress < 0f)
            .build()
        return when {
            // Hearing a song is long work on media, which Android 15 has a type for.
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && job is LyricsAiJobs.Job.Listen ->
                ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    /** How the job ended, for a listener who is not on the page. */
    private fun notifyDone(note: AiNote?) {
        note ?: return
        val context = applicationContext
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        createChannel(context)
        val text = LyricsAiText.note(context.resources, note)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(context.getString(R.string.lyrics_ai_section))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build()
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(DONE_NOTIFICATION_ID, notification)
    }

    private fun openApp(): PendingIntent? {
        val launch = applicationContext.packageManager
            .getLaunchIntentForPackage(applicationContext.packageName) ?: return null
        return PendingIntent.getActivity(
            applicationContext,
            0,
            launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        private const val TAG = "LyricsAi"
        private const val WORK_NAME = "lyrics_ai"
        private const val CHANNEL_ID = "lyrics_ai"
        private const val NOTIFICATION_ID = 8400
        private const val DONE_NOTIFICATION_ID = 8401
        private const val UPDATE_MS = 500L

        /** Runs the job [LyricsAiJobs] holds, after one still stopping. */
        fun start(context: Context) {
            val work = OneTimeWorkRequestBuilder<LyricsAiWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }

        private fun createChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.lyrics_ai_section), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                },
            )
        }
    }
}
