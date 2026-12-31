package android.media

import java.nio.ByteBuffer

/** A track's properties by name, as a container or a decoder states them. */
class MediaFormat() {
    private val map = LinkedHashMap<String, Any?>()

    constructor(other: MediaFormat) : this() {
        map.putAll(other.map)
        address = other.address
    }

    /** Whose track this is, for the MediaCodec that will decode it. */
    internal var address: MediaExtractor.Address? = null

    fun containsKey(name: String): Boolean = name in map
    fun getInteger(name: String): Int = (map[name] ?: throw NullPointerException("no $name")) as Int
    fun getInteger(name: String, defaultValue: Int): Int = map[name] as Int? ?: defaultValue
    fun getLong(name: String): Long = (map[name] ?: throw NullPointerException("no $name")) as Long
    fun getLong(name: String, defaultValue: Long): Long = map[name] as Long? ?: defaultValue
    fun getFloat(name: String): Float = (map[name] ?: throw NullPointerException("no $name")) as Float
    fun getString(name: String): String? = map[name] as String?
    fun getString(name: String, defaultValue: String): String = map[name] as String? ?: defaultValue
    fun getByteBuffer(name: String): ByteBuffer? = map[name] as ByteBuffer?
    fun setInteger(name: String, value: Int) { map[name] = value }
    fun setLong(name: String, value: Long) { map[name] = value }
    fun setFloat(name: String, value: Float) { map[name] = value }
    fun setString(name: String, value: String?) { map[name] = value }
    fun setByteBuffer(name: String, bytes: ByteBuffer?) { map[name] = bytes }
    fun removeKey(name: String) { map.remove(name) }
    val keys: Set<String> get() = map.keys.toSet()
    override fun toString(): String = map.toString()

    companion object {
        const val KEY_MIME: String = "mime"
        const val KEY_SAMPLE_RATE: String = "sample-rate"
        const val KEY_CHANNEL_COUNT: String = "channel-count"
        const val KEY_CHANNEL_MASK: String = "channel-mask"
        const val KEY_DURATION: String = "durationUs"
        const val KEY_BIT_RATE: String = "bitrate"
        const val KEY_PCM_ENCODING: String = "pcm-encoding"
        const val KEY_MAX_INPUT_SIZE: String = "max-input-size"
        const val KEY_IMPORTANCE: String = "importance"
        const val KEY_PRIORITY: String = "priority"
        const val KEY_AAC_PROFILE: String = "aac-profile"
        const val KEY_LANGUAGE: String = "language"
        const val MIMETYPE_AUDIO_AAC: String = "audio/mp4a-latm"
        const val MIMETYPE_AUDIO_MPEG: String = "audio/mpeg"
        const val MIMETYPE_AUDIO_FLAC: String = "audio/flac"
        const val MIMETYPE_AUDIO_OPUS: String = "audio/opus"
        const val MIMETYPE_AUDIO_VORBIS: String = "audio/vorbis"
        const val MIMETYPE_AUDIO_RAW: String = "audio/raw"
        const val MIMETYPE_AUDIO_AC3: String = "audio/ac3"
        const val MIMETYPE_AUDIO_EAC3: String = "audio/eac3"
        const val MIMETYPE_AUDIO_EAC3_JOC: String = "audio/eac3-joc"

        fun createAudioFormat(mime: String, sampleRate: Int, channelCount: Int): MediaFormat = MediaFormat().apply {
            setString(KEY_MIME, mime)
            setInteger(KEY_SAMPLE_RATE, sampleRate)
            setInteger(KEY_CHANNEL_COUNT, channelCount)
        }
    }
}
