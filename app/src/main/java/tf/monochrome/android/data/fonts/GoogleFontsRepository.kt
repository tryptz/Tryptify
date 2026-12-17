package tf.monochrome.android.data.fonts

import android.content.Context
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Google Fonts, through google-webfonts-helper ([GoogleFontsCatalog]): the
 * list of every family, and a family brought into the font library.
 *
 * The list is kept in `cacheDir/google_fonts` and read from there for a week;
 * when the network cannot be reached the saved list is shown however old it
 * is, as the headphone list falls back to its saved one. A family is
 * downloaded whole (every weight and slope) to a folder of its own, given to
 * [FontLibrary.import] like files from the picker, so it is inspected, checked
 * for duplicates and named exactly as an import is, and the folder is deleted
 * after.
 *
 * Each row of the browser is drawn in its own font from a preview: the
 * family cut down to the letters of its name by Google's stylesheet service
 * ([GoogleFontsCatalog.previewCssUrl]), a few kilobytes, kept in
 * `cacheDir/google_fonts/previews` so a row scrolled back, or the browser
 * opened again, draws without the network. At most [PREVIEW_LANES] are
 * fetched at once, and a row scrolled away stops its own. A preview Google
 * refuses for good is not asked for again; one that only could not be reached
 * is, the next time its row is shown.
 */
