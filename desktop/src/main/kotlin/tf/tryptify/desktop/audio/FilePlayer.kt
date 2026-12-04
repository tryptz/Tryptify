package tf.tryptify.desktop.audio

import tf.monochrome.android.audio.eq.LinkBandAnalysis
import tf.monochrome.android.ui.player.LyricsBass
import tf.tryptify.desktop.visualizer.MilkDropSound
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import tf.monochrome.android.audio.eq.SpectrogramFeed
import tf.monochrome.android.audio.eq.SpectrogramMaker
import tf.monochrome.android.audio.eq.SpectrogramRules
import tf.tryptify.desktop.player.NowPlaying
import tf.tryptify.desktop.player.PlayerController
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.abs

/**
 * Plays the listener's own files: the Windows build's first player.
 *
 * One thread decodes, shows the sound to the 3D spectrogram and hands it to
 * the output; the window talks to it through commands and reads state. The
 * spectra are the phone's own ([SpectrogramMaker], in `shared/`), made of
 * the sound as it is before the volume, as the phone's tap sits before the
 * system's.
 *
 * What it is not yet: the phone's chain. No equalizer, no DSP, no gapless
 * join, and a file wider than stereo is folded down to two channels. Those
 * come with the native engine (docs/windows-port.md).
 */
class FilePlayer(
    initialVolume: Float = 1f,
    private val onVolumeChanged: (Float) -> Unit = {},
    private val outputs: OutputFactory = OutputFactory.System,
    private val tags: (File) -> Track = TrackTags::read,
) : PlayerController, LyricsBass, MilkDropSound, AutoCloseable {

    /** What the 3D spectrogram reads. */
    val feed = SpectrogramFeed()

    /** The listener's FFT size and overlap for it (`Spectrogram3DSettings`). */
    @Volatile var fftBase: Int = SpectrogramRules.DEFAULT_FFT
    @Volatile var overlap: Float = SpectrogramRules.DEFAULT_OVERLAP

    var queue: List<Track> by mutableStateOf(emptyList())
        private set

    /** The song in [queue] that is loaded, or -1. */
    var index: Int by mutableStateOf(-1)
        private set

    /** The last file that could not be played, until the listener picks a song again. */
    var unplayable: Track? by mutableStateOf(null)
        private set

    /**
     * The furthest place heard in the song that is loaded, in milliseconds.
     * Not state: for a check that must not depend on how often the window
     * gets to look (the packaged app's self-test, on a machine drawing
     * without a GPU, missed a 1.2 s song entirely between two looks).
     */
    @Volatile var reachedMillis: Long = 0L
        private set

    /** The file the audio thread has open: [reachedMillis] is of this one. */
    @Volatile var loaded: File? = null
        private set

    /** False while a song runs with nothing to hear it on. */
    var audible: Boolean by mutableStateOf(true)
        private set

    override val nowPlaying: NowPlaying?
        get() = queue.getOrNull(index)?.let { NowPlaying(it.title, it.artist, durationMillis) }

    /** The loaded file's own length: its tags may not say, or say wrong. */
    var durationMillis: Long by mutableStateOf(0L)
        private set

    override var playing: Boolean by mutableStateOf(false)
        private set
    override var positionMillis: Long by mutableStateOf(0L)
        private set
    override var volume: Float by mutableStateOf(initialVolume.coerceIn(0f, 1f))
        private set
    override var muted: Boolean by mutableStateOf(false)
        private set

    private sealed interface Command {
        data class Load(val index: Int, val play: Boolean) : Command
        data object Play : Command
        data object Pause : Command
        data class Seek(val millis: Long) : Command
        data object Close : Command
    }

    private val commands = LinkedBlockingQueue<Command>()

    /**
     * Seeks and loads asked for and not yet done. The window shows the new
     * place at once; until the audio thread has gone there, what it knows
     * is the old one, and it keeps that to itself.
     */
    private val moving = java.util.concurrent.atomic.AtomicInteger(0)

    private fun move(command: Command) {
        moving.incrementAndGet()
        commands.put(command)
    }
    private val lock = Any()
    private val tagReader = Executors.newSingleThreadExecutor { Thread(it, "tryptify-tags").apply { isDaemon = true } }
    private val thread = Thread(::run, "tryptify-audio").apply {
        isDaemon = true
        priority = Thread.MAX_PRIORITY
        start()
    }

    // ---- the window's side ----

    /**
     * Replaces the queue with [files] (folders are walked) and plays the
     * first, or loads the one at [at] and waits when [play] is false: how
     * the last session's queue comes back.
     */
    fun open(files: List<File>, play: Boolean = true, at: Int = 0) {
        val found = OpenedFiles.expand(files)
        if (found.isEmpty()) return
        change {
            queue = found.map(Track::named)
            index = -1
        }
        readTags(found)
        playAt(at.coerceIn(0, found.size - 1), play)
    }

    /** Adds [files] to the end of the queue; plays the first of them when nothing was loaded. */
    fun add(files: List<File>) {
        val had = queue.map { it.file }.toSet()
        val found = OpenedFiles.expand(files).filter { it !in had }
        if (found.isEmpty()) return
        val first = queue.size
        change { queue = queue + found.map(Track::named) }
        readTags(found)
        if (index < 0) playAt(first, play = true)
    }

    fun playAt(index: Int, play: Boolean = true) {
        if (index !in queue.indices) return
        change {
            this.index = index
            positionMillis = 0L
            playing = play
            unplayable = null
        }
        move(Command.Load(index, play))
    }

    override fun playPause() {
        if (index < 0) {
            if (queue.isNotEmpty()) playAt(0)
            return
        }
        val to = !playing
        change { playing = to }
        commands.put(if (to) Command.Play else Command.Pause)
    }

    override fun next() {
        if (index + 1 in queue.indices) playAt(index + 1, playing)
    }

    /** Back to the start of the song, or to the one before when it has only just begun. */
    override fun previous() {
        if (index < 0) return
        if (positionMillis > RESTART_AFTER_MILLIS || index == 0) seekToMillis(0L) else playAt(index - 1, playing)
    }

    override fun seekBy(millis: Long) = seekToMillis(positionMillis + millis)

    override fun seekTo(fraction: Float) = seekToMillis((durationMillis * fraction.coerceIn(0f, 1f)).toLong())

    private fun seekToMillis(millis: Long) {
        if (index < 0) return
        val to = millis.coerceIn(0L, maxOf(0L, durationMillis))
        change { positionMillis = to }
        move(Command.Seek(to))
    }

    /**
     * The place in the song now, to the millisecond, from any thread:
     * [positionMillis] moves in tenths of a second, which is enough for a
     * seek bar and too coarse for words lit one at a time.
     */
    fun placeNow(): Long {
        if (moving.get() > 0 || !playing) return positionMillis
        val out = output ?: return positionMillis
        val rate = outputRate
        if (rate <= 0) return positionMillis
        val frame = startFrame + (out.played - startPlayed).coerceAtLeast(0L)
        return (frame * 1000L / rate).coerceIn(0L, maxOf(0L, durationMillis))
    }

    override fun changeVolume(volume: Float) {
        val v = volume.coerceIn(0f, 1f)
        if (v == this.volume) return
        change {
            this.volume = v
            if (v > 0f) muted = false
        }
        onVolumeChanged(v)
    }

    override fun toggleMute() = change { muted = !muted }

    override fun close() {
        commands.put(Command.Close)
        tagReader.shutdownNow()
        thread.join(2_000)
    }

    /**
     * State is written from three threads, and the window is told by Compose
     * itself, on its own thread, a moment later. Never announce a write from
     * here (`Snapshot.sendApplyNotifications`): told from another thread
     * while the window is composing its first reader of that state, the
     * window never hears of the change, and that reader shows the old value
     * for good. It did: the "no sound device" line went missing in one run
     * of the tests in a few (2026-12-04).
     */
    private inline fun change(block: () -> Unit) {
        synchronized(lock) { block() }
    }

    private fun readTags(files: List<File>) {
        for (file in files) {
            tagReader.execute {
                val read = runCatching { tags(file) }.getOrNull() ?: return@execute
                change {
                    val at = queue.indexOfFirst { it.file == file }
                    if (at >= 0) queue = queue.toMutableList().also { it[at] = read }
                }
            }
        }
    }

    // ---- the audio thread ----

    private var source: AudioSource? = null
    @Volatile private var output: AudioOutput? = null
    @Volatile private var outputRate = 0
    private var running = false

    /** The source's frame that was the output's [startPlayed]th: the place in the song is counted from the two. */
    @Volatile private var startFrame = 0L
    @Volatile private var startPlayed = 0L

    private val decoded = FloatArray(BLOCK * MAX_CHANNELS)
    private val stereo = FloatArray(BLOCK * 2)
    private val ring = FloatArray(RING)
    private val maker = SpectrogramMaker(feed)
    private var makerRate = 0
    private var makerBase = 0
    private var gain = -1f

    private fun run() {
        try {
            while (true) {
                val command = if (running && source != null) commands.poll() else commands.take()
                if (command != null) {
                    if (!handle(command)) return
                    continue
                }
                step()
            }
        } finally {
            source?.close()
            output?.close()
        }
    }

    private fun handle(command: Command): Boolean {
        when (command) {
            is Command.Load -> {
                moving.decrementAndGet()
                // Only the newest of a run of them: a held Next key asks for many.
                if (commands.any { it is Command.Load }) return true
                load(command.index, command.play)
            }
            Command.Play -> if (source != null) {
                running = true
                output?.resume()
            }
            Command.Pause -> {
                running = false
                output?.pause()
                publishPlace(force = true)
            }
            is Command.Seek -> {
                moving.decrementAndGet()
                // A dragged slider asks many times: only the last place matters.
                if (commands.none { it is Command.Seek || it is Command.Load }) seek(command.millis)
            }
            Command.Close -> return false
        }
        return true
    }

    private fun load(at: Int, play: Boolean) {
        val track = synchronized(lock) { queue.getOrNull(at) } ?: return
        source?.close()
        source = null
        loaded = null
        val opened = try {
            AudioSources.open(track.file)
        } catch (e: UnplayableFile) {
            null
        }
        if (opened == null || opened.channels > MAX_CHANNELS) {
            opened?.close()
            running = false
            // On to one that plays, as a player skips a bad file in a folder.
            val onward = play && at + 1 < queue.size
            change {
                unplayable = track
                // Still playing while there is a next one to try: the button said
                // "play" all through the song after a bad file, which was playing.
                if (!onward) playing = false
                durationMillis = 0L
            }
            if (onward) {
                change { index = at + 1 }
                load(at + 1, play)
            }
            return
        }
        var out = output
        if (out == null || outputRate != opened.sampleRate) {
            out?.close()
            out = outputs.open(opened.sampleRate)
            output = out
            outputRate = opened.sampleRate
        } else {
            out.flush()
        }
        source = opened
        reachedMillis = 0L
        loaded = track.file
        startFrame = 0L
        startPlayed = out.written
        maker.forget()
        gain = -1f
        running = play
        if (play) out.resume() else out.pause()
        val length = if (opened.frames > 0) opened.frames * 1000L / opened.sampleRate else track.durationMillis
        change {
            audible = out.audible
            durationMillis = length
            positionMillis = 0L
        }
    }

    private fun seek(millis: Long) {
        val src = source ?: return
        val out = output ?: return
        out.flush()
        startFrame = src.seek(millis * src.sampleRate / 1000L)
        startPlayed = out.written
        maker.forget()
        gain = -1f
        publishPlace(force = true)
    }

    /** One block: decoded, shown, turned down to the volume, sent out. */
    private fun step() {
        val src = source ?: return
        val out = output ?: return
        val n = try {
            src.read(decoded, BLOCK)
        } catch (e: Exception) {
            0
        }
        if (n <= 0) {
            out.drain()
            ended()
            return
        }
        val channels = src.channels
        // Folded to two channels, and to one for the picture, before the volume touches it.
        val base = out.written
        for (i in 0 until n) {
            val o = i * channels
            val left: Float
            val right: Float
            when (channels) {
                1 -> {
                    left = decoded[o]
                    right = left
                }
                2 -> {
                    left = decoded[o]
                    right = decoded[o + 1]
                }
                4 -> {
                    // Four corners: the back pair joins the front.
                    left = (decoded[o] + decoded[o + 2] * FOLD) * FOLD_FOUR
                    right = (decoded[o + 1] + decoded[o + 3] * FOLD) * FOLD_FOUR
                }
                else -> {
                    // Front pair, the centre to both, what is behind and beside split by side; the bass
                    // channel is left out, as a stereo fold has it. Never louder than full: the weights add to one.
                    var l = decoded[o] + decoded[o + 2] * FOLD
                    var r = decoded[o + 1] + decoded[o + 2] * FOLD
                    for (c in 4 until channels) if (c % 2 == 0) l += decoded[o + c] * FOLD else r += decoded[o + c] * FOLD
                    val level = 1f / (1f + FOLD + FOLD * ((channels - 3) / 2))
                    left = l * level
                    right = r * level
                }
            }
            stereo[i * 2] = left
            stereo[i * 2 + 1] = right
            ring[((base + i) % RING).toInt()] = (left + right) * 0.5f
        }
        // The volume, moved to over the block: a step in it is a click.
        val want = if (muted) 0f else volume * volume
        val from = if (gain < 0f) want else gain
        if (from != 1f || want != 1f) {
            val by = (want - from) / n
            for (i in 0 until n) {
                val g = from + by * i
                stereo[i * 2] *= g
                stereo[i * 2 + 1] *= g
            }
        }
        gain = want
        out.write(stereo, n)
        look(src.sampleRate, out.played)
        publishPlace(force = false)
    }

    private val bandAnalysis = LinkBandAnalysis()
    private val bandSamples = FloatArray(LinkBandAnalysis.SIZE)
    private val bandPower = FloatArray(LinkBandAnalysis.BINS)

    /**
     * The level of a band of what is being heard now, for the lyrics' beat
     * engine: the music links' own short window (43 ms at 48 kHz) ending at
     * the frame the device has just played, before the volume, as the
     * phone's tap sits before the system's. Silence while nothing plays, so
     * a pause rests the beat instead of holding the last kick.
     *
     * Asked from the window's thread, once a frame. The ring is the audio
     * thread's; a sample read while it is written is one sample of 2048.
     */
    override fun bandDb(loHz: Float, hiHz: Float): Float {
        val out = output
        val rate = outputRate
        if (out == null || rate <= 0 || !playing) return LinkBandAnalysis.SILENT_DB
        val end = out.played
        if (end <= startPlayed) return LinkBandAnalysis.SILENT_DB
        // Not before this song began: what is in the ring from the one before is not this one's bass.
        val from = maxOf(end - LinkBandAnalysis.SIZE, startPlayed)
        val lead = (LinkBandAnalysis.SIZE - (end - from)).toInt()
        for (i in 0 until lead) bandSamples[i] = 0f
        for (i in lead until LinkBandAnalysis.SIZE) bandSamples[i] = ring[((from + (i - lead)) % RING).toInt()]
        bandAnalysis.powerSpectrum(bandSamples, bandPower)
        return LinkBandAnalysis.bandDb(bandPower, rate, loHz, hiHz)
    }

    // ---- for MilkDrop: the sound the device has played, as it plays it ----

    override val heardFrames: Long get() = output?.played ?: 0L

    override val soundRate: Int get() = outputRate

    /**
     * Asked from MilkDrop's own thread, once a frame. The ring is the audio
     * thread's, as for [bandDb]; before the volume, as the phone's tap is.
     */
    override fun copyHeard(from: Long, to: Long, into: FloatArray): Int {
        if (!playing || to <= from) return 0
        // No more than the ring holds, and no more than was asked for: the newest of it.
        val frames = minOf(to - from, into.size.toLong(), RING.toLong()).toInt()
        val start = to - frames
        for (i in 0 until frames) into[i] = ring[((start + i) % RING).toInt()]
        return frames
    }

    /** Spectra of the sound up to what is being heard now, while a picture wants them. */
    private fun look(rate: Int, heard: Long) {
        if (!feed.isWanted) {
            maker.forget()
            return
        }
        val base = fftBase
        if (makerRate != rate || makerBase != base) {
            maker.configure(rate, base)
            makerRate = rate
            makerBase = base
        }
        maker.pass(ring, (heard % RING).toInt(), overlap)
    }

    private fun publishPlace(force: Boolean) {
        if (moving.get() > 0) return
        val src = source ?: return
        val out = output ?: return
        val frame = startFrame + (out.played - startPlayed).coerceAtLeast(0L)
        val millis = (frame * 1000L / src.sampleRate).coerceIn(0L, maxOf(0L, durationMillis))
        if (millis > reachedMillis) reachedMillis = millis
        if (force || abs(millis - positionMillis) >= PLACE_STEP_MILLIS) change { positionMillis = millis }
    }

    private fun ended() {
        val at = index
        if (at + 1 < queue.size) {
            change { index = at + 1 }
            load(at + 1, play = true)
        } else {
            // The end of the queue: back to the start of the last song, waiting.
            running = false
            source?.seek(0L)
            startFrame = 0L
            output?.let {
                it.pause()
                it.flush()
                startPlayed = it.written
            }
            change {
                playing = false
                positionMillis = 0L
            }
        }
    }

    companion object {
        const val BLOCK = 1024
        const val MAX_CHANNELS = 8

        /** Room for the longest FFT and for what the device still holds, at any rate. */
        const val RING = 1 shl 17

        const val RESTART_AFTER_MILLIS = 3_000L
        private const val PLACE_STEP_MILLIS = 100L
        private const val FOLD = 0.7071f
        private const val FOLD_FOUR = 1f / (1f + FOLD)
    }
}
