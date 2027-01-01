package tf.tryptify.media.decode

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import java.io.IOException
import java.io.InterruptedIOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.Volatile
import tf.tryptify.android.AppContext
import tf.tryptify.jvm.InterruptedException
import tf.tryptify.jvm.System
import tf.tryptify.jvm.Thread
import tf.tryptify.media.PcmDecodeException
import tf.tryptify.media.PcmFormat
import tf.tryptify.media.PcmRequest
import tf.tryptify.media.PcmSource
import tf.tryptify.media.PcmSourceFactory

object PcmSources : PcmSourceFactory {
    override fun create(): PcmSource = NativePcmSource()
}

/**
 * A song through the C++ reader. A thread of its own (a [Loader]) brings the
 * bytes and keeps ahead of the player; [read] only decodes what is there.
 */
internal class NativePcmSource : PcmSource {
    override var listener: PcmSource.Listener? = null

    @Volatile private var line: Line? = null
    @Volatile private var cancelled = false
    private var shown: PcmFormat? = null
    private var frameBytes = 0

    override val format: PcmFormat get() = checkNotNull(shown) { "not open" }

    override fun open(request: PcmRequest): PcmFormat {
        line?.end()
        line = null
        if (cancelled) throw InterruptedIOException("cancelled")
        var made = start(request, request.mimeType)
        while (true) {
            try {
                made.awaitFormat()
                break
            } catch (e: Elsewhere) {
                // Named like a song with a playlist inside, or a manifest of one whole file.
                made.end()
                made = start(request, e.mimeType, e.address ?: request.uri)
            } catch (e: Exception) {
                line = null
                made.end()
                throw e
            }
        }
        return refresh(made)
    }

    private fun start(request: PcmRequest, mimeType: String?, address: String = request.uri): Line {
        val factory = request.dataSourceFactory ?: DefaultDataSource.Factory(AppContext.current)
        val made = Line(request, address, factory, segmented = mimeType == MimeTypes.APPLICATION_MPD || mimeType == MimeTypes.APPLICATION_M3U8)
        made.loader = when (mimeType) {
            MimeTypes.APPLICATION_MPD -> SegmentLoader(made, DashManifest)
            MimeTypes.APPLICATION_M3U8 -> SegmentLoader(made, HlsPlaylists)
            else -> FileLoader(made)
        }
        line = made
        if (cancelled) throw InterruptedIOException("cancelled")
        made.session.wantEncoded(listener != null)
        made.thread.start()
        return made
    }

    private fun refresh(from: Line): PcmFormat {
        val f = from.session.format()
        val told = from.loader.told()
        val duration = if (told.durationUs > 0) told.durationUs else if (f.durationUs >= 0) f.durationUs else C.TIME_UNSET
        frameBytes = f.frameBytes
        return PcmFormat(
            sampleRate = f.sampleRate,
            channelCount = f.channels,
            encoding = if (f.float) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT,
            durationUs = duration,
            sampleMimeType = f.track.mimeType,
            codecs = f.codecs.takeIf { it.isNotEmpty() && f.track.codec != NativeTrack.PCM },
            sourcePcmEncoding = f.track.pcmEncoding,
            bitrate = if (f.track.bitrate > 0) f.track.bitrate else if (told.bitrate > 0) told.bitrate else Format.NO_VALUE,
            decoderName = f.decoder,
            isLive = told.live || (told.lengthless && duration == C.TIME_UNSET),
            isSeekable = told.seekable ?: f.seekable,
        ).also { shown = it }
    }

