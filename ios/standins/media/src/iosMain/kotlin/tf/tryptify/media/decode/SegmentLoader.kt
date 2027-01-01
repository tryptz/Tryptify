package tf.tryptify.media.decode

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.ParserException
import androidx.media3.datasource.DataSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.concurrent.Volatile
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.CoreCrypto.CCCrypt
import platform.CoreCrypto.kCCAlgorithmAES
import platform.CoreCrypto.kCCDecrypt
import platform.CoreCrypto.kCCOptionPKCS7Padding
import platform.CoreCrypto.kCCSuccess
import tf.tryptify.jvm.InterruptedException
import tf.tryptify.jvm.System
import tf.tryptify.jvm.Thread

/**
 * A song or a broadcast in segments (DASH, HLS): one after another into the
 * session, which reads them as one stream. A seek starts the session's bytes
 * anew at the segment the place is in.
 */
internal class SegmentLoader(line: Line, private val kind: ManifestKind) : Loader(line) {
    @Volatile private var plan: SegmentPlan? = null

    // Under the line's lock. A seek raises [turn], and bytes of an older turn are not fed.
    private var turn = 0
    private var next = 0L  // a segment's number

    private val keys = HashMap<String, ByteArray>()
    private val inits = HashMap<Piece, ByteArray>()

    override fun told(): Told {
        val plan = plan ?: return Told()
        return Told(plan.durationUs, plan.live, seekable = !plan.live, bitrate = plan.bitrate)
    }

    override fun seek(positionUs: Long): Long {
        val plan = plan ?: return positionUs
        if (plan.live) return positionUs
        val target = if (plan.durationUs > 0) minOf(positionUs, plan.durationUs) else positionUs
        line.locked {
            turn++
            // A little before the place: the decoder is not right from its first packet.
            val from = maxOf(0L, target - PREROLL_US)
            val segment = plan.segments.lastOrNull { it.startUs <= from } ?: plan.segments.first()
            next = segment.number
            begin(segment, target)
        }
        line.thread.interrupt()
        line.wakeLoader()
        return target
    }

    private fun begin(segment: Segment, targetUs: Long) =
        session.segments(targetUs, segment.offsetUs ?: segment.startUs, segment.offsetUs != null)

    override fun run() {
        var known = load(line.address)
        plan = known
        line.locked {
            if (turn == 0) {
                // A broadcast is joined some segments before its end, so it does not run dry at once.
                val first = if (known.live) known.segments[maxOf(0, known.segments.size - LIVE_BEHIND)] else known.segments.first()
                next = first.number
                begin(first, 0)
            }
        }
        line.came()
        var turnDone = -1
        var initDone: Piece? = null
        var loadedAt = System.nanoTime()
        var errors = 0
        while (!line.stopped) {
            var mine = 0
            var number = 0L
            line.locked {
                mine = turn
                number = next
            }
            if (mine != turnDone) {
                turnDone = mine
                initDone = null
            }
            try {
                if (session.plan(line.request.targetBufferBytes.toLong(), line.request.maxBufferUs) == NativeSession.WAIT) {
                    line.rest()
                    continue
                }
                val at = known.segments.binarySearchBy(number) { it.number }
                val segment = known.segments.getOrNull(at)
                if (segment == null) {
                    if (!known.live) {
                        line.locked { if (turn == mine) session.endOfInput() }
                        line.rest()
                        continue
                    }
                    val waited = (System.nanoTime() - loadedAt) / 1000
                    // Asked again after a segment's time; after half of it when nothing was new.
                    if (waited < known.refreshUs / 2) line.pause((known.refreshUs / 2 - waited) / 1000)
                    if (line.stopped) return
                    val before = known.segments.lastOrNull()?.number
                    known = load(known.address)
                    loadedAt = System.nanoTime()
                    plan = known
                    errors = 0
                    line.well()
                    val oldest = known.segments.firstOrNull()?.number
                    if (oldest != null && number < oldest) line.locked { if (turn == mine) next = oldest }  // fell behind
                    else if (before != null && (known.segments.lastOrNull()?.number ?: 0) + known.segments.size < before) {
                        line.locked { if (turn == mine) next = known.segments.first().number }  // the station started counting anew
                    }
                    continue
                }
                if (segment.init != null && segment.init != initDone) {
                    val bytes = inits.getOrPut(segment.init) { whole(segment.init) }
                    if (!feed(mine, bytes, bytes.size)) continue
                    initDone = segment.init
                }
                if (bring(segment, mine)) line.locked { if (turn == mine) next = segment.number + 1 }
                errors = 0
                line.well()
            } catch (e: InterruptedException) {
                if (line.stopped) return
                Thread.interrupted()
            } catch (e: ParserException) {
                throw e
            } catch (e: IOException) {
                if (line.stopped) return
                if (Thread.interrupted()) continue
                // As FileLoader: it tries on while there is sound left.
                if (++errors > RETRIES) line.trouble(e)
                line.holdOff(delayMs(errors))
            }
        }
    }

