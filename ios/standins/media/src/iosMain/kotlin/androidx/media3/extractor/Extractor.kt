/*
 * Media3's extractor types, for the phone's files that name them. An iPhone's
 * containers are read by the C++ in ios/native/audio, which also does what the
 * phone's own wrappers add (float WAVs told apart, fragmented files indexed),
 * so nothing here is asked to read a file.
 */
package androidx.media3.extractor

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.util.ParsableByteArray

class PositionHolder {
    var position: Long = 0
}

interface ExtractorInput : DataReader {
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int
    fun readFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean
    fun readFully(target: ByteArray, offset: Int, length: Int)
    fun skip(length: Int): Int
    fun skipFully(length: Int, allowEndOfInput: Boolean): Boolean
    fun skipFully(length: Int)
    fun peek(target: ByteArray, offset: Int, length: Int): Int
    fun peekFully(target: ByteArray, offset: Int, length: Int, allowEndOfInput: Boolean): Boolean
    fun peekFully(target: ByteArray, offset: Int, length: Int)
    fun advancePeekPosition(length: Int, allowEndOfInput: Boolean): Boolean
    fun advancePeekPosition(length: Int)
    fun resetPeekPosition()

    val peekPosition: Long
    val position: Long
    val length: Long
}

interface TrackOutput {
    class CryptoData(val cryptoMode: Int, val encryptionKey: ByteArray, val encryptedBlocks: Int, val clearBlocks: Int) {
        override fun equals(other: Any?): Boolean = other is CryptoData && cryptoMode == other.cryptoMode &&
            encryptedBlocks == other.encryptedBlocks && clearBlocks == other.clearBlocks && encryptionKey.contentEquals(other.encryptionKey)
        override fun hashCode(): Int = ((cryptoMode * 31 + encryptionKey.contentHashCode()) * 31 + encryptedBlocks) * 31 + clearBlocks
    }

    fun format(format: Format)
    fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean): Int =
        sampleData(input, length, allowEndOfInput, SAMPLE_DATA_PART_MAIN)
    fun sampleData(data: ParsableByteArray, length: Int) = sampleData(data, length, SAMPLE_DATA_PART_MAIN)
    fun sampleData(input: DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int
    fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int)
    fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: CryptoData?)

    companion object {
        const val SAMPLE_DATA_PART_MAIN: Int = 0
        const val SAMPLE_DATA_PART_ENCRYPTION: Int = 1
        const val SAMPLE_DATA_PART_SUPPLEMENTAL: Int = 2
    }
}

interface ExtractorOutput {
    fun track(id: Int, type: Int): TrackOutput
    fun endTracks()
    fun seekMap(seekMap: SeekMap)
}

class SeekPoint(val timeUs: Long, val position: Long) {
    override fun equals(other: Any?): Boolean = other is SeekPoint && timeUs == other.timeUs && position == other.position
    override fun hashCode(): Int = 31 * timeUs.toInt() + position.toInt()
    override fun toString(): String = "[timeUs=$timeUs, position=$position]"

    companion object {
        val START: SeekPoint = SeekPoint(0, 0)
    }
}

/** Where in a file a time is. */
interface SeekMap {
    class SeekPoints(val first: SeekPoint, val second: SeekPoint) {
        constructor(point: SeekPoint) : this(point, point)
        override fun equals(other: Any?): Boolean = other is SeekPoints && first == other.first && second == other.second
        override fun hashCode(): Int = 31 * first.hashCode() + second.hashCode()
        override fun toString(): String = "[$first" + (if (first == second) "" else ", $second") + "]"
    }

    class Unseekable(private val whole: Long, startPosition: Long) : SeekMap {
        constructor(durationUs: Long) : this(durationUs, 0)
        private val startSeekPoints = SeekPoints(if (startPosition == 0L) SeekPoint.START else SeekPoint(0, startPosition))
        override fun isSeekable(): Boolean = false
        override fun getDurationUs(): Long = whole
        override fun getSeekPoints(timeUs: Long): SeekPoints = startSeekPoints
    }

    fun isSeekable(): Boolean
    fun getDurationUs(): Long
    fun getSeekPoints(timeUs: Long): SeekPoints

    val isSeekable: Boolean get() = isSeekable()
    val durationUs: Long get() = getDurationUs()
}

