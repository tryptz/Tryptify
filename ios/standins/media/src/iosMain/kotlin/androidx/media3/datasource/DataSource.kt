package androidx.media3.datasource

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader

/** Where bytes come from: opened at a place, then read to the end or closed. Blocks. */
interface DataSource : DataReader {
    fun interface Factory {
        fun createDataSource(): DataSource
    }

    fun addTransferListener(transferListener: TransferListener)

    /** The bytes that read will give, or C.LENGTH_UNSET when nobody says. */
    fun open(dataSpec: DataSpec): Long

    /** What was opened, after redirects; null while closed. */
    fun getUri(): Uri?
    val uri: Uri? get() = getUri()

    fun getResponseHeaders(): Map<String, List<String>> = emptyMap()
    val responseHeaders: Map<String, List<String>> get() = getResponseHeaders()

    /** Always called after open, also when that threw. */
    fun close()
}

interface TransferListener {
    fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean)
    fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean)
    fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int)
    fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean)
}

/** A source that keeps its listeners and tells them. */
abstract class BaseDataSource protected constructor(private val isNetwork: Boolean) : DataSource {
    private val listeners = ArrayList<TransferListener>(1)
    private var dataSpec: DataSpec? = null

    final override fun addTransferListener(transferListener: TransferListener) {
        if (transferListener !in listeners) listeners += transferListener
    }

    protected fun transferInitializing(dataSpec: DataSpec) {
        for (listener in listeners) listener.onTransferInitializing(this, dataSpec, isNetwork)
    }

    protected fun transferStarted(dataSpec: DataSpec) {
        this.dataSpec = dataSpec
        for (listener in listeners) listener.onTransferStart(this, dataSpec, isNetwork)
    }

    protected fun bytesTransferred(bytesTransferred: Int) {
        val spec = dataSpec ?: return
        for (listener in listeners) listener.onBytesTransferred(this, spec, isNetwork, bytesTransferred)
    }

    protected fun transferEnded() {
        val spec = dataSpec ?: return
        for (listener in listeners) listener.onTransferEnd(this, spec, isNetwork)
        dataSpec = null
    }
}

/** [reason]: one of PlaybackException.ERROR_CODE_IO_*. */
open class DataSourceException(message: String?, cause: Throwable?, val reason: Int) : java.io.IOException(message, cause) {
    constructor(reason: Int) : this(null, null, reason)
    constructor(cause: Throwable?, reason: Int) : this(cause?.toString(), cause, reason)
    constructor(message: String?, reason: Int) : this(message, null, reason)

    companion object {
        /** Whether [e], or what caused it, says that a place past the end was asked for. */
        fun isCausedByPositionOutOfRange(e: java.io.IOException): Boolean {
            var cause: Throwable? = e
            while (cause != null) {
                if (cause is DataSourceException && cause.reason == POSITION_OUT_OF_RANGE) return true
                cause = cause.cause
            }
            return false
        }

        internal const val POSITION_OUT_OF_RANGE = 2008
    }
}

