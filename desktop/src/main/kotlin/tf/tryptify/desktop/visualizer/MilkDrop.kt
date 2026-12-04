package tf.tryptify.desktop.visualizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.json.Json
import tf.monochrome.android.domain.model.VisualizerPreset
import tf.monochrome.android.visualizer.InstalledProjectMAssets
import tf.monochrome.android.visualizer.PresetHistory
import tf.monochrome.android.visualizer.PresetRotationMode
import tf.monochrome.android.visualizer.ProjectMNativeBridge
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.locks.LockSupport

/** Where MilkDrop hears the song: the player, of the sound the device has played. */
interface MilkDropSound {
    /** How many frames the device has played, counted from wherever the player counts from. It goes back when a new device is opened. */
    val heardFrames: Long

    val soundRate: Int

    /**
     * The sound heard between two counts of [heardFrames], one channel, oldest
     * first, into the start of [into]: the newest [into].size frames of it
     * where it is longer. How many frames were written; none while nothing
     * plays.
     */
    fun copyHeard(from: Long, to: Long, into: FloatArray): Int
}

/**
 * MilkDrop's settings, the phone's own: the same values over the same ranges
 * with the same defaults (`PreferencesManager`, the `visualizer_*` keys), and
 * handed to projectM the way the phone's engine hands them over.
 */
data class MilkDropSettings(
    val rotation: PresetRotationMode = PresetRotationMode.Default,
    /** How long a preset stays, on the timer. */
    val rotationSeconds: Int = 20,
    val sensitivity: Int = 50,
    val brightness: Int = 80,
    val meshX: Int = 32,
    val meshY: Int = 24,
    /** Pictures a second. The phone's default is its performance tier's; a PC gets the middle one. */
    val targetFps: Int = 60,
) {
    fun clamped(): MilkDropSettings = copy(
        rotationSeconds = rotationSeconds.coerceIn(SECONDS),
        sensitivity = sensitivity.coerceIn(PERCENT),
        brightness = brightness.coerceIn(PERCENT),
        meshX = meshX.coerceIn(MESH),
        meshY = meshY.coerceIn(MESH),
        targetFps = targetFps.coerceIn(FPS),
    )

    companion object {
        val SECONDS = 5..120
        val PERCENT = 0..100
        val MESH = 8..128
        val FPS = 30..240
    }
}

/**
 * MilkDrop, running: projectM (the phone's bridge, [ProjectMNativeBridge])
 * drawing to the song on a stage with no window ([GlStage]), on a thread of
 * its own, and the picture of each frame kept for the window to draw.
 *
 * Everything of OpenGL's and projectM's happens on that one thread. The
 * window's thread asks for things ([resize], [next], [stop]) and they are
 * done there at the next frame, as the phone's engine queues its own.
 *
 * [presets] gives the presets' folder, unpacking the pack the first time it
 * is asked (it is asked on the engine's thread, and may take a while).
 */
