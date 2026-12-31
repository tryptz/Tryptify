package androidx.media3.common

object MimeTypes {
    const val BASE_TYPE_VIDEO: String = "video"
    const val BASE_TYPE_AUDIO: String = "audio"
    const val BASE_TYPE_TEXT: String = "text"
    const val BASE_TYPE_IMAGE: String = "image"
    const val BASE_TYPE_APPLICATION: String = "application"
    const val VIDEO_MP4: String = BASE_TYPE_VIDEO + "/mp4"
    const val VIDEO_QUICK_TIME: String = BASE_TYPE_VIDEO + "/quicktime"
    const val VIDEO_MATROSKA: String = BASE_TYPE_VIDEO + "/x-matroska"
    const val VIDEO_WEBM: String = BASE_TYPE_VIDEO + "/webm"
    const val VIDEO_H263: String = BASE_TYPE_VIDEO + "/3gpp"
    const val VIDEO_H264: String = BASE_TYPE_VIDEO + "/avc"
    const val VIDEO_APV: String = BASE_TYPE_VIDEO + "/apv"
    const val VIDEO_H265: String = BASE_TYPE_VIDEO + "/hevc"
    const val VIDEO_H266: String = BASE_TYPE_VIDEO + "/vvc"
    const val VIDEO_VP8: String = BASE_TYPE_VIDEO + "/x-vnd.on2.vp8"
    const val VIDEO_VP9: String = BASE_TYPE_VIDEO + "/x-vnd.on2.vp9"
    const val VIDEO_AV1: String = BASE_TYPE_VIDEO + "/av01"
    const val VIDEO_MP2T: String = BASE_TYPE_VIDEO + "/mp2t"
    const val VIDEO_MP4V: String = BASE_TYPE_VIDEO + "/mp4v-es"
    const val VIDEO_MPEG: String = BASE_TYPE_VIDEO + "/mpeg"
    const val VIDEO_PS: String = BASE_TYPE_VIDEO + "/mp2p"
    const val VIDEO_MPEG2: String = BASE_TYPE_VIDEO + "/mpeg2"
    const val VIDEO_VC1: String = BASE_TYPE_VIDEO + "/wvc1"
    const val VIDEO_DIVX: String = BASE_TYPE_VIDEO + "/divx"
    const val VIDEO_FLV: String = BASE_TYPE_VIDEO + "/x-flv"
    const val VIDEO_DOLBY_VISION: String = BASE_TYPE_VIDEO + "/dolby-vision"
    const val VIDEO_OGG: String = BASE_TYPE_VIDEO + "/ogg"
    const val VIDEO_AVI: String = BASE_TYPE_VIDEO + "/x-msvideo"
    const val VIDEO_MJPEG: String = BASE_TYPE_VIDEO + "/mjpeg"
    const val VIDEO_MP42: String = BASE_TYPE_VIDEO + "/mp42"
    const val VIDEO_MP43: String = BASE_TYPE_VIDEO + "/mp43"
    const val VIDEO_MV_HEVC: String = BASE_TYPE_VIDEO + "/mv-hevc"
    const val VIDEO_RAW: String = BASE_TYPE_VIDEO + "/raw"
    const val VIDEO_UNKNOWN: String = BASE_TYPE_VIDEO + "/x-unknown"
    const val AUDIO_MP4: String = BASE_TYPE_AUDIO + "/mp4"
    const val AUDIO_AAC: String = BASE_TYPE_AUDIO + "/mp4a-latm"
    const val AUDIO_MATROSKA: String = BASE_TYPE_AUDIO + "/x-matroska"
    const val AUDIO_WEBM: String = BASE_TYPE_AUDIO + "/webm"
    const val AUDIO_MPEG: String = BASE_TYPE_AUDIO + "/mpeg"
    const val AUDIO_MPEG_L1: String = BASE_TYPE_AUDIO + "/mpeg-L1"
    const val AUDIO_MPEG_L2: String = BASE_TYPE_AUDIO + "/mpeg-L2"
    const val AUDIO_MPEGH_MHA1: String = BASE_TYPE_AUDIO + "/mha1"
    const val AUDIO_MPEGH_MHM1: String = BASE_TYPE_AUDIO + "/mhm1"
    const val AUDIO_RAW: String = BASE_TYPE_AUDIO + "/raw"
    const val AUDIO_ALAW: String = BASE_TYPE_AUDIO + "/g711-alaw"
    const val AUDIO_MLAW: String = BASE_TYPE_AUDIO + "/g711-mlaw"
    const val AUDIO_AC3: String = BASE_TYPE_AUDIO + "/ac3"
    const val AUDIO_E_AC3: String = BASE_TYPE_AUDIO + "/eac3"
    const val AUDIO_E_AC3_JOC: String = BASE_TYPE_AUDIO + "/eac3-joc"
    const val AUDIO_AC4: String = BASE_TYPE_AUDIO + "/ac4"
    const val AUDIO_TRUEHD: String = BASE_TYPE_AUDIO + "/true-hd"
    const val AUDIO_DSD: String = BASE_TYPE_AUDIO + "/dsd"
    const val AUDIO_DTS: String = BASE_TYPE_AUDIO + "/vnd.dts"
    const val AUDIO_DTS_HD: String = BASE_TYPE_AUDIO + "/vnd.dts.hd"
    const val AUDIO_DTS_EXPRESS: String = BASE_TYPE_AUDIO + "/vnd.dts.hd;profile=lbr"
    const val AUDIO_DTS_UHD_P2: String = BASE_TYPE_AUDIO + "/vnd.dts.uhd;profile=p2"
    const val AUDIO_VORBIS: String = BASE_TYPE_AUDIO + "/vorbis"
    const val AUDIO_OPUS: String = BASE_TYPE_AUDIO + "/opus"
    const val AUDIO_AMR: String = BASE_TYPE_AUDIO + "/amr"
    const val AUDIO_AMR_NB: String = BASE_TYPE_AUDIO + "/3gpp"
    const val AUDIO_AMR_WB: String = BASE_TYPE_AUDIO + "/amr-wb"
    const val AUDIO_FLAC: String = BASE_TYPE_AUDIO + "/flac"
    const val AUDIO_ALAC: String = BASE_TYPE_AUDIO + "/alac"
    const val AUDIO_MSGSM: String = BASE_TYPE_AUDIO + "/gsm"
    const val AUDIO_OGG: String = BASE_TYPE_AUDIO + "/ogg"
    const val AUDIO_WAV: String = BASE_TYPE_AUDIO + "/wav"
    const val AUDIO_MIDI: String = BASE_TYPE_AUDIO + "/midi"
    const val AUDIO_IAMF: String = BASE_TYPE_AUDIO + "/iamf"
    const val AUDIO_EXOPLAYER_MIDI: String = BASE_TYPE_AUDIO + "/x-exoplayer-midi"
    const val AUDIO_UNKNOWN: String = BASE_TYPE_AUDIO + "/x-unknown"
    const val TEXT_VTT: String = BASE_TYPE_TEXT + "/vtt"
    const val TEXT_SSA: String = BASE_TYPE_TEXT + "/x-ssa"
    const val TEXT_UNKNOWN: String = BASE_TYPE_TEXT + "/x-unknown"
    const val APPLICATION_MP4: String = BASE_TYPE_APPLICATION + "/mp4"
    const val APPLICATION_WEBM: String = BASE_TYPE_APPLICATION + "/webm"
    const val APPLICATION_MATROSKA: String = BASE_TYPE_APPLICATION + "/x-matroska"
    const val APPLICATION_MPD: String = BASE_TYPE_APPLICATION + "/dash+xml"
    const val APPLICATION_M3U8: String = BASE_TYPE_APPLICATION + "/x-mpegURL"
    const val APPLICATION_SS: String = BASE_TYPE_APPLICATION + "/vnd.ms-sstr+xml"
    const val APPLICATION_ID3: String = BASE_TYPE_APPLICATION + "/id3"
    const val APPLICATION_CEA608: String = BASE_TYPE_APPLICATION + "/cea-608"
    const val APPLICATION_CEA708: String = BASE_TYPE_APPLICATION + "/cea-708"
    const val APPLICATION_SUBRIP: String = BASE_TYPE_APPLICATION + "/x-subrip"
    const val APPLICATION_TTML: String = BASE_TYPE_APPLICATION + "/ttml+xml"
    const val APPLICATION_TX3G: String = BASE_TYPE_APPLICATION + "/x-quicktime-tx3g"
    const val APPLICATION_MP4VTT: String = BASE_TYPE_APPLICATION + "/x-mp4-vtt"
    const val APPLICATION_MP4CEA608: String = BASE_TYPE_APPLICATION + "/x-mp4-cea-608"
    const val APPLICATION_RAWCC: String = BASE_TYPE_APPLICATION + "/x-rawcc"
    const val APPLICATION_VOBSUB: String = BASE_TYPE_APPLICATION + "/vobsub"
    const val APPLICATION_PGS: String = BASE_TYPE_APPLICATION + "/pgs"
    const val APPLICATION_SCTE35: String = BASE_TYPE_APPLICATION + "/x-scte35"
    const val APPLICATION_SDP: String = BASE_TYPE_APPLICATION + "/sdp"
    const val APPLICATION_CAMERA_MOTION: String = BASE_TYPE_APPLICATION + "/x-camera-motion"
    const val APPLICATION_META: String = BASE_TYPE_APPLICATION + "/meta"
    const val APPLICATION_ITUT_T35: String = BASE_TYPE_APPLICATION + "/x-itut-t35"
    const val APPLICATION_DEPTH_METADATA: String = BASE_TYPE_APPLICATION + "/x-depth-metadata"
    const val APPLICATION_EMSG: String = BASE_TYPE_APPLICATION + "/x-emsg"
    const val APPLICATION_DVBSUBS: String = BASE_TYPE_APPLICATION + "/dvbsubs"
    const val APPLICATION_EXIF: String = BASE_TYPE_APPLICATION + "/x-exif"
    const val APPLICATION_ICY: String = BASE_TYPE_APPLICATION + "/x-icy"
    const val APPLICATION_AIT: String = BASE_TYPE_APPLICATION + "/vnd.dvb.ait"
    const val APPLICATION_RTSP: String = BASE_TYPE_APPLICATION + "/x-rtsp"
    const val APPLICATION_MEDIA3_CUES: String = BASE_TYPE_APPLICATION + "/x-media3-cues"
    const val APPLICATION_EXTERNALLY_LOADED_IMAGE: String = BASE_TYPE_APPLICATION + "/x-image-uri"
    const val IMAGE_JPEG: String = BASE_TYPE_IMAGE + "/jpeg"
    const val IMAGE_JPEG_R: String = BASE_TYPE_IMAGE + "/jpeg_r"
    const val IMAGE_PNG: String = BASE_TYPE_IMAGE + "/png"
    const val IMAGE_HEIF: String = BASE_TYPE_IMAGE + "/heif"
    const val IMAGE_HEIC: String = BASE_TYPE_IMAGE + "/heic"
    const val IMAGE_AVIF: String = BASE_TYPE_IMAGE + "/avif"
    const val IMAGE_BMP: String = BASE_TYPE_IMAGE + "/bmp"
    const val IMAGE_WEBP: String = BASE_TYPE_IMAGE + "/webp"
    const val IMAGE_RAW: String = BASE_TYPE_IMAGE + "/raw"
    const val CODEC_E_AC3_JOC: String = "ec+3"