@Singleton
class GoogleFontsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val http: HttpClient,
    private val library: FontLibrary,
) {
    /** The list, and whether it is a saved copy shown because the network failed. */
    data class Listing(val fonts: List<GoogleFont>, val offline: Boolean)

    private val dir: File get() = File(context.cacheDir, "google_fonts")
    private val savedList: File get() = File(dir, "list.json")
    private val lock = Mutex()
    private var memory: List<GoogleFont>? = null
    private val previewDir: File get() = File(dir, "previews")
    private val previewLanes = Semaphore(PREVIEW_LANES)

    /**
     * Families with no preview to be had: Google refused the request for good
     * ([GoogleFontsCatalog.isLastingRefusal]), its stylesheet named no file, or
     * Android could not draw the file. Not asked for again until the list is
     * refreshed or the app restarts.
     *
     * A request that only failed (no network, a timeout, a busy server) is
     * not one of them. Every failure used to be: the browser opened offline
     * marked each row it showed, and those stayed in the theme's font after
     * the network came back, until the app was restarted.
     */
    private val previewFailed: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** The server answered, and not with what was asked for. */
    private class HttpStatusException(val status: Int) : IOException("HTTP $status")

    /**
     * [font]'s preview file, fetched once and kept; null when it cannot be had
     * (no network, a family Google does not serve that way). Cancelled with
     * the row that asked.
     */
    suspend fun preview(font: GoogleFont): File? = withContext(Dispatchers.IO) {
        if (!GoogleFontsCatalog.isSafeName(font.id)) return@withContext null
        val file = File(previewDir, "${font.id}.ttf")
        if (file.isFile && file.length() > 0) return@withContext file
        if (font.id in previewFailed) return@withContext null
        previewLanes.withPermit {
            if (file.isFile && file.length() > 0) return@withPermit file
            try {
                val url = GoogleFontsCatalog.parsePreviewCss(getText(GoogleFontsCatalog.previewCssUrl(font)))
                if (url == null) {
                    previewFailed += font.id
                    return@withPermit null
                }
                previewDir.mkdirs()
                val part = File(previewDir, "${font.id}.ttf.part")
                try {
                    fetch(url, part, PREVIEW_MAX_BYTES)
                    if (!part.renameTo(file)) {
                        part.copyTo(file, overwrite = true)
                    }
                } finally {
                    part.delete()
                }
                file
            } catch (e: IOException) {
                if (e is HttpStatusException && GoogleFontsCatalog.isLastingRefusal(e.status)) previewFailed += font.id
                null
            }
        }
    }

    /** A preview file Android would not draw: deleted, and the family not asked for again ([previewFailed]). */
    fun forgetPreview(font: GoogleFont) {
        previewFailed += font.id
        File(previewDir, "${font.id}.ttf").delete()
    }

    /**
     * Every family. [refresh] asks the network even when a recent copy is
     * saved. Throws [IOException] only when there is neither a network nor a
     * saved list.
     */
    suspend fun list(refresh: Boolean = false): Listing = withContext(Dispatchers.IO) {
        // A refresh is the listener asking again, for the previews too.
        if (refresh) previewFailed.clear()
        lock.withLock {
            val saved = savedList
            val fresh = saved.isFile && System.currentTimeMillis() - saved.lastModified() < LIST_TTL_MS
            if (!refresh) {
                memory?.takeIf { fresh }?.let { return@withLock Listing(it, offline = false) }
                if (fresh) readSaved()?.let { return@withLock Listing(it, offline = false) }
            }
            try {
                val text = getText(GoogleFontsCatalog.API)
                val fonts = GoogleFontsCatalog.parseList(text)
                if (fonts.isEmpty()) throw IOException("the font list was empty")
                dir.mkdirs()
                val part = File(dir, "list.json.part")
                part.writeText(text)
                if (!part.renameTo(saved)) {
                    part.copyTo(saved, overwrite = true)
                    part.delete()
                }
                memory = fonts
                Listing(fonts, offline = false)
            } catch (e: IOException) {
                Log.w(TAG, "font list: ${e.message}")
                val old = memory ?: readSaved() ?: throw e
                Listing(old, offline = true)
            }
        }
    }

    /**
     * Downloads [font] and adds it to the library. [onProgress] hears each
     * file as it lands (done, total). Throws [IOException] when the family's
     * files cannot be listed or a file cannot be fetched; nothing is added
     * then.
     */
    suspend fun download(font: GoogleFont, onProgress: (Int, Int) -> Unit = { _, _ -> }): FontImportReport =
        withContext(Dispatchers.IO) {
            val files = GoogleFontsCatalog.parseFiles(getText(GoogleFontsCatalog.detailsUrl(font)))
            if (files.isEmpty()) throw IOException("no TrueType files for ${font.id}")
            val folder = File(dir, "download-${System.nanoTime()}")
            try {
                folder.mkdirs()
                onProgress(0, files.size)
                val local = files.mapIndexed { i, file ->
                    val target = File(folder, GoogleFontsCatalog.fileName(font, file))
                    fetch(file.url, target)
                    onProgress(i + 1, files.size)
                    target
                }
                library.import(local.map(Uri::fromFile))
            } finally {
                folder.deleteRecursively()
            }
        }

    private fun readSaved(): List<GoogleFont>? = runCatching {
        GoogleFontsCatalog.parseList(savedList.readText()).takeIf { it.isNotEmpty() }
    }.getOrNull()?.also { memory = it }

    private suspend fun getText(url: String): String = asIo {
        val response = http.get(url)
        if (!response.status.isSuccess()) throw HttpStatusException(response.status.value)
        response.bodyAsText()
    }

    /**
     * [block], with Ktor's own timeouts and refusals (not IOExceptions) as
     * IOExceptions: to the browser they are all "could not reach Google
     * Fonts". Cancellation goes through as it is.
     */
    private suspend fun <T> asIo(block: suspend () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        throw IOException(e.message ?: e.javaClass.simpleName, e)
    }

    /** Streams [url] to [target], refusing anything larger than the library takes. */
    private suspend fun fetch(url: String, target: File, maxBytes: Long = FontLibrary.MAX_BYTES) {
        if (!GoogleFontsCatalog.isFontFileUrl(url)) throw IOException("not a Google font file")
        asIo {
            http.prepareGet(url).execute { response ->
                if (!response.status.isSuccess()) throw HttpStatusException(response.status.value)
                response.bodyAsChannel().toInputStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > maxBytes) throw IOException("font file too large")
                            output.write(buffer, 0, n)
                        }
                    }
                }
            }
        }
    }

    private companion object {
        const val TAG = "GoogleFonts"
        val LIST_TTL_MS = TimeUnit.DAYS.toMillis(7)

        /** Previews fetched at once: a screenful starts together without flooding the network. */
        const val PREVIEW_LANES = 6

        /** A name's letters are a few kilobytes; anything near this is not a preview. */
        const val PREVIEW_MAX_BYTES = 2L * 1024 * 1024
    }
}
