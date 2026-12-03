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
