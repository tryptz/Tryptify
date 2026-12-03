package tf.monochrome.android

import java.io.File

/**
 * Where the app's Kotlin is, for the tests that read it as text: its own
 * folder, and `shared/`, the files the Windows build compiles too
 * (docs/windows-port.md). A rule about "every glass pane in the UI" has to
 * read both, or a pane moved to the shared folder is a pane no test sees.
 */
object SourceRoots {

    /** Both folders. The tests run in `app/`; a run from the repository's root is found too. */
    val all: List<File> = listOf(
        listOf(File("src/main/java"), File("app/src/main/java")),
        listOf(File("../shared/src/main/kotlin"), File("shared/src/main/kotlin")),
    ).map { places -> places.firstOrNull { it.isDirectory } ?: error("none of $places is here") }

    /** [path] (a folder under the package root, like `tf/monochrome/android/ui`) in each root that has it. */
    fun under(path: String): List<File> = all.map { File(it, path) }.filter { it.isDirectory }

    /** Every Kotlin file under [path], with its path relative to it: `player/LiquidGlass.kt`. */
    fun kotlinUnder(path: String): List<Pair<String, File>> = under(path).flatMap { dir ->
        dir.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .map { it.relativeTo(dir).invariantSeparatorsPath to it }.toList()
    }

    /** The file at [path] under the package root, in whichever folder has it; null in neither. */
    fun find(path: String): File? = all.map { File(it, path) }.firstOrNull { it.isFile }

    fun file(path: String): File = find(path) ?: error("$path is in neither ${all.map { it.path }}")
}
