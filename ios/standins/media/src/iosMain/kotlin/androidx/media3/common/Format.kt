package androidx.media3.common

/** What a stream is made of. The picture's fields a music player has no use for are left out. */
class Format private constructor(builder: Builder) {

    val id: String? = builder.id
    val label: String? = builder.label
    val language: String? = builder.language
    val selectionFlags: Int = builder.selectionFlags
    val roleFlags: Int = builder.roleFlags
    val averageBitrate: Int = builder.averageBitrate
    val peakBitrate: Int = builder.peakBitrate
    val codecs: String? = builder.codecs
    val metadata: Metadata? = builder.metadata
    val customData: Any? = builder.customData
    val containerMimeType: String? = builder.containerMimeType
    val sampleMimeType: String? = builder.sampleMimeType
    val maxInputSize: Int = builder.maxInputSize
    val subsampleOffsetUs: Long = builder.subsampleOffsetUs
    val width: Int = builder.width
    val height: Int = builder.height
    val frameRate: Float = builder.frameRate
    val rotationDegrees: Int = builder.rotationDegrees
    val pixelWidthHeightRatio: Float = builder.pixelWidthHeightRatio
    val channelCount: Int = builder.channelCount
    val channelMask: Int = builder.channelMask
    val sampleRate: Int = builder.sampleRate
    val pcmEncoding: Int = builder.pcmEncoding
    val encoderDelay: Int = if (builder.encoderDelay == NO_VALUE) 0 else builder.encoderDelay
    val encoderPadding: Int = if (builder.encoderPadding == NO_VALUE) 0 else builder.encoderPadding
    val accessibilityChannel: Int = builder.accessibilityChannel
    val cryptoType: Int = builder.cryptoType
    val bitrate: Int = if (peakBitrate != NO_VALUE) peakBitrate else averageBitrate
    val initializationData: List<ByteArray> = builder.initializationData ?: emptyList()
    val drmInitData: DrmInitData? = builder.drmInitData

    fun buildUpon(): Builder = Builder(this)

    fun copyWithCryptoType(cryptoType: Int): Format = buildUpon().setCryptoType(cryptoType).build()

    fun getPixelCount(): Int = if (width == NO_VALUE || height == NO_VALUE) NO_VALUE else width * height

    fun initializationDataEquals(other: Format): Boolean =
        initializationData.size == other.initializationData.size &&
            initializationData.indices.all { initializationData[it].contentEquals(other.initializationData[it]) }

    override fun toString(): String =
        "Format($id, $label, $containerMimeType, $sampleMimeType, $codecs, $bitrate, $language, " +
            "[$width, $height, $frameRate], [$channelCount, $sampleRate])"

    override fun equals(other: Any?): Boolean =
        this === other || other is Format && initializationDataEquals(other) &&
            id == other.id &&
            label == other.label &&
            language == other.language &&
            selectionFlags == other.selectionFlags &&
            roleFlags == other.roleFlags &&
            averageBitrate == other.averageBitrate &&
            peakBitrate == other.peakBitrate &&
            codecs == other.codecs &&
            metadata == other.metadata &&
            customData == other.customData &&
            containerMimeType == other.containerMimeType &&
            sampleMimeType == other.sampleMimeType &&
            maxInputSize == other.maxInputSize &&
            subsampleOffsetUs == other.subsampleOffsetUs &&
            width == other.width &&
            height == other.height &&
            frameRate == other.frameRate &&
            rotationDegrees == other.rotationDegrees &&
            pixelWidthHeightRatio == other.pixelWidthHeightRatio &&
            channelCount == other.channelCount &&
            channelMask == other.channelMask &&
            sampleRate == other.sampleRate &&
            pcmEncoding == other.pcmEncoding &&
            encoderDelay == other.encoderDelay &&
            encoderPadding == other.encoderPadding &&
            accessibilityChannel == other.accessibilityChannel &&
            cryptoType == other.cryptoType

    override fun hashCode(): Int {
        var h = 17
        for (v in arrayOf<Any?>(id, sampleMimeType, codecs, averageBitrate, peakBitrate, channelCount, sampleRate, pcmEncoding)) {
            h = 31 * h + v.hashCode()
        }
        return h
    }

    class Builder() {
        internal var id: String? = null
        internal var label: String? = null
        internal var language: String? = null
        internal var selectionFlags: Int = 0
        internal var roleFlags: Int = 0
        internal var averageBitrate: Int = NO_VALUE
        internal var peakBitrate: Int = NO_VALUE
        internal var codecs: String? = null
        internal var metadata: Metadata? = null
        internal var customData: Any? = null
        internal var containerMimeType: String? = null
        internal var sampleMimeType: String? = null
        internal var maxInputSize: Int = NO_VALUE
        internal var subsampleOffsetUs: Long = OFFSET_SAMPLE_RELATIVE
        internal var width: Int = NO_VALUE
        internal var height: Int = NO_VALUE
        internal var frameRate: Float = NO_VALUE.toFloat()
        internal var rotationDegrees: Int = 0
        internal var pixelWidthHeightRatio: Float = 1f
        internal var channelCount: Int = NO_VALUE
        internal var channelMask: Int = NO_VALUE
        internal var sampleRate: Int = NO_VALUE
        internal var pcmEncoding: Int = NO_VALUE
        internal var encoderDelay: Int = 0
        internal var encoderPadding: Int = 0
        internal var accessibilityChannel: Int = NO_VALUE
        internal var cryptoType: Int = C.CRYPTO_TYPE_NONE
        internal var initializationData: List<ByteArray>? = null
        internal var drmInitData: DrmInitData? = null