    override fun read(into: ByteBuffer): Int {
        val from = checkNotNull(line) { "not open" }
        while (true) {
            if (cancelled) throw InterruptedIOException("cancelled")
            val room = into.remaining() - into.remaining() % maxOf(1, frameBytes)
            if (room == 0) return 0
            from.takeNews()?.let { (station, title) -> listener?.onTags(title, null, station) }
            val result = from.session.read(into, into.position(), room)
            if (result > 0) {
                into.position(into.position() + result * frameBytes)
                from.wakeLoader()
                return result
            }
            when (result) {
                NativeSession.STARVED -> {
                    from.wakeLoader()
                    // What the network gave has been played: now its failure counts.
                    from.failure?.let { throw it }
                    return 0
                }
                NativeSession.END -> return PcmSource.READ_END
                NativeSession.FORMAT_CHANGED -> {
                    refresh(from)
                    return PcmSource.READ_FORMAT_CHANGED
                }
                NativeSession.TAGS -> {
                    val (title, artist, station) = from.session.tags()
                    listener?.onTags(title.ifEmpty { null }, artist.ifEmpty { null }, station.ifEmpty { null })
                }
                NativeSession.ENCODED -> from.session.encoded { bytes, timeUs -> listener?.onEncodedSample(ByteBuffer.wrap(bytes), timeUs) }
                else -> throw from.broken()
            }
        }
    }

    override fun seekTo(positionUs: Long): Long {
        val from = checkNotNull(line) { "not open" }
        if (cancelled) throw InterruptedIOException("cancelled")
        return from.loader.seek(maxOf(0L, positionUs))
    }

    override val bufferedPositionUs: Long
        get() = line?.bufferedUs() ?: 0L

    override fun cancel() {
        cancelled = true
        line?.stop()
    }

    override fun close() {
        cancelled = true
        val had = line
        line = null
        had?.end()
    }
}

/** The song is to be read another way: as a playlist of [mimeType], or (null) as the one file at [address]. */
internal class Elsewhere(val mimeType: String?, val address: String? = null) : IOException("not the song itself")

/** What only the loader knows of a song. */
internal class Told(
    val durationUs: Long = C.TIME_UNSET,
    val live: Boolean = false,
    /** The server did not say how long it is. */
    val lengthless: Boolean = false,
    /** Null: as the file's own index allows. */
    val seekable: Boolean? = null,
    val bitrate: Int = 0,
)

/** One open song's session, its loader's thread, and how the two sides wait for each other. */
internal class Line(val request: PcmRequest, val address: String, val factory: DataSource.Factory, segmented: Boolean) {
    private val scheme = address.substringBefore(':', "").lowercase()

    /** On the phone, so that hopping about in it costs nothing. */
    val local: Boolean = scheme in LOCAL || ':' !in address
    val network: Boolean = scheme == "http" || scheme == "https"
    val session = NativeSession(local, segmented)
    lateinit var loader: Loader

    val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private var gone = false
    private var progress = 0L
    private var wanted = 0L
    private var news: Pair<String?, String?>? = null

    @Volatile var stopped = false
        private set

    /** What keeps the loading from going on, or ended it; told once what was loaded has been played. */
    @Volatile var failure: Exception? = null
        private set

    val thread: Thread = Thread({
        try {
            loader.run()
        } catch (e: InterruptedIOException) {
            if (!stopped) fail(e)
        } catch (e: InterruptedException) {
            if (!stopped) fail(InterruptedIOException("interrupted"))
        } catch (e: Exception) {
            fail(e)
        } catch (e: Throwable) {
            fail(IOException("The song could not be loaded", e))
        }
    }, "PcmLoader")

    private fun fail(e: Exception) {
        failure = e
        came()
    }

    /** It fails again and again. The loader tries on for as long as there is sound left to play. */
    fun trouble(e: Exception) = fail(e)

    /** Something came: whatever was wrong is over. */
    fun well() { failure = null }

    // ---- the loader's side

    /** Something changed for whoever waits for sound. */
    fun came() = locked {
        progress++
        changed.signalAll()
    }

    /** Rests until the player has used some, or wants another place. Half a second at most, in case of a lost word. */
    fun rest() = locked {
        val seen = wanted
        progress++
        changed.signalAll()
        if (seen == wanted && !stopped) changed.await(500, TimeUnit.MILLISECONDS)
    }

