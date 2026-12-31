package androidx.media3.datasource

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import kotlin.io.encoding.Base64
import kotlin.math.min
import tf.tryptify.res.Res

private const val UNSET = C.LENGTH_UNSET.toLong()

/** What the sources on the phone share: a place, a count of what is left, and the listeners. */
abstract class LocalDataSource internal constructor() : BaseDataSource(false) {
    private var opened: Uri? = null
    private var left = 0L
    private var told = false

    /** Opens at the place asked for and says how many bytes there are from it on, or C.LENGTH_UNSET. */
    internal abstract fun openAt(dataSpec: DataSpec): Long
    internal abstract fun readSome(buffer: ByteArray, offset: Int, length: Int): Int
    internal abstract fun closeIt()

    /** What an IOException out of opening or reading becomes. */
    internal open fun failure(e: IOException): IOException =
        if (e is DataSourceException) e
        else DataSourceException(e, if (e is FileNotFoundException) PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND else PlaybackException.ERROR_CODE_IO_UNSPECIFIED)

    override fun getUri(): Uri? = opened

    override fun open(dataSpec: DataSpec): Long {
        opened = dataSpec.uri
        transferInitializing(dataSpec)
        val available = try {
            openAt(dataSpec)
        } catch (e: IOException) {
            throw failure(e)
        }
        if (available < 0 && available != UNSET) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        left = when {
            dataSpec.length == UNSET -> available
            available == UNSET -> dataSpec.length
            else -> min(dataSpec.length, available)
        }
        told = true
        transferStarted(dataSpec)
        return if (dataSpec.length != UNSET) dataSpec.length else left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val n = try {
            readSome(buffer, offset, if (left == UNSET) length else min(left, length.toLong()).toInt())
        } catch (e: IOException) {
            throw failure(e)
        }
        if (n < 0) return C.RESULT_END_OF_INPUT
        if (left != UNSET) left -= n
        bytesTransferred(n)
        return n
    }

    override fun close() {
        opened = null
        try {
            closeIt()
        } catch (e: IOException) {
            throw failure(e)
        } finally {
            if (told) {
                told = false
                transferEnded()
            }
        }
    }
}

class FileDataSource : LocalDataSource() {
    class Factory : DataSource.Factory {
        override fun createDataSource(): FileDataSource = FileDataSource()
    }

    class FileDataSourceException(message: String?, cause: Throwable?, errorCode: Int) : DataSourceException(message, cause, errorCode)

    private var file: RandomAccessFile? = null

    override fun failure(e: IOException): IOException = when (e) {
        is DataSourceException -> e
        is FileNotFoundException -> FileDataSourceException(e.message, e, PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND)
        else -> FileDataSourceException(e.message, e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
    }

    override fun openAt(dataSpec: DataSpec): Long {
        // A path given bare may hold any character; an address has them escaped.
        val path = if (dataSpec.uri.scheme == null) dataSpec.uri.toString().let { if ('%' in it) dataSpec.uri.path ?: it else it }
        else dataSpec.uri.path ?: throw FileNotFoundException("No path in the address")
        val made = RandomAccessFile(path, "r")
        file = made
        made.seek(dataSpec.position)
        return made.length() - dataSpec.position
    }

    override fun readSome(buffer: ByteArray, offset: Int, length: Int): Int = file!!.read(buffer, offset, length)

    override fun closeIt() {
        val had = file
        file = null
        had?.close()
    }
}

/** A stream opened anew at every place; what is before it is skipped. */
abstract class StreamDataSource internal constructor() : LocalDataSource() {
    private var stream: InputStream? = null

    internal abstract fun openStream(uri: Uri): InputStream

    override fun openAt(dataSpec: DataSpec): Long {
        val made = openStream(dataSpec.uri)
        stream = made
        val size = when (made) {
            is FileInputStream -> made.getChannel().size()
            else -> made.available().toLong()  // an asset, held whole
        }
        var toSkip = dataSpec.position
        while (toSkip > 0) {
            val n = made.skip(toSkip)
            if (n <= 0) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            toSkip -= n
        }
        return size - dataSpec.position
    }

    override fun readSome(buffer: ByteArray, offset: Int, length: Int): Int = stream!!.read(buffer, offset, length)

    override fun closeIt() {
        val had = stream
        stream = null
        had?.close()
    }
}

/** A document of the Files app, or anything else ContentResolver opens. */
class ContentDataSource(context: Context) : StreamDataSource() {
    private val resolver = context.contentResolver
    override fun openStream(uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw FileNotFoundException("Could not open: $uri")
}

/** asset:///x and file:///android_asset/x: the app's own files. */
class AssetDataSource(@Suppress("UNUSED_PARAMETER") context: Context) : StreamDataSource() {
    override fun openStream(uri: Uri): InputStream {
        val path = uri.path.orEmpty()
        return Res.openAsset(path.removePrefix("/android_asset/").removePrefix("/"))
    }
}

open class ByteArrayDataSource(private var data: ByteArray) : LocalDataSource() {
    private var at = 0

