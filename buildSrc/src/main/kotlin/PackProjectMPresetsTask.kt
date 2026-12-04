import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

// Packs the ~9.8k raw .milk presets in src/main/projectm-assets/presets into a
// single projectm/presets.zip.xz under its output folder (the phone's
// assets, the Windows build's resources). Shipping one archive instead of
// individual asset entries lets first-run installation extract everything in a single
// ZipInputStream pass rather than ~10k separate AssetManager opens, which used
// to freeze the app for the whole first launch.
//
// The zip's entries are stored, and the whole zip is compressed as one xz
// stream. The presets are 117 MB of text that repeat each other: deflated one
// by one (each from scratch) they were 29 MB of the APK; compressed together
// they are about 3 MB. The dictionary is 8 MiB, which is what the phone holds
// in memory while it unpacks (ProjectMAssetInstaller allows 16 MiB); a larger
// one gains a few hundred KB.
@CacheableTask
abstract class PackProjectMPresetsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val presetDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun pack() {
        val root = presetDir.get().asFile
        // Emptied first: Gradle leaves what an earlier version of this task
        // wrote, and the old 32 MB presets.zip went into the APK beside the
        // new pack.
        outputDir.get().asFile.deleteRecursively()
        val outFile = outputDir.get().asFile.resolve("projectm/presets.zip.xz")
        outFile.parentFile.mkdirs()
        val xzOptions = LZMA2Options(LZMA2Options.PRESET_MAX).apply { dictSize = 8 shl 20 }
        ZipOutputStream(XZOutputStream(outFile.outputStream().buffered(), xzOptions).buffered(1 shl 16)).use { zip ->
            root.walkTopDown()
                .filter { it.isFile }
                // Lexicographic order keeps the archive reproducible and matches
                // the ordering the runtime catalog generator relies on for
                // stable preset ids.
                .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
                .forEach { file ->
                    val bytes = file.readBytes()
                    val entry = ZipEntry(file.relativeTo(root).invariantSeparatorsPath)
                    entry.time = 0L
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.compressedSize = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
        }
    }
}
