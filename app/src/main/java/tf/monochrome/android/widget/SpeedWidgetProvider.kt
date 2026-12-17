package tf.monochrome.android.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.View
import androidx.compose.ui.graphics.toArgb
import android.widget.RemoteViews
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tf.monochrome.android.MonochromeApp
import tf.monochrome.android.R
import tf.monochrome.android.audio.PitchRatio
import tf.monochrome.android.audio.SpeedUnit
import tf.monochrome.android.data.preferences.PreferencesManager
import tf.monochrome.android.locale.AppLanguage
import tf.monochrome.android.ui.main.MainActivity
import java.util.Locale
import kotlin.math.roundToInt

/** Native RemoteViews for fast repeated taps. No polling, alarm or background service. */
class SpeedWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val tap = SpeedTap.entries.firstOrNull { action == PREFIX + it.name }
        if (tap == null && action !in HOST_EVENTS) {
            super.onReceive(context, intent)
            return
        }
        val result = goAsync()
        submit(context, tap) { result.finish() }
    }

    companion object {
        private const val PREFIX = "tf.monochrome.android.widget.speed."
        private val HOST_EVENTS = setOf(
            AppWidgetManager.ACTION_APPWIDGET_UPDATE, AppWidgetManager.ACTION_APPWIDGET_ENABLED,
            AppWidgetManager.ACTION_APPWIDGET_DISABLED, AppWidgetManager.ACTION_APPWIDGET_RESTORED,
            AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED, AppWidgetManager.ACTION_APPWIDGET_DELETED,
        )
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val queue = Mutex()
        private var observer: Job? = null
        private var last: Triple<SpeedControls, SpeedWidgetPlayback.Track, WidgetStyle>? = null
        private var albumJob: Job? = null
        private var albumUrl: String? = null
        private var albumColor: Int? = null

        fun connect(context: Context) = submit(context, null) {}

        // Enter the queue in broadcast order, then do every binder call and
        // preference read off the UI thread. Keep the receiver alive until drawn.
        private fun submit(context: Context, tap: SpeedTap?, done: () -> Unit) {
            val app = context.applicationContext
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    queue.withLock { withContext(Dispatchers.IO) { sync(app, tap) } }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    Log.w("SpeedWidget", "Could not update speed controls", error)
                } finally {
                    done()
                }
            }
        }

        private fun syncIds(app: Context): IntArray =
            AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, SpeedWidgetProvider::class.java))

        private suspend fun sync(app: Context, tap: SpeedTap?) {
            val ids = syncIds(app)
            if (ids.isEmpty()) {
                observer?.cancel()
                observer = null
                albumJob?.cancel()
                albumJob = null
                albumColor = null
                albumUrl = null
                last = null
                return
            }
            val prefs = (app as MonochromeApp).preferencesProvider.get()
            if (observer?.isActive != true) {
                observer = scope.launch {
                    combine(
                        prefs.speedControls.distinctUntilChanged(),
                        SpeedWidgetPlayback.track,
                        WidgetStyleStore.flow(app).distinctUntilChanged(),
                    ) { _, _, _ -> Unit }
                        .conflate().collect {
                            // Read the latest state inside the lock: a queued notification
                            // must never overwrite the result of a newer tap.
                            queue.withLock {
                                try {
                                    draw(app, prefs, syncIds(app), false)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (error: Exception) {
                                    Log.w("SpeedWidget", "Could not redraw speed controls", error)
                                }
                            }
                        }
                }
            }
            if (tap != null) {
                val track = SpeedWidgetPlayback.track.value
                prefs.stepSpeed(tap, track.tempo, track.override != null)
            }
            draw(app, prefs, ids, tap == null)
        }

        private suspend fun draw(app: Context, prefs: PreferencesManager, ids: IntArray, force: Boolean) {
            if (ids.isEmpty()) return
            val controls = prefs.speedControls.first()
            val track = SpeedWidgetPlayback.track.value
            val style = WidgetStyleStore.read(app)
            val state = Triple(controls, track, style)
            if (last == state && !force) return
            // Never wait for a cover under the command lock. Refresh the tint only
            // if the result still belongs to the same song and the widget exists.
            val url = track.artwork.takeIf { style.glass == WidgetStyle.Glass.Album }
            if (albumUrl != url) {
                albumJob?.cancel()
                albumUrl = url
                albumColor = null
                if (url != null) albumJob = scope.launch {
                    try {
                        val color = loadArtwork(app, url)?.let(::averageColor) ?: return@launch
                        queue.withLock {
                            if (albumUrl == url && SpeedWidgetPlayback.track.value.artwork == url) {
                                albumColor = color
                                draw(app, prefs, syncIds(app), true)
                            }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (error: Exception) {
                        Log.w("SpeedWidget", "Album tint unavailable", error)
                    }
                }
            }
            val look = resolveWidgetLook(style, albumColor, wallpaperGround(app) ?: GROUND)
            val views = render(AppLanguage.wrap(app), controls, track, look)
            AppWidgetManager.getInstance(app).updateAppWidget(ids, views)
            last = state
        }

        private fun render(context: Context, saved: SpeedControls, track: SpeedWidgetPlayback.Track, look: WidgetLook): RemoteViews {
            val rv = RemoteViews(context.packageName, R.layout.widget_speed)
            val ink = look.ink.toArgb()
            val muted = look.inkSoft.toArgb()
            rv.setInt(android.R.id.background, "setBackgroundColor", look.pane.toArgb())
            rv.setViewVisibility(R.id.speed_edge, if (look.edge == null) View.GONE else View.VISIBLE)
            rv.setInt(R.id.speed_edge, "setColorFilter", ink)
            rv.setInt(R.id.speed_signal, "setColorFilter", ink)
            for (id in intArrayOf(R.id.speed_title, R.id.tempo_reading, R.id.shift_reading,
                R.id.speed_correct_label, R.id.tempo_unit, R.id.shift_unit)) rv.setTextColor(id, ink)
            rv.setTextColor(R.id.speed_ratio, muted)
            val locked = track.override != null
            val ratio = track.override?.speed ?: track.actual ?: saved.ratio
            val correct = track.override?.keepPitch ?: saved.correct
            val bpm = SpeedUnit.playedBpm(ratio, track.tempo)
            val multiplier = String.format(Locale.US, "%.2f×", ratio)
            val interval = PitchRatio.formatSemitones(PitchRatio.nearestSemitone(ratio))
            val title = track.title.ifBlank { context.getString(R.string.widget_nothing_playing) }
            val correction = context.getString(R.string.widget_correct)
            val state = context.getString(if (correct) R.string.state_on else R.string.state_off)
            rv.setTextViewText(R.id.speed_title, title)
            rv.setTextViewText(R.id.speed_ratio, when {
                locked -> context.getString(R.string.widget_synced)
                bpm == null && track.playing -> context.getString(R.string.detecting)
                bpm == null -> "BPM —"
                else -> multiplier
            })
            rv.setImageViewResource(R.id.speed_signal, if (track.playing) R.drawable.speed_wave else R.drawable.ic_glass_pause)
            rv.setTextViewText(R.id.tempo_unit, if (bpm == null) context.getString(R.string.speed) else "BPM")
            rv.setTextViewText(R.id.tempo_reading, if (bpm == null) multiplier else
                if (bpm == bpm.roundToInt().toFloat()) bpm.roundToInt().toString() else String.format(Locale.US,"%.1f",bpm))
            rv.setTextViewText(R.id.shift_unit, context.getString(R.string.speed_unit_semitones))
            rv.setTextViewText(R.id.shift_reading, interval)
            rv.setTextViewText(R.id.speed_correct_label, correction)
            rv.setTextViewText(R.id.speed_correct_state, state)
            rv.setTextViewText(R.id.speed_reset, context.getString(R.string.action_reset))
            rv.setInt(R.id.speed_correct_state, "setBackgroundResource",
                if (correct) R.drawable.speed_active else R.drawable.speed_inactive)
            rv.setTextColor(R.id.speed_correct_state, if (correct) 0xFF181020.toInt() else ink)
            fun bind(id: Int, tap: SpeedTap, label: String) {
                val command = Intent(context, SpeedWidgetProvider::class.java).setAction(PREFIX + tap.name)
                val pi = PendingIntent.getBroadcast(context, tap.ordinal, command,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val enabled = saved.edit(tap, track.tempo, locked) != saved
                rv.setOnClickPendingIntent(id, if (enabled) pi else null)
                if (id != R.id.speed_correct) {
                    rv.setTextColor(id, if (enabled) ink else look.ink.copy(alpha = .38f).toArgb())
                }
                rv.setContentDescription(id, label)
            }
            bind(R.id.tempo_down, SpeedTap.SLOWER, context.getString(if (bpm == null) R.string.widget_slower else R.string.bpm_slower))
            bind(R.id.tempo_up, SpeedTap.FASTER, context.getString(if (bpm == null) R.string.widget_faster else R.string.bpm_faster))
            bind(R.id.shift_down, SpeedTap.LOWER, context.getString(R.string.semitone_down))
            bind(R.id.shift_up, SpeedTap.HIGHER, context.getString(R.string.semitone_up))
            bind(R.id.speed_correct, SpeedTap.CORRECT, "$correction, $state")
            bind(R.id.speed_reset, SpeedTap.RESET, context.getString(R.string.action_reset))
            val open = Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_LAUNCHER)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            }
            rv.setOnClickPendingIntent(R.id.speed_header, PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            return rv
        }
    }
}
