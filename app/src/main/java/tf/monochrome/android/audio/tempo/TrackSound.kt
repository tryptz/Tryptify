package tf.monochrome.android.audio.tempo

import tf.monochrome.android.audio.eq.LinkBandAnalysis
import java.nio.ByteBuffer
import kotlin.math.*

/** Single producer at the pre-DSP tap. No allocations or locks on the audio
 * thread. Ignore one second of decoder lookahead. Average channels and groups
 * of adjacent frames to cap memory at 24 kHz even for high-rate source PCM. */
internal class SoundWindow {
    private val samples = FloatArray(12 * 24000)
    private var rate = 0
    private var frame = 0
    private var stride = 1
    private var filled = 0
    private var sum = 0f
    private var group = 0
    @Volatile var ready = false
        private set

    fun push(input: ByteBuffer, hz: Int, channels: Int, floating: Boolean, frames: Int) {
        if (ready || hz !in 8000..768000 || channels !in 1..32) return
        if (hz != rate) {
            rate = hz
            stride = (hz + 23999) / 24000
            frame = 0
            filled = 0
            group = 0
            sum = 0f
        }
        val bytes = if (floating) 4 else 2
        val limit = minOf(frames, input.remaining() / (channels * bytes))
        var offset = input.position()
        for (i in 0 until limit) {
            if (frame++ < rate) {
                offset += channels * bytes
                continue
            }
            for (ch in 0 until channels) {
                val value = if (floating) input.getFloat(offset) else input.getShort(offset) / 32768f
                offset += bytes
                if (value.isFinite()) sum += value.coerceIn(-1f, 1f)
            }
            if (++group == stride) {
                samples[filled++] = sum / (channels * stride)
                sum = 0f
                group = 0
                if (filled >= 12 * (rate / stride)) {
                    ready = true
                    return
                }
            }
        }
    }

    fun analyze(): TrackSound? = if (ready) TrackSound.analyze(samples, rate / stride, filled) else null
}

/** Signal embedding from 16 bands of mean magnitude and positive spectral
 * change. Normalized for gain. Kick estimates percussive bass, not a stem. */
internal class TrackSound(val bpm: Float?, val kick: Float, val energy: Float, val vector: FloatArray) {
    fun similarity(other: TrackSound): Float {
        var dot = 0f
        for (i in vector.indices) dot += vector[i] * other.vector[i]
        // Nonnegative spectra cluster near one. Sharpen that small interval
        // and penalize mismatched dynamics and tempos, allowing half time.
        val tempo = if (bpm != null && other.bpm != null) {
            val ratio = log2(bpm / other.bpm)
            exp(-2f * abs(ratio - round(ratio)))
        } else 1f
        return dot.coerceIn(0f, 1f).pow(4) * tempo *
            (1f - abs(energy - other.energy)) * (1f - .5f * abs(kick - other.kick))
    }