    /** [bytes] into the session, unless a seek has come between. */
    private fun feed(mine: Int, bytes: ByteArray, size: Int): Boolean {
        val fed = line.locked {
            if (turn != mine) return@locked false
            session.feed(bytes, size)
            true
        }
        line.came()
        return fed
    }

    /** One segment, fed as it comes; a locked one first whole. False when a seek came between. */
    private fun bring(segment: Segment, mine: Int): Boolean {
        val lock = segment.lock
        if (lock != null) {
            val key = keys.getOrPut(lock.keyAddress) { whole(Piece(lock.keyAddress)) }
            val open = unlock(whole(segment.piece), key, lock.iv!!)
            return feed(mine, open, open.size)
        }
        val source = line.factory.createDataSource()
        val buffer = ByteArray(CHUNK)
        var done = 0L
        var errors = 0
        while (true) {
            try {
                open(source, segment.piece, done)
                while (true) {
                    val n = source.read(buffer, 0, buffer.size)
                    if (n == C.RESULT_END_OF_INPUT) return true
                    if (n > 0 && !feed(mine, buffer, n)) return false
                    done += n
                    errors = 0
                    line.well()
                }
            } catch (e: IOException) {
                if (done == 0L || line.stopped || Thread.currentThread().isInterrupted) throw e
                // Part of it is in already: the rest is asked for, not all of it again.
                if (++errors > RETRIES) line.trouble(e)
                line.holdOff(delayMs(errors))
                if (line.locked { turn != mine }) return false
            } finally {
                FileLoader.closeQuietly(source)
            }
        }
    }

    private fun open(source: DataSource, piece: Piece, done: Long = 0): Long {
        val length = if (piece.length >= 0) piece.length - done else C.LENGTH_UNSET.toLong()
        return source.open(line.spec(Uri.parse(piece.address), piece.from + done, length))
    }

    private fun whole(piece: Piece): ByteArray = fetch(piece).first

    private fun fetch(piece: Piece): Pair<ByteArray, String> {
        val source = line.factory.createDataSource()
        try {
            open(source, piece)
            val at = source.getUri()?.toString() ?: piece.address
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(CHUNK)
            while (true) {
                val n = source.read(buffer, 0, buffer.size)
                if (n == C.RESULT_END_OF_INPUT) break
                out.write(buffer, 0, n)
                if (out.size() > MOST) throw IOException("A piece too large to be one")
            }
            return out.toByteArray() to at
        } finally {
            FileLoader.closeQuietly(source)
        }
    }

    private fun load(address: String): SegmentPlan {
        val read = kind.read(address) { fetch(Piece(it)) }
        if (read.segments.isEmpty() && plan == null) throw IOException("A broadcast with nothing in it yet")
        return read
    }

    companion object {
        private const val RETRIES = 3
        private const val LIVE_BEHIND = 3
        private const val PREROLL_US = 150_000L
        private const val MOST = 64 * 1024 * 1024

        /** AES-128 in CBC with PKCS7 padding, as HLS locks its segments. */
        internal fun unlock(bytes: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
            if (key.size != 16) throw IOException("A key that is none")
            if (bytes.isEmpty()) return bytes
            val out = ByteArray(bytes.size + 16)
            val size = memScoped {
                val moved = alloc<ULongVar>()
                val result = bytes.usePinned { from ->
                    out.usePinned { to ->
                        key.usePinned { k ->
                            iv.usePinned { v ->
                                CCCrypt(
                                    kCCDecrypt, kCCAlgorithmAES, kCCOptionPKCS7Padding,
                                    k.addressOf(0), key.size.convert(), v.addressOf(0),
                                    from.addressOf(0), bytes.size.convert(), to.addressOf(0), out.size.convert(), moved.ptr,
                                )
                            }
                        }
                    }
                }
                if (result != kCCSuccess) throw IOException("A segment that its key does not open")
                moved.value.toInt()
            }
            return out.copyOf(size)
        }
    }
}