    fun isAudio(mimeType: String?): Boolean = BASE_TYPE_AUDIO == getTopLevelType(mimeType)

    fun isVideo(mimeType: String?): Boolean = BASE_TYPE_VIDEO == getTopLevelType(mimeType)

    fun isImage(mimeType: String?): Boolean = BASE_TYPE_IMAGE == getTopLevelType(mimeType)

    fun isText(mimeType: String?): Boolean = when (mimeType) {
        APPLICATION_MEDIA3_CUES, APPLICATION_CEA608, APPLICATION_CEA708, APPLICATION_MP4CEA608, APPLICATION_SUBRIP,
        APPLICATION_TTML, APPLICATION_TX3G, APPLICATION_MP4VTT, APPLICATION_RAWCC, APPLICATION_VOBSUB,
        APPLICATION_PGS, APPLICATION_DVBSUBS -> true
        else -> BASE_TYPE_TEXT == getTopLevelType(mimeType)
    }

    fun getTrackType(mimeType: String?): Int = when {
        mimeType.isNullOrEmpty() -> C.TRACK_TYPE_UNKNOWN
        isAudio(mimeType) -> C.TRACK_TYPE_AUDIO
        isVideo(mimeType) -> C.TRACK_TYPE_VIDEO
        isText(mimeType) -> C.TRACK_TYPE_TEXT
        isImage(mimeType) -> C.TRACK_TYPE_IMAGE
        mimeType == APPLICATION_ID3 || mimeType == APPLICATION_EMSG || mimeType == APPLICATION_SCTE35 ||
            mimeType == APPLICATION_ICY -> C.TRACK_TYPE_METADATA
        else -> C.TRACK_TYPE_UNKNOWN
    }

