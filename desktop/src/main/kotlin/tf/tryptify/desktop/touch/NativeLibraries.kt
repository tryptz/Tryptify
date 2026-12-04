package tf.tryptify.desktop.touch

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Finds and loads the app's own native libraries.
 *
 * Looked for, in order:
 * 1. `-Dtryptify.native.dir`, which the build sets for `run` and for tests;
 * 2. the packaged app's resources folder (`compose.application.resources.dir`,
 *    set by the launcher jpackage writes), where the installer puts them;
 * 3. next to the jar, under `native/<os>-<arch>/` on the classpath, copied
 *    out to a folder of the user's own. A DLL cannot be loaded from inside
 *    a jar.
 *
 * Never from the working directory or the `PATH`: a DLL of that name left
 * in a downloads folder must not end up in the player's process.
 */
internal object NativeLibraries {

    private val lock = Any()
    private var touch: Result<File>? = null

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    /** `windows-x64`, as the build names the folder. */
    val platformDir: String
        get() {
            val arch = when (val a = System.getProperty("os.arch").orEmpty().lowercase()) {
                "amd64", "x86_64" -> "x64"
                "aarch64", "arm64" -> "arm64"
                else -> a
            }
            val os = when {
                isWindows -> "windows"
                System.getProperty("os.name").orEmpty().startsWith("Mac", ignoreCase = true) -> "macos"
                else -> "linux"
            }
            return "$os-$arch"
        }

    /** Loads `tryptify_touch.dll` once. The file it was loaded from, or why it could not be. */
    fun loadTouch(): Result<File> = synchronized(lock) {
        touch ?: load("tryptify_touch.dll").also { touch = it }
    }

    private var visualizer: Result<File>? = null

    /**
     * Loads MilkDrop's library (`desktop/native/visualizer`) once: projectM
     * with the phone's bridge, and the stage it draws on. The file it was
     * loaded from, or why it could not be.
     *
     * On Windows projectM is DLLs of its own beside it (LGPL: a listener may
     * put another build in their place), and so is GLEW. Windows looks for a
     * DLL's own DLLs in the program's folder and the system's, not beside the
     * DLL that asks, so they are loaded first, in the order they lean on each
     * other; once in the process, the name is enough.
     */
    fun loadVisualizer(): Result<File> = synchronized(lock) {
        visualizer ?: runCatching {
            if (isWindows) {
                for (needed in listOf("glew32.dll", "projectM-4.dll", "projectM-4-playlist.dll")) load(needed).getOrThrow()
                load("tryptify_visualizer.dll").getOrThrow()
            } else {
                // For this repository's tests: one library, projectM inside it.
                load("libtryptify_visualizer.so").getOrThrow()
            }
        }.also { visualizer = it }
    }

    private fun load(fileName: String): Result<File> = runCatching {
        val file = locate(fileName)
            ?: throw UnsatisfiedLinkError("$fileName is not in ${searched().joinToString()} nor on the classpath")
        System.load(file.absolutePath)
        file
    }

    private fun searched(): List<File> = buildList {
        System.getProperty("tryptify.native.dir")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
        System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let { add(File(it)) }
    }

    private fun locate(fileName: String): File? {
        for (dir in searched()) {
            val direct = File(dir, fileName)
            if (direct.isFile) return direct
            val nested = File(File(dir, platformDir), fileName)
            if (nested.isFile) return nested
        }
        return extract(fileName)
    }

    private fun extract(fileName: String): File? {
        val resource = "/native/$platformDir/$fileName"
        val bytes = NativeLibraries::class.java.getResourceAsStream(resource)?.use { it.readBytes() } ?: return null
        val base = System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let { File(it, "Tryptify") }
            ?: File(System.getProperty("user.home"), ".tryptify")
        val dir = File(base, "native").apply { mkdirs() }
        // Named for its contents: two versions of the app never fight over
        // one file, and a file in use by a running copy is never rewritten.
        val name = fileName.substringBeforeLast('.') + "-" +
            Integer.toHexString(bytes.contentHashCode()) + "." + fileName.substringAfterLast('.')
        val target = File(dir, name)
        if (!target.isFile || target.length() != bytes.size.toLong()) {
            val tmp = File.createTempFile(fileName, ".tmp", dir)
            tmp.writeBytes(bytes)
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        return target
    }
}