        internal constructor(f: Format) : this() {
            id = f.id
            label = f.label
            language = f.language
            selectionFlags = f.selectionFlags
            roleFlags = f.roleFlags
            averageBitrate = f.averageBitrate
            peakBitrate = f.peakBitrate
            codecs = f.codecs
            metadata = f.metadata
            customData = f.customData
            containerMimeType = f.containerMimeType
            sampleMimeType = f.sampleMimeType
            maxInputSize = f.maxInputSize
            subsampleOffsetUs = f.subsampleOffsetUs
            width = f.width
            height = f.height
            frameRate = f.frameRate
            rotationDegrees = f.rotationDegrees
            pixelWidthHeightRatio = f.pixelWidthHeightRatio
            channelCount = f.channelCount
            channelMask = f.channelMask
            sampleRate = f.sampleRate
            pcmEncoding = f.pcmEncoding
            encoderDelay = f.encoderDelay
            encoderPadding = f.encoderPadding
            accessibilityChannel = f.accessibilityChannel
            cryptoType = f.cryptoType
            initializationData = f.initializationData
            drmInitData = f.drmInitData
        }

        fun setId(id: String?): Builder = apply { this.id = id }
        fun setLabel(label: String?): Builder = apply { this.label = label }
        fun setLanguage(language: String?): Builder = apply { this.language = language }
        fun setSelectionFlags(selectionFlags: Int): Builder = apply { this.selectionFlags = selectionFlags }
        fun setRoleFlags(roleFlags: Int): Builder = apply { this.roleFlags = roleFlags }
        fun setAverageBitrate(averageBitrate: Int): Builder = apply { this.averageBitrate = averageBitrate }
        fun setPeakBitrate(peakBitrate: Int): Builder = apply { this.peakBitrate = peakBitrate }
        fun setCodecs(codecs: String?): Builder = apply { this.codecs = codecs }
        fun setMetadata(metadata: Metadata?): Builder = apply { this.metadata = metadata }
        fun setCustomData(customData: Any?): Builder = apply { this.customData = customData }
        fun setContainerMimeType(containerMimeType: String?): Builder = apply { this.containerMimeType = MimeTypes.normalizeMimeType(containerMimeType) }
        fun setSampleMimeType(sampleMimeType: String?): Builder = apply { this.sampleMimeType = MimeTypes.normalizeMimeType(sampleMimeType) }
        fun setMaxInputSize(maxInputSize: Int): Builder = apply { this.maxInputSize = maxInputSize }
        fun setSubsampleOffsetUs(subsampleOffsetUs: Long): Builder = apply { this.subsampleOffsetUs = subsampleOffsetUs }
        fun setWidth(width: Int): Builder = apply { this.width = width }
        fun setHeight(height: Int): Builder = apply { this.height = height }
        fun setFrameRate(frameRate: Float): Builder = apply { this.frameRate = frameRate }
        fun setRotationDegrees(rotationDegrees: Int): Builder = apply { this.rotationDegrees = rotationDegrees }
        fun setPixelWidthHeightRatio(pixelWidthHeightRatio: Float): Builder = apply { this.pixelWidthHeightRatio = pixelWidthHeightRatio }
        fun setChannelCount(channelCount: Int): Builder = apply { this.channelCount = channelCount }
        fun setChannelMask(channelMask: Int): Builder = apply { this.channelMask = channelMask }
        fun setSampleRate(sampleRate: Int): Builder = apply { this.sampleRate = sampleRate }
        fun setPcmEncoding(pcmEncoding: Int): Builder = apply { this.pcmEncoding = pcmEncoding }
        fun setEncoderDelay(encoderDelay: Int): Builder = apply { this.encoderDelay = encoderDelay }
        fun setEncoderPadding(encoderPadding: Int): Builder = apply { this.encoderPadding = encoderPadding }
        fun setAccessibilityChannel(accessibilityChannel: Int): Builder = apply { this.accessibilityChannel = accessibilityChannel }
        fun setCryptoType(cryptoType: Int): Builder = apply { this.cryptoType = cryptoType }
        fun setId(id: Int): Builder = apply { this.id = id.toString() }
        fun setInitializationData(initializationData: List<ByteArray>?): Builder = apply { this.initializationData = initializationData }
        fun setDrmInitData(drmInitData: DrmInitData?): Builder = apply { this.drmInitData = drmInitData }

        fun build(): Format = Format(this)
    }

    companion object {
        const val NO_VALUE: Int = -1
        const val OFFSET_SAMPLE_RELATIVE: Long = Long.MAX_VALUE

        fun toLogString(format: Format?): String = format?.toString() ?: "null"
    }
}

/** DRM is never played here (the app has none); the type stands for the parameter. */
class DrmInitData(val schemeType: String?)