/** The fragments of a file: where each starts, how long it is, and when. */
class ChunkIndex(val sizes: IntArray, val offsets: LongArray, val durationsUs: LongArray, val timesUs: LongArray) : SeekMap {
    val length: Int = sizes.size
    private val wholeUs: Long = if (length > 0) durationsUs[length - 1] + timesUs[length - 1] else 0

    /** The last fragment that starts at or before [timeUs]; the first when none does. */
    fun getChunkIndex(timeUs: Long): Int {
        var low = 0
        var high = length - 1
        while (low < high) {
            val middle = (low + high + 1) ushr 1
            if (timesUs[middle] <= timeUs) low = middle else high = middle - 1
        }
        return low
    }

    override fun isSeekable(): Boolean = true
    override fun getDurationUs(): Long = wholeUs
    override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
        val i = getChunkIndex(timeUs)
        val here = SeekPoint(timesUs[i], offsets[i])
        return if (here.timeUs >= timeUs || i == length - 1) SeekMap.SeekPoints(here)
        else SeekMap.SeekPoints(here, SeekPoint(timesUs[i + 1], offsets[i + 1]))
    }

    override fun toString(): String = "ChunkIndex(length=$length, sizes=${sizes.contentToString()}, " +
        "offsets=${offsets.contentToString()}, timeUs=${timesUs.contentToString()}, durationsUs=${durationsUs.contentToString()})"
}

interface Extractor {
    fun sniff(input: ExtractorInput): Boolean
    fun init(output: ExtractorOutput)
    fun read(input: ExtractorInput, seekPosition: PositionHolder): Int
    fun seek(position: Long, timeUs: Long)
    fun release()

    companion object {
        const val RESULT_CONTINUE: Int = 0
        const val RESULT_SEEK: Int = 1
        const val RESULT_END_OF_INPUT: Int = C.RESULT_END_OF_INPUT
    }
}

interface ExtractorsFactory {
    fun createExtractors(): Array<Extractor>
    fun createExtractors(uri: Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> = createExtractors()

    companion object {
        val EMPTY: ExtractorsFactory = object : ExtractorsFactory {
            override fun createExtractors(): Array<Extractor> = emptyArray()
        }
    }
}

/** None: the C++ reads every container itself. */
class DefaultExtractorsFactory : ExtractorsFactory {
    fun setConstantBitrateSeekingEnabled(@Suppress("UNUSED_PARAMETER") enabled: Boolean): DefaultExtractorsFactory = this
    override fun createExtractors(): Array<Extractor> = emptyArray()
}

/** An extractor's name and nothing behind it, for code that asks whether it has one. */
abstract class NativeExtractor internal constructor() : Extractor {
    private fun elsewhere(): Nothing = throw UnsupportedOperationException("${this::class.simpleName}: containers are read by the native reader")
    override fun sniff(input: ExtractorInput): Boolean = elsewhere()
    override fun init(output: ExtractorOutput) = elsewhere()
    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int = elsewhere()
    override fun seek(position: Long, timeUs: Long) = elsewhere()
    override fun release() {}
}

/** FLAC's STREAMINFO block, read from [data] at [offset]. */
class FlacStreamMetadata(data: ByteArray, offset: Int) {
    val minBlockSizeSamples: Int
    val maxBlockSizeSamples: Int
    val minFrameSize: Int
    val maxFrameSize: Int
    val sampleRate: Int
    val channels: Int
    val bitsPerSample: Int
    val totalSamples: Long

    init {
        fun u(i: Int) = data[offset + i].toInt() and 0xFF
        minBlockSizeSamples = u(0) shl 8 or u(1)
        maxBlockSizeSamples = u(2) shl 8 or u(3)
        minFrameSize = u(4) shl 16 or (u(5) shl 8) or u(6)
        maxFrameSize = u(7) shl 16 or (u(8) shl 8) or u(9)
        sampleRate = u(10) shl 12 or (u(11) shl 4) or (u(12) shr 4)
        channels = (u(12) shr 1 and 7) + 1
        bitsPerSample = (u(12) and 1 shl 4 or (u(13) shr 4)) + 1
        totalSamples = (u(13) and 15).toLong() shl 32 or (u(14).toLong() shl 24) or (u(15) shl 16 or (u(16) shl 8) or u(17)).toLong()
    }

    val durationUs: Long get() = if (totalSamples == 0L) C.TIME_UNSET else totalSamples * C.MICROS_PER_SECOND / sampleRate
}
