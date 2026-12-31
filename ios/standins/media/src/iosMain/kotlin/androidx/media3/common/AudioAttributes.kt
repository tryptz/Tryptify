package androidx.media3.common

class AudioAttributes private constructor(
    val contentType: Int,
    val flags: Int,
    val usage: Int,
    val allowedCapturePolicy: Int,
    val spatializationBehavior: Int,
) {
    class AudioAttributesV21 internal constructor(val audioAttributes: android.media.AudioAttributes)

    class Builder {
        private var contentType = C.AUDIO_CONTENT_TYPE_UNKNOWN
        private var flags = 0
        private var usage = C.USAGE_MEDIA
        private var allowedCapturePolicy = C.ALLOW_CAPTURE_BY_ALL
        private var spatializationBehavior = C.SPATIALIZATION_BEHAVIOR_AUTO

        fun setContentType(contentType: Int): Builder = apply { this.contentType = contentType }
        fun setFlags(flags: Int): Builder = apply { this.flags = flags }
        fun setUsage(usage: Int): Builder = apply { this.usage = usage }
        fun setAllowedCapturePolicy(policy: Int): Builder = apply { allowedCapturePolicy = policy }
        fun setSpatializationBehavior(behavior: Int): Builder = apply { spatializationBehavior = behavior }
        fun build(): AudioAttributes =
            AudioAttributes(contentType, flags, usage, allowedCapturePolicy, spatializationBehavior)
    }

    private val platform: android.media.AudioAttributes by lazy {
        android.media.AudioAttributes.Builder().setContentType(contentType).setUsage(usage).build()
    }

    fun getAudioAttributesV21(): AudioAttributesV21 = AudioAttributesV21(platform)
    fun getPlatformAudioAttributes(): android.media.AudioAttributes = platform

    override fun equals(other: Any?): Boolean =
        this === other || other is AudioAttributes && contentType == other.contentType && flags == other.flags &&
            usage == other.usage && allowedCapturePolicy == other.allowedCapturePolicy &&
            spatializationBehavior == other.spatializationBehavior

    override fun hashCode(): Int =
        (((17 * 31 + contentType) * 31 + flags) * 31 + usage) * 31 + allowedCapturePolicy

    companion object {
        val DEFAULT: AudioAttributes = Builder().build()
    }
}
