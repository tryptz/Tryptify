package tf.monochrome.android.data.fonts

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import tf.monochrome.android.ui.theme.FontFamilies
import tf.monochrome.android.ui.theme.FontFileInspector
import tf.monochrome.android.ui.theme.FontFormat
import tf.monochrome.android.ui.theme.FontInspection
import tf.monochrome.android.ui.theme.FontRejection
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A font the listener imported, as the library lists it: one family, however
 * many files its variations came in (see [FontFamilies]).
 */
data class ImportedFont(
    /** The file that stands for the family ([ImportedFamily.representative]). */
    val file: File,
    /** The name the font gives itself, or the file's name when it gives none. */
    val name: String,
    /** False for a file that cannot be read as a font — listed so it can be deleted. */
    val usable: Boolean,
    /** Every file of the family, [file] among them. */
    val files: List<File> = listOf(file),
) {
    /** The id stored as the active font: imports are addressed by path. */
    val id: String get() = file.absolutePath

    /** How many weights and slopes it came as: 1 for a single file. */
    val styles: Int get() = files.size
}

/** Why a picked file did not join the library. */
enum class FontSkipReason { NOT_A_FONT, WEB_FONT, TYPE1, EMPTY, TOO_LARGE, ALREADY_THERE, UNREADABLE }

data class SkippedFont(
    /** The file as the picker named it. */
    val file: String,
    val reason: FontSkipReason,
    /** For [FontSkipReason.ALREADY_THERE]: the library entry it duplicates. */
    val existing: String? = null,
)

data class AddedFont(val name: String, val id: String)

data class FontImportReport(val added: List<AddedFont>, val skipped: List<SkippedFont>)

/**
 * The imported half of the font library: `filesDir/custom_fonts`.
 *
 * Importing used to be one file at a time, copied as-is under the picker's
 * file name, with a `.ttf` pasted on when it had none. Nothing checked that the
 * file was a font, so a wrong pick became a library entry the app silently
 * could not render; and a second import with the same file name overwrote the
 * first without a word. Now every file is copied to a temporary name while it
 * is hashed, opened by [FontFileInspector], refused if the library already
 * holds the same bytes, named after the family it declares, and finally
 * handed to the platform to load before it is kept.
 */
