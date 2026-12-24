package tf.monochrome.android.audio.usb

import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.google.common.primitives.ImmutableIntArray
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import tf.monochrome.android.audio.resample.FloatSonicAudioProcessor
import tf.monochrome.android.audio.resample.VariRateAudioProcessor

/**
 * AudioSink wrapper that routes decoded PCM directly to the libusb UAC driver
 * while exclusive USB output is active, and otherwise forwards to Media3's
 * normal sink.
 *
 * The exclusive path drives the app's DSP processors manually. Processor
 * output must therefore obey the same back-pressure contract as Media3's
 * AudioTrack sink: once a processor has consumed input, every produced byte
 * must be retained until the USB ring accepts it. Dropping a partially written
 * processor buffer corrupts the PCM stream even though the iso pump itself is
 * healthy.
 */
@UnstableApi
class LibusbAudioSink(
    delegate: AudioSink,
    private val driver: LibusbUacDriver,
    private val volumeController: BypassVolumeController,
    processors: List<AudioProcessor> = emptyList(),
    /**
     * The varispeed resampler from [processors], if it is in there.
     *
     * Handed in separately because this path has to drive it by hand.
     * DefaultAudioSink runs its chain's `applyPlaybackParameters` only from
     * its own processing path, and in bypass it never processes a buffer — so
     * the ratio Media3 hands the sink would never reach the resampler and
     * speed would silently do nothing over USB.
     */
    private val resampler: VariRateAudioProcessor? = null,
    /**
     * Time-stretching (speed with pitch preserved) for the two paths that run
     * the DSP here — exclusive USB and the hi-res float path — handed in for
     * the same reason as [resampler]: nothing but this sink sets its speed.
     * Must also be in [processors] and [halProcessors] to take effect.
     */
    private val timeStretch: FloatSonicAudioProcessor? = null,
    /**
     * The DSP for hi-res sources on the normal Android output (see
     * [HalMode.HIRES]), run here in float because DefaultAudioSink's float
     * branch would skip it. Empty disables that mode.
     */
    halProcessors: List<AudioProcessor> = emptyList(),
    /** The user's "Hi-res output" setting, read at configure time. */
    private val hiResHalEnabled: () -> Boolean = { false },
    /**
     * A crossfade's outgoing tail, mixed into this stream while one runs
     * ([UsbCrossfadeMix]). The DAC takes one stream, so a blend on this path
     * is mixed here rather than by Android.
     */
    private val crossfadeMix: UsbCrossfadeMix? = null,
    /**
     * Who this sink plays for ([StreamLease]): the main player, or Trypt
     * Mania ([UsbGameAudio]). The DAC has one stream; the last of the two
     * to start it holds it, and the other waits for its own next play().
     */
    private val claimant: StreamClaimant = StreamClaimant.PLAYER,
    /**
     * The gain is this player's own [setVolume] under the DAC level, not
     * [BypassVolumeController.getVolume], which carries the main player's.
     * For Trypt Mania, whose preview fades in and out by volume.
     */
    private val ownsVolume: Boolean = false,
    /** Told each buffer's time and the time being heard, so a scratch knows where the song is on it. */
    private val scratchTape: tf.monochrome.android.audio.scratch.ScratchTape? = null,
) : ForwardingAudioSink(delegate) {

    // Last, after the speed stages: off unless the DAC refused the song's rate.
    private val rateConverter = DacRateConverter()
    // After it: off unless the DAC has no format of the song's width.
    private val channelFit = DacChannelFit()
    private val chain = AudioProcessorChain(processors + rateConverter + channelFit)

    /**
     * Song rates the claimed DAC refused, and the rate it was run at instead
     * (see [engageForChain]). Forgotten when another DAC is claimed.
     */
    private val dacRateFor = HashMap<Int, Int>()
    private var dacRateDevice: String? = null

    /**
     * How the delegate (Android's own output) is fed when bypass is not active.
     *
     * DefaultAudioSink runs the app's DSP only on its int branch, which narrows
     * anything wider than 16 bits first; its float branch keeps the resolution
     * but runs no DSP at all. So which one a stream takes is decided here:
     */
    private enum class HalMode {
        /** 16-bit (or narrower): straight through; the int branch runs the DSP as ever. */
        DIRECT,
        /**
         * Hi-res: the DSP runs here in float — speed included, through
         * [resampler] and [timeStretch] — and the float branch plays the result.
         */
        HIRES,
        /**
         * Hi-res with hi-res output off: narrowed to 16 bits here, so the int
         * branch and its full chain run exactly as they did before.
         */
        NARROW,
    }

    private val trimmer = PcmTrimmingAudioProcessor()
    // First: everything after it counts frames, and a decoder that declares
    // float while writing 16-bit has half as many as it claims.
    private val floatGuard = FloatPcmGuard()
    private val halAvailable = halProcessors.isNotEmpty()
    private val halChain = AudioProcessorChain(listOf(floatGuard, trimmer) + halProcessors)
    private val narrowChain = AudioProcessorChain(
        listOf(androidx.media3.common.audio.ToInt16PcmAudioProcessor())
    )
    private var halMode = HalMode.DIRECT
    // Processed output the delegate has not taken yet. Delivered before any new
    // input is accepted, so nothing is ever held across end of stream.
    private var halPending: ByteBuffer = AudioProcessor.EMPTY_BUFFER

    /**
     * What the player asked for. Reported back as-is on the paths that apply
     * speed here: DefaultAudioSink's float branch reports 1.00x whatever it
     * was given, because it applies none itself, and the player would take
     * that as the speed having been reset.
     */
    private var requestedParams = PlaybackParameters.DEFAULT

    /**
     * Playout time vs media time on the hi-res path (see [SpeedTimeline]).
     *
     * The delegate only sees the finished audio, so it counts time in output
     * frames. While [halTimeMapped] is off — no speed used since the last
     * flush — that is also media time, and the renderer's own timestamps go
     * through untouched, exactly as before. Once a speed is used, the
     * delegate is handed timestamps in playout time (base + frames it has
     * consumed), which keeps its discontinuity check quiet, and positions are
     * mapped back through [halTimeline].
     */
    private val halTimeline = SpeedTimeline()
    private var halTimeMapped = false
    private var halOutBaseUs = C.TIME_UNSET
    private var halOutFramesConsumed = 0L
    // Source-side checks that keep the mapping on the source's clock.
    private var halExpectedInputUs = C.TIME_UNSET
    private var halTrimmedSeen = 0L
    private var halLastInputUs = C.TIME_UNSET

    /** The same mapping for exclusive USB, whose clock is the DAC's played frames. */
    private val usbTimeline = SpeedTimeline()

    private var bypassActive = false
    private var configuredFormat: Format? = null

    /**
     * The other player holds the DAC's stream (it started one while this
     * sink had it, or had it when this sink was configured paused). The
     * buffers wait rather than go to Android's output: the first after
     * this sink's own [play] takes the stream back ([retakeStream]).
     */
    private var yielded = false
    /** [play] came since the stream was lost: this player's turn again. */
    private var playedSinceYield = false

    /** This player's own gain while [ownsVolume]; see [targetGain]. */
    @Volatile private var ownGain = 1f

    /**
     * Stride of the PCM the chain hands us — 4 bytes/sample for float, 2 for
     * 16-bit. Distinct from the USB stride because the two differ the moment
     * the DAC runs at a width the chain does not: a float chain feeding a
     * 24-bit stream is 8 bytes in and 6 out per stereo frame. Everything that
     * advances a Media3 buffer counts in this one.
     */
    private var sourceBytesPerFrame = 0
    private var sourceIsFloat = false

    /**
     * A 16-bit chain on a wider DAC alt: each sample is widened to 24 bits as
     * it is packed (see [int16ToSubslotSample]) rather than sent as it is.
     * The level is then applied with 8 bits to spare, where at 16 bits a
     * -24 dB setting rounded away the bottom 4 of the song's own with no
     * dither. At 0 dB the widened sample is the 16-bit one, zero-padded.
     */
    private var sourceIs16Widened = false

    /** Whether the chain's PCM is packed for the DAC (gain, crossfade, width) rather than sent as it is. */
    private val packsForUsb: Boolean get() = sourceIsFloat || sourceIs16Widened

    /**
     * Subslot size the driver negotiated, from the device's own descriptor —
     * NOT bitsPerSample / 8. A 24-bit alt may carry each sample in 4 bytes
     * (bSubslotSize = 4, sample left-justified), and the driver strides its
     * ring by exactly this. Guessing would desync the two and the JNI bounds
     * check would reject every write.
     */
    private var usbBytesPerSample = 0
    private var outChannels = 0
    private var outBitsPerSample = 0

    /**
     * Media seconds per output second, from the playback parameters.
     *
     * The resampler consumes [speedRatio] input frames per output frame, so
     * one output frame is that many media frames. Position accounting has to
     * scale by it or the progress bar runs at the wrong rate the moment speed
     * leaves 1.
     */
    private var speedRatio = 1f

    private var framesWritten = 0L
    private var startTimeUs = C.TIME_UNSET
    private var positionPlayedBaseFrames = 0L
    private var endOfStreamRequested = false

    /**
     * Set by [pause], cleared by [play]. While set, the bypass path refuses
     * every buffer: [pause] flushed the DAC's ring, and anything accepted
     * afterwards would reach the speakers through the iso pump — the exact
     * "pause takes a second to stop" symptom. Hard back-pressure keeps the
     * ring empty until playback resumes; Media3 holds the buffer and
     * re-presents it on the next handleBuffer after [play].
     */
    private var paused = false

    /**
     * The renderer offered a buffer and it was not taken yet, because the
     * song is not playing ([paused]), or waits for Android ([waitingForAndroid])
     * or for its turn ([yielded]). It counts as pending ([hasPendingData]):
     * since Media3 1.11 that alone makes the renderer ready, and only a ready
     * renderer is started, which is what calls [play]. Without it the sink
     * waited for play and the player for the sink, for good, after every song
     * change and every pause (seen on device, 2026-12-23).
     */
    private var holdingBuffer = false

    /**
     * The park armed by [pause] (see [armIdlePark]): after [PAUSE_IDLE_MS]
     * paused, the DAC's stream is parked rather than fed silence. Playback
     * thread only.
     */
    private var idlePark: ScheduledFuture<*>? = null

    /**
     * Bumped, under [writeLock], each time a park is armed or disarmed. A
     * park that fires under an older value is stale and does nothing, which
     * is what makes [play] safe against one already on its way.
     */
    private var parkGeneration = 0

    /**
     * Output owned by the final AudioProcessor that has already consumed its
     * corresponding Media3 input but has not yet fully fitted in the USB ring.
     * We never call chain.process() again until this buffer is empty, so the
     * processor cannot overwrite it under us.
     */
    private var pendingProcessedOutput: ByteBuffer = AudioProcessor.EMPTY_BUFFER

    private var lastEngageFailHash = 0

    /**
     * The DAC is open for this sink but Android may still be playing on it
     * ([LibusbUacDriver.mayTakeFromAndroid]): nothing is claimed yet, and no
     * buffer is taken, so the song waits where it is rather than go through
     * Android's output (which would keep Android on the DAC). Playback thread
     * only, like the rest.
     */
    private var waitingForAndroid = false

    /** When the wait began, or play() came during it: the clock for [ANDROID_WAIT_MAX_MS]. */
    private var androidWaitStartMs = 0L

    /**
     * The delegate was paused for the wait while the transport plays. It is
     * played again when it next carries the audio ([resumeHeldDelegate]),
     * and left paused when the DAC takes over: its tail would go to a sound
     * card the claim has just taken from Android.
     */
    private var delegateHeldPaused = false

    /**
     * Android stayed on the DAC for [ANDROID_WAIT_MAX_MS] while this sink
     * played: someone else plays on, through the audio focus this app holds.
     * The song goes through Android's output and the DAC is not taken until
     * the next pause, which clears this.
     */
    private var gaveUpOnAndroid = false

    /**
     * The transport plays: [play] came, and no [pause] or [reset] since.
     * Not the same as `!paused`, which is also true before the first play.
     * Only the wait for Android reads it.
     */
    private var started = false

    private var firstWriteNs = 0L
    private var lastPlayedFrames = 0L
    private var lastPlayedAdvanceNs = 0L
    private var watchdogTripped = false
    private var firstWriteLogged = false
    // Once per sink: samples that were not audio reached the packer.
    private var notAudioLogged = false
    private var partialWriteLogged = false

    private var gainScratch: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    // The per-sample loops behind applyGainPcmInt and packForUsb.
    private val packer = UsbPcmPacker()

    // The gain the DAC is getting now, moved a frame at a time toward the
    // volume's target (see GainRamp). Zero whenever the DAC starts from
    // silence, so every fresh stream fades in instead of arriving at level.
    // Audio thread only, under writeLock.
    private var appliedGain = 0f
    // The rate the DAC runs at, for the ramp's per-frame steps.
    private var outSampleRate = 0
    private var copyScratch: ByteBuffer = AudioProcessor.EMPTY_BUFFER
    private var packScratch: ByteBuffer = AudioProcessor.EMPTY_BUFFER

    // What the last configure() was called with, so the delegate can be
    // configured again when the shared processors have to be handed back.
    private var configuredBufferSize = 0
    private var configuredOutputChannels: IntArray? = null
    // The whole of the last configuration: the song's timeline and period ride
    // along on every configuration handed to the delegate.
    private var configuredSinkConfig: AudioSink.AudioSinkConfig? = null

    private var sinkListener: AudioSink.Listener? = null

    // Whether onPositionAdvancing has been reported since the last start or
    // flush. DefaultAudioSink reports it when its AudioTrack starts moving;
    // in bypass that sink plays nothing, so this one has to — it is how a
    // crossfade knows the incoming track is actually reaching the DAC.
    private var advancingReported = false

    // The tail's frames for one write, peeked from [crossfadeMix].
    private var tailScratch = FloatArray(0)
    private var tailPeeked = 0

    // Every DAC write — the main stream's and the tail's on its own — goes
    // through this, since they share the pack scratch and the driver, and
    // the tail writes from its own player's thread.
    private val writeLock = Any()

    // When the renderer last handed this stream audio. While it is recent
    // the main stream is writing and mixes the tail in itself.
    @Volatile private var lastMainActivityNs = 0L

    // Tail-only audio queued at the DAC since the last reset, which the next
    // song's position must not count as its own.
    private var tailOnlyQueued = false

    private var silence: ByteBuffer = AudioProcessor.EMPTY_BUFFER

    init {
        crossfadeMix?.idlePump = ::pumpTailOnly
    }

    /**
     * Writes a crossfade's tail to the DAC by itself while the main stream is
     * idle — after the hand-off flushed it and before the next song's first
     * buffer. Without this the outgoing song, which only reaches the DAC
     * mixed into the main stream, would stop for exactly the load gap a
     * crossfade is meant to cover. Keeps the DAC queue shallow so the next
     * song is not held behind a long run of tail.
     */
    private fun pumpTailOnly() {
        val mix = crossfadeMix ?: return
        if (!bypassActive || paused || !mix.isOpen || !mix.playing) return
        if (System.nanoTime() - lastMainActivityNs < MAIN_ACTIVE_NS) return
        synchronized(writeLock) {
            if (!bypassActive || !packsForUsb || outChannels <= 0 || usbBytesPerSample <= 0) return
            val rate = chain.outputFormat().sampleRate
            if (rate <= 0 || driver.pendingFrames() > rate / 10) return
            val frames = minOf(mix.pending(), TAIL_PUMP_FRAMES)
            if (frames <= 0) return
            val bytes = frames * outChannels * 4
            if (silence.capacity() < bytes) {
                silence = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
            }
            silence.clear()
            silence.limit(bytes)
            // The main stream is silence here (gain 0, nothing to ramp); the
            // tail is mixed in at its own gain under the DAC level.
            val packed = packForUsb(silence, frames, 0f, 0f, 0f, 0f)
            val written = driver.write(claimant, packed.slice().order(ByteOrder.nativeOrder()), frames)
            if (tailPeeked > 0) {
                if (written > 0) mix.consume(minOf(written, tailPeeked), rate)
                tailPeeked = 0
            }
            if (written > 0) tailOnlyQueued = true
        }
    }

    override fun setListener(listener: AudioSink.Listener) {
        sinkListener = listener
        super.setListener(listener)
    }

    // Media3 1.11 configures a sink through this; the three-argument form is
    // final in ForwardingAudioSink and only builds a config and calls it.
    @Suppress("DEPRECATION") // preferredBufferSizeOverride: still what the renderer asks for
    override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {
        configuredSinkConfig = audioSinkConfig
        // Every way out of configureStream is a decision about who plays the
        // stream, the throws included; the volume controls hear each one.
        try {
            configureStream(
                audioSinkConfig.format,
                audioSinkConfig.preferredBufferSizeOverride,
                audioSinkConfig.outputChannelMapping?.toArray(),
            )
        } finally {
            publishDacCarriesStream()
        }
    }

    /**
     * The configuration handed to the delegate for [format]: the buffer size
     * and the song's timeline and period from the last configure, and
     * [outputChannels]. Never through the three-argument configure: that one
     * calls the override above, which would come back here.
     */
    @Suppress("DEPRECATION") // setPreferredBufferSizeOverride, as the renderer's own config carries it
    private fun delegateConfig(format: Format, outputChannels: IntArray?): AudioSink.AudioSinkConfig {
        val builder = AudioSink.AudioSinkConfig.Builder(format)
            .setPreferredBufferSizeOverride(configuredBufferSize)
            .setOutputChannelMapping(outputChannels?.let { ImmutableIntArray.copyOf(it) })
        configuredSinkConfig?.let { builder.setTimeline(it.timeline).setMediaPeriodId(it.mediaPeriodId) }
        return builder.build()
    }

    /**
     * Tells the volume controls whether the claimed DAC is what this stream
     * plays on (see [BypassVolumeController.dacCarriesStream]). With no DAC
     * claimed the question does not arise, and the answer is left at yes for
     * the next claim.
     */
    private fun publishDacCarriesStream() {
        // The other player's stream is what the DAC carries then: its sink says.
        if (driver.streamHeldByAnother(claimant)) return
        volumeController.setDacCarriesStream(bypassActive || !driver.isOpen.value)
    }

    /** The gain the DAC's samples get: this player's own under the DAC level, or the main player's. */
    private fun targetGain(): Float =
        if (ownsVolume) ownGain * volumeController.getDacGain() else volumeController.getVolume()

    override fun setVolume(volume: Float) {
        if (ownsVolume) ownGain = volume.coerceIn(0f, 1f)
        super.setVolume(volume)
    }

    private fun configureStream(
        inputFormat: Format,
        specifiedBufferSize: Int,
        outputChannels: IntArray?,
    ) {
        configuredFormat = inputFormat
        configuredBufferSize = specifiedBufferSize
        configuredOutputChannels = outputChannels
        configureDelegatePath(inputFormat)

        lastEngageFailHash = 0
        pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        endOfStreamRequested = false

        val rate = inputFormat.sampleRate
        val channels = inputFormat.channelCount
        // Both bail-outs below used to be silent. A track that reached here and
        // fell out left no trace at all: no "configured" line, the DAC still
        // streaming the previous track's rate with an empty ring, and the
        // pipeline panel reporting the stale chain rate because that is what it
        // prefers. Indistinguishable, in a log, from configure never being
        // called — which is the other half of the same question.
        if (rate <= 0 || channels <= 0 ||
            sourceBytesPerSample(inputFormat.pcmEncoding) <= 0
        ) {
            Log.w(
                TAG,
                "configure declined the input: ${rate}Hz ${channels}ch " +
                    "encoding=${inputFormat.pcmEncoding} " +
                    "(${encodingLabel(inputFormat.pcmEncoding)}, " +
                    "${sourceBytesPerSample(inputFormat.pcmEncoding)} bytes/sample) " +
                    "— delegate takes over",
            )
            bypassActive = false
            return
        }

        // Exclusive mode off — Bluetooth, the speaker, any HAL route — and the
        // delegate carries the audio. Leave the chain alone.
        //
        // The chain's processors are the same instances DefaultAudioSink runs,
        // and super.configure() above has just set them up for *its* pipeline,
        // which puts Media3's ToInt16PcmAudioProcessor in front of anything
        // wider than 16 bits. Configuring the chain here as well told them
        // the stream was float (ours widens instead), and the last configure
        // wins: the mixer then read the delegate's 16-bit samples two at a
        // time as floats and clamped the garbage to full scale. A 32-bit float
        // or 24-bit song on Bluetooth with the mixer on came out as a scream;
        // 16-bit was fine only because both paths agree on 16 bits.
        if (!driver.isOpen.value) {
            bypassActive = false
            return
        }

        // Paused under the other player's stream (a track skipped from the
        // notification during a run, a run readied under a song): the stream
        // stays theirs, and the buffers wait for this sink's own play().
        // Lost while playing and not played since (a track ending as the
        // other started): still theirs, however the transport stands.
        val waiting = yielded && !playedSinceYield
        yielded = false
        if (driver.streamHeldByAnother(claimant) && (paused || waiting)) {
            bypassActive = false
            yielded = true
            playedSinceYield = false
            Log.i(TAG, "configured under ${driver.streamHolder.value}'s stream while paused — waiting for play")
            return
        }

        // Android may still be playing on the DAC: not taken now. The
        // delegate is configured for the song already, as with no DAC;
        // tryLazyEngage takes the DAC once Android has left it.
        if (mustWaitForAndroid()) {
            bypassActive = false
            return
        }

        val input = AudioProcessor.AudioFormat(rate, channels, inputFormat.pcmEncoding)
        channelFit.targetChannels = 0
        val chainOut = configureChain(input)
        val out = if (chainOut != AudioProcessor.AudioFormat.NOT_SET) chainOut else input

        if (out.sampleRate <= 0 || out.channelCount <= 0 ||
            sourceBytesPerSample(out.encoding) <= 0
        ) {
            Log.w(
                TAG,
                "configure declined the chain output: ${out.sampleRate}Hz " +
                    "${out.channelCount}ch encoding=${out.encoding} " +
                    "(${encodingLabel(out.encoding)}) — delegate takes over",
            )
            bypassActive = false
            lastEngageFailHash = engageHash(rate, channels, inputFormat.pcmEncoding)
            handProcessorsToDelegate()
            return
        }

        val driverOpen = driver.isOpen.value
        val dacOut = if (driverOpen) synchronized(writeLock) { engageForChain(input, out) } else null
        bypassActive = dacOut != null
        if (dacOut == null) {
            Log.w(
                TAG,
                "bypass not engaged for ${out.sampleRate}Hz ${out.channelCount}ch " +
                    "${encodingLabel(out.encoding)} (driverOpen=$driverOpen) " +
                    "— delegate takes over",
            )
            // tryLazyEngage would otherwise retry the same format on the next
            // buffer and configure everything a second time for nothing.
            lastEngageFailHash = engageHash(rate, channels, inputFormat.pcmEncoding)
            driver.giveBack(claimant)
            handProcessorsToDelegate()
        }

        if (dacOut != null) {
            Log.i(
                TAG,
                "configured: bypass active (chain ${out.sampleRate}/" +
                    "${encodingLabel(out.encoding)}/${out.channelCount}ch -> DAC " +
                    "${dacOut.sampleRate}/${outBitsPerSample}b in " +
                    "${usbBytesPerSample}-byte subslots)",
            )
            resetStreamAccounting()
            crossfadeMix?.setConsumer(dacOut.sampleRate, dacOut.channelCount)
            // A track changed while paused may have started a new stream,
            // which would otherwise run on silence until play.
            if (paused) armIdlePark()
        }
    }

    /**
     * Configures [chain] for [input] at the song's own rate. The rate
     * conversion joins only once the DAC has refused that rate.
     */
    private fun configureChain(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        rateConverter.targetRate = 0
        return chain.configure(input)
    }

    /**
     * Brings the DAC up for the chain's output [out] and returns what it now
     * takes, which is the chain's output from here on; null leaves the
     * stream to the delegate.
     *
     * At the song's own rate whenever the DAC can run it. A DAC whose clock
     * cannot (one crystal, the 48 kHz family only) used to send every song
     * at another rate to the delegate, through Android's mixer. It is now run
     * at the rate [DacRateConverter.pickRate] picks from the ones it
     * advertised, and the chain, configured again for [input], converts to it.
     */
    private fun engageForChain(
        input: AudioProcessor.AudioFormat,
        out: AudioProcessor.AudioFormat,
    ): AudioProcessor.AudioFormat? {
        // A width the DAC has no format of is never asked for: start() would
        // refuse it, and a refused start stops the stream that is running (a
        // gap at every track). It goes out at the narrowest width that holds
        // it, the rest silence ([DacChannelFit]); with none that wide, it is
        // the delegate's.
        val widths = driver.channelCounts.value
        if (widths.isEmpty() || out.channelCount in widths) return engageAtWidth(input, out)
        val width = DacChannelFit.pickWidth(out.channelCount, widths)
        if (width == null) {
            Log.i(TAG, "DAC has no format of ${out.channelCount} channels or more (it has $widths)")
            return null
        }
        channelFit.targetChannels = width
        val fitted = runCatching { configureChain(input) }.getOrNull()
        if (fitted == null || fitted.channelCount != width) {
            channelFit.targetChannels = 0
            configureChain(input)
            return null
        }
        engageAtWidth(input, fitted)?.let {
            Log.i(TAG, "DAC has no ${out.channelCount}-channel format: playing in the first ${out.channelCount} of $width")
            return it
        }
        channelFit.targetChannels = 0
        configureChain(input)
        return null
    }

    /** [engageForChain] for a chain output whose width the DAC has a format of. */
    private fun engageAtWidth(
        input: AudioProcessor.AudioFormat,
        out: AudioProcessor.AudioFormat,
    ): AudioProcessor.AudioFormat? {
        val device = driver.device.value?.deviceName
        if (device != dacRateDevice) {
            dacRateFor.clear()
            dacRateDevice = device
        }
        val convertible = DacRateConverter.supports(out)
        // A rate this DAC refused before, with the stream still running at the
        // one it took instead: carry straight on. Asking for the refused rate
        // first would stop that stream, and an album gapped at every track.
        val known = dacRateFor[out.sampleRate]
        if (convertible && known != null) {
            val running = usbBitDepthLadder(out.encoding)
                .firstOrNull { driver.isStreamingFormat(known, it, out.channelCount) }
            if (running != null) engageAtDacRate(input, out, known, running)?.let { return it }
        }
        val refused = HashMap<Int, List<ClockRateRange>>()
        if (engageDriver(out.sampleRate, out.channelCount, out.encoding, refused = refused)) return out
        if (!convertible || driver.startStalled) return null
        for (bits in usbBitDepthLadder(out.encoding)) {
            val target = DacRateConverter.pickRate(out.sampleRate, refused[bits].orEmpty()) ?: continue
            engageAtDacRate(input, out, target, bits)?.let { return it }
        }
        return null
    }

    private fun engageAtDacRate(
        input: AudioProcessor.AudioFormat,
        out: AudioProcessor.AudioFormat,
        dacRate: Int,
        bits: Int,
    ): AudioProcessor.AudioFormat? {
        if (!engageDriver(dacRate, out.channelCount, out.encoding, depths = intArrayOf(bits))) return null
        rateConverter.targetRate = dacRate
        val converted = chain.configure(input)
        if (converted.sampleRate != dacRate) {
            // supports() said it would convert; never play at the wrong pitch.
            configureChain(input)
            return null
        }
        dacRateFor[out.sampleRate] = dacRate
        Log.i(
            TAG,
            "DAC has no ${out.sampleRate} Hz clock — running it at $dacRate Hz/${bits}b, " +
                "resampled from ${out.sampleRate} Hz",
        )
        return converted
    }

    /**
     * Brings the DAC up for [encoding] and records the stride it negotiated.
     *
     * A float chain asks for 24-bit and falls back to 16. Float carries a
     * 24-bit mantissa, so rounding it to 16 on the way out throws away
     * precision the DSP actually produced — but a DAC with no 24-bit alt at
     * this rate must still get audio rather than being dropped to the HAL,
     * which is what a single failed start() would have done. A 16-bit chain
     * asks the same, for the headroom the level needs (see [sourceIs16Widened]).
     */
    private fun engageDriver(
        rate: Int,
        channels: Int,
        encoding: Int,
        depths: IntArray = usbBitDepthLadder(encoding),
        // Filled with the rates the DAC advertised at each depth that refused.
        refused: MutableMap<Int, List<ClockRateRange>>? = null,
    ): Boolean {
        for (bits in depths) {
            var reused = driver.isStreamingFormat(rate, bits, channels)
            // The other player's stream, at this very format: taken over as
            // it runs rather than stopped and started (a DAC may click at
            // the alt change). Gone meanwhile, and it is started afresh.
            var taken = false
            if (reused && !driver.holdsStream(claimant)) {
                taken = driver.takeOverStream(claimant)
                if (taken) Log.i(TAG, "$claimant took over the stream ($rate/${bits}b/${channels}ch)")
                else reused = false
            }
            // A stream parked during a pause still has this format but sends
            // nothing until it is resumed. play() resumes it; a song that
            // arrives while playing (after one the delegate played, say) has
            // to, or it would be written into a ring nothing drains.
            val unpark = reused && !paused && driver.isPumpParked()
            if (reused && !unpark && !taken) Log.i(TAG, "reused active stream ($rate/${bits}b/${channels}ch)")
            val up = when {
                unpark -> driver.resumePump(claimant)
                reused -> true
                else -> driver.start(claimant, rate, bits, channels)
            }
            if (!up) {
                refused?.put(bits, driver.supportedRates.value)
                // Not a format it lacks: it does not answer at all. Asking
                // again costs another five seconds of the player's thread.
                if (driver.startStalled) return false
                continue
            }
            // A stream the DAC starts from silence fades in from silence;
            // one it carries on with (gapless, same format) keeps its level.
            // One taken over fades in too: it is another song.
            if (!reused || unpark || taken) appliedGain = 0f
            outSampleRate = rate
            adoptNegotiatedFormat(bits, channels, encoding)
            // Integer PCM reaches the DAC untouched, so its stride has to
            // match the subslot the device negotiated. Normally it does —
            // 16-bit is two bytes everywhere — but a 24-bit alt may use
            // 4-byte subslots, and handing it 3-byte frames would have the
            // driver read past the buffer. The JNI bounds check turns that
            // into a dropped write and an error line per buffer, i.e.
            // silence, so take the next rung (or the delegate) instead.
            val sourceStride = sourceBytesPerSample(encoding)
            if (!packsForUsb && usbBytesPerSample != sourceStride) {
                Log.w(
                    TAG,
                    "DAC negotiated ${usbBytesPerSample}-byte subslots at ${bits}b but " +
                        "the chain emits $sourceStride bytes/sample — not engaging at this depth",
                )
                continue
            }
            return true
        }
        return false
    }

    private fun adoptNegotiatedFormat(bits: Int, channels: Int, encoding: Int) {
        outBitsPerSample = bits
        outChannels = channels
        sourceIsFloat = encoding == C.ENCODING_PCM_FLOAT
        sourceIs16Widened = encoding == C.ENCODING_PCM_16BIT && bits > 16
        sourceBytesPerFrame = sourceBytesPerSample(encoding) * channels
        // Ask the driver what it actually negotiated rather than assuming
        // bits / 8 — see the note on [usbBytesPerSample]. The guard keeps a
        // stale snapshot from a previous stream out of the arithmetic.
        usbBytesPerSample = driver.diagnostics.value
            ?.takeIf { it.bitsPerSample == bits && it.channels == channels }
            ?.bytesPerSample
            ?.takeIf { it > 0 }
            ?: (bits / 8)
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        scratchTape?.noteInput(presentationTimeUs)
        // Lost to the other player (it started a stream under this one):
        // nothing of this sink's reaches the DAC until it plays again.
        if (bypassActive && driver.streamHeldByAnother(claimant)) loseStream()
        if (yielded) {
            if (paused || !playedSinceYield || !retakeStream()) return hold(buffer)
        }

        tryLazyEngage()
        checkDriverStillOwned()

        if (!bypassActive) {
            // Held back until Android leaves the DAC; Media3 offers the
            // buffer again on the next round.
            if (waitingForAndroid) return hold(buffer)
            holdingBuffer = false
            resumeHeldDelegate()
            return when (halMode) {
                HalMode.DIRECT -> super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
                HalMode.HIRES -> handleThroughHalChain(halChain, buffer, presentationTimeUs, encodedAccessUnitCount)
                HalMode.NARROW -> handleThroughHalChain(narrowChain, buffer, presentationTimeUs, encodedAccessUnitCount)
            }
        }

        // Paused: refuse everything. flushRing() emptied the DAC's queue at
        // pause(); a buffer accepted now would play through the iso pump.
        if (paused) return hold(buffer)
        holdingBuffer = false

        lastMainActivityNs = System.nanoTime()

        endOfStreamRequested = false

        // Drain processor output retained from a previous partial USB write
        // before accepting another Media3 input buffer.
        if (pendingProcessedOutput.hasRemaining()) {
            drainPendingProcessedOutput()
            if (pendingProcessedOutput.hasRemaining()) {
                return false
            }
        }

        if (!buffer.hasRemaining()) return true

        if (startTimeUs == C.TIME_UNSET) {
            startTimeUs = presentationTimeUs
            positionPlayedBaseFrames = driver.playedFrames()
            // Tail written on its own is still queued ahead of this song.
            if (tailOnlyQueued) {
                positionPlayedBaseFrames += driver.pendingFrames()
                tailOnlyQueued = false
            }
            usbTimeline.reset(presentationTimeUs, speedRatio.toDouble())
        }

        val processed = if (chain.anyActive()) {
            chain.process(buffer)
        } else {
            buffer
        }

        if (!processed.hasRemaining()) {
            return !buffer.hasRemaining()
        }

        if (processed !== buffer) {
            pendingProcessedOutput = processed
        }

        val written = writeProcessedBuffer(processed)
        if (written <= 0) {
            return !buffer.hasRemaining()
        }

        if (processed !== buffer && !processed.hasRemaining()) {
            pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        }

        return !buffer.hasRemaining()
    }

    /** Refuses [buffer] for now; see [holdingBuffer]. */
    private fun hold(buffer: ByteBuffer): Boolean {
        if (buffer.hasRemaining()) holdingBuffer = true
        return false
    }

    /**
     * Writes from [processed.position] and advances [processed] by exactly the
     * number of frames native accepted.
     *
     * JNI GetDirectBufferAddress() points at the allocation base, not at
     * ByteBuffer.position(). Slicing here makes address zero correspond to the
     * current PCM position, so a partial USB write resumes at the correct frame
     * instead of replaying the beginning of the chunk.
     */
    private fun writeProcessedBuffer(processed: ByteBuffer): Int = synchronized(writeLock) {
        writeProcessedBufferLocked(processed)
    }

    private fun writeProcessedBufferLocked(processed: ByteBuffer): Int {
        if (!processed.hasRemaining() || sourceBytesPerFrame <= 0) return 0

        val direct = if (processed.isDirect) processed else copyIntoScratch(processed)
        val framesAvailable = direct.remaining() / sourceBytesPerFrame
        if (framesAvailable <= 0) return 0

        // The volume, reached a frame at a time (GainRamp): a slider move or a
        // key press is a slope, not a step, and a fresh stream fades in.
        val gain = targetGain()
        val startGain = appliedGain
        val rise = GainRamp.risePerFrame(gain, outSampleRate)
        val fall = GainRamp.fallPerFrame(outSampleRate)
        val toWrite = when {
            // Float chain, or 16-bit on a wider alt: gain and the pack into
            // the DAC's subslot happen in one pass.
            packsForUsb -> packForUsb(direct, framesAvailable, startGain, gain, rise, fall)
            // Unity and settled: the samples go out untouched, bit-perfect.
            gain >= 1f && startGain >= 1f -> direct
            // Every integer depth. Only 16-bit used to be attenuated, so
            // 24- and 32-bit integer output ignored the volume entirely and
            // played at the DAC's full level.
            else -> applyGainPcmInt(direct, framesAvailable, startGain, gain, rise, fall)
        }

        val positionedView = toWrite.slice().order(ByteOrder.nativeOrder())
        val written = driver.write(claimant, positionedView, framesAvailable)
        // Where the ramp got to in the frames the DAC actually took; a partial
        // write resumes from there.
        if (written > 0) appliedGain = GainRamp.after(startGain, gain, written, rise, fall)

        // Only what the DAC took: the rest of the tail is mixed again with
        // the rest of this buffer on the next try.
        if (tailPeeked > 0) {
            if (written > 0) crossfadeMix?.consume(minOf(written, tailPeeked), chain.outputFormat().sampleRate)
            tailPeeked = 0
        }

        if (written > 0 && !advancingReported) {
            advancingReported = true
            sinkListener?.onPositionAdvancing(System.currentTimeMillis())
        }

        if (written > 0) {
            // Source stride, not USB stride: this advances the Media3 buffer,
            // which is still the chain's PCM however narrow the DAC is.
            val bytesWritten = written * sourceBytesPerFrame
            processed.position((processed.position() + bytesWritten).coerceAtMost(processed.limit()))
            framesWritten += written

            if (!firstWriteLogged) {
                firstWriteLogged = true
                Log.i(
                    TAG,
                    "bypass first write succeeded — wrote $written frames at ${outBitsPerSample}b, gain=$gain",
                )
            }

            if (written < framesAvailable && !partialWriteLogged) {
                partialWriteLogged = true
                Log.i(
                    TAG,
                    "USB ring back-pressure: retained ${framesAvailable - written} frames for next drain",
                )
            }
        }

        checkIsoPumpWatchdog()
        return written
    }

    private fun drainPendingProcessedOutput() {
        val pending = pendingProcessedOutput
        if (!pending.hasRemaining()) {
            pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
            return
        }

        writeProcessedBuffer(pending)
        if (!pending.hasRemaining()) {
            pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        }
    }

    /**
     * Hands the stream back to the delegate the moment the driver stops owning
     * the DAC.
     *
     * An unplug or an exclusive-mode toggle tears the stream down on
     * UsbExclusiveController's own IO thread, so [bypassActive] is still true
     * here while every subsequent driver.write() is guaranteed to fail. Before
     * this check the only exit was the 400 ms wedge watchdog, which cost a full
     * audible dropout and ~80 "no active stream format" JNI error lines (one
     * per renderer tick) before the delegate took over. Both flags are cleared
     * only by an explicit close()/stop(), so this cannot false-trip mid-stream.
     */
    /**
     * Gives the shared processors back to the delegate's pipeline.
     *
     * Whichever path carries the audio has to be the last to configure them,
     * because they hold one format each and the two paths disagree about it
     * for anything wider than 16 bits (Media3 narrows to 16, the chain widens
     * to float). Configuring the delegate again rebuilds its pipeline, which
     * configures them for its format, and it flushes that in before it
     * handles the next buffer.
     */
    /** Identifies a source format whose engage attempt failed, to throttle retries. */
    private fun engageHash(rate: Int, channels: Int, encoding: Int): Int =
        (rate * 31 + channels) * 31 + encoding

    private fun handProcessorsToDelegate() {
        val fmt = configuredFormat ?: return
        try {
            configureDelegatePath(fmt)
        } catch (e: AudioSink.ConfigurationException) {
            Log.w(TAG, "could not hand the processors back to the delegate", e)
        }
    }

    /**
     * Decided once per configure. It used to depend on speed as well, and a
     * speed change moved a playing hi-res stream between HIRES and NARROW —
     * a new AudioTrack mid-track, heard as a dropout, and on the way back to
     * 1.00x the shared processors were reconfigured for float while
     * DefaultAudioSink was still draining 16-bit audio through them. The
     * float path now applies speed itself, so nothing switches mid-stream.
     */
    private fun halModeFor(encoding: Int): HalMode = when {
        !Util.isEncodingHighResolutionPcm(encoding) -> HalMode.DIRECT
        halAvailable && hiResHalEnabled() -> HalMode.HIRES
        else -> HalMode.NARROW
    }

    /**
     * Configures the delegate for [fmt] in whichever [HalMode] fits it now.
     * Also the step that makes the delegate the last to configure the shared
     * processors when it is the path carrying the audio (see
     * [handProcessorsToDelegate]): in HIRES they are configured by [halChain],
     * which is this path.
     */
    @Throws(AudioSink.ConfigurationException::class)
    private fun configureDelegatePath(fmt: Format) {
        halPending = AudioProcessor.EMPTY_BUFFER
        var mode = halModeFor(fmt.pcmEncoding)
        if (halTimeMapped && mode == HalMode.HIRES) {
            // Frames counted at the old output rate cannot be converted at the
            // new one, so fold them into the base before the chain changes.
            halOutBaseUs = halWritePositionUs()
            halOutFramesConsumed = 0
        } else {
            // Off the hi-res path DefaultAudioSink applies speed itself and
            // counts media time, so there is nothing to map.
            resetHalTiming()
        }
        val input = AudioProcessor.AudioFormat(fmt.sampleRate, fmt.channelCount, fmt.pcmEncoding)
        if (mode == HalMode.HIRES) {
            trimmer.setTrimFrameCount(fmt.encoderDelay, fmt.encoderPadding)
            val chainOut = halChain.configure(input)
            val out = if (chainOut != AudioProcessor.AudioFormat.NOT_SET) chainOut else input
            if (out.encoding == C.ENCODING_PCM_FLOAT && out.sampleRate > 0 && out.channelCount > 0) {
                halMode = mode
                // Delay and padding are this chain's to trim now (Media3's
                // float branch trims them too since 1.11, so they are zeroed
                // here to be trimmed once); channel count is what the
                // DSP made of it (mono and multichannel come out stereo).
                super.configure(
                    delegateConfig(
                        fmt.buildUpon()
                            .setPcmEncoding(C.ENCODING_PCM_FLOAT)
                            .setSampleRate(out.sampleRate)
                            .setChannelCount(out.channelCount)
                            .setEncoderDelay(0)
                            .setEncoderPadding(0)
                            .build(),
                        null,
                    ),
                )
                Log.i(TAG, "delegate: hi-res float path (${fmt.sampleRate}/${encodingLabel(fmt.pcmEncoding)}/" +
                    "${fmt.channelCount}ch -> DSP -> ${out.sampleRate}/float/${out.channelCount}ch)")
                return
            }
            Log.w(TAG, "delegate: hi-res chain produced ${encodingLabel(out.encoding)}, not float — narrowing instead")
            mode = HalMode.NARROW
        }
        halMode = mode
        when (mode) {
            HalMode.NARROW -> {
                narrowChain.configure(input)
                super.configure(
                    delegateConfig(
                        fmt.buildUpon().setPcmEncoding(C.ENCODING_PCM_16BIT).build(),
                        configuredOutputChannels,
                    ),
                )
                Log.i(TAG, "delegate: 16-bit path for ${encodingLabel(fmt.pcmEncoding)} " +
                    "(hi-res output=${hiResHalEnabled()})")
            }
            else -> super.configure(delegateConfig(fmt, configuredOutputChannels))
        }
    }

    /** Feeds the delegate through [c], never handing it a new buffer while it holds one of ours. */
    private fun handleThroughHalChain(
        c: AudioProcessorChain,
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int,
    ): Boolean {
        if (halPending.hasRemaining()) {
            feedDelegate(halPending, presentationTimeUs, encodedAccessUnitCount)
            if (halPending.hasRemaining()) return false
            halPending = AudioProcessor.EMPTY_BUFFER
        }
        if (!buffer.hasRemaining()) return true

        if (c === halChain) {
            // Decided before the bookkeeping, which needs the buffer's real
            // length: twice its byte count as float if it is 16-bit.
            floatGuard.classify(buffer, countTrust = false)
            noteHalInput(presentationTimeUs, floatGuard.floatBytes(buffer.remaining()))
        }
        val processed = if (c.anyActive()) c.process(buffer) else buffer
        if (processed === buffer) {
            // Nothing to do to it: the delegate consumes the renderer's buffer itself.
            return feedDelegate(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        if (processed.hasRemaining()) {
            feedDelegate(processed, presentationTimeUs, encodedAccessUnitCount)
            if (processed.hasRemaining()) {
                halPending = processed
                return false
            }
        }
        return !buffer.hasRemaining()
    }

    /**
     * Hands [buf] to the delegate, in playout time once speed is in play (see
     * [halTimeMapped]), and counts the frames it actually takes. The
     * timestamp only matters when the delegate starts a new buffer — on a
     * retry of one it holds, it ignores it — and by then every frame before
     * it has been counted.
     */
    private fun feedDelegate(buf: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        val before = buf.remaining()
        val pts = if (halTimeMapped) halWritePositionUs() else presentationTimeUs
        val done = super.handleBuffer(buf, pts, encodedAccessUnitCount)
        val stride = halOutBytesPerFrame()
        if (halMode == HalMode.HIRES && stride > 0) {
            halOutFramesConsumed += (before - buf.remaining()) / stride
        }
        return done
    }

    /**
     * Bookkeeping for each new renderer buffer on the hi-res path: the base
     * for playout time, turning the mapping on the first time speed is away
     * from unity, and keeping it on the source's clock after that.
     *
     * Two things move media time without producing output, and both are read
     * on the source side, where the DSP's latency (up to ~350 ms with
     * transposition) does not blur them: a timestamp that is not the previous
     * buffer's end is a gap in the source, and frames the gapless trimmer
     * dropped are media nobody hears. Each is added to the mapping at the
     * write position.
     */
    private fun noteHalInput(presentationTimeUs: Long, inputBytes: Int) {
        // A renderer buffer offered again (the delegate took part of it) is
        // not a new one, and its unchanged timestamp is not a gap.
        if (presentationTimeUs == halLastInputUs) return
        halLastInputUs = presentationTimeUs
        if (halOutBaseUs == C.TIME_UNSET) {
            halOutBaseUs = presentationTimeUs
            halOutFramesConsumed = 0
        }
        val factor = speedRatio.toDouble()
        if (!halTimeMapped) {
            if (abs(factor - 1.0) < SPEED_TOLERANCE) return
            // Up to now playout and media time were the same, so the mapping
            // starts from where the delegate already is.
            halTimeMapped = true
            halTimeline.reset(halWritePositionUs(), 1.0)
            halTimeline.setFactor(halWritePositionUs(), factor)
            halTrimmedSeen = trimmer.trimmedFrames
            halExpectedInputUs = expectedEndUs(presentationTimeUs, inputBytes)
            Log.i(TAG, "hi-res path: speed ${factor}x — timing the delegate in playout time")
            return
        }
        val inRate = configuredFormat?.sampleRate ?: 0
        var deltaUs = 0L
        if (halExpectedInputUs != C.TIME_UNSET) {
            val gap = presentationTimeUs - halExpectedInputUs
            // Per-buffer timestamps round to the microsecond; only a real gap counts.
            if (abs(gap) > SOURCE_GAP_US) deltaUs += gap
        }
        val trimmed = trimmer.trimmedFrames
        if (trimmed != halTrimmedSeen && inRate > 0) {
            deltaUs += (trimmed - halTrimmedSeen) * 1_000_000L / inRate
            halTrimmedSeen = trimmed
        }
        if (deltaUs != 0L) {
            val writeOutUs = halWritePositionUs()
            halTimeline.rebase(writeOutUs, halTimeline.mediaAtWritePosition(writeOutUs) + deltaUs)
        }
        halExpectedInputUs = expectedEndUs(presentationTimeUs, inputBytes)
    }

    /** Where a renderer buffer of [bytes] starting at [startUs] ends, in media time. */
    private fun expectedEndUs(startUs: Long, bytes: Int): Long {
        val fmt = configuredFormat ?: return C.TIME_UNSET
        val frameSize = Util.getPcmFrameSize(fmt.pcmEncoding, fmt.channelCount)
        if (frameSize <= 0 || fmt.sampleRate <= 0) return C.TIME_UNSET
        return startUs + (bytes / frameSize) * 1_000_000L / fmt.sampleRate
    }

    private fun halWritePositionUs(): Long {
        val rate = halChain.outputFormat().sampleRate
        if (halOutBaseUs == C.TIME_UNSET || rate <= 0) return 0L
        return halOutBaseUs + halOutFramesConsumed * 1_000_000L / rate
    }

    private fun halOutBytesPerFrame(): Int {
        val out = halChain.outputFormat()
        if (out.channelCount <= 0) return 0
        return out.channelCount * 4
    }

    private fun resetHalTiming() {
        halTimeMapped = false
        halOutBaseUs = C.TIME_UNSET
        halOutFramesConsumed = 0
        halExpectedInputUs = C.TIME_UNSET
        halLastInputUs = C.TIME_UNSET
        halTimeline.clear()
    }

    private fun checkDriverStillOwned() {
        if (!bypassActive) return
        if (driver.isOpen.value && driver.isStreaming.value) return

        Log.i(TAG, "driver released the DAC — disengaging bypass, delegate takes over")
        bypassActive = false
        publishDacCarriesStream()
        pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        // The processors are still configured for the chain's format.
        handProcessorsToDelegate()
        // Clear the engage throttle so a replug re-engages on the next buffer
        // instead of waiting for a configure()/flush().
        lastEngageFailHash = 0
        resetWatchdog()
    }

    /**
     * The other player started a stream under this sink's. The chain stays
     * configured and nothing goes to Android's output: the buffers wait
     * ([yielded]). The main player pauses meanwhile (PlaybackService watches
     * the holder), and Trypt Mania pauses its run.
     */
    private fun loseStream() {
        Log.i(TAG, "${driver.streamHolder.value} took the DAC's stream from $claimant — waiting for play")
        bypassActive = false
        yielded = true
        playedSinceYield = false
        pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        lastEngageFailHash = 0
        resetWatchdog()
    }

    /**
     * This sink's turn again ([play] came since [loseStream]): the stream
     * is taken back for the configured format, from the other player's
     * stream (parked or running) or from none. The DAC refusing it is the
     * one way to Android's output, as from configure.
     */
    private fun retakeStream(): Boolean {
        yielded = false
        // Not from under Android: the next buffer goes through tryLazyEngage,
        // which waits for it.
        if (mustWaitForAndroid()) return false
        val fmt = configuredFormat ?: return false
        val input = AudioProcessor.AudioFormat(fmt.sampleRate, fmt.channelCount, fmt.pcmEncoding)
        if (input.sampleRate <= 0 || input.channelCount <= 0 || sourceBytesPerSample(input.encoding) <= 0) return false
        val chainOut = configureChain(input)
        val out = if (chainOut != AudioProcessor.AudioFormat.NOT_SET) chainOut else input
        val dacOut = if (out.sampleRate > 0 && out.channelCount > 0 && sourceBytesPerSample(out.encoding) > 0) {
            synchronized(writeLock) { engageForChain(input, out) }
        } else null
        bypassActive = dacOut != null
        if (dacOut != null) {
            lastEngageFailHash = 0
            pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
            resetStreamAccounting()
            crossfadeMix?.setConsumer(dacOut.sampleRate, dacOut.channelCount)
            Log.i(TAG, "$claimant took the DAC's stream back (chain ${out.sampleRate}/${encodingLabel(out.encoding)}/" +
                "${out.channelCount}ch -> DAC ${dacOut.sampleRate}/${outBitsPerSample}b)")
        } else {
            lastEngageFailHash = engageHash(input.sampleRate, input.channelCount, input.encoding)
            Log.w(TAG, "the DAC refused $claimant's stream back — delegate takes over")
            driver.giveBack(claimant)
            handProcessorsToDelegate()
        }
        publishDacCarriesStream()
        return dacOut != null
    }

    /**
     * True when the DAC must not be claimed now, because Android may still be
     * playing on it ([LibusbUacDriver.mayTakeFromAndroid]). The claim detaches
     * Android's USB audio driver from the DAC, and doing that under a live
     * stream is thought to have restarted a phone (2026-11-20, the Quick
     * Settings tile taking the DAC back from another app).
     *
     * The first time, the wait starts: the delegate is paused if the song
     * plays ([started]), since its output is Android's and would keep Android
     * on the DAC. Paused, the wait has no end; playing, it ends after
     * [ANDROID_WAIT_MAX_MS] ([gaveUpOnAndroid]): someone else plays on, and
     * the song goes through Android's output until the next pause.
     */
    private fun mustWaitForAndroid(): Boolean {
        // Gave up while playing: this sink's own output keeps Android on the
        // DAC now, so there is nothing to ask until the next pause.
        if (gaveUpOnAndroid && started && !driver.isStreaming.value) {
            waitingForAndroid = false
            return true
        }
        if (driver.mayTakeFromAndroid()) {
            if (waitingForAndroid) Log.i(TAG, "Android left the USB DAC — taking it (${driver.handOffState()})")
            waitingForAndroid = false
            return false
        }
        val now = SystemClock.elapsedRealtime()
        if (!waitingForAndroid) {
            waitingForAndroid = true
            androidWaitStartMs = now
            if (started) {
                super.pause()
                delegateHeldPaused = true
            }
            Log.i(TAG, "$claimant waits for Android to leave the USB DAC before taking it (${driver.handOffState()})")
        } else if (started && now - androidWaitStartMs >= ANDROID_WAIT_MAX_MS) {
            waitingForAndroid = false
            gaveUpOnAndroid = true
            Log.w(
                TAG,
                "Android stayed on the USB DAC for ${ANDROID_WAIT_MAX_MS / 1000} s of play " +
                    "(${driver.handOffState()}) — playing through Android's output until the next pause",
            )
        }
        return true
    }

    private fun stopWaitingForAndroid() {
        waitingForAndroid = false
    }

    /** Plays the delegate again if the wait for Android paused it under a playing transport. */
    private fun resumeHeldDelegate() {
        if (!delegateHeldPaused) return
        delegateHeldPaused = false
        if (started) super.play()
    }

    private fun tryLazyEngage() {
        // Every way out before the DAC would be claimed is no reason to wait
        // for Android: the DAC closed, the other player holds the stream, or
        // this format already failed and the delegate carries it.
        if (bypassActive || !driver.isOpen.value) return stopWaitingForAndroid()
        // Not from under the other player while paused; see configureStream.
        if (paused && driver.streamHeldByAnother(claimant)) return stopWaitingForAndroid()

        val fmt = configuredFormat ?: return stopWaitingForAndroid()
        val input = AudioProcessor.AudioFormat(fmt.sampleRate, fmt.channelCount, fmt.pcmEncoding)
        if (input.sampleRate <= 0 || input.channelCount <= 0 ||
            sourceBytesPerSample(input.encoding) <= 0
        ) return stopWaitingForAndroid()

        val fmtHash = engageHash(input.sampleRate, input.channelCount, input.encoding)
        if (fmtHash == lastEngageFailHash) return stopWaitingForAndroid()

        // Android may still be playing on the DAC: wait (or, having waited
        // long enough while playing, let the delegate carry the song).
        if (mustWaitForAndroid()) return

        // configure() skipped the chain while the driver was closed, so it is
        // configured for nothing (or for an earlier track). Configure it for
        // this stream now; that also takes the shared processors over from
        // the delegate, and they are handed back below if the DAC says no.
        val chainOut = configureChain(input)
        val out = if (chainOut != AudioProcessor.AudioFormat.NOT_SET) chainOut else input
        val rate = out.sampleRate
        val channels = out.channelCount
        val encoding = out.encoding
        if (rate <= 0 || channels <= 0 || sourceBytesPerSample(encoding) <= 0) {
            lastEngageFailHash = fmtHash
            handProcessorsToDelegate()
            return
        }

        val dacOut = engageForChain(input, out)
        bypassActive = dacOut != null
        publishDacCarriesStream()

        if (dacOut != null) {
            lastEngageFailHash = 0
            pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
            endOfStreamRequested = false
            resetStreamAccounting()
            if (paused) armIdlePark()
            Log.i(
                TAG,
                "lazy-engaged bypass mid-stream (chain $rate/${encodingLabel(encoding)}/" +
                    "${channels}ch -> DAC ${dacOut.sampleRate}/${outBitsPerSample}b)",
            )
        } else {
            lastEngageFailHash = fmtHash
            Log.w(
                TAG,
                "bypass engage failed for $rate/${encodingLabel(encoding)}/${channels}ch " +
                    "— staying on delegate",
            )
            driver.giveBack(claimant)
            handProcessorsToDelegate()
        }
    }

    /**
     * Drives the varispeed resampler, which nothing else on this path will.
     *
     * Mirrors the rides-tempo decision [TryptifyAudioProcessorChain] makes:
     * pitch equal to speed and away from unity is a record played faster, and
     * goes to the resampler. Anything else — preserve-pitch speed — is Sonic's
     * job, and Sonic is not in the bypass chain, so the ratio stays at 1 and
     * speed does not apply. Better than resampling it here and changing the
     * pitch the user asked to keep.
     */
    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        super.setPlaybackParameters(playbackParameters)
        requestedParams = playbackParameters
        val speed = playbackParameters.speed
        val pitch = playbackParameters.pitch
        val ridesTempo = abs(pitch - speed) < SPEED_TOLERANCE &&
            abs(speed - 1f) >= SPEED_TOLERANCE
        val ratio = if (ridesTempo) speed else 1f
        // The same split TryptifyAudioProcessorChain makes for the int branch:
        // pitch riding the tempo is the resampler's, anything else is
        // time-stretching and pitch-shifting, which is Sonic's.
        val stretch = timeStretch
        if (stretch != null) {
            stretch.setSpeed(if (ridesTempo) 1f else speed)
            stretch.setPitch(if (ridesTempo) 1f else pitch)
        }
        // Media seconds per output second. With a time-stretcher in the chain
        // that is the speed in either mode; without one (the fallback sink)
        // only the resampler can change it.
        speedRatio = if (stretch != null) speed else ratio
        resampler?.setRatio(ratio)
        // From the audio being written now onwards, the new factor applies.
        if (halTimeMapped) halTimeline.setFactor(halWritePositionUs(), speedRatio.toDouble())
        val usbRate = chain.outputFormat().sampleRate
        if (startTimeUs != C.TIME_UNSET && usbRate > 0 && !usbTimeline.isEmpty) {
            usbTimeline.setFactor(startTimeUs + framesWritten * 1_000_000L / usbRate, speedRatio.toDouble())
        }
        // Speed and the mixer interact here and nowhere else, and until now
        // this path wrote nothing to the log at all — so a report of "the
        // mixer stopped when I used speed" had no evidence to sit on. Logs
        // what the sink was actually asked for, what it decided, and (via the
        // chain, below) which stages that left running.
        Log.i(
            TAG,
            "playback params: speed=$speed pitch=$pitch -> " +
                "${if (ridesTempo) "varispeed" else "stretch/none"} ratio=$ratio " +
                "(bypass=$bypassActive)",
        )
        // Setting the ratio is not enough on its own: the resampler is only a
        // member of the chain while that ratio is away from 1, and membership
        // is otherwise fixed at configure. A track configured at 1.00x had
        // already skipped it, so the new ratio went to a processor nothing was
        // calling. The hi-res chain has the same two stages and the same need.
        //
        // Only the chain carrying the audio: refreshActive flushes a stage
        // that joins, and the resampler is shared with DefaultAudioSink's own
        // pipeline, which may be playing through it. An idle chain gets its
        // membership fresh when it is next configured.
        if (bypassActive) chain.refreshActive()
        else if (halMode == HalMode.HIRES) halChain.refreshActive()
    }

    override fun getPlaybackParameters(): PlaybackParameters =
        if (bypassActive || halMode == HalMode.HIRES) requestedParams else super.getPlaybackParameters()

    override fun pause() {
        super.pause()
        // Gate first, flush second: a renderer that is still mid-feed when
        // pause lands must not be able to refill the ring behind the flush.
        // With the gate up the ring stays empty and the DAC goes silent on
        // its next iso packet.
        //
        // Set unconditionally, outside the bypassActive check: `paused`
        // mirrors transport state, not bypass state. Gating it meant that if
        // bypass dropped while paused (DAC unplugged, exclusive mode toggled
        // off, watchdog trip), the matching play() also no-opped and the gate
        // stayed up — so the next engage refused every buffer forever, with
        // no log and no recovery short of reset().
        paused = true
        started = false
        // The delegate is paused with the transport now, and a pause is
        // where the DAC may be taken from Android again.
        delegateHeldPaused = false
        gaveUpOnAndroid = false
        if (bypassActive) {
            pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
            driver.flushRing(claimant)
            framesWritten = 0L
            startTimeUs = C.TIME_UNSET
            positionPlayedBaseFrames = 0L
            endOfStreamRequested = false
            armIdlePark()
        }
    }

    override fun play() {
        // While the DAC waits for Android, the delegate stays paused: its
        // output would keep Android on the DAC. The wait's clock starts now,
        // as the song is playing.
        started = true
        if (waitingForAndroid) {
            delegateHeldPaused = true
            androidWaitStartMs = SystemClock.elapsedRealtime()
        } else {
            super.play()
            delegateHeldPaused = false
        }
        // Before anything else, so a park on its way cannot land after the
        // resume below.
        disarmIdlePark()
        // Unconditional, for the same reason as pause(): the gate must come
        // down even if bypass happened to be off when the user hit play.
        paused = false
        advancingReported = false
        // Lost the stream to the other player: this is the turn that takes it
        // back, on the next buffer (retakeStream).
        playedSinceYield = true
        if (bypassActive) {
            resumeParkedPump()
            resetWatchdog()
            startTimeUs = C.TIME_UNSET
            positionPlayedBaseFrames = 0L
            endOfStreamRequested = false
        }
    }

    /**
     * Parks the DAC's stream once playback has stayed paused for
     * [PAUSE_IDLE_MS]. Until then the iso pump keeps sending silence, as it
     * always has, so a short pause resumes exactly as before; after it, the
     * pump's 125 to 375 wakeups a second stop and the DAC leaves its
     * streaming alt. Not sooner, because some DACs click as the alt changes.
     * Arming again replaces the previous one.
     */
    private fun armIdlePark() {
        val generation = synchronized(writeLock) { ++parkGeneration }
        idlePark?.cancel(false)
        idlePark = idleScheduler.schedule({
            synchronized(writeLock) {
                // Stale if play(), reset() or another arm came since. A
                // stream that went away meanwhile is not parked: parkPump
                // finds nothing running.
                if (generation == parkGeneration && driver.parkPump(claimant)) {
                    Log.i(TAG, "paused ${PAUSE_IDLE_MS / 1000} s: DAC stream parked (alt 0, interface kept)")
                }
            }
        }, PAUSE_IDLE_MS, TimeUnit.MILLISECONDS)
    }

    private fun disarmIdlePark() {
        idlePark?.cancel(false)
        idlePark = null
        // Under the lock: a park already running finishes first, and one
        // still to start sees the new generation and gives up.
        synchronized(writeLock) { parkGeneration++ }
    }

    /**
     * Restarts a stream [armIdlePark] parked. Position needs nothing more:
     * the driver counts from zero again and [play] resets the base, so the
     * first buffer after it starts the clock as after any pause. The DAC
     * starts from silence, so the level fades in as for any fresh stream. If
     * the DAC refuses, the driver reports it is no longer streaming and the
     * next buffer hands playback to the delegate ([checkDriverStillOwned]).
     */
    private fun resumeParkedPump() {
        synchronized(writeLock) {
            if (!driver.isPumpParked()) return
            if (driver.resumePump(claimant)) {
                appliedGain = 0f
                Log.i(TAG, "resumed the parked DAC stream")
            } else {
                Log.w(TAG, "the DAC refused the parked stream on resume — delegate takes over")
            }
        }
    }

    override fun playToEndOfStream() {
        if (!bypassActive) {
            // The song ends while the DAC waits for Android: its last buffers
            // go through Android's output, which is safe, and the next song
            // asks again.
            stopWaitingForAndroid()
            resumeHeldDelegate()
            // The hi-res chain's stages hold audio of their own — up to ~350 ms
            // in the time-stretcher — which only comes out once they are told
            // the stream ended. Hand all of it, and anything the delegate has
            // not taken yet, over before telling the delegate; the renderer
            // calls this again while it returns early with the delegate full.
            // (The narrow chain is a 16-bit conversion and holds nothing.)
            if (halMode != HalMode.DIRECT && !drainHalChainToEnd(halMode == HalMode.HIRES)) return
            super.playToEndOfStream()
            return
        }

        endOfStreamRequested = true
        // Same rule as handleBuffer: nothing may reach the ring while paused,
        // or the tail of the track plays after the user hit pause.
        if (!paused && pendingProcessedOutput.hasRemaining()) {
            drainPendingProcessedOutput()
        }
    }

    /**
     * Pushes [c]'s remaining audio into the delegate. True once all of it is
     * in; false if the delegate is full, to be called again.
     */
    private fun drainHalChainToEnd(drainChain: Boolean): Boolean {
        // halPending is the buffer the delegate already holds, so the
        // timestamp is ignored for it. A new buffer from the chain continues
        // the output where it stands: frames the delegate took, counted from
        // the stream's base — what the delegate itself expects, so it sees no
        // discontinuity.
        val pts = halWritePositionUs()
        if (halPending.hasRemaining()) {
            feedDelegate(halPending, pts, 1)
            if (halPending.hasRemaining()) return false
            halPending = AudioProcessor.EMPTY_BUFFER
        }
        val c = halChain
        if (!drainChain || !c.anyActive()) return true
        c.queueEndOfStream()
        // Bounded: a stage that never reports ended must not hang the renderer.
        repeat(MAX_DRAIN_STEPS) {
            if (c.isEnded()) return true
            val out = c.process(AudioProcessor.EMPTY_BUFFER)
            if (out.hasRemaining()) {
                feedDelegate(out, halWritePositionUs(), 1)
                if (out.hasRemaining()) {
                    halPending = out
                    return false
                }
            }
        }
        Log.w(TAG, "hal chain did not report ended after $MAX_DRAIN_STEPS steps; ending anyway")
        return true
    }

    private fun checkIsoPumpWatchdog() {
        if (watchdogTripped || !bypassActive) return

        val now = System.nanoTime()
        if (firstWriteNs == 0L) {
            if (!firstWriteLogged) return
            firstWriteNs = now
            lastPlayedFrames = driver.playedFrames()
            lastPlayedAdvanceNs = now
            return
        }

        val played = driver.playedFrames()
        if (played != lastPlayedFrames) {
            lastPlayedFrames = played
            lastPlayedAdvanceNs = now
            return
        }

        val sinceFirstWriteNs = now - firstWriteNs
        val sinceAdvanceNs = now - lastPlayedAdvanceNs
        if (sinceFirstWriteNs > kIsoWarmupNs && sinceAdvanceNs > kIsoStallNs) {
            Log.w(
                TAG,
                "iso pump wedged — playedFrames=$played stuck for " +
                    "${sinceAdvanceNs / 1_000_000} ms after $framesWritten frames written; " +
                    "falling back to delegate sink. Re-engages on next configure/flush.",
            )
            watchdogTripped = true
            bypassActive = false
            pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        }
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = positionUs(sourceEnded)
        if (position != AudioSink.CURRENT_POSITION_NOT_SET) scratchTape?.noteHeard(position)
        return position
    }

    private fun positionUs(sourceEnded: Boolean): Long {
        if (!bypassActive) {
            val position = super.getCurrentPositionUs(sourceEnded)
            if (!halTimeMapped || position == AudioSink.CURRENT_POSITION_NOT_SET) return position
            return halTimeline.mediaAt(position)
        }

        val rate = chain.outputFormat().let {
            if (it != AudioProcessor.AudioFormat.NOT_SET) it.sampleRate
            else configuredFormat?.sampleRate ?: 0
        }
        // CURRENT_POSITION_NOT_SET, not C.TIME_UNSET: the two differ by one
        // (Long.MIN_VALUE vs Long.MIN_VALUE + 1) and only the former is
        // filtered by MediaCodecAudioRenderer.updateCurrentPosition(). Worse,
        // the guard it does pass assigns straight through while
        // allowPositionDiscontinuity is set — which onPositionReset() sets on
        // every seek, exactly when startTimeUs is back to unset. Returning
        // TIME_UNSET here reported a position of Long.MIN_VALUE + 1.
        if (rate <= 0 || startTimeUs == C.TIME_UNSET) return AudioSink.CURRENT_POSITION_NOT_SET

        val playedDelta = (driver.playedFrames() - positionPlayedBaseFrames).coerceAtLeast(0L)
        val outputFramesPlayed = minOf(playedDelta, framesWritten)
        // These are output frames, and at 2x one second of them carries two
        // seconds of media. The timeline applies each speed only from where
        // it was set; one ratio over the whole stream, as this used to be,
        // jumped the progress bar on every change.
        return usbTimeline.mediaAt(startTimeUs + outputFramesPlayed * 1_000_000L / rate)
    }

    /**
     * The Android track's buffer, for Media3's renderer to pace itself by
     * (dynamic scheduling, on by default since 1.11). While the DAC carries
     * the stream, or the song waits for Android to let it go, that track is
     * not what plays: its buffer (500 ms, if it was ever started) says nothing
     * of the DAC's ring (about 250 ms), and the renderer would sleep for half
     * of it. Unknown makes the renderer work every 10 ms, as before 1.11.
     * The app's players turn dynamic scheduling off (PlaybackService says
     * why); this keeps the sink right if one is ever built with it on.
     */
    override fun getAudioTrackBufferSizeUs(): Long =
        if (bypassActive || waitingForAndroid) C.TIME_UNSET else super.getAudioTrackBufferSizeUs()

    override fun hasPendingData(): Boolean {
        if (holdingBuffer) return true
        if (!bypassActive) return halPending.hasRemaining() || super.hasPendingData()
        return pendingProcessedOutput.hasRemaining() || driver.pendingFrames() > 0L
    }

    override fun isEnded(): Boolean {
        if (!bypassActive) return super.isEnded()
        return endOfStreamRequested && !hasPendingData()
    }

    override fun flush() {
        super.flush()
        holdingBuffer = false
        chain.flush()
        halChain.flush()
        narrowChain.flush()
        halPending = AudioProcessor.EMPTY_BUFFER
        resetHalTiming()
        usbTimeline.clear()

        pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        endOfStreamRequested = false
        advancingReported = false
        if (bypassActive) {
            synchronized(writeLock) {
                driver.flushRing(claimant)
                tailOnlyQueued = false
            }
            framesWritten = 0L
            startTimeUs = C.TIME_UNSET
            positionPlayedBaseFrames = 0L
        }

        lastEngageFailHash = 0
        resetWatchdog()
    }

    override fun reset() {
        super.reset()
        holdingBuffer = false
        chain.reset()
        halChain.reset()
        narrowChain.reset()
        halPending = AudioProcessor.EMPTY_BUFFER
        halMode = HalMode.DIRECT
        requestedParams = PlaybackParameters.DEFAULT
        resetHalTiming()
        usbTimeline.clear()
        disarmIdlePark()
        // Parked, not ended. A reset is not the end of the music: Media3
        // resets the sink whenever the next song needs another renderer (a
        // FLAC, then an Atmos track, which FFmpeg decodes). Ending the stream
        // there gave the DAC to Android and took it again four seconds
        // later, and one such claim in four left the DAC not answering until
        // it was unplugged (seen on device, 2026-12-23).
        driver.yieldStream(claimant)

        bypassActive = false
        yielded = false
        waitingForAndroid = false
        delegateHeldPaused = false
        gaveUpOnAndroid = false
        started = false
        // No stream, so nothing has gone elsewhere: a key press before the
        // next one starts still sets the DAC. Unless the other player's
        // stream is what the DAC carries now, which is its sink's to say.
        if (!driver.streamHeldByAnother(claimant)) volumeController.setDacCarriesStream(true)
        paused = false
        pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        framesWritten = 0L
        startTimeUs = C.TIME_UNSET
        positionPlayedBaseFrames = 0L
        endOfStreamRequested = false
        lastEngageFailHash = 0
        resetWatchdog()
    }

    /**
     * Float is supported directly only on the normal Android output, and only
     * with hi-res output on. The decoders ask this before choosing their output
     * format: said yes, MediaCodec decodes to float, which is what carries a
     * 24-bit FLAC past 16 bits. While the USB DAC is open the answer stays what
     * it always was, so a 16-bit file still reaches the sink as 16-bit
     * integers, bit-perfect (widened only by zero-padding on a 24-bit alt).
     */
    override fun getFormatSupport(format: Format): Int {
        val support = super.getFormatSupport(format)
        if (format.pcmEncoding == C.ENCODING_PCM_FLOAT &&
            support == AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY &&
            (driver.isOpen.value || !hiResHalEnabled() || !halAvailable)
        ) {
            return AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING
        }
        return support
    }

    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun release() {
        pendingProcessedOutput = AudioProcessor.EMPTY_BUFFER
        halPending = AudioProcessor.EMPTY_BUFFER
        super.release()
        disarmIdlePark()
        letGoOfStream()
    }

    /**
     * This player is done with the stream for good. The main player ends it
     * (the service gone); a [reset] only parks it. Trypt Mania only
     * parks it and lets go ([LibusbUacDriver.yieldStream]): ending it would
     * release the interface, after which the main player's next start finds
     * the kernel holding the DAC.
     */
    private fun letGoOfStream() {
        when (claimant) {
            StreamClaimant.PLAYER -> if (driver.isStreaming.value) driver.stop(claimant)
            StreamClaimant.GAME -> driver.yieldStream(claimant)
        }
    }

    private fun resetStreamAccounting() {
        advancingReported = false
        framesWritten = 0L
        startTimeUs = C.TIME_UNSET
        positionPlayedBaseFrames = 0L
        endOfStreamRequested = false
        resetWatchdog()
    }

    private fun resetWatchdog() {
        firstWriteNs = 0L
        lastPlayedFrames = 0L
        lastPlayedAdvanceNs = 0L
        watchdogTripped = false
        firstWriteLogged = false
        partialWriteLogged = false
    }

    /**
     * Integer PCM at the DAC's own depth (2-, 3- or 4-byte little-endian
     * samples, the source stride matching the subslot) with the gain ramped
     * from [startGain] toward [targetGain] a frame at a time. Rounded, not
     * truncated, which would bias every sample toward zero; computed in
     * double, which holds a 32-bit sample exactly where a float does not.
     */
    private fun applyGainPcmInt(
        src: ByteBuffer,
        frames: Int,
        startGain: Float,
        targetGain: Float,
        rise: Float,
        fall: Float,
    ): ByteBuffer {
        val scratch = ensureGainScratch(frames * outChannels * usbBytesPerSample)
        return packer.scaleInt(
            src, frames, outChannels, usbBytesPerSample,
            startGain, targetGain, rise, fall, scratch,
        )
    }

    /**
     * Converts [frames] frames of native-order float PCM — or 16-bit, when
     * [sourceIs16Widened] — into the DAC's subslot width, applying [gain] on
     * the way.
     *
     * Scales to a 24-bit sample and then keeps the top [usbBytesPerSample]
     * bytes, which is what left-justification means: USB Audio Type I places
     * a sample narrower than its subslot in the high bits with the low ones
     * zeroed — the same mapping snd-usb-audio uses when it reports a
     * 24-bit-in-4-byte alt as S32_LE. One scale therefore covers 2-, 3- and
     * 4-byte subslots with no per-width special case beyond which bytes to
     * emit. USB PCM is always little-endian, hence the explicit byte order
     * rather than the buffer's.
     */
    private fun packForUsb(
        src: ByteBuffer,
        frames: Int,
        startGain: Float,
        targetGain: Float,
        rise: Float,
        fall: Float,
    ): ByteBuffer {
        val bytesPerSample = usbBytesPerSample
        val samples = frames * outChannels
        val out = ensurePackScratch(samples * bytesPerSample)

        // A crossfade's tail, if one is running: peeked, not taken, until the
        // DAC says how much of this it accepted (see writeProcessedBuffer).
        val mix = crossfadeMix
        tailPeeked = 0
        var tailGain = 0f
        if (mix != null && mix.isOpen) {
            if (tailScratch.size < samples) tailScratch = FloatArray(samples)
            tailPeeked = mix.peek(tailScratch, frames, outChannels)
            // The tail's own gain is its fade times the player's volume; the
            // DAC level goes on top, as it does for the song coming in.
            tailGain = mix.gain.coerceIn(0f, 1f) * volumeController.getDacGain()
        }
        val mixing = tailPeeked > 0
        val widen16 = sourceIs16Widened

        // Every sample is bounded before its level, not after: clamped after,
        // a value far past full scale (a decoder's 16-bit samples read as
        // float, a filter blowing up) came out at full scale whatever the
        // volume, as a burst between songs. The tail ran through its own copy
        // of the DSP chain, so it gets the same room for an EQ boost as the
        // song coming in. See safeSourceSample. 16-bit input is read
        // little-endian by hand: with no DSP running, src is the renderer's
        // own buffer, whose ByteBuffer order is not promised to be native.
        val notAudio = packer.pack(
            src, frames, outChannels, bytesPerSample, widen16,
            startGain, targetGain, rise, fall,
            if (mixing) tailScratch else null, tailGain, out,
        )

        if (notAudio && !notAudioLogged) {
            notAudioLogged = true
            Log.w(
                TAG,
                "samples past full scale or not numbers reached the DAC packer " +
                    "(tail mixing=$mixing, float source=${!widen16}) — held to the level, " +
                    "not played at full scale",
            )
        }
        return out
    }

    private fun ensurePackScratch(needBytes: Int): ByteBuffer {
        if (packScratch.capacity() < needBytes) {
            packScratch = ByteBuffer.allocateDirect(needBytes)
                .order(ByteOrder.nativeOrder())
        } else {
            packScratch.clear()
        }
        return packScratch
    }

    private fun ensureGainScratch(needBytes: Int): ByteBuffer {
        if (gainScratch.capacity() < needBytes) {
            gainScratch = ByteBuffer.allocateDirect(needBytes)
                .order(ByteOrder.nativeOrder())
        } else {
            gainScratch.clear()
        }
        return gainScratch
    }

    private fun copyIntoScratch(buffer: ByteBuffer): ByteBuffer {
        val needBytes = buffer.remaining()
        if (copyScratch.capacity() < needBytes) {
            copyScratch = ByteBuffer.allocateDirect(needBytes)
                .order(ByteOrder.nativeOrder())
        }

        copyScratch.clear()
        val originalPosition = buffer.position()
        copyScratch.put(buffer)
        buffer.position(originalPosition)
        copyScratch.flip()
        return copyScratch
    }

    private fun pcmBitsFromEncoding(encoding: Int): Int = when (encoding) {
        // 8-bit WAV: the chain's ToFloatPcmAudioProcessor widens it to float,
        // so it reaches the DAC like any other source instead of being
        // declined to Android's output.
        C.ENCODING_PCM_8BIT -> 8
        C.ENCODING_PCM_16BIT -> 16
        C.ENCODING_PCM_24BIT -> 24
        C.ENCODING_PCM_32BIT -> 32
        else -> 0
    }

    /** Bytes one sample of [encoding] occupies in the chain's own buffers. */
    private fun sourceBytesPerSample(encoding: Int): Int =
        if (encoding == C.ENCODING_PCM_FLOAT) 4 else pcmBitsFromEncoding(encoding) / 8

    /**
     * Widths to offer the DAC for [encoding], best first.
     *
     * Float gets a ladder, and so does 16-bit, which a 24-bit alt gives the
     * headroom to take the DAC level without rounding the song away (see
     * [sourceIs16Widened]); a DAC with no such alt plays it at 16 as before.
     * A wider integer chain has exactly as many bits as it has, and no
     * converter here to narrow it if the DAC wants less, so it is offered its
     * own width only.
     */
    private fun usbBitDepthLadder(encoding: Int): IntArray = when (encoding) {
        C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_16BIT -> intArrayOf(24, 16)
        else -> intArrayOf(pcmBitsFromEncoding(encoding))
    }

    private fun encodingLabel(encoding: Int): String =
        if (encoding == C.ENCODING_PCM_FLOAT) "float" else "${pcmBitsFromEncoding(encoding)}b"

    companion object {
        /** The main stream counts as writing for this long after it last did. */
        private const val MAIN_ACTIVE_NS = 50_000_000L

        /** Most tail frames written alone at a time. */
        private const val TAIL_PUMP_FRAMES = 1024

        private const val TAG = "LibusbAudioSink"
        /** Steps allowed for the hi-res chain to give up its tail at end of stream. */
        private const val MAX_DRAIN_STEPS = 64
        /**
         * How far speed or pitch must sit from unity to count as a change.
         * Matches TryptifyAudioProcessorChain's own dead zone so the two paths
         * agree on when varispeed is running.
         */
        private const val SPEED_TOLERANCE = 1e-4f

        /**
         * A source timestamp further than this from the previous buffer's end
         * is a gap, not rounding. Timestamps are whole microseconds, so honest
         * buffers land within a few of each other.
         */
        private const val SOURCE_GAP_US = 1_000L
        private const val kIsoWarmupNs = 400_000_000L
        private const val kIsoStallNs = 400_000_000L

        /** Paused this long, the DAC's stream is parked (see [armIdlePark]). */
        internal const val PAUSE_IDLE_MS = 10_000L

        /**
         * How long a playing song waits for Android to leave the DAC before
         * it goes through Android's output instead: Android's quiet time
         * ([DacHandOff.QUIET_MS]) and as much again.
         */
        internal const val ANDROID_WAIT_MAX_MS = 2 * DacHandOff.QUIET_MS

        /**
         * One daemon thread for every sink's park timer. A park blocks for
         * as long as the DAC takes to hand its transfers back, a few ms,
         * which must not be the main thread's time.
         */
        private val idleScheduler: ScheduledExecutorService by lazy {
            Executors.newSingleThreadScheduledExecutor { r ->
                Thread(r, "usb-idle-park").apply { isDaemon = true }
            }
        }
    }
}

/**
 * A float sample before its level, the main stream's or a crossfade tail's:
 * [SOURCE_HEADROOM] of room past full scale for an EQ boost, and no more, so
 * the DAC is never more than that above the level set, whatever the stream
 * holds. A value that is not a number is silence.
 *
 * Bounded before the gain, because the packers clamp only after it: a value
 * of 1e30 (a decoder's 16-bit samples read as float) times any gain still
 * rounds to the top of the range, so the DAC played full scale at a song
 * change whatever the volume was set to.
 *
 * The tail has the same room as the main stream because it has been through
 * the same DSP: held at full scale instead, an EQ boost on the outgoing song
 * was clipped through every crossfade, at any volume.
 */
internal fun safeSourceSample(x: Float): Float =
    if (x.isFinite()) x.coerceIn(-SOURCE_HEADROOM, SOURCE_HEADROOM) else 0f

/** Whether [x] could be audio: a number, within [limit] of silence. */
internal fun looksLikeAudio(x: Float, limit: Float): Boolean = x.isFinite() && x >= -limit && x <= limit

/** Room past full scale a float stream keeps before its level: +6 dB. */
internal const val SOURCE_HEADROOM = 2f

/**
 * A float sample as the little-endian integer a USB Audio Type I subslot of
 * [bytesPerSample] bytes carries.
 *
 * Scales to 24 bits and then shifts, because that is what left-justification
 * means: a sample narrower than its subslot sits in the subslot's high bits
 * with the low ones zeroed — the same mapping snd-usb-audio uses when it
 * reports a 24-bit-in-4-byte alt as S32_LE. 2^23 - 1 is exactly representable
 * as a float, so the product cannot overflow the Int conversion the way a 2^31
 * scale would, and NaN converts to zero rather than to garbage.
 *
 * A free function, like [tf.monochrome.android.visualizer.shouldDropFrame],
 * because every way to get this wrong still plays: a bad scale is distortion
 * at full level, and a missed shift is 48 dB of attenuation on a 4-byte DAC.
 */
internal fun floatToSubslotSample(value: Float, bytesPerSample: Int): Int {
    val clamped = if (value > 1f) 1f else if (value < -1f) -1f else value
    val sample24 = (clamped * 8_388_607f).toInt()
    return when {
        bytesPerSample >= 4 -> sample24 shl 8
        bytesPerSample == 2 -> sample24 shr 8
        else -> sample24
    }
}

/**
 * A 16-bit [sample] as the subslot integer of a 24-bit alt ([bytesPerSample]
 * 3, or 4 left-justified), with [gain] applied and a crossfade tail [mixed] in
 * (float, full scale ±1) — what LibusbAudioSink sends a 16-bit song on a DAC
 * that has a 24-bit alt.
 *
 * Exact where it must be: at unity gain with nothing mixed in, the result is
 * the sample shifted up 8 bits, so the DAC receives the song bit for bit,
 * zero-padded. Done in floats it would not be: [floatToSubslotSample] scales
 * by 2^23 - 1 and truncates, which lands one 24-bit step under the padded
 * value. Below unity the level is applied at 24 bits, 8 more than the song
 * has, so -24 dB costs it nothing.
 */
internal fun int16ToSubslotSample(sample: Int, gain: Float, mixed: Float, bytesPerSample: Int): Int {
    // sample * 256 is the 16-bit value in 24 bits, exactly (|x| <= 2^23, so a
    // float holds it); times a gain of 1f it stays exact. Rounded, not
    // truncated, so a level below 0 dB is not biased towards zero.
    val v = Math.round(sample * 256f * gain + mixed * 8_388_607f)
        .coerceIn(-8_388_608, 8_388_607)
    return if (bytesPerSample >= 4) v shl 8 else v
}
