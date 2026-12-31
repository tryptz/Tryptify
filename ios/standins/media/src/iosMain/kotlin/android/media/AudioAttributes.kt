package android.media

import android.os.Parcelable

/** What a sound is for. iOS sorts sounds by the app's one session, so here it only tells who asked for the focus. */
class AudioAttributes private constructor(
    val usage: Int,
    val contentType: Int,
    val flags: Int,
    val allowedCapturePolicy: Int,
) : Parcelable {
    val volumeControlStream: Int get() = AudioManager.STREAM_MUSIC

    override fun equals(other: Any?): Boolean =
        other is AudioAttributes && usage == other.usage && contentType == other.contentType && flags == other.flags
    override fun hashCode(): Int = (usage * 31 + contentType) * 31 + flags
    override fun toString(): String = "AudioAttributes: usage=$usage content=$contentType flags=0x${flags.toString(16)}"

    class Builder() {
        private var usage = USAGE_UNKNOWN
        private var contentType = CONTENT_TYPE_UNKNOWN
        private var flags = 0
        private var capture = ALLOW_CAPTURE_BY_ALL

        constructor(aa: AudioAttributes) : this() {
            usage = aa.usage
            contentType = aa.contentType
            flags = aa.flags
            capture = aa.allowedCapturePolicy
        }

        fun setUsage(usage: Int): Builder = apply { this.usage = usage }
        fun setContentType(contentType: Int): Builder = apply { this.contentType = contentType }
        fun setFlags(flags: Int): Builder = apply { this.flags = this.flags or flags }
        fun setAllowedCapturePolicy(capturePolicy: Int): Builder = apply { capture = capturePolicy }
        fun setLegacyStreamType(streamType: Int): Builder = apply {
            if (streamType == AudioManager.STREAM_MUSIC) {
                usage = USAGE_MEDIA
                contentType = CONTENT_TYPE_MUSIC
            }
        }
        fun build(): AudioAttributes = AudioAttributes(usage, contentType, flags, capture)
    }

    companion object {
        const val CONTENT_TYPE_UNKNOWN: Int = 0
        const val CONTENT_TYPE_SPEECH: Int = 1
        const val CONTENT_TYPE_MUSIC: Int = 2
        const val CONTENT_TYPE_MOVIE: Int = 3
        const val CONTENT_TYPE_SONIFICATION: Int = 4
        const val USAGE_UNKNOWN: Int = 0
        const val USAGE_MEDIA: Int = 1
        const val USAGE_VOICE_COMMUNICATION: Int = 2
        const val USAGE_ALARM: Int = 4
        const val USAGE_NOTIFICATION: Int = 5
        const val USAGE_ASSISTANCE_ACCESSIBILITY: Int = 11
        const val USAGE_ASSISTANCE_SONIFICATION: Int = 13
        const val USAGE_GAME: Int = 14
        const val USAGE_ASSISTANT: Int = 16
        const val FLAG_AUDIBILITY_ENFORCED: Int = 1
        const val FLAG_HW_AV_SYNC: Int = 1 shl 4
        const val FLAG_LOW_LATENCY: Int = 1 shl 8
        const val ALLOW_CAPTURE_BY_ALL: Int = 1
        const val ALLOW_CAPTURE_BY_SYSTEM: Int = 2
        const val ALLOW_CAPTURE_BY_NONE: Int = 3
    }
}
