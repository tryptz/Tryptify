package tf.monochrome.android.audio.eq

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import tf.monochrome.android.performance.PerformanceProfile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Passive FFT spectrum analyzer that taps the audio stream without altering it.
 *
 * - Runs a radix-2 Cooley-Tukey FFT on a mono-summed sliding window.
 * - Emits magnitudes as log-spaced bins at ~120 Hz, pink-noise compensated (+3.5 dB/oct)
 *   and re-centered so pink noise sits on the 0 dB line.
 * - Only runs analysis coroutine while [setActive] is true (to save CPU when the EQ editor is closed).
 */
@Singleton
@OptIn(UnstableApi::class)
class SpectrumAnalyzerTap @Inject constructor(
    performanceProfile: PerformanceProfile,
) : AudioProcessor {

    companion object {
        const val FFT_SIZE_4K = 4096
        const val FFT_SIZE_8K = 8192
        const val FFT_SIZE_16K = 16384
        // Legacy aliases (kept so existing call sites still resolve).
        const val FFT_SIZE_LOW = FFT_SIZE_8K
        const val FFT_SIZE_HIGH = FFT_SIZE_16K
        const val OUTPUT_BINS = 256

        /** How often the music links' spectrum is taken: well under a 165 Hz frame. */
        const val LINK_HOP_MS = 5L

        /** No new sound for this long and the links hear silence. */
        private const val LINK_IDLE_NANOS = 150_000_000L

        const val MIN_OVERLAP = 0.5f
        const val MAX_OVERLAP = 0.99f
        const val DEFAULT_OVERLAP = 0.96f

        /**
         * Milliseconds between analyses: the hop a window of [fftSize] samples
         * at [sampleRate] leaves at [overlap], but never under [floorMs], the
         * display-rate cap. At the default 96 % even a 16K window at 44.1 kHz
         * hops in under a 60 Hz frame, so the default analyses as often as it
         * always did.
         */
        internal fun analysisIntervalMs(fftSize: Int, sampleRate: Int, overlap: Float, floorMs: Long): Long {
            val hopSamples = fftSize * (1f - overlap.coerceIn(MIN_OVERLAP, MAX_OVERLAP))
            val hopMs = (hopSamples * 1000f / sampleRate.coerceAtLeast(1)).toLong()
            return maxOf(floorMs, hopMs)
        }
        /**
         * The 3D spectrogram's FFT size: about 46 ms of sound at any rate
         * (2048 samples at 44.1 and 48 kHz). The display's own (4K to 16K,
         * the listener's choice) hears a fifth of a second at once, which is
         * fine pitch for one line and a landscape that answers late: a drum
         * hit is spread over the whole window, before and after it. A short
         * window is fatter in pitch, which the landscape's bars want anyway.
         */
        internal fun spectrogramFftSize(sampleRate: Int, base: Int = DEFAULT_SPECTROGRAM_FFT): Int {
            val size = spectrogramFftBase(base) * when {
                sampleRate <= 64_000 -> 1
                sampleRate <= 128_000 -> 2
                else -> 4
            }
            // The ring holds twice this: a window, and what arrived since it.
            return size.coerceAtMost(FFT_SIZE_HIGH)
        }

        /**
         * The 3D spectrogram's FFT sizes, as the listener picks them: samples
         * at 44.1 and 48 kHz (twice that at 88.2 and 96, four times above).
         * A short one answers at once with fat notes; a long one is fine in
         * pitch and answers as late as it is long. 256 and 512 are the
         * owner's asking (2026-11-26): 6 and 12 ms of sound, a bin 172 and
         * 86 Hz wide, so the bass is one slope and every hit is a sharp wall.
         */
        val SPECTROGRAM_FFT_SIZES = intArrayOf(256, 512, 1024, 2048, 4096, 8192, 16384)
        const val DEFAULT_SPECTROGRAM_FFT = 4096

        /** [size] as one of [SPECTROGRAM_FFT_SIZES]: the nearest, by the octave. */
        fun spectrogramFftBase(size: Int): Int {
            var best = SPECTROGRAM_FFT_SIZES[0]
            for (candidate in SPECTROGRAM_FFT_SIZES) {
                if (abs(ln(size.coerceAtLeast(1).toFloat() / candidate)) < abs(ln(size.coerceAtLeast(1).toFloat() / best))) {
                    best = candidate
                }
            }
            return best
        }

        /** Samples from one of the 3D spectrogram's spectra to the next: what [overlap] leaves of a window of [fftSize]. */
        internal fun spectrogramHop(fftSize: Int, overlap: Float): Int =
            (fftSize * (1f - overlap.coerceIn(MIN_OVERLAP, MAX_OVERLAP))).toInt().coerceAtLeast(MIN_SPECTROGRAM_HOP)

        /**
         * The most spectra one pass makes for the 3D spectrogram: about
         * 24,000 samples of FFT a pass whatever the size, so a long FFT
         * costs no more than a short one. Past it the hop is stretched.
         */
        internal fun spectraPerPass(fftSize: Int): Int = (24_576 / fftSize.coerceAtLeast(1)).coerceIn(1, 12)

        private const val MIN_SPECTROGRAM_HOP = 16

        /** Frames handed to the native scope ring per push, at most. */
        const val SCOPE_CHUNK = 4096
        private const val MIN_FREQ = 20f
        private const val MAX_FREQ = 20000f
        private const val PINK_SLOPE_DB_PER_OCT = 4.0f
        // Slow exponential smoothing → ~176 ms time constant @ 60 fps (SPAN-like Avg Time).
        private const val SMOOTH_ATTACK = 0.55f
        private const val SMOOTH_RELEASE = 0.09f
        // Largest per-frame move, in dB, below which an idle ring's output
        // counts as landed: far under a pixel on any of the spectrum views.
        private const val SETTLED_DB = 0.005f
        private const val LOUDNESS_CHUNK_FRAMES = 1024
        // cpp/dsp/meter/loudness_meter.h: LoudnessMeter::kMaxChannels.
        private const val LOUDNESS_MAX_CHANNELS = 24
    }

    // Frame cadence picked from the device tier: LOW=15 fps, MID=30 fps, HIGH=60 fps.
    // The visible smoothing constants above are tuned for 60 fps; slower tiers look
    // a touch more damped, which is fine — they also run on thermally-constrained
    // hardware where running an analyzer at 60 Hz would be the dominant cost.
    private val frameDelayMs: Long = (1000L / performanceProfile.spectrumFps.coerceAtLeast(1))

    private var pendingFormat = AudioFormat.NOT_SET
    private var inputFormat = AudioFormat.NOT_SET
    /** What [getOutput] hands on: [buffer], or EMPTY once it has been taken. */
    private var outputBuffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER

    /**
     * The output's memory, kept across blocks. [getOutput] has to leave
     * [outputBuffer] empty, so the memory cannot live there: when it did,
     * every block found a capacity of 0 and allocated a new direct buffer.
     */
    private var buffer: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var inputEnded = false
    private var sampleRate = 48000

    /**
     * Channels reaching this tap, which sits after the Atmos renderer and the
     * downmix — and nothing after it changes the count — so this is what the
     * platform receives. 0 before any stream. For the Audio Pipeline panel.
     */
    @Volatile var outputChannelCount: Int = 0
        private set

    // Active ring buffer (mono samples)
    // Twice the longest FFT: the 3D spectrogram reads windows that end a
    // pass's worth of samples back from the newest.
    @Volatile private var ring: FloatArray = FloatArray(FFT_SIZE_HIGH * 2)
    @Volatile private var ringWrite = 0

    // Left/right for the Wave Candy scope, gathered per buffer and handed to
    // the native ring (WaveScopeNative) — the mono FFT ring above has already
    // summed the channels away. Preallocated: nothing here allocates on the
    // audio thread.
    private val scopeChunk = FloatArray(SCOPE_CHUNK * 2)

    // Every channel, interleaved, for the loudness meter. Sized for the widest
    // frame the tap sees (24 channels) at a 1024-frame chunk; preallocated for
    // the same reason as the scope's.
    private val loudnessChunk = FloatArray(LOUDNESS_CHUNK_FRAMES * LOUDNESS_MAX_CHANNELS)

    @Volatile var fftSize: Int = FFT_SIZE_8K
        set(value) {
            val clamped = when {
                value <= FFT_SIZE_4K -> FFT_SIZE_4K
                value <= FFT_SIZE_8K -> FFT_SIZE_8K
                else -> FFT_SIZE_16K
            }
            if (clamped != field) {
                field = clamped
                // Reallocate FFT work arrays lazily on next frame
                _analysisDirty = true
            }
        }

    /**
     * How much each FFT window overlaps the one before (0.5 … 0.99): the hop
     * between analyses is the rest of the window. Set from the waterfall's
     * settings. The analyzer never runs faster than [frameDelayMs] however
     * high this goes, so above the point where it already reaches that, more
     * overlap changes nothing.
     */
    @Volatile var overlap: Float = DEFAULT_OVERLAP
        set(value) { field = value.coerceIn(MIN_OVERLAP, MAX_OVERLAP) }

    /**
     * The 3D spectrogram's FFT size ([SPECTROGRAM_FFT_SIZES]) and how much
     * each of its windows overlaps the one before, from its settings. Its
     * own, not the display's [fftSize] and [overlap]: a landscape wants a
     * shorter window than a line does.
     */
    @Volatile var spectrogramFft: Int = DEFAULT_SPECTROGRAM_FFT
        set(value) { field = spectrogramFftBase(value) }

    @Volatile var spectrogramOverlap: Float = DEFAULT_OVERLAP
        set(value) { field = value.coerceIn(MIN_OVERLAP, MAX_OVERLAP) }

    /** The 3D spectrogram's spectra as they are made, several to a frame while one is on screen. */
    val spectrogramFeed = SpectrogramFeed()

    @Volatile private var _analysisDirty = true
    @Volatile private var analysisActive = false
    private val subscriberCount = AtomicInteger(0)
    /** Of those, the holders that read the display's spectrum ([acquire]); the rest are [acquireSpectrogram]'s. */
    private val displaySubscribers = AtomicInteger(0)
    private val lifecycleLock = Any()

    private val _spectrumBins = MutableStateFlow(FloatArray(OUTPUT_BINS))
    val spectrumBins: StateFlow<FloatArray> = _spectrumBins.asStateFlow()

    private val _spectrogramBins = MutableStateFlow(FloatArray(OUTPUT_BINS) { SpectrogramBands.SILENCE_DB })

    /**
     * The 3D spectrogram's own reading of each analysis ([SpectrogramBands]),
     * from its own short FFT ([spectrogramFftSize]): the same [OUTPUT_BINS]
     * log bands in dBFS with the pink tilt, but not re-centred, smoothed or
     * blurred as [spectrumBins] is, so loud and quiet keep their difference. A new array each analysis; read its value in a
     * frame loop rather than collecting it.
     */
    val spectrogramBins: StateFlow<FloatArray> = _spectrogramBins.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var analysisJob: Job? = null

    /** A plain power spectrum for the music links ([LinkBandAnalysis]), and the rate it was taken at. */
    class LinkPower(val power: FloatArray, val sampleRate: Int)

    private val _linkPower = MutableStateFlow(LinkPower(FloatArray(0), 48000))

    /**
     * The music links' own spectrum, taken every [LINK_HOP_MS] over a short
     * window, never the display's ([spectrumBins] is tilted, re-centred,
     * blurred and smoothed for the eye). Empty while no link listens. Read the
     * array within a frame: it is reused a few analyses later.
     */
    val linkPower: StateFlow<LinkPower> = _linkPower.asStateFlow()

    @Volatile private var linksActive = false
    private val linkSubscribers = AtomicInteger(0)
    private var linkJob: Job? = null
    /**
     * The running links loop waits on it once it has gone silent; [queueInput]
     * wakes it. Each loop has its own, so one let go (releaseLinks) that has
     * not stopped yet cannot take the wait of the next.
     */
    @Volatile private var linkArrival: SoundArrival? = null

    /** The ring fills while the display or the links listen. */
    private val ringActive: Boolean get() = analysisActive || linksActive

    /** A stake in [linkPower], paired with [releaseLinks] as [acquire] is with [release]. */
    fun acquireLinks() {
        if (linkSubscribers.incrementAndGet() == 1) {
            synchronized(lifecycleLock) {
                if (linkSubscribers.get() > 0 && !linksActive) startLinksLocked()
            }
        }
    }

    fun releaseLinks() {
        if (linkSubscribers.updateAndGet { (it - 1).coerceAtLeast(0) } == 0) {
            synchronized(lifecycleLock) {
                if (linkSubscribers.get() == 0 && linksActive) {
                    linksActive = false
                    linkJob?.cancel()
                    linkJob = null
                    linkArrival = null
                    _linkPower.value = LinkPower(FloatArray(0), sampleRate)
                }
            }
        }
    }

    private fun startLinksLocked() {
        if (!ringActive) restartRing()
        linksActive = true
        linkJob?.cancel()
        val arrival = SoundArrival()
        linkArrival = arrival
        linkJob = scope.launch {
            val analysis = LinkBandAnalysis()
            val samples = FloatArray(LinkBandAnalysis.SIZE)
            // Three, taken in turn, so the one a frame is reading is not the one being written.
            val buffers = Array(3) { FloatArray(LinkBandAnalysis.BINS) }
            var next = 0
            var lastWriteIdx = -1
            var idleSince = 0L
            var silent = false
            while (isActive) {
                val ringLocal = ring
                val ringLen = ringLocal.size
                val writeIdx = ringWrite
                val now = System.nanoTime()
                if (writeIdx == lastWriteIdx) {
                    // Paused or between songs: once the sound has stopped coming,
                    // the links hear silence and rest, rather than holding the last hit.
                    if (idleSince == 0L) idleSince = now
                    if (!silent && now - idleSince > LINK_IDLE_NANOS) {
                        val out = buffers[next].also { it.fill(0f) }
                        next = (next + 1) % buffers.size
                        _linkPower.value = LinkPower(out, sampleRate)
                        silent = true
                    }
                    // Silence published, there is nothing to look at until the
                    // next buffer: sleep until it comes, and take it at once.
                    if (silent) arrival.await { ringWrite == lastWriteIdx } else delay(LINK_HOP_MS)
                    continue
                }
                idleSince = 0L
                silent = false
                lastWriteIdx = writeIdx
                var start = writeIdx - LinkBandAnalysis.SIZE
                if (start < 0) start += ringLen
                for (i in 0 until LinkBandAnalysis.SIZE) samples[i] = ringLocal[(start + i) % ringLen]
                val out = buffers[next]
                next = (next + 1) % buffers.size
                analysis.powerSpectrum(samples, out)
                _linkPower.value = LinkPower(out, sampleRate)
                delay(LINK_HOP_MS)
            }
        }
    }

    /** A fresh ring: only post-start audio is read. */
    private fun restartRing() {
        ringWrite = 0
        java.util.Arrays.fill(ring, 0f)
    }

    /**
     * Reference-count subscribers. Multiple screens (Now Playing spectrum,
     * Parametric EQ, Parametric EQ Edit, Settings preview) can hold a stake
     * simultaneously; analysis only stops when every holder has released.
     *
     * Callers must pair each [acquire] with exactly one [release]. Wire from
     * a DisposableEffect so screen dispose always releases, even across nav
     * crossfades where the new screen mounts before the old one disposes.
     */
    fun acquire() {
        displaySubscribers.incrementAndGet()
        acquireLoop()
    }

    fun release() {
        displaySubscribers.updateAndGet { (it - 1).coerceAtLeast(0) }
        releaseLoop()
    }

    /**
     * A stake in the analysis without the display's spectrum: for the 3D
     * spectrogram behind the player, which draws from [spectrogramFeed] and
     * never reads [spectrumBins]. Paired with [releaseSpectrogram], as
     * [acquire] is with [release]; never one's acquire with the other's
     * release.
     *
     * With that view alone on the player, the display's analysis still ran
     * on every pass for nobody: its long FFT (8192 samples as shipped), the
     * tilt, the smoothing and a new array, up to 60 times a second. While
     * only stakes of this kind are held the loop makes the 3D view's spectra
     * and no more.
     */
    fun acquireSpectrogram() = acquireLoop()

    fun releaseSpectrogram() = releaseLoop()

    private fun acquireLoop() {
        val count = subscriberCount.incrementAndGet()
        if (count == 1) {
            synchronized(lifecycleLock) {
                if (subscriberCount.get() > 0 && !analysisActive) {
                    startAnalysisLocked()
                }
            }
        }
    }

    private fun releaseLoop() {
        val count = subscriberCount.updateAndGet { (it - 1).coerceAtLeast(0) }
        if (count == 0) {
            synchronized(lifecycleLock) {
                if (subscriberCount.get() == 0 && analysisActive) {
                    stopAnalysisLocked()
                }
            }
        }
    }

    private fun startAnalysisLocked() {
        analysisActive = true
        // Restart from a coherent state: a prior stop can leave `ring` frozen
        // mid-write (queueInput skips writes while inactive) and `_analysisDirty`
        // false, so the restarted coroutine would trust stale work arrays
        // against a stale ring. Force reallocation and refill so the first FFT
        // reads only post-re-enable audio.
        _analysisDirty = true
        // Not under the links' feet: they are reading this ring already.
        if (!linksActive) restartRing()
        analysisJob?.cancel()
        analysisJob = scope.launch {
            // Local FFT work arrays (reallocated on fftSize change)
            var currentSize = fftSize
            var window = buildHannWindow(currentSize)
            var real = FloatArray(currentSize)
            var imag = FloatArray(currentSize)
            var twiddleCos = buildTwiddleCos(currentSize)
            var twiddleSin = buildTwiddleSin(currentSize)
            var smoothed = FloatArray(OUTPUT_BINS)
            var binMap = buildBinMap(currentSize, sampleRate, OUTPUT_BINS)
            // The 3D spectrogram's own, shorter FFT (see spectrogramFftSize).
            var shortBase = spectrogramFft
            var shortSize = spectrogramFftSize(sampleRate, shortBase)
            var shortWindow = buildHannWindow(shortSize)
            var shortReal = FloatArray(shortSize)
            var shortImag = FloatArray(shortSize)
            var shortCos = buildTwiddleCos(shortSize)
            var shortSin = buildTwiddleSin(shortSize)
            var bands = SpectrogramBands(shortSize, sampleRate, OUTPUT_BINS, MIN_FREQ, MAX_FREQ, PINK_SLOPE_DB_PER_OCT)
            // Per-frame magnitude scratch. Purely intermediate — it is folded
            // into `smoothed` and never escapes this coroutine — so it is held
            // and refilled rather than allocated every frame. (The published
            // `out` array below cannot get the same treatment: consumers keep
            // the reference off the StateFlow, so that one must stay fresh.)
            val magnitudes = FloatArray(OUTPUT_BINS)
            // Where the ring stood last frame, and whether the output has
            // stopped moving since it last did. See the idle check below.
            var lastWriteIdx = -1
            var settled = false
            // The 3D spectrogram's pass: where the ring stood at the last
            // one, the samples since that no spectrum ends on yet, and the
            // feed's clock (the sample its newest spectrum ends at).
            var specSeen = -1
            var specOwed = 0
            var specClock = 0L
            // The display's own analysis keeps its pace (its overlap) while
            // the loop turns every frame for the 3D spectrogram.
            var sinceMainMs = Long.MAX_VALUE / 4
            var slept = 0L
            // Whether anybody read the display's spectrum at the last pass.
            var displayWas = true
            spectrogramFeed.restart(sampleRate)

            while (isActive) {
                // Re-allocate work arrays if size changed
                if (_analysisDirty || currentSize != fftSize || shortBase != spectrogramFft) {
                    currentSize = fftSize
                    window = buildHannWindow(currentSize)
                    real = FloatArray(currentSize)
                    imag = FloatArray(currentSize)
                    twiddleCos = buildTwiddleCos(currentSize)
                    twiddleSin = buildTwiddleSin(currentSize)
                    binMap = buildBinMap(currentSize, sampleRate, OUTPUT_BINS)
                    shortBase = spectrogramFft
                    shortSize = spectrogramFftSize(sampleRate, shortBase)
                    shortWindow = buildHannWindow(shortSize)
                    shortReal = FloatArray(shortSize)
                    shortImag = FloatArray(shortSize)
                    shortCos = buildTwiddleCos(shortSize)
                    shortSin = buildTwiddleSin(shortSize)
                    bands = SpectrogramBands(shortSize, sampleRate, OUTPUT_BINS, MIN_FREQ, MAX_FREQ, PINK_SLOPE_DB_PER_OCT)
                    smoothed = FloatArray(OUTPUT_BINS)
                    _analysisDirty = false
                    settled = false
                    specSeen = -1
                    specOwed = 0
                    specClock = 0L
                    spectrogramFeed.restart(sampleRate)
                }

                // Copy last N samples from ring buffer
                val n = currentSize
                val ringLocal = ring
                val ringLen = ringLocal.size
                val writeIdx = ringWrite

                // The 3D spectrogram, while one is on screen: a spectrum for
                // every hop of sound that arrived since the last pass, oldest
                // first, each ending where its hop does. The loop turns every
                // frame for it, and the display's analysis below runs only
                // when its own interval has passed.
                val wanted = spectrogramFeed.isWanted
                // The display's own analysis runs only while somebody holds a
                // stake in it (acquire, not acquireSpectrogram). When the
                // last one lets go its spectrum is cleared, and when one
                // comes back it starts from rest, not from where the
                // smoothing stood when it was last looked at.
                val display = displaySubscribers.get() > 0
                if (display != displayWas) {
                    displayWas = display
                    java.util.Arrays.fill(smoothed, 0f)
                    settled = false
                    lastWriteIdx = -1
                    if (!display) _spectrumBins.value = FloatArray(OUTPUT_BINS)
                }
                val mainEveryMs = analysisIntervalMs(currentSize, sampleRate, overlap, frameDelayMs)
                val stepMs = if (wanted) frameDelayMs else mainEveryMs
                if (wanted) {
                    val arrived = if (specSeen < 0) 0 else (writeIdx - specSeen + ringLen) % ringLen
                    specSeen = writeIdx
                    specOwed = minOf(specOwed + arrived, ringLen - shortSize - 1)
                    var hop = spectrogramHop(shortSize, spectrogramOverlap)
                    var due = specOwed / hop
                    val most = spectraPerPass(shortSize)
                    if (due > most) {
                        due = most
                        hop = specOwed / due
                    }
                    for (i in 1..due) {
                        val back = specOwed - i * hop
                        var start = (writeIdx - back - shortSize) % ringLen
                        if (start < 0) start += ringLen
                        for (j in 0 until shortSize) {
                            shortReal[j] = ringLocal[(start + j) % ringLen] * shortWindow[j]
                            shortImag[j] = 0f
                        }
                        fft(shortReal, shortImag, shortCos, shortSin)
                        bands.levels(shortReal, shortImag, spectrogramFeed.slot())
                        specClock += hop
                        spectrogramFeed.publish(specClock)
                    }
                    specOwed -= due * hop
                    // The newest, for whoever reads one a frame (and the
                    // Settings preview, which tells live sound by a new array).
                    if (due > 0) {
                        _spectrogramBins.value = spectrogramFeed.spectrum(spectrogramFeed.count - 1).copyOf()
                    }
                    sinceMainMs += slept
                    if (!display || sinceMainMs < mainEveryMs) {
                        slept = stepMs
                        delay(stepMs)
                        continue
                    }
                } else {
                    specSeen = -1
                    specOwed = 0
                    if (!display) {
                        // Held for the 3D view alone, and it is not asking
                        // (paused): nothing to make until it does.
                        slept = frameDelayMs
                        delay(frameDelayMs)
                        continue
                    }
                }
                sinceMainMs = 0L
                // Paused (or between tracks) the player stops feeding this
                // processor, so the ring holds still and every frame re-ran
                // the same FFT and published a new — but equal — array. Each
                // one is a new StateFlow value (arrays compare by identity),
                // which woke every collector at this rate for a picture that
                // was not changing. Keep going until the smoothing has landed
                // on the stale spectrum, then stop until audio arrives again.
                val idle = writeIdx == lastWriteIdx
                if (idle && settled) {
                    slept = frameDelayMs
                    delay(frameDelayMs)
                    continue
                }
                lastWriteIdx = writeIdx
                var startIdx = writeIdx - n
                if (startIdx < 0) startIdx += ringLen

                for (i in 0 until n) {
                    val idx = (startIdx + i) % ringLen
                    real[i] = ringLocal[idx] * window[i]
                    imag[i] = 0f
                }

                fft(real, imag, twiddleCos, twiddleSin)

                // The 3D spectrogram's reading with none on screen (the
                // pass above makes them otherwise): the newest sound through
                // its own FFT, one a pass. A fresh array: its reader keeps
                // the reference.
                if (!wanted) {
                    var shortStart = writeIdx - shortSize
                    if (shortStart < 0) shortStart += ringLen
                    for (i in 0 until shortSize) {
                        shortReal[i] = ringLocal[(shortStart + i) % ringLen] * shortWindow[i]
                        shortImag[i] = 0f
                    }
                    fft(shortReal, shortImag, shortCos, shortSin)
                    val plain = FloatArray(OUTPUT_BINS)
                    bands.levels(shortReal, shortImag, plain)
                    _spectrogramBins.value = plain
                }

                // Compute magnitudes for target log-frequency bins.
                // Zeroed first because the loop below `continue`s past
                // out-of-range bins without writing them, and a reused buffer
                // would otherwise carry the previous frame's value forward and
                // let the pink-tilt below accumulate on it.
                val newBins = magnitudes
                java.util.Arrays.fill(newBins, 0f)
                for (b in 0 until OUTPUT_BINS) {
                    val fftBin = binMap[b]
                    if (fftBin <= 0 || fftBin >= n / 2) continue
                    val re = real[fftBin]
                    val im = imag[fftBin]
                    val mag = sqrt(re * re + im * im) / (n / 2f)
                    // dBFS
                    val db = if (mag > 1e-9f) 20f * log10(mag) else -120f
                    newBins[b] = db
                }

                // Pink compensation & centering
                val sr = sampleRate
                for (b in 0 until OUTPUT_BINS) {
                    val freq = binFrequency(b, sr)
                    val tilt = PINK_SLOPE_DB_PER_OCT * log2(freq / 1000f)
                    newBins[b] += tilt
                }

                // Re-center so midband (200..2000 Hz) average sits at 0 dB
                var midSum = 0f
                var midCount = 0
                for (b in 0 until OUTPUT_BINS) {
                    val f = binFrequency(b, sr)
                    if (f in 200f..2000f) {
                        midSum += newBins[b]
                        midCount++
                    }
                }
                val centerOffset = if (midCount > 0) midSum / midCount else 0f
                for (b in 0 until OUTPUT_BINS) {
                    newBins[b] -= centerOffset
                }

                // Temporal smoothing — fast attack, slow release for SPAN-like
                // held-peak feel (~176 ms release time constant at 60 fps).
                for (b in 0 until OUTPUT_BINS) {
                    val target = newBins[b]
                    val prev = smoothed[b]
                    val coef = if (target > prev) SMOOTH_ATTACK else SMOOTH_RELEASE
                    smoothed[b] = prev + coef * (target - prev)
                }

                // Spatial smoothing — 7-tap gaussian across log-frequency bins.
                // With 256 bins / ~10 octaves this is ~1/12-octave smoothing,
                // matching the flowing envelope of SPAN / FabFilter Pro-Q.
                val out = FloatArray(OUTPUT_BINS)
                val g0 = 0.30f; val g1 = 0.22f; val g2 = 0.10f; val g3 = 0.03f
                for (b in 0 until OUTPUT_BINS) {
                    val l3 = smoothed[(b - 3).coerceAtLeast(0)]
                    val l2 = smoothed[(b - 2).coerceAtLeast(0)]
                    val l1 = smoothed[(b - 1).coerceAtLeast(0)]
                    val c = smoothed[b]
                    val r1 = smoothed[(b + 1).coerceAtMost(OUTPUT_BINS - 1)]
                    val r2 = smoothed[(b + 2).coerceAtMost(OUTPUT_BINS - 1)]
                    val r3 = smoothed[(b + 3).coerceAtMost(OUTPUT_BINS - 1)]
                    out[b] = g3 * (l3 + r3) + g2 * (l2 + r2) + g1 * (l1 + r1) + g0 * c
                }

                settled = if (idle) {
                    val prev = _spectrumBins.value
                    var largestStep = 0f
                    for (b in 0 until minOf(prev.size, OUTPUT_BINS)) {
                        largestStep = max(largestStep, abs(out[b] - prev[b]))
                    }
                    largestStep < SETTLED_DB
                } else {
                    // Fresh audio: whatever had landed before no longer has.
                    false
                }
                if (!settled) _spectrumBins.value = out

                slept = stepMs
                delay(stepMs)
            }
        }
    }

    private fun stopAnalysisLocked() {
        analysisActive = false
        analysisJob?.cancel()
        analysisJob = null
        // Reset bins so the UI doesn't show stale data on re-entry.
        _spectrumBins.value = FloatArray(OUTPUT_BINS)
    }

    // --- AudioProcessor (pure pass-through) ---

    override fun configure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        pendingFormat = inputAudioFormat
        return inputAudioFormat
    }

    override fun isActive(): Boolean =
        pendingFormat != AudioFormat.NOT_SET || inputFormat != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val encoding = inputFormat.encoding
        val channels = inputFormat.channelCount
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val frameSize = bytesPerSample * channels
        val numFrames = inputBuffer.remaining() / frameSize
        if (numFrames <= 0) {
            outputBuffer = AudioProcessor.EMPTY_BUFFER
            return
        }

        val byteCount = numFrames * frameSize
        val startPos = inputBuffer.position()

        if (ringActive) {
            // Mono-sum into ring buffer via index-based reads — no duplicate() /
            // asFloatBuffer() / asShortBuffer() wrapper allocations per call.
            val ringLocal = ring
            val ringLen = ringLocal.size
            var w = ringWrite
            var cn = 0
            if (encoding == C.ENCODING_PCM_FLOAT) {
                if (channels == 1) {
                    for (i in 0 until numFrames) {
                        val m = inputBuffer.getFloat(startPos + i * 4)
                        scopeChunk[cn * 2] = m; scopeChunk[cn * 2 + 1] = m
                        if (++cn == SCOPE_CHUNK) { WaveScopeNative.nativePush(scopeChunk, cn, sampleRate); cn = 0 }
                        ringLocal[w] = m
                        w++
                        if (w >= ringLen) w = 0
                    }
                } else {
                    for (i in 0 until numFrames) {
                        // frameSize, not 8: a multichannel (Atmos) stream has
                        // wider frames, and stepping by 8 read the wrong samples.
                        val off = startPos + i * frameSize
                        val l = inputBuffer.getFloat(off)
                        val r = inputBuffer.getFloat(off + 4)
                        scopeChunk[cn * 2] = l; scopeChunk[cn * 2 + 1] = r
                        if (++cn == SCOPE_CHUNK) { WaveScopeNative.nativePush(scopeChunk, cn, sampleRate); cn = 0 }
                        ringLocal[w] = (l + r) * 0.5f
                        w++
                        if (w >= ringLen) w = 0
                    }
                }
            } else {
                if (channels == 1) {
                    for (i in 0 until numFrames) {
                        val m = inputBuffer.getShort(startPos + i * 2).toFloat() / 32768f
                        scopeChunk[cn * 2] = m; scopeChunk[cn * 2 + 1] = m
                        if (++cn == SCOPE_CHUNK) { WaveScopeNative.nativePush(scopeChunk, cn, sampleRate); cn = 0 }
                        ringLocal[w] = m
                        w++
                        if (w >= ringLen) w = 0
                    }
                } else {
                    for (i in 0 until numFrames) {
                        val off = startPos + i * frameSize
                        val l = inputBuffer.getShort(off).toFloat() / 32768f
                        val r = inputBuffer.getShort(off + 2).toFloat() / 32768f
                        scopeChunk[cn * 2] = l; scopeChunk[cn * 2 + 1] = r
                        if (++cn == SCOPE_CHUNK) { WaveScopeNative.nativePush(scopeChunk, cn, sampleRate); cn = 0 }
                        ringLocal[w] = (l + r) * 0.5f
                        w++
                        if (w >= ringLen) w = 0
                    }
                }
            }
            ringWrite = w
            linkArrival?.arrived()
            if (cn > 0) WaveScopeNative.nativePush(scopeChunk, cn, sampleRate)
        }

        if (LoudnessNative.active) {
            pushLoudness(inputBuffer, startPos, numFrames, channels, encoding == C.ENCODING_PCM_FLOAT)
        }

        // Pass through without allocating a duplicate ByteBuffer wrapper.
        // Temporarily narrow the source limit so put(src) copies exactly the
        // slice we want, then restore. The relative `put(ByteBuffer)` call
        // advances both positions — inputBuffer ends at startPos + byteCount,
        // matching what DefaultAudioSink expects from an AudioProcessor.
        val out = ensureOutput(byteCount)
        val savedLimit = inputBuffer.limit()
        inputBuffer.limit(startPos + byteCount)
        out.put(inputBuffer)
        inputBuffer.limit(savedLimit)
        out.flip()
    }

    /** [buffer], at least [bytes] long and cleared, as the pending output. */
    private fun ensureOutput(bytes: Int): ByteBuffer {
        if (buffer.capacity() < bytes) {
            buffer = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        } else {
            buffer.clear()
        }
        outputBuffer = buffer
        return buffer
    }

    override fun getOutput(): ByteBuffer {
        val buf = outputBuffer
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        return buf
    }

    override fun isEnded(): Boolean = inputEnded && outputBuffer === AudioProcessor.EMPTY_BUFFER
    override fun queueEndOfStream() { inputEnded = true }

    override fun flush() {
        outputBuffer = AudioProcessor.EMPTY_BUFFER
        inputEnded = false
        if (pendingFormat != AudioFormat.NOT_SET) {
            val formatChanged = inputFormat == AudioFormat.NOT_SET
                || inputFormat.sampleRate != pendingFormat.sampleRate
                || inputFormat.encoding != pendingFormat.encoding
                || inputFormat.channelCount != pendingFormat.channelCount
            if (formatChanged) {
                inputFormat = pendingFormat
                sampleRate = inputFormat.sampleRate
                outputChannelCount = inputFormat.channelCount
                _analysisDirty = true
            }
            pendingFormat = AudioFormat.NOT_SET
        }
    }

    override fun reset() {
        flush()
        pendingFormat = AudioFormat.NOT_SET
        inputFormat = AudioFormat.NOT_SET
        buffer = AudioProcessor.EMPTY_BUFFER
    }

    /**
     * Hands the buffer to the loudness meter, every channel of it — loudness is
     * weighted per channel (the LFE left out, the surrounds lifted), so the
     * mono sum above and the scope's stereo pair are not enough. Absolute reads
     * into one preallocated chunk; a stream wider than the meter takes is
     * skipped rather than half-measured.
     */
    private fun pushLoudness(
        buffer: ByteBuffer,
        startPos: Int,
        numFrames: Int,
        channels: Int,
        isFloat: Boolean,
    ) {
        if (channels <= 0 || channels > LOUDNESS_MAX_CHANNELS) return
        val chunkFrames = loudnessChunk.size / channels
        val bytesPerSample = if (isFloat) 4 else 2
        var frame = 0
        while (frame < numFrames) {
            val n = minOf(chunkFrames, numFrames - frame)
            val count = n * channels
            var pos = startPos + frame * channels * bytesPerSample
            if (isFloat) {
                for (i in 0 until count) { loudnessChunk[i] = buffer.getFloat(pos); pos += 4 }
            } else {
                for (i in 0 until count) { loudnessChunk[i] = buffer.getShort(pos) / 32768f; pos += 2 }
            }
            LoudnessNative.nativePush(loudnessChunk, n, channels, sampleRate)
            frame += n
        }
    }

    // --- Helpers ---

    private fun buildHannWindow(n: Int): FloatArray {
        val w = FloatArray(n)
        for (i in 0 until n) {
            w[i] = (0.5 * (1.0 - cos(2.0 * PI * i / (n - 1)))).toFloat()
        }
        return w
    }

    /**
     * Precomputed cos twiddle factors: cos(-2pi*k/n) for k in 0 until n/2
     */
    private fun buildTwiddleCos(n: Int): FloatArray {
        val t = FloatArray(n / 2)
        for (k in 0 until n / 2) {
            t[k] = cos(-2.0 * PI * k / n).toFloat()
        }
        return t
    }

    /**
     * Precomputed sin twiddle factors: sin(-2pi*k/n) for k in 0 until n/2
     */
    private fun buildTwiddleSin(n: Int): FloatArray {
        val t = FloatArray(n / 2)
        for (k in 0 until n / 2) {
            t[k] = sin(-2.0 * PI * k / n).toFloat()
        }
        return t
    }

    private fun binFrequency(outBin: Int, sr: Int): Float {
        val logMin = log10(MIN_FREQ)
        val logMax = log10(max(MIN_FREQ + 1f, minOf(MAX_FREQ, sr / 2f - 1f)))
        val t = outBin.toFloat() / (OUTPUT_BINS - 1).toFloat()
        val logF = logMin + t * (logMax - logMin)
        return Math.pow(10.0, logF.toDouble()).toFloat()
    }

    private fun buildBinMap(n: Int, sr: Int, outBins: Int): IntArray {
        val map = IntArray(outBins)
        val binWidth = sr.toFloat() / n.toFloat()
        for (b in 0 until outBins) {
            val freq = binFrequency(b, sr)
            val fftBin = (freq / binWidth).toInt().coerceIn(1, n / 2 - 1)
            map[b] = fftBin
        }
        return map
    }

    /**
     * In-place radix-2 iterative Cooley-Tukey FFT. Size must be a power of 2.
     * Twiddle tables must be precomputed for n (length n/2, indexing stride n/size per stage).
     */
    private fun fft(real: FloatArray, imag: FloatArray, tCos: FloatArray, tSin: FloatArray) {
        val n = real.size
        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                var tmp = real[i]; real[i] = real[j]; real[j] = tmp
                tmp = imag[i]; imag[i] = imag[j]; imag[j] = tmp
            }
        }
        var size = 2
        while (size <= n) {
            val half = size shr 1
            val tableStep = n / size
            var k = 0
            while (k < n) {
                var tIdx = 0
                for (m in 0 until half) {
                    val cosA = tCos[tIdx]
                    val sinA = tSin[tIdx]
                    val iEven = k + m
                    val iOdd = k + m + half
                    val tre = real[iOdd] * cosA - imag[iOdd] * sinA
                    val tim = real[iOdd] * sinA + imag[iOdd] * cosA
                    real[iOdd] = real[iEven] - tre
                    imag[iOdd] = imag[iEven] - tim
                    real[iEven] = real[iEven] + tre
                    imag[iEven] = imag[iEven] + tim
                    tIdx += tableStep
                }
                k += size
            }
            size = size shl 1
        }
    }
}
