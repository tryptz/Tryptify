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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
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

    /**
     * Every family. [refresh] asks the network even when a recent copy is
     * saved. Throws [IOException] only when there is neither a network nor a
     * saved list.
     */
    suspend fun list(refresh: Boolean = false): Listing = withContext(Dispatchers.IO) {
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
        if (!response.status.isSuccess()) throw IOException("HTTP ${response.status.value}")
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
    private suspend fun fetch(url: String, target: File) {
        if (!GoogleFontsCatalog.isFontFileUrl(url)) throw IOException("not a Google font file")
        asIo {
            http.prepareGet(url).execute { response ->
                if (!response.status.isSuccess()) throw IOException("HTTP ${response.status.value}")
                response.bodyAsChannel().toInputStream().use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            total += n
                            if (total > FontLibrary.MAX_BYTES) throw IOException("font file too large")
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
    }
}
