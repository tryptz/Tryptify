// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

/**
 * The speech models offered for transcribing lyrics: whisper.cpp's own
 * quantised builds of OpenAI's Whisper, all multilingual, as published at
 * huggingface.co/ggerganov/whisper.cpp. Each is checked against its size and
 * SHA-256 (as that repository lists them) before it is used, so a broken or
 * altered download is never loaded.
 */
enum class WhisperModel(
    val file: String,
    val bytes: Long,
    val sha256: String,
    /** Phones with less memory than this are warned that it may not fit. */
    val minRamBytes: Long,
) {
    TINY("ggml-tiny-q5_1.bin", 32_152_673, "818710568da3ca15689e31a743197b520007872ff9576237bda97bd1b469c3d7", 2L shl 30),
    BASE("ggml-base-q5_1.bin", 59_707_625, "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898", 3L shl 30),
    SMALL("ggml-small-q5_1.bin", 190_085_487, "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb", 4L shl 30),
    LARGE_TURBO("ggml-large-v3-turbo-q5_0.bin", 574_041_195, "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2", 6L shl 30),
    ;

    val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$file"

    companion object {
        val DEFAULT = BASE
    }
}

/** A model's alignment heads, by the code whisper_bridge.h reads. */
enum class AlignmentHeads(val code: Int) {
    NONE(0), TINY_EN(1), TINY(2), BASE_EN(3), BASE(4), SMALL_EN(5), SMALL(6),
    MEDIUM_EN(7), MEDIUM(8), LARGE_V3(9), LARGE_V3_TURBO(10),
}

/** Rules around running a model. Pure, so they are held by JVM tests. */
object WhisperRules {
    /** The longest song transcribed: half an hour. */
    const val MAX_SONG_US = 30L * 60 * 1_000_000

    /** A model file starts with whisper.cpp's magic number, 0x67676d6c, little-endian: "lmgg". */
    fun looksLikeModel(header: ByteArray): Boolean =
        header.size >= 4 && header[0] == 0x6c.toByte() && header[1] == 0x6d.toByte() &&
            header[2] == 0x67.toByte() && header[3] == 0x67.toByte()

    /**
     * Threads to run on: half the cores, between two and four. A phone's
     * fast cores are about half of them, and threads on the slow ones only
     * hold the fast ones up.
     */
    fun threads(cores: Int): Int = (cores / 2).coerceIn(2, 4)

    /**
     * Which of a model's attention heads follow the sound as it writes, told
     * from its file's first [HEADER_BYTES]: whisper.cpp's presets for each
     * Whisper size, which differ in vocabulary (English-only or not), layers
     * and mel bands. With them every word is timed in the same pass by where
     * the model listened (whisper_bridge.h). Large v1 and v2 share a shape
     * but not their heads, and other models (distilled ones) have no preset:
     * those get [AlignmentHeads.NONE], and the model's own time guesses.
     */
    fun alignmentHeads(header: ByteArray): AlignmentHeads {
        if (header.size < HEADER_BYTES || !looksLikeModel(header)) return AlignmentHeads.NONE
        val fields = java.nio.ByteBuffer.wrap(header, 4, HEADER_BYTES - 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        // n_vocab, n_audio_ctx, n_audio_state, n_audio_head, n_audio_layer,
        // n_text_ctx, n_text_state, n_text_head, n_text_layer, n_mels, ftype
        val h = IntArray(11) { fields.int }
        val english = h[0] == ENGLISH_VOCAB
        val shape = Triple(h[2], h[4], h[8])
        return when {
            shape == Triple(384, 4, 4) -> if (english) AlignmentHeads.TINY_EN else AlignmentHeads.TINY
            shape == Triple(512, 6, 6) -> if (english) AlignmentHeads.BASE_EN else AlignmentHeads.BASE
            shape == Triple(768, 12, 12) -> if (english) AlignmentHeads.SMALL_EN else AlignmentHeads.SMALL
            shape == Triple(1024, 24, 24) -> if (english) AlignmentHeads.MEDIUM_EN else AlignmentHeads.MEDIUM
            shape == Triple(1280, 32, 32) && h[9] == 128 -> AlignmentHeads.LARGE_V3
            shape == Triple(1280, 32, 4) && h[9] == 128 -> AlignmentHeads.LARGE_V3_TURBO
            else -> AlignmentHeads.NONE
        }
    }

    /** A model file's magic number and hyperparameters. */
    const val HEADER_BYTES = 48
    private const val ENGLISH_VOCAB = 51864

    /**
     * Language codes offered; "auto" lets the model tell. The app's own
     * languages and the most sung others.
     */
    val LANGUAGES = listOf("auto", "en", "ja", "ko", "zh", "es", "pt", "fr", "de", "it", "tr", "ru", "id")
}

/**
 * The transcript as the native bridge writes it (whisper_bridge.h): one
 * record a line, tab-separated, times in microseconds — `S start end text`
 * for a segment, `W start end text` for each of its words. Read leniently: the
 * bytes are UTF-8 except where a model split a character, which reads as a
 * replacement character rather than failing.
 */
object WhisperTranscript {
    fun parse(bytes: ByteArray): List<TranscriptSegment> {
        val segments = mutableListOf<TranscriptSegment>()
        var current: TranscriptSegment? = null
        val words = mutableListOf<TranscriptWord>()
        fun close() {
            current?.let { segments += it.copy(words = words.toList()) }
            words.clear()
        }
        for (line in String(bytes, Charsets.UTF_8).split('\n')) {
            val fields = line.split('\t')
            when (fields[0]) {
                "S" -> if (fields.size >= 4) {
                    val start = fields[1].toLongOrNull() ?: continue
                    val end = fields[2].toLongOrNull() ?: continue
                    close()
                    current = TranscriptSegment(start, end, fields.drop(3).joinToString(" "))
                }
                "W" -> if (current != null && fields.size >= 4) {
                    val start = fields[1].toLongOrNull() ?: continue
                    val end = fields[2].toLongOrNull() ?: continue
                    words += TranscriptWord(fields.drop(3).joinToString(" "), start, maxOf(start, end))
                }
            }
        }
        close()
        return segments
    }
}