@Singleton
class FontLibrary @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val dir: File get() = File(context.filesDir, "custom_fonts")

    /** Google Fonts families downloaded here ([GoogleFonts]), each in a folder of its own. */
    private val googleDir: File get() = File(context.filesDir, "google_fonts")

    /** The Google Fonts catalogue, read once a process: it is half a megabyte and changes little. */
    @Volatile
    private var googleCatalog: List<GoogleFont>? = null
    private val lock = Mutex()

    private val _imported = MutableStateFlow<List<ImportedFont>>(emptyList())
    val imported: StateFlow<List<ImportedFont>> = _imported.asStateFlow()

    /** Re-reads the folder. Every font is opened, so this runs off the main thread. */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        lock.withLock { _imported.value = scan() }
    }

    suspend fun import(uris: List<Uri>): FontImportReport = withContext(Dispatchers.IO) {
        lock.withLock {
            dir.mkdirs()
            val added = mutableListOf<AddedFont>()
            val skipped = mutableListOf<SkippedFont>()
            // What the library already holds, by content: a font imported
            // again under another file name is still the same font.
            val known = HashMap<String, String>()
            scan().forEach { font -> sha256(font.file)?.let { known[it] = font.name } }
            val takenStems = dir.listFiles().orEmpty().map { it.nameWithoutExtension.lowercase() }.toMutableSet()

            for (uri in uris) {
                val picked = displayNameOf(uri)
                val temp = File(dir, ".import-${System.nanoTime()}.tmp")
                try {
                    val hash = when (val copied = copyHashing(uri, temp)) {
                        CopyResult.TooLarge -> { skipped += SkippedFont(picked, FontSkipReason.TOO_LARGE); continue }
                        CopyResult.Failed -> { skipped += SkippedFont(picked, FontSkipReason.UNREADABLE); continue }
                        is CopyResult.Ok -> copied.sha256
                    }
                    val font = when (val inspection = FontFileInspector.inspect(temp)) {
                        is FontInspection.Rejected -> { skipped += SkippedFont(picked, inspection.reason.toSkip()); continue }
                        is FontInspection.Font -> inspection
                    }
                    known[hash]?.let { existing ->
                        skipped += SkippedFont(picked, FontSkipReason.ALREADY_THERE, existing)
                        continue
                    }
                    val name = font.displayName(fallback = picked.substringBeforeLast('.').ifBlank { "Font" })
                    val stem = uniqueStem(safeFileStem(name), takenStems)
                    val target = File(dir, "$stem.${extensionFor(font.format)}")
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = false)
                    }
                    if (!platformCanLoad(target)) {
                        target.delete()
                        skipped += SkippedFont(picked, FontSkipReason.NOT_A_FONT)
                        continue
                    }
                    takenStems += stem.lowercase()
                    known[hash] = name
                    added += AddedFont(name, target.absolutePath)
                } finally {
                    temp.delete()
                }
            }
            _imported.value = scan()
            FontImportReport(added, skipped)
        }
    }

    /** Deletes the font: every file of its family, and a Google family's folder with them. */
    suspend fun delete(font: ImportedFont) = withContext(Dispatchers.IO) {
        lock.withLock {
            font.files.forEach { it.delete() }
            googleIdOf(font.file.absolutePath)?.let { GoogleFonts.delete(googleDir, it) }
            _imported.value = scan()
        }
    }

    suspend fun googleCatalog(): List<GoogleFont> = withContext(Dispatchers.IO) {
        googleCatalog ?: GoogleFonts.catalog().also { googleCatalog = it }
    }

    suspend fun googleFonts(): List<DownloadedFont> = withContext(Dispatchers.IO) { GoogleFonts.downloaded(googleDir) }

    /**
     * Downloads [font] into the library, where it is a font like any import:
     * a chip on the Fonts page, chosen by its file's path. Every file is
     * handed to the platform first, as an import is; one it cannot draw takes
     * the family out again.
     */
    suspend fun downloadGoogle(font: GoogleFont): DownloadedFont = withContext(Dispatchers.IO) {
        lock.withLock {
            val got = GoogleFonts.download(font, googleDir)
            if (!got.files.values.all(::platformCanLoad)) {
                GoogleFonts.delete(googleDir, got.id)
                _imported.value = scan()
                throw IOException("${font.family} cannot be drawn here")
            }
            _imported.value = scan()
            got
        }
    }

    suspend fun deleteGoogle(id: String) = withContext(Dispatchers.IO) {
        lock.withLock {
            GoogleFonts.delete(googleDir, id)
            _imported.value = scan()
        }
    }

    /** The Google family a font's file belongs to, by id, or null for any other file. */
    fun googleIdOf(path: String): String? {
        val folder = File(path).parentFile ?: return null
        return folder.name.takeIf { folder.parentFile?.absolutePath == googleDir.absolutePath }
    }

    /** The file a Google family is chosen by: its regular weight, else its lightest. */
    fun fileToUse(font: DownloadedFont): File = font.files[400] ?: font.files.toSortedMap().values.first()

    /**
     * The library: a font's variations as one entry, named after its family,
     * and a file that cannot be read as a font as an entry of its own, so it
     * can be deleted.
     */
    private fun scan(): List<ImportedFont> {
        val files = dir.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in FONT_EXTENSIONS }
        val cuts = files.mapNotNull { FontFamilies.cutOf(it) }
        val readable = cuts.map { it.file }.toSet()
        val families = FontFamilies.group(cuts).map { family ->
            val lead = family.representative.file
            val name = if (family.hasVariations) {
                family.name
            } else {
                (FontFileInspector.inspect(lead) as? FontInspection.Font)
                    ?.displayName(fallback = lead.nameWithoutExtension) ?: family.name
            }
            ImportedFont(lead, name, usable = true, files = family.files)
        }
        val broken = files.filter { it !in readable }.map { ImportedFont(it, it.nameWithoutExtension, usable = false) }
        // Downloaded Google families: one entry each, chosen by the file a
        // download is used by, its other weights found beside it when it loads.
        val google = GoogleFonts.downloaded(googleDir).map { font ->
            ImportedFont(fileToUse(font), font.family, usable = true, files = font.files.toSortedMap().values.toList())
        }
        return (families + broken + google).sortedBy { it.name.lowercase() }
    }

    private sealed interface CopyResult {
        data class Ok(val sha256: String) : CopyResult
        data object TooLarge : CopyResult
        data object Failed : CopyResult
    }

    private fun copyHashing(uri: Uri, target: File): CopyResult = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        val input = context.contentResolver.openInputStream(uri) ?: return CopyResult.Failed
        input.use { stream ->
            target.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = stream.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_BYTES) return CopyResult.TooLarge
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
        }
        CopyResult.Ok(digest.digest().toHex())
    }.getOrDefault(CopyResult.Failed)

    private fun sha256(file: File): String? = runCatching {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        digest.digest().toHex()
    }.getOrNull()

    private fun displayNameOf(uri: Uri): String {
        val queried = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return queried?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "font"
    }

    /**
     * The platform's own verdict, last. The inspector proves the structure is
     * sound; this proves the device's font stack accepts it, which is what a
     * render will need.
     */
    private fun platformCanLoad(file: File): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            android.graphics.fonts.Font.Builder(file).build()
            true
        } else {
            Typeface.Builder(file).build() != null
        }
    }.getOrDefault(false)

    companion object {
        /** The largest font accepted. CJK faces run to ~20 MB; nothing real is near this. */
        const val MAX_BYTES = 64L * 1024 * 1024

        private val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc")

        /** A file name made from a font's name: letters, digits, spaces, dashes. */
        internal fun safeFileStem(name: String): String =
            name.map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else ' ' }
                .joinToString("")
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(60)
                .ifBlank { "Font" }

        /** [stem], or "[stem] 2", "[stem] 3"… — never one already taken (compared case-blind). */
        internal fun uniqueStem(stem: String, taken: Set<String>): String {
            if (stem.lowercase() !in taken) return stem
            var n = 2
            while ("$stem $n".lowercase() in taken) n++
            return "$stem $n"
        }

        internal fun extensionFor(format: FontFormat): String = when (format) {
            FontFormat.TRUETYPE -> "ttf"
            FontFormat.OPENTYPE_CFF -> "otf"
            FontFormat.COLLECTION -> "ttc"
        }

        internal fun FontRejection.toSkip(): FontSkipReason = when (this) {
            FontRejection.EMPTY -> FontSkipReason.EMPTY
            FontRejection.NOT_A_FONT -> FontSkipReason.NOT_A_FONT
            FontRejection.WEB_FONT -> FontSkipReason.WEB_FONT
            FontRejection.TYPE1 -> FontSkipReason.TYPE1
        }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
