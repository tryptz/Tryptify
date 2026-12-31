package androidx.media3.datasource

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.min
import tf.tryptify.jvm.Thread
import tf.tryptify.media.decode.HttpFailure
import tf.tryptify.media.decode.HttpStream
import tf.tryptify.media.output.held

/** A source over http(s). */
interface HttpDataSource : DataSource {
    interface Factory : DataSource.Factory {
        override fun createDataSource(): HttpDataSource
        fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): Factory
    }

    /** Request headers shared by the sources of one factory. */
    class RequestProperties {
        private val lock = ReentrantLock()
        private val properties = HashMap<String, String>()

        fun set(name: String, value: String) = locked { properties[name] = value }
        fun set(properties: Map<String, String>) = locked { this.properties.putAll(properties) }
        fun clearAndSet(properties: Map<String, String>) = locked {
            this.properties.clear()
            this.properties.putAll(properties)
        }
        fun remove(name: String) { locked { properties.remove(name) } }
        fun clear() = locked { properties.clear() }
        val snapshot: Map<String, String> get() = locked { properties.toMap() }

        private inline fun <T> locked(block: () -> T): T = lock.held(block)
    }

    /** What could not be asked for, or read. */
    open class HttpDataSourceException(
        message: String?,
        cause: Throwable?,
        val dataSpec: DataSpec,
        errorCode: Int,
        val type: Int,
    ) : DataSourceException(message, cause, errorCode) {
        companion object {
            const val TYPE_OPEN: Int = 1
            const val TYPE_READ: Int = 2
            const val TYPE_CLOSE: Int = 3

            fun createForIOException(cause: IOException, dataSpec: DataSpec, type: Int): HttpDataSourceException {
                val code = when {
                    cause is SocketTimeoutException -> PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                    cause is InterruptedIOException -> PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK
                    cause is HttpFailure && cause.cleartext -> PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED
                    cause is HttpFailure && !cause.connection -> PlaybackException.ERROR_CODE_IO_UNSPECIFIED
                    else -> PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                }
                return if (code == PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED) CleartextNotPermittedException(cause, dataSpec)
                else HttpDataSourceException(cause.message, cause, dataSpec, code, type)
            }
        }
    }

    class CleartextNotPermittedException(cause: IOException, dataSpec: DataSpec) : HttpDataSourceException(
        "Cleartext HTTP traffic not permitted.", cause, dataSpec, PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED, TYPE_OPEN,
    )

    /** The server answered with something else than the bytes. */
    class InvalidResponseCodeException(
        val responseCode: Int,
        val responseMessage: String?,
        cause: IOException?,
        val headerFields: Map<String, List<String>>,
        dataSpec: DataSpec,
        val responseBody: ByteArray,
    ) : HttpDataSourceException("Response code: $responseCode", cause, dataSpec, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, TYPE_OPEN)

    fun setRequestProperty(name: String, value: String)
    fun clearRequestProperty(name: String)
    fun clearAllRequestProperties()
    fun getResponseCode(): Int
}

