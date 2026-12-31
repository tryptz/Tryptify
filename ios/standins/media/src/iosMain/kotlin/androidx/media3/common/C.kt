package androidx.media3.common

/** Media3's constants, with Media3's and Android's values. */
object C {
    const val TIME_END_OF_SOURCE: Long = Long.MIN_VALUE
    const val TIME_UNSET: Long = Long.MIN_VALUE + 1L
    const val INDEX_UNSET: Int = -1
    const val POSITION_UNSET: Int = INDEX_UNSET
    const val RATE_UNSET: Float = -3.4028234663852886E38f
    const val RATE_UNSET_INT: Int = Int.MIN_VALUE + 1
    const val LENGTH_UNSET: Int = -1
    const val PERCENTAGE_UNSET: Int = -1
    const val MILLIS_PER_SECOND: Long = 1_000L
    const val MICROS_PER_SECOND: Long = 1_000_000L
    const val NANOS_PER_SECOND: Long = 1_000_000_000L
    const val BITS_PER_BYTE: Int = 8
    const val BYTES_PER_FLOAT: Int = 4
    const val SERIF_NAME: String = "serif"
    const val SANS_SERIF_NAME: String = "sans-serif"
    const val SSAI_SCHEME: String = "ssai"
    const val CSAI_SCHEME: String = "csai"
    const val CRYPTO_TYPE_NONE: Int = 0
    const val CRYPTO_TYPE_UNSUPPORTED: Int = 1
    const val CRYPTO_TYPE_FRAMEWORK: Int = 2
    const val CRYPTO_TYPE_CUSTOM_BASE: Int = 10000
    const val AUDIO_SESSION_ID_UNSET: Int = 0
    const val ENCODING_INVALID: Int = 0
    const val ENCODING_PCM_8BIT: Int = 3
    const val ENCODING_PCM_16BIT: Int = 2
    const val ENCODING_PCM_16BIT_BIG_ENDIAN: Int = 0x10000000
    const val ENCODING_PCM_24BIT: Int = 21
    const val ENCODING_PCM_24BIT_BIG_ENDIAN: Int = 0x50000000
    const val ENCODING_PCM_32BIT: Int = 22
    const val ENCODING_PCM_32BIT_BIG_ENDIAN: Int = 0x60000000
    const val ENCODING_PCM_FLOAT: Int = 4
    const val ENCODING_PCM_FLOAT_BIG_ENDIAN: Int = 0x71000000
    const val ENCODING_PCM_DOUBLE: Int = 0x70000000
    const val ENCODING_PCM_DOUBLE_BIG_ENDIAN: Int = 0x72000000
    const val ENCODING_MP3: Int = 9
    const val ENCODING_AAC_LC: Int = 10
    const val ENCODING_AAC_HE_V1: Int = 11
    const val ENCODING_AAC_HE_V2: Int = 12
    const val ENCODING_AAC_XHE: Int = 16
    const val ENCODING_AAC_ELD: Int = 15
    const val ENCODING_AAC_ER_BSAC: Int = 0x40000000
    const val ENCODING_AC3: Int = 5
    const val ENCODING_E_AC3: Int = 6
    const val ENCODING_E_AC3_JOC: Int = 18
    const val ENCODING_AC4: Int = 17
    const val ENCODING_DTS: Int = 7
    const val ENCODING_DTS_HD: Int = 8
    const val ENCODING_DTS_UHD_P2: Int = 30
    const val ENCODING_DOLBY_TRUEHD: Int = 14
    const val ENCODING_OPUS: Int = 20
    const val ENCODING_DSD: Int = 31
    const val SPATIALIZATION_BEHAVIOR_AUTO: Int = 0
    const val SPATIALIZATION_BEHAVIOR_NEVER: Int = 1
    const val STREAM_TYPE_ALARM: Int = 4
    const val STREAM_TYPE_DTMF: Int = 8
    const val STREAM_TYPE_MUSIC: Int = 3
    const val STREAM_TYPE_NOTIFICATION: Int = 5
    const val STREAM_TYPE_RING: Int = 2
    const val STREAM_TYPE_SYSTEM: Int = 1
    const val STREAM_TYPE_VOICE_CALL: Int = 0
    const val STREAM_TYPE_ACCESSIBILITY: Int = 10
    const val STREAM_TYPE_DEFAULT: Int = STREAM_TYPE_MUSIC
    const val VOLUME_FLAG_SHOW_UI: Int = 1
    const val VOLUME_FLAG_ALLOW_RINGER_MODES: Int = 2
    const val VOLUME_FLAG_PLAY_SOUND: Int = 4
    const val VOLUME_FLAG_REMOVE_SOUND_AND_VIBRATE: Int = 8
    const val VOLUME_FLAG_VIBRATE: Int = 16
    const val VOLUME_OPERATION_TYPE_SET_VOLUME: Int = 0
    const val VOLUME_OPERATION_TYPE_MUTE: Int = 1
    const val VOLUME_OPERATION_TYPE_UNMUTE: Int = 2
    const val AUDIO_CONTENT_TYPE_MOVIE: Int = 3
    const val CONTENT_TYPE_MOVIE: Int = AUDIO_CONTENT_TYPE_MOVIE
    const val AUDIO_CONTENT_TYPE_MUSIC: Int = 2
    const val CONTENT_TYPE_MUSIC: Int = AUDIO_CONTENT_TYPE_MUSIC
    const val AUDIO_CONTENT_TYPE_SONIFICATION: Int = 4
    const val CONTENT_TYPE_SONIFICATION: Int = AUDIO_CONTENT_TYPE_SONIFICATION
    const val AUDIO_CONTENT_TYPE_SPEECH: Int = 1
    const val CONTENT_TYPE_SPEECH: Int = AUDIO_CONTENT_TYPE_SPEECH
    const val AUDIO_CONTENT_TYPE_UNKNOWN: Int = 0
    const val CONTENT_TYPE_UNKNOWN: Int = AUDIO_CONTENT_TYPE_UNKNOWN
    const val FLAG_AUDIBILITY_ENFORCED: Int = 1
    const val USAGE_ALARM: Int = 4
    const val USAGE_ASSISTANCE_ACCESSIBILITY: Int = 11
    const val USAGE_ASSISTANCE_NAVIGATION_GUIDANCE: Int = 12
    const val USAGE_ASSISTANCE_SONIFICATION: Int = 13
    const val USAGE_ASSISTANT: Int = 16
    const val USAGE_GAME: Int = 14
    const val USAGE_MEDIA: Int = 1
    const val USAGE_NOTIFICATION: Int = 5
    const val USAGE_NOTIFICATION_COMMUNICATION_DELAYED: Int = 9
    const val USAGE_NOTIFICATION_COMMUNICATION_INSTANT: Int = 8
    const val USAGE_NOTIFICATION_COMMUNICATION_REQUEST: Int = 7
    const val USAGE_NOTIFICATION_EVENT: Int = 10
    const val USAGE_NOTIFICATION_RINGTONE: Int = 6
    const val USAGE_UNKNOWN: Int = 0
    const val USAGE_VOICE_COMMUNICATION: Int = 2
    const val USAGE_VOICE_COMMUNICATION_SIGNALLING: Int = 3
    const val ALLOW_CAPTURE_BY_ALL: Int = 1
    const val ALLOW_CAPTURE_BY_NONE: Int = 3
    const val ALLOW_CAPTURE_BY_SYSTEM: Int = 2
    const val BUFFER_FLAG_KEY_FRAME: Int = 1
    const val BUFFER_FLAG_END_OF_STREAM: Int = 4
    const val BUFFER_FLAG_NOT_DEPENDED_ON: Int = 1 shl 26
    const val BUFFER_FLAG_FIRST_SAMPLE: Int = 1 shl 27
    const val BUFFER_FLAG_HAS_SUPPLEMENTAL_DATA: Int = 1 shl 28
    const val BUFFER_FLAG_LAST_SAMPLE: Int = 1 shl 29
    const val BUFFER_FLAG_ENCRYPTED: Int = 1 shl 30
    const val MEDIA_CODEC_PRIORITY_REALTIME: Int = 0
    const val MEDIA_CODEC_PRIORITY_NON_REALTIME: Int = 1
    const val SELECTION_FLAG_DEFAULT: Int = 1
    const val SELECTION_FLAG_FORCED: Int = 1 shl 1
    const val SELECTION_FLAG_AUTOSELECT: Int = 1 shl 2
    const val LANGUAGE_UNDETERMINED: String = "und"
    const val CONTENT_TYPE_DASH: Int = 0
    const val CONTENT_TYPE_SS: Int = 1
    const val CONTENT_TYPE_HLS: Int = 2
    const val CONTENT_TYPE_RTSP: Int = 3
    const val CONTENT_TYPE_OTHER: Int = 4
    const val RESULT_END_OF_INPUT: Int = -1
    const val RESULT_MAX_LENGTH_EXCEEDED: Int = -2
    const val RESULT_NOTHING_READ: Int = -3
    const val RESULT_BUFFER_READ: Int = -4
    const val RESULT_FORMAT_READ: Int = -5
    const val DATA_TYPE_UNKNOWN: Int = 0
    const val DATA_TYPE_MEDIA: Int = 1
    const val DATA_TYPE_MEDIA_INITIALIZATION: Int = 2
    const val DATA_TYPE_DRM: Int = 3
    const val DATA_TYPE_MANIFEST: Int = 4
    const val DATA_TYPE_TIME_SYNCHRONIZATION: Int = 5
    const val DATA_TYPE_AD: Int = 6
    const val DATA_TYPE_MEDIA_PROGRESSIVE_LIVE: Int = 7
    const val DATA_TYPE_STEERING_MANIFEST: Int = 8
    const val DATA_TYPE_CUSTOM_BASE: Int = 10000
    const val TRACK_TYPE_NONE: Int = -2
    const val TRACK_TYPE_UNKNOWN: Int = -1
    const val TRACK_TYPE_DEFAULT: Int = 0
    const val TRACK_TYPE_AUDIO: Int = 1
    const val TRACK_TYPE_VIDEO: Int = 2
    const val TRACK_TYPE_TEXT: Int = 3
    const val TRACK_TYPE_IMAGE: Int = 4
    const val TRACK_TYPE_METADATA: Int = 5
    const val TRACK_TYPE_CAMERA_MOTION: Int = 6
    const val TRACK_TYPE_CUSTOM_BASE: Int = 10000
    const val SELECTION_REASON_UNKNOWN: Int = 0
    const val SELECTION_REASON_INITIAL: Int = 1
    const val SELECTION_REASON_MANUAL: Int = 2
    const val SELECTION_REASON_ADAPTIVE: Int = 3
    const val SELECTION_REASON_TRICK_PLAY: Int = 4
    const val SELECTION_REASON_CUSTOM_BASE: Int = 10000
    const val DEFAULT_BUFFER_SEGMENT_SIZE: Int = 64 * 1024
    const val DEFAULT_SEEK_BACK_INCREMENT_MS: Long = 5_000L
    const val DEFAULT_SEEK_FORWARD_INCREMENT_MS: Long = 15_000L
    const val DEFAULT_MAX_SEEK_TO_PREVIOUS_POSITION_MS: Long = 3_000L
    const val PRIORITY_MAX: Int = 0
    const val PRIORITY_PLAYBACK: Int = PRIORITY_MAX - 1000
    const val PRIORITY_PROCESSING_FOREGROUND: Int = PRIORITY_PLAYBACK - 1000
    const val PRIORITY_PLAYBACK_PRELOAD: Int = PRIORITY_PROCESSING_FOREGROUND - 1000
    const val PRIORITY_DOWNLOAD: Int = PRIORITY_PLAYBACK_PRELOAD - 1000
    const val PRIORITY_PROCESSING_BACKGROUND: Int = PRIORITY_DOWNLOAD
    const val NETWORK_TYPE_UNKNOWN: Int = 0
    const val NETWORK_TYPE_OFFLINE: Int = 1
    const val NETWORK_TYPE_WIFI: Int = 2
    const val NETWORK_TYPE_2G: Int = 3
    const val NETWORK_TYPE_3G: Int = 4
    const val NETWORK_TYPE_4G: Int = 5
    const val NETWORK_TYPE_5G_SA: Int = 9
    const val NETWORK_TYPE_5G_NSA: Int = 10
    const val NETWORK_TYPE_CELLULAR_UNKNOWN: Int = 6
    const val NETWORK_TYPE_ETHERNET: Int = 7
    const val NETWORK_TYPE_OTHER: Int = 8
    const val WAKE_MODE_NONE: Int = 0
    const val WAKE_MODE_LOCAL: Int = 1
    const val WAKE_MODE_NETWORK: Int = 2
    const val ROLE_FLAG_MAIN: Int = 1
    const val ROLE_FLAG_ALTERNATE: Int = 1 shl 1
    const val ROLE_FLAG_SUPPLEMENTARY: Int = 1 shl 2
    const val ROLE_FLAG_COMMENTARY: Int = 1 shl 3
    const val ROLE_FLAG_DUB: Int = 1 shl 4
    const val ROLE_FLAG_EMERGENCY: Int = 1 shl 5
    const val ROLE_FLAG_CAPTION: Int = 1 shl 6
    const val ROLE_FLAG_SUBTITLE: Int = 1 shl 7
    const val ROLE_FLAG_SIGN: Int = 1 shl 8
    const val ROLE_FLAG_DESCRIBES_VIDEO: Int = 1 shl 9
    const val ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND: Int = 1 shl 10
    const val ROLE_FLAG_ENHANCED_DIALOG_INTELLIGIBILITY: Int = 1 shl 11
    const val ROLE_FLAG_TRANSCRIBES_DIALOG: Int = 1 shl 12
    const val ROLE_FLAG_EASY_TO_READ: Int = 1 shl 13
    const val ROLE_FLAG_TRICK_PLAY: Int = 1 shl 14
    const val ROLE_FLAG_AUXILIARY: Int = 1 shl 15
    const val AUXILIARY_TRACK_TYPE_UNDEFINED: Int = 0
    const val AUXILIARY_TRACK_TYPE_ORIGINAL: Int = 1
    const val AUXILIARY_TRACK_TYPE_DEPTH_LINEAR: Int = 2
    const val AUXILIARY_TRACK_TYPE_DEPTH_INVERSE: Int = 3
    const val AUXILIARY_TRACK_TYPE_DEPTH_METADATA: Int = 4
    const val FORMAT_HANDLED: Int = 0b100
    const val FORMAT_EXCEEDS_CAPABILITIES: Int = 0b011
    const val FORMAT_UNSUPPORTED_DRM: Int = 0b010
    const val FORMAT_UNSUPPORTED_SUBTYPE: Int = 0b001
    const val FORMAT_UNSUPPORTED_TYPE: Int = 0b000

    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class Encoding
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class PcmEncoding
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class AudioUsage
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class AudioContentType
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class TrackType
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class SelectionFlags
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class RoleFlags
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class BufferFlags
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class DataType
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class ContentType
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class WakeMode
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class VolumeFlags
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class AudioFlags
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class StreamType
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class AudioAllowedCapturePolicy
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class SpatializationBehavior
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class CryptoType
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class AuxiliaryTrackType
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class SelectionReason
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class FormatSupport
    @Retention(AnnotationRetention.SOURCE) @Target(AnnotationTarget.VALUE_PARAMETER, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.FIELD, AnnotationTarget.LOCAL_VARIABLE, AnnotationTarget.TYPE) annotation class AudioManagerOffloadMode

    fun usToMs(timeUs: Long): Long = if (timeUs == TIME_UNSET || timeUs == TIME_END_OF_SOURCE) timeUs else timeUs / 1000
    fun msToUs(timeMs: Long): Long = if (timeMs == TIME_UNSET || timeMs == TIME_END_OF_SOURCE) timeMs else timeMs * 1000
}