    fun pause(ms: Long) = locked {
        val seen = wanted
        if (!stopped && seen == wanted) changed.await(ms, TimeUnit.MILLISECONDS)
    }

    /**
     * Waits [ms] out before another try. [pause] ends whenever the player reads,
     * many times a second, and all the tries went by at once. A seek, or the
     * line's end, still cuts it short.
     */
    fun holdOff(ms: Long) = locked {
        val until = System.nanoTime() + ms * 1_000_000
        while (!stopped) {
            val left = (until - System.nanoTime()) / 1_000_000
            if (left <= 0) break
            try {
                changed.await(left, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                break
            }
        }
    }

    fun tell(station: String?, title: String?) = locked { news = station to title }

    // ---- the player's side

    fun takeNews(): Pair<String?, String?>? {
        if (news == null) return null
        return locked { news.also { news = null } }
    }

    fun wakeLoader() = locked {
        wanted++
        changed.signalAll()
    }

    fun awaitFormat() {
        while (true) {
            val seen = locked { progress }
            when (session.prepare()) {
                NativeSession.END -> return
                NativeSession.FAILED -> throw broken()
            }
            if (stopped) throw InterruptedIOException("cancelled")
            failure?.let { throw it }
            wakeLoader()
            locked {
                try {
                    if (progress == seen && !stopped) changed.await(1, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw InterruptedIOException("interrupted")
                }
            }
        }
    }

    /** What the reader made of the file, as the player knows it. */
    fun broken(): Exception {
        val message = session.error()
        return if (session.unsupported()) PcmDecodeException(message, unsupported = true)
        else ParserException.createForMalformedContainer(message, null)
    }

    fun bufferedUs(): Long = locked {
        if (gone) return@locked 0L
        val us = session.bufferedUs()
        if (us == NativeSession.NOT_KNOWN) 0L else us
    }

    /** Ends every wait. */
    fun stop() {
        stopped = true
        locked { changed.signalAll() }
        thread.interrupt()
    }

    fun end() {
        stop()
        if (thread.state != Thread.State.NEW) {
            // The caller may itself be on an interrupted thread: the loader is seen out all the same.
            var interrupted = false
            while (true) {
                try {
                    thread.join()
                    break
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
            if (interrupted) Thread.currentThread().interrupt()
        }
        locked {
            if (!gone) {
                gone = true
                session.destroy()
            }
        }
    }

    inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }

    fun spec(uri: Uri, position: Long = 0, length: Long = C.LENGTH_UNSET.toLong()): DataSpec =
        DataSpec.Builder().setUri(uri).setPosition(position).setLength(length).setHttpRequestHeaders(request.headers).build()

    companion object {
        private val LOCAL = setOf("", "file", "content", "asset", "data", "android.resource", "rawresource")
    }
}

/** Brings the bytes, on its line's thread. */
internal abstract class Loader(protected val line: Line) {
    protected val session: NativeSession get() = line.session

    /** Until the line is stopped, or nothing more can be done. Throws what ended it. */
    abstract fun run()
    abstract fun told(): Told

    /** On the player's thread. */
    abstract fun seek(positionUs: Long): Long

    companion object {
        /** Media3's own patience: at once, then after 1, 2 seconds ... */
        fun delayMs(errors: Int): Long = minOf((errors - 1) * 1000L, 5000L)
        const val CHUNK = 64 * 1024
    }
}

/** One file or one endless stream, read from one address. */
internal class FileLoader(line: Line) : Loader(line) {
    @Volatile private var length = -1L
    @Volatile private var opened = false

    override fun told(): Told = Told(lengthless = length < 0)

    override fun seek(positionUs: Long): Long {
        val at = session.seek(positionUs)
        // Bytes from elsewhere are wanted: no use in waiting for the ones on their way.
        if (session.jumps()) line.thread.interrupt()
        line.wakeLoader()
        return at
    }

    override fun run() {
        val uri = Uri.parse(line.address)
        val source = line.factory.createDataSource()
        val buffer = ByteArray(CHUNK)
        var position = 0L
        var isOpen = false
        var errors = 0
        try {
            while (!line.stopped) {
                try {
                    if (!opened) {
                        isOpen = true
                        open(source, uri, 0)
                        opened = true
                        line.came()
                    }
                    val plan = session.plan(line.request.targetBufferBytes.toLong(), line.request.maxBufferUs)
                    if (plan == NativeSession.WAIT) {
                        line.rest()
                        continue
                    }
                    if (plan >= 0) {
                        if (isOpen) { isOpen = false; closeQuietly(source) }
                        position = plan
                    }
                    if (!isOpen) {
                        isOpen = true
                        open(source, uri, position)
                    }
                    val n = source.read(buffer, 0, buffer.size)
                    if (n == C.RESULT_END_OF_INPUT) {
                        isOpen = false
                        closeQuietly(source)
                        if (live) throw IOException("the station went away")
                        if (length in (position + 1)..Long.MAX_VALUE && errors < RETRIES) throw IOException("the stream ended early")
                        session.endOfInput()
                    } else if (n > 0) {
                        if (position == 0L) lookForPlaylist(buffer, n)
                        session.feed(buffer, n)
                        position += n
                        errors = 0
                        line.well()
                    }
                    line.came()
                } catch (e: InterruptedException) {
                    if (line.stopped) return
                    // Only told that another place is wanted.
                    Thread.interrupted()
                } catch (e: Elsewhere) {
                    throw e
                } catch (e: IOException) {
                    if (line.stopped) return
                    if (isOpen) { isOpen = false; closeQuietly(source) }
                    if (Thread.interrupted()) continue
                    if (e is ParserException || !opened) throw e
                    errors++
                    // As Media3: no end while there is sound left. A minute without a signal is not heard at all.
                    if (errors > (if (live) LIVE_RETRIES else RETRIES)) line.trouble(e)
                    line.holdOff(delayMs(errors))
                    if (line.stopped) return
                    if (length < 0) {
                        // There is no going back in it. A station goes on from its now; a song would start over.
                        if (!live) throw e
                        session.rejoin()
                        position = 0
                    }
                }
            }
        } finally {
            if (isOpen) closeQuietly(source)
        }
    }

    /** A radio station, by its own word: the one kind of stream worth joining again after a drop. */
    private var live = false

    private fun open(source: DataSource, uri: Uri, position: Long) {
        val headers = if (line.network) line.request.headers + ("Icy-MetaData" to "1") else line.request.headers
        val spec = DataSpec.Builder().setUri(uri).setPosition(position).setHttpRequestHeaders(headers).build()
        val left = source.open(spec)
        val answer = source.getResponseHeaders()
        fun header(name: String) = answer.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
        val interval = header("icy-metaint")?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 0
        if (position == 0L) {
            length = if (left == C.LENGTH_UNSET.toLong()) -1 else left
            live = length < 0 && (interval > 0 || answer.keys.any { it.startsWith("icy-", ignoreCase = true) })
            header("icy-name")?.trim()?.takeIf { it.isNotEmpty() }?.let { line.tell(it, null) }
        }
        session.source(length, length >= 0, interval)
    }

    private fun lookForPlaylist(buffer: ByteArray, size: Int) {
        if (size < 7) return
        val head = buffer.decodeToString(0, minOf(size, 1024)).trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        if (head.startsWith("#EXTM3U") && "#EXT-X-" in head) throw Elsewhere(MimeTypes.APPLICATION_M3U8)
        if ((head.startsWith("<?xml") || head.startsWith("<MPD")) && "<MPD" in head) throw Elsewhere(MimeTypes.APPLICATION_MPD)
    }

    companion object {
        private const val RETRIES = 3
        private const val LIVE_RETRIES = 6

        fun closeQuietly(source: DataSource) {
            try {
                source.close()
            } catch (_: IOException) {
            }
        }
    }
}