    fun getTrackTypeOfCodec(codec: String): Int = getTrackType(getMediaMimeType(codec))

    fun getAudioMediaMimeType(codecs: String?): String? =
        codecs?.split(",")?.firstNotNullOfOrNull { c -> getMediaMimeType(c)?.takeIf(::isAudio) }

    fun getMediaMimeType(codec: String?): String? {
        val c = codec?.trim()?.lowercase() ?: return null
        return when {
            c.startsWith("avc1") || c.startsWith("avc3") -> VIDEO_H264
            c.startsWith("hev1") || c.startsWith("hvc1") -> VIDEO_H265
            c.startsWith("av01") -> VIDEO_AV1
            c.startsWith("vp9") || c.startsWith("vp09") -> VIDEO_VP9
            c.startsWith("vp8") || c.startsWith("vp08") -> VIDEO_VP8
            c.startsWith("mp4a") -> {
                val object_ = c.removePrefix("mp4a.").substringBefore('.').takeIf { c.startsWith("mp4a.") && it.length == 2 }
                object_?.toIntOrNull(16)?.let(::getMimeTypeFromMp4ObjectType) ?: AUDIO_AAC
            }
            c.startsWith("mha1") -> AUDIO_MPEGH_MHA1
            c.startsWith("mhm1") -> AUDIO_MPEGH_MHM1
            c.startsWith("ac-3") || c.startsWith("dac3") -> AUDIO_AC3
            c.startsWith("ec-3") || c.startsWith("dec3") -> AUDIO_E_AC3
            c.startsWith(CODEC_E_AC3_JOC) -> AUDIO_E_AC3_JOC
            c.startsWith("ac-4") || c.startsWith("dac4") -> AUDIO_AC4
            c.startsWith("dtsc") -> AUDIO_DTS
            c.startsWith("dtse") -> AUDIO_DTS_EXPRESS
            c.startsWith("dtsh") || c.startsWith("dtsl") -> AUDIO_DTS_HD
            c.startsWith("dtsx") -> AUDIO_DTS_UHD_P2
            c.startsWith("opus") -> AUDIO_OPUS
            c.startsWith("vorbis") -> AUDIO_VORBIS
            c.startsWith("flac") -> AUDIO_FLAC
            c.startsWith("alac") -> AUDIO_ALAC
            else -> null
        }
    }