/** Which bytes are wanted, and how they are asked for. */
class DataSpec private constructor(
    val uri: Uri,
    val uriPositionOffset: Long,
    val httpMethod: Int,
    httpBody: ByteArray?,
    httpRequestHeaders: Map<String, String>,
    val position: Long,
    val length: Long,
    val key: String?,
    val flags: Int,
    val customData: Any?,
) {
    constructor(uri: Uri) : this(uri, 0L, C.LENGTH_UNSET.toLong())
    constructor(uri: Uri, position: Long, length: Long) : this(uri, position, length, null)
    constructor(uri: Uri, position: Long, length: Long, key: String?) :
        this(uri, 0L, HTTP_METHOD_GET, null, emptyMap(), position, length, key, 0, null)

    val httpBody: ByteArray? = httpBody?.takeIf { it.isNotEmpty() }
    val httpRequestHeaders: Map<String, String> = httpRequestHeaders.toMap()
    val absoluteStreamPosition: Long get() = uriPositionOffset + position

    init {
        require(uriPositionOffset + position >= 0)
        require(position >= 0)
        require(length > 0 || length == C.LENGTH_UNSET.toLong())
    }

    fun isFlagSet(flag: Int): Boolean = flags and flag == flag

    fun getHttpMethodString(): String = getStringForHttpMethod(httpMethod)

    fun buildUpon(): Builder = Builder(this)

    fun subrange(offset: Long): DataSpec =
        subrange(offset, if (length == C.LENGTH_UNSET.toLong()) C.LENGTH_UNSET.toLong() else length - offset)

    fun subrange(offset: Long, length: Long): DataSpec =
        if (offset == 0L && this.length == length) this
        else DataSpec(uri, uriPositionOffset, httpMethod, httpBody, httpRequestHeaders, position + offset, length, key, flags, customData)

    fun withUri(uri: Uri): DataSpec = buildUpon().setUri(uri).build()
    fun withRequestHeaders(httpRequestHeaders: Map<String, String>): DataSpec = buildUpon().setHttpRequestHeaders(httpRequestHeaders).build()

    /** These headers win over the ones already there. */
    fun withAdditionalHeaders(additionalHttpRequestHeaders: Map<String, String>): DataSpec =
        withRequestHeaders(httpRequestHeaders + additionalHttpRequestHeaders)

    // The address may hold a sign-in, but Media3 shows it too: whoever logs this redacts it.
    override fun toString(): String = "DataSpec[${getHttpMethodString()} $uri, $absoluteStreamPosition, $length, $key, $flags]"

    class Builder() {
        private var uri: Uri? = null
        private var uriPositionOffset = 0L
        private var httpMethod = HTTP_METHOD_GET
        private var httpBody: ByteArray? = null
        private var httpRequestHeaders: Map<String, String> = emptyMap()
        private var position = 0L
        private var length = C.LENGTH_UNSET.toLong()
        private var key: String? = null
        private var flags = 0
        private var customData: Any? = null

        internal constructor(spec: DataSpec) : this() {
            uri = spec.uri
            uriPositionOffset = spec.uriPositionOffset
            httpMethod = spec.httpMethod
            httpBody = spec.httpBody
            httpRequestHeaders = spec.httpRequestHeaders
            position = spec.position
            length = spec.length
            key = spec.key
            flags = spec.flags
            customData = spec.customData
        }

        fun setUri(uriString: String): Builder = apply { uri = Uri.parse(uriString) }
        fun setUri(uri: Uri): Builder = apply { this.uri = uri }
        fun setUriPositionOffset(uriPositionOffset: Long): Builder = apply { this.uriPositionOffset = uriPositionOffset }
        fun setHttpMethod(httpMethod: Int): Builder = apply { this.httpMethod = httpMethod }
        fun setHttpBody(httpBody: ByteArray?): Builder = apply { this.httpBody = httpBody }
        fun setHttpRequestHeaders(httpRequestHeaders: Map<String, String>): Builder = apply { this.httpRequestHeaders = httpRequestHeaders }
        fun setPosition(position: Long): Builder = apply { this.position = position }
        fun setLength(length: Long): Builder = apply { this.length = length }
        fun setKey(key: String?): Builder = apply { this.key = key }
        fun setFlags(flags: Int): Builder = apply { this.flags = flags }
        fun setCustomData(customData: Any?): Builder = apply { this.customData = customData }

        fun build(): DataSpec = DataSpec(
            checkNotNull(uri) { "The uri must be set." },
            uriPositionOffset, httpMethod, httpBody, httpRequestHeaders, position, length, key, flags, customData,
        )
    }

    companion object {
        const val HTTP_METHOD_GET: Int = 1
        const val HTTP_METHOD_POST: Int = 2
        const val HTTP_METHOD_HEAD: Int = 3
        const val FLAG_ALLOW_GZIP: Int = 1
        const val FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN: Int = 1 shl 1
        const val FLAG_ALLOW_CACHE_FRAGMENTATION: Int = 1 shl 2
        const val FLAG_MIGHT_NOT_USE_FULL_NETWORK_SPEED: Int = 1 shl 3

        fun getStringForHttpMethod(httpMethod: Int): String = when (httpMethod) {
            HTTP_METHOD_GET -> "GET"
            HTTP_METHOD_POST -> "POST"
            HTTP_METHOD_HEAD -> "HEAD"
            else -> throw IllegalStateException()
        }
    }
}

/** Changes a request, or refuses it, right before it is made. */
class ResolvingDataSource(private val upstreamDataSource: DataSource, private val resolver: Resolver) : DataSource {
    fun interface Resolver {
        fun resolveDataSpec(dataSpec: DataSpec): DataSpec
        fun resolveReportedUri(uri: Uri): Uri = uri
    }

    class Factory(private val upstreamFactory: DataSource.Factory, private val resolver: Resolver) : DataSource.Factory {
        override fun createDataSource(): ResolvingDataSource = ResolvingDataSource(upstreamFactory.createDataSource(), resolver)
    }

    private var upstreamOpened = false

    override fun addTransferListener(transferListener: TransferListener) = upstreamDataSource.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val resolved = resolver.resolveDataSpec(dataSpec)
        upstreamOpened = true
        return upstreamDataSource.open(resolved)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = upstreamDataSource.read(buffer, offset, length)
    override fun getUri(): Uri? = upstreamDataSource.getUri()?.let { resolver.resolveReportedUri(it) }
    override fun getResponseHeaders(): Map<String, List<String>> = upstreamDataSource.getResponseHeaders()

    override fun close() {
        if (upstreamOpened) {
            upstreamOpened = false
            upstreamDataSource.close()
        }
    }
}