/** http(s) through NSURLSession ([HttpStream]), with ranges, redirects and headers as Media3's own does them. */
open class DefaultHttpDataSource private constructor(
    private val userAgent: String?,
    private val connectTimeoutMs: Int,
    private val readTimeoutMs: Int,
    private val allowCrossProtocolRedirects: Boolean,
    private val defaultRequestProperties: HttpDataSource.RequestProperties?,
) : BaseDataSource(true), HttpDataSource {

    class Factory : HttpDataSource.Factory {
        private val defaultRequestProperties = HttpDataSource.RequestProperties()
        private var transferListener: TransferListener? = null
        private var userAgent: String? = null
        private var connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MILLIS
        private var readTimeoutMs = DEFAULT_READ_TIMEOUT_MILLIS
        private var allowCrossProtocolRedirects = false

        override fun setDefaultRequestProperties(defaultRequestProperties: Map<String, String>): Factory =
            apply { this.defaultRequestProperties.clearAndSet(defaultRequestProperties) }
        fun setUserAgent(userAgent: String?): Factory = apply { this.userAgent = userAgent }
        fun setConnectTimeoutMs(connectTimeoutMs: Int): Factory = apply { this.connectTimeoutMs = connectTimeoutMs }
        fun setReadTimeoutMs(readTimeoutMs: Int): Factory = apply { this.readTimeoutMs = readTimeoutMs }
        fun setAllowCrossProtocolRedirects(allow: Boolean): Factory = apply { allowCrossProtocolRedirects = allow }
        fun setTransferListener(transferListener: TransferListener?): Factory = apply { this.transferListener = transferListener }

        override fun createDataSource(): DefaultHttpDataSource =
            DefaultHttpDataSource(userAgent, connectTimeoutMs, readTimeoutMs, allowCrossProtocolRedirects, defaultRequestProperties)
                .also { source -> transferListener?.let(source::addTransferListener) }
    }

    private val requestProperties = HttpDataSource.RequestProperties()
    private var spec: DataSpec? = null
    private var stream: HttpStream? = null
    private var opened = false
    private var bytesToRead = 0L
    private var bytesRead = 0L

    override fun getUri(): Uri? = stream?.let { Uri.parse(it.address) } ?: spec?.uri
    override fun getResponseCode(): Int = stream?.status ?: -1
    override fun getResponseHeaders(): Map<String, List<String>> = stream?.headers ?: emptyMap()
    override fun setRequestProperty(name: String, value: String) = requestProperties.set(name, value)
    override fun clearRequestProperty(name: String) = requestProperties.remove(name)
    override fun clearAllRequestProperties() = requestProperties.clear()

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        bytesRead = 0
        bytesToRead = 0
        transferInitializing(dataSpec)
        val made = try {
            HttpStream.open(
                address = dataSpec.uri.toString(),
                method = dataSpec.getHttpMethodString(),
                body = dataSpec.httpBody,
                headers = headersFor(dataSpec),
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs,
                crossProtocolRedirects = allowCrossProtocolRedirects,
            )
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, dataSpec, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        }
        stream = made

        val status = made.status
        if (status < 200 || status > 299) {
            val wanted = dataSpec.position
            if (status == 416 && sizeIn(made.header("Content-Range")) == wanted) {
                // A place right at the end: nothing to read, and no error.
                opened = true
                transferStarted(dataSpec)
                return if (dataSpec.length != UNSET) dataSpec.length else 0
            }
            val body = try { made.readAtMost(MAX_ERROR_BODY) } catch (_: IOException) { ByteArray(0) }
            val message = made.message
            val fields = made.headers
            closeStream()
            val cause = if (status == 416) DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE) else null
            throw HttpDataSource.InvalidResponseCodeException(status, message, cause, fields, dataSpec, body)
        }

        // A server without ranges sends it all: what is before the place is read past.
        val skip = if (status == 200 && dataSpec.position != 0L) dataSpec.position else 0L
        val encoded = made.header("Content-Encoding").equals("gzip", ignoreCase = true)
        bytesToRead = when {
            encoded || dataSpec.length != UNSET -> dataSpec.length
            else -> lengthOf(made).let { if (it != UNSET) it - skip else UNSET }
        }
        opened = true
        transferStarted(dataSpec)
        try {
            skipFully(skip, dataSpec)
        } catch (e: IOException) {
            closeStream()
            if (e is HttpDataSource.HttpDataSourceException) throw e
            throw HttpDataSource.HttpDataSourceException(e.message, e, dataSpec, PlaybackException.ERROR_CODE_IO_UNSPECIFIED, HttpDataSource.HttpDataSourceException.TYPE_OPEN)
        }
        return bytesToRead
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        var wanted = length
        if (bytesToRead != UNSET) {
            val left = bytesToRead - bytesRead
            if (left <= 0L) return C.RESULT_END_OF_INPUT
            wanted = min(length.toLong(), left).toInt()
        }
        val from = stream ?: return C.RESULT_END_OF_INPUT
        val count = try {
            from.read(buffer, offset, wanted)
        } catch (e: IOException) {
            throw HttpDataSource.HttpDataSourceException.createForIOException(e, spec!!, HttpDataSource.HttpDataSourceException.TYPE_READ)
        }
        if (count < 0) return C.RESULT_END_OF_INPUT
        bytesRead += count
        bytesTransferred(count)
        return count
    }

    override fun close() {
        closeStream()
        if (opened) {
            opened = false
            transferEnded()
        }
        spec = null
    }

    private fun closeStream() {
        stream?.close()
        stream = null
    }

    private fun headersFor(dataSpec: DataSpec): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        defaultRequestProperties?.let { headers.putAll(it.snapshot) }
        headers.putAll(requestProperties.snapshot)
        headers.putAll(dataSpec.httpRequestHeaders)
        if (dataSpec.position != 0L || dataSpec.length != UNSET) {
            headers["Range"] = "bytes=${dataSpec.position}-" + if (dataSpec.length != UNSET) "${dataSpec.position + dataSpec.length - 1}" else ""
        }
        userAgent?.let { headers["User-Agent"] = it }
        headers["Accept-Encoding"] = if (dataSpec.isFlagSet(DataSpec.FLAG_ALLOW_GZIP)) "gzip" else "identity"
        return headers
    }

    private fun skipFully(count: Long, dataSpec: DataSpec) {
        var left = count
        if (left == 0L) return
        val scratch = ByteArray(4096)
        while (left > 0) {
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            val n = stream!!.read(scratch, 0, min(left, scratch.size.toLong()).toInt())
            if (n < 0) {
                throw HttpDataSource.HttpDataSourceException(
                    null, null, dataSpec, PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE, HttpDataSource.HttpDataSourceException.TYPE_OPEN,
                )
            }
            left -= n
            bytesTransferred(n)
        }
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MILLIS: Int = 8 * 1000
        const val DEFAULT_READ_TIMEOUT_MILLIS: Int = 8 * 1000
        private const val MAX_ERROR_BODY = 64 * 1024
        private const val UNSET = C.LENGTH_UNSET.toLong()

        /** "bytes 0-9/100" and "bytes *&#47;100": the 100; else -1. */
        internal fun sizeIn(contentRange: String?): Long =
            contentRange?.substringAfterLast('/', "")?.trim()?.toLongOrNull() ?: UNSET

        /** Content-Length and Content-Range; where they disagree, the longer, as a proxy may have cut one. */
        internal fun lengthFrom(contentLength: String?, contentRange: String?): Long {
            var length = contentLength?.trim()?.toLongOrNull() ?: UNSET
            val range = contentRange?.let { Regex("bytes (\\d+)-(\\d+)/(?:\\d+|\\*)").find(it) } ?: return length
            val inRange = range.groupValues[2].toLong() - range.groupValues[1].toLong() + 1
            if (length < 0) length = inRange
            else if (length != inRange) length = maxOf(length, inRange)
            return length
        }

        private fun lengthOf(stream: HttpStream): Long =
            lengthFrom(stream.header("Content-Length"), stream.header("Content-Range")).let { if (it < 0) UNSET else it }
    }
}