    fun getMimeTypeFromMp4ObjectType(objectType: Int): String? = when (objectType) {
        0x20 -> VIDEO_MP4V
        0x21 -> VIDEO_H264
        0x23 -> VIDEO_H265
        0x69, 0x6B -> AUDIO_MPEG
        0x40, 0x66, 0x67, 0x68 -> AUDIO_AAC
        0xA5 -> AUDIO_AC3
        0xA6 -> AUDIO_E_AC3
        0xA9, 0xAC -> AUDIO_DTS
        0xAA, 0xAB -> AUDIO_DTS_HD
        0xAD -> AUDIO_OPUS
        0xAE -> AUDIO_AC4
        0xDD -> AUDIO_VORBIS
        else -> null
    }

    fun normalizeMimeType(mimeType: String?): String? = when (val m = mimeType?.lowercase()) {
        "audio/x-flac" -> AUDIO_FLAC
        "audio/mp3" -> AUDIO_MPEG
        "audio/x-wav" -> AUDIO_WAV
        "audio/mpeg-l1" -> AUDIO_MPEG_L1
        "audio/mpeg-l2" -> AUDIO_MPEG_L2
        "application/x-mpegurl" -> APPLICATION_M3U8
        else -> m
    }

    private fun getTopLevelType(mimeType: String?): String? {
        val slash = mimeType?.indexOf('/') ?: return null
        return if (slash < 0) null else mimeType.substring(0, slash)
    }
}
