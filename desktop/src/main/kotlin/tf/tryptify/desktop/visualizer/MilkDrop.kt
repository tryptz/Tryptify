package tf.tryptify.desktop.visualizer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import tf.monochrome.android.visualizer.InstalledProjectMAssets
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

    /** The preset on screen, by its file's name, once one was asked for by [next]. */
    var presetName: String? by mutableStateOf(null)
        private set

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

    /** Another preset, now. */
    fun next() {
        asked.add { bridge -> bridge.nextPreset()?.let { presetName = File(it).nameWithoutExtension } }
    }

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
        try {
            val assets = presets()
            if (!running) return
            var width = wantedWidth
            var height = wantedHeight
            stage = GlStage.open(width, height).getOrElse {
                status = Status.Unavailable(it.message ?: it.toString())
                return
            }
            if (!bridge.initialize(assets.rootDir.absolutePath, width, height, MESH_WIDTH, MESH_HEIGHT, crashSentinel = crashSentinel)) {
                status = Status.Unavailable("projectM did not start")
                return
            }
            status = Status.Running(stage.description)

            val pcm = FloatArray(PCM_FRAMES)
            var heard = sound?.heardFrames ?: 0L
            var due = now()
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
                while (true) (asked.poll() ?: break)(bridge)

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

                // Sixty a second, and never a loop that spins when the machine is slower than that.
                due += FRAME_NANOS
                val wait = due - now()
                if (wait > 0) LockSupport.parkNanos(wait) else due = now()
            }
        } catch (t: Throwable) {
            status = Status.Unavailable(t.message ?: t.toString())
        } finally {
            runCatching { bridge.release() }
            runCatching { stage?.close() }
            if (status is Status.Running || status is Status.Preparing) status = Status.Off
        }
    }

    companion object {
        /** projectM's mesh, as the phone starts it. */
        private const val MESH_WIDTH = 32
        private const val MESH_HEIGHT = 24

        /** More than projectM keeps of one frame's sound (576 frames a channel): the newest of what was heard. */
        private const val PCM_FRAMES = 2048

        private const val FRAME_NANOS = 1_000_000_000L / 60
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
