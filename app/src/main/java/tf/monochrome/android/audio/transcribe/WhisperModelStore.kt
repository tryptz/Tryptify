// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * The speech models on this phone, in the app's own files
 * (`noBackupFilesDir/whisper-models/`: left out of backups and device
 * transfer, since they are large and can be fetched again).
 *
 * A download goes over HTTPS only — redirects are followed by hand, and one
 * to anything else is refused — into a partial file, hashed as it arrives,
 * and is kept only if its size and SHA-256 match [WhisperModel]'s. A model
 * picked from the phone is checked for whisper.cpp's magic number and kept
 * as the one custom model.
 */
@Singleton
class WhisperModelStore @Inject constructor(@ApplicationContext context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.noBackupFilesDir, DIR)

    class ModelError(val reason: Reason) : Exception(reason.name)

    enum class Reason { NETWORK, CHECKSUM, SPACE, NOT_A_MODEL }

    fun file(model: WhisperModel) = File(dir, model.file)

    /** Present and complete. The hash was checked when it was saved. */
    fun installed(model: WhisperModel): Boolean = file(model).length() == model.bytes

    val custom: File get() = File(dir, CUSTOM)

    fun hasCustom(): Boolean = custom.length() > MIN_CUSTOM_BYTES

    fun delete(model: WhisperModel) {
        file(model).delete()
    }

    fun deleteCustom() {
        custom.delete()
    }

    /** Downloads [model], reporting 0..1 to [onProgress]; throws [ModelError] (or cancels) and leaves nothing behind. */
    suspend fun download(model: WhisperModel, onProgress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val part = File(dir, model.file + ".part")
        try {
            ensureRoom(model.bytes)
            var url = URI(model.url)
            repeat(MAX_HOPS) { hop ->
                coroutineContext.ensureActive()
                val connection = url.toURL().openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 30_000
                    val status = connection.responseCode
                    if (status in 300..399) {
                        val location = connection.getHeaderField("Location") ?: throw ModelError(Reason.NETWORK)
                        url = https(runCatching { url.resolve(location) }.getOrNull()) ?: throw ModelError(Reason.NETWORK)
                        if (hop == MAX_HOPS - 1) throw ModelError(Reason.NETWORK)
                        return@repeat
                    }
                    if (status != 200) throw ModelError(Reason.NETWORK)
                    val digest = MessageDigest.getInstance("SHA-256")
                    var written = 0L
                    connection.inputStream.use { input ->
                        part.outputStream().buffered(256 * 1024).use { output ->
                            val buffer = ByteArray(256 * 1024)
                            var reported = 0f
                            while (true) {
                                coroutineContext.ensureActive()
                                val count = input.read(buffer)
                                if (count < 0) break
                                written += count
                                if (written > model.bytes) throw ModelError(Reason.CHECKSUM)
                                digest.update(buffer, 0, count)
                                output.write(buffer, 0, count)
                                val progress = written.toFloat() / model.bytes
                                if (progress - reported >= 0.005f) {
                                    reported = progress
                                    onProgress(progress)
                                }
                            }
                        }
                    }
                    val hash = digest.digest().joinToString("") { "%02x".format(it) }
                    if (written != model.bytes || hash != model.sha256) throw ModelError(Reason.CHECKSUM)
                    coroutineContext.ensureActive()
                    check(part.renameTo(file(model)))
                    onProgress(1f)
                    return@withContext
                } finally {
                    connection.disconnect()
                }
            }
            throw ModelError(Reason.NETWORK)
        } catch (e: java.io.IOException) {
            throw ModelError(Reason.NETWORK)
        } finally {
            part.delete()
        }
    }

    /** A model file from the phone, kept as the custom model if it starts as one does. */
    suspend fun import(uri: Uri) = withContext(Dispatchers.IO) {
        dir.mkdirs()
        val part = File(dir, "$CUSTOM.part")
        try {
            val resolver = app.contentResolver
            val header = ByteArray(4)
            val read = requireNotNull(resolver.openInputStream(uri)).use { it.read(header) }
            if (read < 4 || !WhisperRules.looksLikeModel(header)) throw ModelError(Reason.NOT_A_MODEL)
            val size = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
            if (size > 0) ensureRoom(size)
            requireNotNull(resolver.openInputStream(uri)).use { input ->
                part.outputStream().buffered(256 * 1024).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (part.length() <= MIN_CUSTOM_BYTES) throw ModelError(Reason.NOT_A_MODEL)
            custom.delete()
            check(part.renameTo(custom))
        } finally {
            part.delete()
        }
    }

    private fun ensureRoom(bytes: Long) {
        val storage = app.getSystemService(StorageManager::class.java)
        val available = storage.getAllocatableBytes(storage.getUuidForPath(dir))
        // The model and room to spare: the phone is not to be filled by it.
        if (available < bytes + SPARE_BYTES) throw ModelError(Reason.SPACE)
    }

    private fun https(uri: URI?): URI? = uri?.takeIf { it.scheme.equals("https", ignoreCase = true) && it.host != null && it.userInfo == null }

    companion object {
        const val DIR = "whisper-models"
        private const val CUSTOM = "custom-model.bin"
        private const val MAX_HOPS = 6
        private const val SPARE_BYTES = 200L * 1024 * 1024
        /** Smaller than any whisper model: a header and little else. */
        private const val MIN_CUSTOM_BYTES = 1_000_000L
    }
}