    override fun openAt(dataSpec: DataSpec): Long {
        if (dataSpec.position > data.size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        at = dataSpec.position.toInt()
        return (data.size - at).toLong()
    }

    override fun readSome(buffer: ByteArray, offset: Int, length: Int): Int {
        if (at >= data.size) return -1
        val n = min(length, data.size - at)
        data.copyInto(buffer, offset, at, at + n)
        at += n
        return n
    }

    override fun closeIt() {}
}

/** data:type;base64,... : the bytes are the address. */
class DataSchemeDataSource : LocalDataSource() {
    private var inner: ByteArrayDataSource? = null

    override fun openAt(dataSpec: DataSpec): Long {
        val made = ByteArrayDataSource(bytesOf(dataSpec.uri))
        inner = made
        return made.openAt(dataSpec)
    }

    override fun readSome(buffer: ByteArray, offset: Int, length: Int): Int = inner!!.readSome(buffer, offset, length)
    override fun closeIt() { inner = null }

    companion object {
        const val SCHEME_DATA: String = "data"

        internal fun bytesOf(uri: Uri): ByteArray {
            val text = uri.toString().substringAfter(':')
            val comma = text.indexOf(',')
            if (comma < 0) throw DataSourceException("Unexpected URI format", PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            val data = text.substring(comma + 1)
            if (!text.substring(0, comma).endsWith(";base64")) return Uri.decode(data).encodeToByteArray()
            return try {
                val plain = if ('%' in data) Uri.decode(data) else data
                // As Android's Base64 takes it: the ends may be bare, and lines broken.
                val url = '-' in plain || '_' in plain
                val coder = if (url) Base64.UrlSafe else Base64.Default
                coder.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL).decode(if (plain.any { it.isWhitespace() }) plain.filterNot { it.isWhitespace() } else plain)
            } catch (e: IllegalArgumentException) {
                throw DataSourceException("Error while parsing Base64 encoded string", e, PlaybackException.ERROR_CODE_IO_UNSPECIFIED)
            }
        }
    }
}

/** Files, documents, assets and data: addresses here; everything else with [baseDataSource], which is http's. */
class DefaultDataSource(context: Context, private val baseDataSource: DataSource) : DataSource {

    class Factory(context: Context, private val baseDataSourceFactory: DataSource.Factory) : DataSource.Factory {
        constructor(context: Context) : this(context, DefaultHttpDataSource.Factory())

        private val context: Context = context.applicationContext
        private var transferListener: TransferListener? = null

        fun setTransferListener(transferListener: TransferListener?): Factory = apply { this.transferListener = transferListener }

        override fun createDataSource(): DefaultDataSource =
            DefaultDataSource(context, baseDataSourceFactory.createDataSource())
                .also { source -> transferListener?.let(source::addTransferListener) }
    }

    private val context: Context = context.applicationContext
    private val listeners = ArrayList<TransferListener>(1)
    private var source: DataSource? = null
    private val made = HashMap<String, DataSource>()

    override fun addTransferListener(transferListener: TransferListener) {
        baseDataSource.addTransferListener(transferListener)
        listeners += transferListener
        for (one in made.values) one.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        check(source == null)
        val uri = dataSpec.uri
        val chosen = when (uri.scheme?.lowercase()) {
            null, "", "file" ->
                if (uri.path?.startsWith("/android_asset/") == true) kept("asset") { AssetDataSource(context) }
                else kept("file") { FileDataSource() }
            "asset" -> kept("asset") { AssetDataSource(context) }
            "content", "android.resource", "rawresource" -> kept("content") { ContentDataSource(context) }
            DataSchemeDataSource.SCHEME_DATA -> kept("data") { DataSchemeDataSource() }
            else -> baseDataSource
        }
        source = chosen
        return chosen.open(dataSpec)
    }

    private inline fun kept(kind: String, make: () -> DataSource): DataSource =
        made.getOrPut(kind) { make().also { one -> listeners.forEach(one::addTransferListener) } }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = source!!.read(buffer, offset, length)
    override fun getUri(): Uri? = source?.getUri()
    override fun getResponseHeaders(): Map<String, List<String>> = source?.getResponseHeaders() ?: emptyMap()

    override fun close() {
        try {
            source?.close()
        } finally {
            source = null
        }
    }
}
