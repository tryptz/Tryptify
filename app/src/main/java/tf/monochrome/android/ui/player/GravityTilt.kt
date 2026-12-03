package tf.monochrome.android.ui.player

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import kotlin.math.abs

// The phone's half of the glass's tilt: its gravity sensor. The Windows
// build has a file of the same name that answers "level" (no sensor there).

/**
 * Low-pass-filtered gravity in [-1, 1] per axis; Offset.Zero if no sensor.
 *
 * Every glass surface (each lyric line, the panel, every player button) reads
 * the same tilt, so instead of each modifier registering its OWN gravity
 * listener — the player alone had ~7 running at once — they all share ONE
 * process-wide [GravityTiltSource], ref-counted so the single hardware
 * registration lives exactly as long as at least one glass surface is composed.
 */
@Composable
internal fun rememberGravityTilt(): State<Offset> {
    val context = LocalContext.current
    // The sensor runs only while the screen is started: in the background, or
    // with the phone off, there is no glass on screen to tilt.
    androidx.lifecycle.compose.LifecycleStartEffect(context) {
        GravityTiltSource.acquire(context)
        onStopOrDispose { GravityTiltSource.release() }
    }
    return GravityTiltSource.tilt
}

/**
 * Shared, ref-counted gravity tilt for all liquid-glass surfaces. Registers a
 * single [SensorEventListener] on the first [acquire] and unregisters it a
 * moment after the last [release]. All access is on the main thread (Compose
 * effects + the main-Looper sensor callback), so the counter, the filter and
 * the pending-stop token need no locking.
 *
 * The delay is the point. Navigating between two glass screens disposes the old
 * one before the new one composes, so the count passes through zero every time
 * — a device log shows register → unregister → register inside 120ms, twice in
 * two seconds. Two costs came with that: a pair of binder round trips to the
 * sensor service on every screen change, and — visibly — [fx]/[fy] starting
 * again from zero, so the tilt on the incoming screen snapped to neutral and
 * eased back rather than continuing from where the phone actually is.
 *
 * [STOP_DELAY_MS] is long enough to cover a navigation and short enough that
 * leaving the glass behind still stops a 50Hz sensor promptly.
 */
private object GravityTiltSource : SensorEventListener {
    val tilt = mutableStateOf(Offset.Zero)
    private var manager: SensorManager? = null
    private var refCount = 0
    private var fx = 0f
    private var fy = 0f

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val stop = Runnable { stopNow() }

    fun acquire(context: Context) {
        // Cancel a pending stop first, whatever the count: arriving inside the
        // grace period means the listener is still live and the filter still
        // holds the phone's real attitude, so this re-acquire is free.
        handler.removeCallbacks(stop)
        if (refCount++ > 0) return
        if (manager != null) return
        val mgr = context.applicationContext
            .getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = mgr?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: mgr?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (mgr != null && sensor != null) {
            manager = mgr
            mgr.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    fun release() {
        if (refCount <= 0) return
        if (--refCount == 0) {
            handler.removeCallbacks(stop)
            handler.postDelayed(stop, STOP_DELAY_MS)
        }
    }

    /** The real unregister, once the grace period has passed with nobody back. */
    private fun stopNow() {
        if (refCount > 0) return
        manager?.unregisterListener(this)
        manager = null
    }

    private const val STOP_DELAY_MS = 2_000L

    override fun onSensorChanged(event: SensorEvent) {
        val gx = (event.values[0] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        val gy = (event.values[1] / SensorManager.GRAVITY_EARTH).coerceIn(-1f, 1f)
        fx += (gx - fx) * 0.12f
        fy += (gy - fy) * 0.12f
        // Only a move the glass can show. Every reading made every tilted
        // surface draw again, 50 times a second with the phone still on a
        // table: the god rays and the glass ran their shaders at the sensor's
        // rate for a tremor no one could see (the phone ran hot, on device).
        val shown = tilt.value
        if (abs(fx - shown.x) >= TILT_STEP || abs(fy - shown.y) >= TILT_STEP) tilt.value = Offset(fx, fy)
    }

    /** About a third of a degree of the phone's lean: below it, the tilt stays as drawn. */
    private const val TILT_STEP = 0.006f

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