    companion object {
        const val DIM = 32
        private val edges = intArrayOf(25,45,65,90,125,170,230,310,420,565,760,1020,1370,1840,2470,3320,4470)

        fun analyze(samples: FloatArray, hz: Int, count: Int = samples.size): TrackSound? {
            if (hz !in 8000..192000 || count !in (hz * 6)..samples.size) return null
            val fft = LinkBandAnalysis()
            val frame = FloatArray(LinkBandAnalysis.SIZE)
            val power = FloatArray(LinkBandAnalysis.BINS)
            val last = FloatArray(16)
            val vector = FloatArray(DIM)
            val cuts = edges.map { (it * frame.size / hz).coerceAtMost(power.size) }
            val bassOnsets = DoubleArray(count / (hz / 40) + 1)
            var bassPower = 0.0
            var previousBass = 0.0
            var flux = 0.0
            var level = 0.0
            var n = 0
            for (start in 0..count - frame.size step (hz / 40)) {
                for (i in frame.indices) {
                    val x = samples[start + i]
                    frame[i] = if (x.isFinite()) x.coerceIn(-1f, 1f) else 0f
                }
                fft.powerSpectrum(frame, power)
                var bass = 0.0
                for (k in cuts[0] until cuts[4]) bass += power[k]
                bassPower += bass
                val envelope = sqrt(bass)
                if (n > 0) bassOnsets[n] = max(0.0, envelope - previousBass)
                previousBass = envelope
                for (b in last.indices) {
                    var band = 0f
                    for (k in cuts[b] until cuts[b + 1]) band += power[k]
                    val magnitude = sqrt(band)
                    val attack = if (n == 0) 0f else max(0f, magnitude - last[b])
                    vector[b] += magnitude
                    vector[b + 16] += 3f * attack
                    last[b] = magnitude
                    level += band
                    flux += attack * attack
                }
                n++
            }
            if (level / n < 1e-8) return null
            normalize(vector)
            val activity = (3.0 * sqrt(flux / level)).coerceIn(0.0, 1.0)
            val loudness = ((10 * log10(level / n) + 50) / 42).coerceIn(0.0, 1.0)
            val estimator = TempoEstimator(hz)
            val readings = mutableListOf<Float>()
            val chunk = FloatArray(hz)
            for (start in 0..count - hz step hz) {
                samples.copyInto(chunk, 0, start, start + hz)
                estimator.feed(chunk, hz)
                estimator.estimate()?.let { readings.add(it) }
            }
            readings.sort()
            val median = readings.getOrNull(readings.size / 2)?.takeIf { center ->
                readings.count { abs(it - center) <= center * .025f } >= max(3, (readings.size * 2 + 2) / 3)
            }
            // Sustained, distorted kicks have a softer leading edge than a
            // plucked bass. Reward a repeating low-end pulse as well as attack.
            val pulse = periodicity(bassOnsets, n)
            val rhythmicBass = ((pulse - .25) / .75).coerceIn(0.0, 1.0) * sqrt(bassPower / level)
            val kick = .65 * attacks(samples, hz, count) + .55 * rhythmicBass
            // A floor reading on a drone can be an estimator boundary artifact.
            val tempo = median?.takeUnless { it <= 60.1f && pulse < .15 }
            return TrackSound(tempo, kick.coerceIn(0.0, 1.0).toFloat(),
                (.6 * activity + .4 * loudness).toFloat(), vector)
        }

        private fun periodicity(onsets: DoubleArray, n: Int): Double {
            val mean = onsets.sum() / n
            var total = 0.0
            for (i in 0 until n) {
                onsets[i] -= mean
                total += onsets[i] * onsets[i]
            }
            if (total < 1e-9) return 0.0
            var best = 0.0
            for (lag in 10..35) {
                var dot = 0.0
                for (i in lag until n) dot += onsets[i] * onsets[i - lag]
                best = max(best, dot)
            }
            return best / total
        }

        private fun normalize(v: FloatArray) {
            val norm = sqrt(v.sumOf { it.toDouble() * it }).toFloat().coerceAtLeast(.00001f)
            for (i in v.indices) v[i] /= norm
        }

        // Rising bass in 10 ms windows separates impulses from slower swells.
        private fun attacks(samples: FloatArray, hz: Int, count: Int): Float {
            val hop = hz / 100
            val alpha = 1.0 - exp(-2.0 * PI * 150.0 / hz)
            var lp = 0.0
            var bass = 0.0
            var power = 0.0
            var total = 0.0
            var last = 0.0
            var attacks = 0.0
            for (i in 0 until count) {
                val x = samples[i].let { if (it.isFinite()) it.coerceIn(-1f, 1f).toDouble() else 0.0 }
                lp += alpha * (x - lp)
                bass += alpha * (lp - bass)
                power += bass * bass
                total += x * x
                if ((i + 1) % hop == 0) {
                    val current = sqrt(power)
                    val rise = max(0.0, current - last)
                    if (i >= hop) attacks += rise * rise
                    last = current
                    power = 0.0
                }
            }
            return (1.9 * sqrt(attacks / max(1e-9, total))).coerceIn(0.0, 1.0).toFloat()
        }

        /** Favor active sections over spoken introductions. Publish a tempo
         * only when at least two separate windows agree within 2.5%. */
        fun combine(windows: List<TrackSound>): TrackSound {
            val active = windows.sortedByDescending { it.energy + it.kick }.take(2)
            val tempos = windows.mapNotNull { it.bpm }
            val cluster = tempos.map { b -> tempos.filter { abs(it - b) <= b * .025f } }
                .maxByOrNull { it.size }.orEmpty()
            val bpm = cluster.takeIf { it.size >= 2 }?.average()?.toFloat()
            val pooled = FloatArray(DIM) { i -> active.sumOf { it.vector[i].toDouble() }.toFloat() }
            normalize(pooled)
            return TrackSound(bpm, active.map { it.kick }.average().toFloat(),
                active.map { it.energy }.average().toFloat(), pooled)
        }
    }
}
