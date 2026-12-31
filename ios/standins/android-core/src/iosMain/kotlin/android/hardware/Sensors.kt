package android.hardware

import android.os.Handler
import android.os.Looper
import kotlinx.cinterop.useContents
import platform.CoreMotion.CMMotionManager
import platform.Foundation.NSOperationQueue
import tf.tryptify.android.onMain

class Sensor internal constructor(val type: Int, val name: String) {
    val vendor: String get() = "Apple"
    val maximumRange: Float get() = 8 * SensorManager.GRAVITY_EARTH

    companion object {
        const val TYPE_ACCELEROMETER = 1
        const val TYPE_GYROSCOPE = 4
        const val TYPE_LIGHT = 5
        const val TYPE_GRAVITY = 9
        const val TYPE_ROTATION_VECTOR = 11
    }
}

class SensorEvent internal constructor(val sensor: Sensor, val values: FloatArray, val timestamp: Long) {
    var accuracy: Int = SensorManager.SENSOR_STATUS_ACCURACY_HIGH
}

interface SensorEventListener {
    fun onSensorChanged(event: SensorEvent)
    fun onAccuracyChanged(sensor: Sensor?, accuracy: Int)
}

/**
 * Which way the phone is held, from Core Motion, in Android's terms. Android's
 * axes are the same as Apple's, but Android gives the push that holds the phone
 * up (+9.8 along the axis that points to the sky) and Apple the pull of the
 * earth (-1 g), so the sign turns.
 */
class SensorManager internal constructor() {
    private val motion by lazy { CMMotionManager() }
    private val gravity = Sensor(Sensor.TYPE_GRAVITY, "Core Motion gravity")
    private val accelerometer = Sensor(Sensor.TYPE_ACCELEROMETER, "Core Motion accelerometer")
    private var listeners: List<Pair<SensorEventListener, Sensor>> = emptyList()

    fun getDefaultSensor(type: Int): Sensor? = when (type) {
        Sensor.TYPE_GRAVITY -> gravity.takeIf { motion.deviceMotionAvailable }
        Sensor.TYPE_ACCELEROMETER -> accelerometer.takeIf { motion.accelerometerAvailable }
        else -> null
    }

    fun registerListener(listener: SensorEventListener, sensor: Sensor, samplingPeriodUs: Int): Boolean =
        registerListener(listener, sensor, samplingPeriodUs, null)

    fun registerListener(listener: SensorEventListener, sensor: Sensor, samplingPeriodUs: Int, handler: Handler?): Boolean {
        val seconds = when (samplingPeriodUs) {
            SENSOR_DELAY_FASTEST -> 0.01
            SENSOR_DELAY_GAME -> 0.02
            SENSOR_DELAY_UI -> 0.066
            SENSOR_DELAY_NORMAL -> 0.2
            else -> samplingPeriodUs / 1e6
        }
        onMain {
            if (listeners.any { it.first === listener && it.second === sensor }) return@onMain
            listeners = listeners + (listener to sensor)
            start(sensor, seconds, handler?.takeIf { it.looper !== Looper.getMainLooper() })
        }
        return true
    }

    private fun start(sensor: Sensor, seconds: Double, handler: Handler?) {
        fun tell(x: Double, y: Double, z: Double, at: Double) {
            val g = -GRAVITY_EARTH.toDouble()
            val event = SensorEvent(sensor, floatArrayOf((x * g).toFloat(), (y * g).toFloat(), (z * g).toFloat()), (at * 1e9).toLong())
            for ((listener, wanted) in listeners) {
                if (wanted !== sensor) continue
                if (handler == null) listener.onSensorChanged(event) else handler.post { listener.onSensorChanged(event) }
            }
        }
        if (sensor === gravity) {
            motion.deviceMotionUpdateInterval = seconds
            if (!motion.deviceMotionActive) motion.startDeviceMotionUpdatesToQueue(NSOperationQueue.mainQueue) { data, _ ->
                if (data != null) data.gravity.useContents { tell(x, y, z, data.timestamp) }
            }
        } else {
            motion.accelerometerUpdateInterval = seconds
            if (!motion.accelerometerActive) motion.startAccelerometerUpdatesToQueue(NSOperationQueue.mainQueue) { data, _ ->
                if (data != null) data.acceleration.useContents { tell(x, y, z, data.timestamp) }
            }
        }
    }

    fun unregisterListener(listener: SensorEventListener) = onMain {
        listeners = listeners.filterNot { it.first === listener }
        if (listeners.none { it.second === gravity }) motion.stopDeviceMotionUpdates()
        if (listeners.none { it.second === accelerometer }) motion.stopAccelerometerUpdates()
    }

    companion object {
        const val GRAVITY_EARTH = 9.80665f
        const val STANDARD_GRAVITY = 9.80665f
        const val SENSOR_DELAY_FASTEST = 0
        const val SENSOR_DELAY_GAME = 1
        const val SENSOR_DELAY_UI = 2
        const val SENSOR_DELAY_NORMAL = 3
        const val SENSOR_STATUS_ACCURACY_HIGH = 3
    }
}
