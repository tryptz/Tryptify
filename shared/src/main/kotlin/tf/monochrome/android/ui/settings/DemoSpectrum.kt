package tf.monochrome.android.ui.settings

import kotlin.math.sin

/**
 * A plausible spectrum for when nothing is playing, in the analyzer's units
 * (dB around a 0 dB midband): a gentle downward tilt, three peaks drifting at
 * their own speeds, and a beat that swells them, so every setting has
 * something moving to act on.
 */
internal fun fillDemoSpectrum(out: FloatArray, t: Double) {
    val n = out.size
    if (n == 0) return
    val beat = Math.pow(0.5 + 0.5 * sin(t * 2 * Math.PI * 2.0), 6.0)
    val peaks = arrayOf(
        doubleArrayOf(0.18 + 0.06 * sin(t * 0.7), 22.0 + 10 * beat, 0.035),
        doubleArrayOf(0.45 + 0.12 * sin(t * 0.43 + 1.0), 18.0, 0.05),
        doubleArrayOf(0.72 + 0.08 * sin(t * 0.31 + 2.0), 14.0, 0.04),
    )
    for (i in 0 until n) {
        val x = i.toDouble() / (n - 1)
        var db = -4.0 - 14.0 * x + 2.5 * sin(x * 90 + t * 3) * sin(x * 37 - t)
        for (p in peaks) {
            val d = (x - p[0]) / p[2]
            db += p[1] * kotlin.math.exp(-0.5 * d * d)
        }
        out[i] = db.toFloat()
    }
}