class MilkDropEngine(
    private val sound: MilkDropSound?,
    private val presets: () -> InstalledProjectMAssets,
    /** Where the preset being loaded is named, for the next start to read after a crash. */
    private val crashSentinel: File? = null,
    private val now: () -> Long = System::nanoTime,
    /** The presets this PC flagged as crashing it: left out, and added to when the last start died on one ([MilkDropCrashGuard]). */
    val flagged: FlaggedPresets? = null,
) : AutoCloseable {

    sealed interface Status {
        data object Off : Status

        /** The presets are being unpacked, or projectM is starting. */
        data object Preparing : Status

        /** Drawing. [drawnBy] is the machine's OpenGL, for the log and the settings. */
        data class Running(val drawnBy: String) : Status

        /** Not on this machine, or not in this build: [why], as the library or the driver said it. */
        data class Unavailable(val why: String) : Status
    }

    var status: Status by mutableStateOf(Status.Off)
        private set

    /** Counts the pictures made. Read where the picture is drawn, and it is drawn again at each. */
    var frame: Long by mutableLongStateOf(0L)
        private set

    /**
     * The preset on screen, by its file's name. Read from the bridge's own
     * note of the preset it loaded last ([crashSentinel]), so it is right
     * after projectM changed preset by itself on the timer, or passed over
     * one that would not load. With no such note it is what [next] was last
     * told, and nothing at all on the timer, rather than a preset that has
     * gone.
     */
    var presetName: String? by mutableStateOf(null)
        private set

    /** Every preset of the pack, as its catalogue lists them: there once the presets are unpacked, for the browser. */
    var catalog: List<VisualizerPreset> by mutableStateOf(emptyList())
        private set

    /** The preset on screen, as the catalogue knows it. Null before the first, and for one the catalogue does not list. */
    var preset: VisualizerPreset? by mutableStateOf(null)
        private set

    /**
     * The preset to open on, by its id in the catalogue: the one the listener
     * last chose. Read when the engine starts; with none, or one that has
     * gone, it opens on another of the pack.
     */
    @Volatile var startPresetId: String? = null

    /** Told, on the engine's thread, the preset a pick or "Next" landed on: for the window to keep as [startPresetId]. */
    @Volatile var onChosen: ((VisualizerPreset) -> Unit)? = null

    private val lock = Any()
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var wantedWidth = 0
    @Volatile private var wantedHeight = 0
    private val asked = ConcurrentLinkedQueue<(ProjectMNativeBridge) -> Unit>()

    // The picture the window draws from, and the one being read into: swapped under the lock.
    private var front: ByteBuffer? = null
    private var back: ByteBuffer? = null
    private var frontWidth = 0
    private var frontHeight = 0

    /** Starts drawing at this size, or changes the size of what is running. */
    fun start(width: Int, height: Int) {
        resize(width, height)
        synchronized(lock) {
            if (thread != null) return
            running = true
            status = Status.Preparing
            thread = Thread(::run, "tryptify-milkdrop").apply {
                isDaemon = true
                start()
            }
        }
    }

    /** The size of the picture, in pixels. Even numbers, and never nothing. */
    fun resize(width: Int, height: Int) {
        wantedWidth = (width.coerceIn(MIN_SIDE, MAX_SIDE) / 2) * 2
        wantedHeight = (height.coerceIn(MIN_SIDE, MAX_SIDE) / 2) * 2
    }

    /**
     * The settings. A change is taken up at the next frame, on the engine's
     * thread, and kept for the next start.
     */
    @Volatile var settings: MilkDropSettings = MilkDropSettings()
        set(value) {
            field = value.clamped()
        }

    /** A new song began: a new preset with it, where that is the listener's choice ("Each track"). */
    fun songChanged() {
        if (settings.rotation == PresetRotationMode.Track) next()
    }

    /** Whether [previous] has anywhere to go: for a button that is there only when it does something. */
    var canGoBack: Boolean by mutableStateOf(false)
        private set

    // Where "Previous" goes: the presets moved away from, by a pick or "Next" (the phone's own stack).
    private val history = PresetHistory()

    /** Another preset, now. */
    fun next() {
        asked.add { bridge ->
            val was = preset
            bridge.nextPreset()?.let(::shows)
            left(was)
        }
    }

    /** This preset, now. One this PC has flagged is not loaded, as the bridge does not list it. */
    fun select(preset: VisualizerPreset) {
        asked.add { bridge ->
            val was = this.preset
            if (load(bridge, preset)) left(was)
        }
    }

    /**
     * Back to the preset before this one: what was on screen, not the one
     * above it in a list, since "Next" shuffles. Nothing where there is
     * nowhere to go ([canGoBack]).
     */
    fun previous() {
        asked.add { bridge ->
            // Not recorded: a walk back that pushed the preset it left would bounce between two for good.
            history.back()?.let { load(bridge, it) }
            canGoBack = history.canGoBack()
        }
    }

    private fun load(bridge: ProjectMNativeBridge, preset: VisualizerPreset): Boolean {
        val dir = presetDir ?: return false
        // The bridge knows a preset by projectM's own spelling of its path.
        val spelled = MilkDropCrashGuard.spellings(dir, preset.filePath.removePrefix(PRESET_DIR_PREFIX))
        return spelled.firstOrNull { bridge.setPreset(it) }?.also(::shows) != null
    }

    private fun left(was: VisualizerPreset?) {
        history.record(was, preset)
        canGoBack = history.canGoBack()
    }

    /**
     * Reads the catalogue where MilkDrop has not run yet (the settings' own
     * browser, for the preset to open on): on a thread of its own, since the
     * first time the presets are unpacked for it. Nothing where it is known.
     */
    fun loadCatalog() {
        if (catalog.isNotEmpty() || !loadingCatalog.compareAndSet(false, true)) return
        Thread({
            try {
                val assets = installed()
                val listed = runCatching { catalogJson.decodeFromString<List<VisualizerPreset>>(assets.catalogFile.readText()) }.getOrDefault(emptyList())
                if (catalog.isEmpty()) catalog = listed
            } catch (_: Throwable) {
                // No presets in this build: the browser stays empty, and the song's page says why.
            } finally {
                loadingCatalog.set(false)
            }
        }, "tryptify-milkdrop-catalog").apply { isDaemon = true }.start()
    }

    private val loadingCatalog = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The presets' folder, unpacked if it was not: one thread at a time, so the pack is never unpacked twice at once. */
    private fun installed(): InstalledProjectMAssets = synchronized(installLock) { presets() }
    private val installLock = Any()

    /** On the engine's thread: [path] is the preset on screen now. */
    private fun shows(path: String) {
        val name = File(path).nameWithoutExtension
        if (name != presetName) presetName = name
        val listed = presetDir?.let { File(path).relativeToOrNull(it)?.invariantSeparatorsPath }?.let { byFilePath[PRESET_DIR_PREFIX + it] }
        if (listed != preset) preset = listed
    }

    // The engine thread's own: where the presets are, and the catalogue by each preset's place in the pack.
    private var presetDir: File? = null
    private var byFilePath: Map<String, VisualizerPreset> = emptyMap()

    /** Stops drawing and gives the OpenGL context back. The last picture is kept until the next start. */
    fun stop() {
        val ending = synchronized(lock) {
            running = false
            thread.also { thread = null }
        } ?: return
        LockSupport.unpark(ending)
        if (ending !== Thread.currentThread()) ending.join(STOP_WAIT_MILLIS)
    }

    override fun close() = stop()

    /**
     * The newest picture, for the caller to copy out while it is held still:
     * RGBA, [width] by [height], the bottom row first. Null before the first.
     */
    fun <T> picture(use: (pixels: ByteBuffer, width: Int, height: Int) -> T): T? = synchronized(lock) {
        val pixels = front ?: return null
        pixels.position(0)
        use(pixels, frontWidth, frontHeight)
    }

    private fun run() {
        val me = Thread.currentThread()
        var stage: GlStage? = null
        val bridge = ProjectMNativeBridge()
        val guard = crashSentinel?.let { MilkDropCrashGuard(it) }
        shownPath = null
        try {
            val assets = installed()
            presetDir = assets.presetDir
            val listed = runCatching { catalogJson.decodeFromString<List<VisualizerPreset>>(assets.catalogFile.readText()) }.getOrDefault(emptyList())
            byFilePath = listed.associateBy { it.filePath }
            if (catalog != listed) catalog = listed
            if (!running) return
            var width = wantedWidth
            var height = wantedHeight
            stage = GlStage.open(width, height).getOrElse {
                status = Status.Unavailable(it.message ?: it.toString())
                return
            }
            var applied = settings
            // Before projectM loads anything: a preset the last start died on is never loaded again.
            guard?.takeCrashedPreset()?.let { path ->
                File(path).relativeToOrNull(assets.presetDir)?.invariantSeparatorsPath?.let { flagged?.add(it) }
            }
            val leftOut = flagged?.all().orEmpty().flatMap { MilkDropCrashGuard.spellings(assets.presetDir, it) }
            if (!bridge.initialize(assets.rootDir.absolutePath, width, height, applied.meshX, applied.meshY, leftOut, crashSentinel)) {
                status = Status.Unavailable("projectM did not start")
                return
            }
            apply(bridge, applied, before = null)
            // The phone opens on a preset of the pack too, never on projectM's own idle one: the one the
            // listener last chose, or another.
            val first = startPresetId?.let { id -> listed.firstOrNull { it.id == id } }
                ?.let { MilkDropCrashGuard.spellings(assets.presetDir, it.filePath.removePrefix(PRESET_DIR_PREFIX)) }
                ?.firstOrNull { bridge.setPreset(it) }
            (first ?: bridge.nextPreset())?.let(::shows)
            nameFromNote(applied, guard)
            status = Status.Running(stage.description)
            // What was asked before there was anything to ask it of (a song that began while the presets
            // were unpacked) is not a second preset on top of the first.
            asked.clear()

            val pcm = FloatArray(PCM_FRAMES)
            var heard = sound?.heardFrames ?: 0L
            var due = now()
            var countedFrom = due
            var counted = 0
            while (running && me === thread) {
                // What the window asked for since the last frame.
                if (width != wantedWidth || height != wantedHeight) {
                    val w = wantedWidth
                    val h = wantedHeight
                    if (stage.resize(w, h)) {
                        bridge.resize(w, h)
                        width = w
                        height = h
                    }
                }
                val wanted = settings
                if (wanted !== applied) {
                    apply(bridge, wanted, before = applied)
                    applied = wanted
                }
                var did = false
                while (true) {
                    (asked.poll() ?: break)(bridge)
                    did = true
                }
                if (did) {
                    nameFromNote(applied, guard)
                    preset?.let { onChosen?.invoke(it) }
                }

                if (sound != null) {
                    val to = sound.heardFrames
                    // A new device counts from nothing again.
                    if (to < heard) heard = to
                    val frames = sound.copyHeard(heard, to, pcm)
                    heard = to
                    if (frames > 0) bridge.pushPcm(pcm, frames, channelCount = 1, sampleRate = sound.soundRate)
                }
                bridge.renderFrame(now())

                val into = back?.takeIf { it.capacity() == width * height * 4 } ?: GlStage.buffer(width, height)
                if (stage.read(into)) {
                    synchronized(lock) {
                        back = front
                        front = into
                        frontWidth = width
                        frontHeight = height
                    }
                    frame++
                }

                // Presets are written by the frame, and the ones that mean to keep a speed divide by the
                // rate they are told: so projectM is told the rate it is really drawn at, each second, as
                // on the phone (ProjectMNativeBridge.reportMeasuredFps).
                counted++
                val since = now() - countedFrom
                if (since >= 1_000_000_000L) {
                    bridge.reportMeasuredFps((counted * 1_000_000_000L / since).toInt())
                    countedFrom = now()
                    counted = 0
                    nameFromNote(applied, guard)
                }

                // As many a second as the settings say, and never a loop that spins when the machine is
                // slower than that.
                due += 1_000_000_000L / applied.targetFps
                val wait = due - now()
                if (wait > 0) LockSupport.parkNanos(wait) else due = now()
            }
        } catch (t: Throwable) {
            status = Status.Unavailable(t.message ?: t.toString())
        } finally {
            runCatching { bridge.release() }
            runCatching { guard?.stopped() }
            runCatching { stage?.close() }
            if (status is Status.Running || status is Status.Preparing) status = Status.Off
        }
    }

    /** [presetName] from the bridge's note, where there is one; see there. */
    private fun nameFromNote(by: MilkDropSettings, guard: MilkDropCrashGuard?) {
        val note = crashSentinel
        if (note == null) {
            if (by.rotation == PresetRotationMode.Timer) presetName = null
            return
        }
        // "<process id>\n<the preset's path>\n", written whole at each load.
        val path = runCatching { note.readLines().getOrNull(1) }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        shows(path)
        // And for the crash guard: a preset that has drawn this long did not die of its first frames.
        if (path != shownPath) {
            shownPath = path
            shownSince = now()
            shownSettled = false
        } else if (!shownSettled && now() - shownSince >= MilkDropCrashGuard.SETTLE_NANOS) {
            shownSettled = true
            guard?.settled(path)
        }
    }

    // The engine thread's own: the preset the note names, since when, and whether the guard was told it settled.
    private var shownPath: String? = null
    private var shownSince = 0L
    private var shownSettled = false

    /** The settings to projectM, in the phone's order (`ProjectMEngineRepository`): only what changed since [before]. */
    private fun apply(bridge: ProjectMNativeBridge, to: MilkDropSettings, before: MilkDropSettings?) {
        if (before != null && (to.meshX != before.meshX || to.meshY != before.meshY)) bridge.configureQuality(to.meshX, to.meshY)
        if (to.targetFps != before?.targetFps) bridge.configureTargetFps(to.targetFps)
        if (to.sensitivity != before?.sensitivity) bridge.setBeatSensitivity(to.sensitivity)
        if (to.brightness != before?.brightness) bridge.setBrightness(to.brightness)
        if (to.rotation != before?.rotation || to.rotationSeconds != before.rotationSeconds) {
            // Random order whenever anything is choosing for the listener.
            bridge.setPresetShuffleEnabled(to.rotation.isRotating)
            bridge.configurePresetDuration(to.rotationSeconds)
            // Last, and after the duration: setting a duration is what the timer being on looks like to
            // projectM, so its lock is set again behind it.
            bridge.setPresetRotationEnabled(to.rotation == PresetRotationMode.Timer)
        }
    }

    companion object {
        /** A preset's `filePath` in the catalogue starts with this; the rest is its place under the presets' folder. */
        const val PRESET_DIR_PREFIX = "presets/"
        private val catalogJson = Json { ignoreUnknownKeys = true }

        /** More than projectM keeps of one frame's sound (576 frames a channel): the newest of what was heard. */
        private const val PCM_FRAMES = 2048

        private const val STOP_WAIT_MILLIS = 3_000L
        private const val MIN_SIDE = 16

        /** A picture is read back and copied each frame: 1280 across is what that is worth. */
        const val MAX_SIDE = 1280

        /** The picture's size for a view of this many pixels: the view's own shape, no wider or taller than [MAX_SIDE]. */
        fun pictureSize(viewWidth: Int, viewHeight: Int): Pair<Int, Int> {
            if (viewWidth <= 0 || viewHeight <= 0) return MIN_SIDE to MIN_SIDE
            val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(viewWidth, viewHeight))
            return (viewWidth * scale).toInt().coerceAtLeast(MIN_SIDE) to (viewHeight * scale).toInt().coerceAtLeast(MIN_SIDE)
        }
    }
}
