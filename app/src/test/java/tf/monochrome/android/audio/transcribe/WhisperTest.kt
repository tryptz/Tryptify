// SPDX-License-Identifier: GPL-3.0-or-later

package tf.monochrome.android.audio.transcribe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Test

class WhisperTest {
    @Test
    fun `every model is a whisper cpp build, pinned by size and sha-256, over https`() {
        for (m in WhisperModel.entries) {
            assertTrue(m.file.startsWith("ggml-") && m.file.endsWith(".bin"))
            assertTrue(m.url.startsWith("https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"))
            assertTrue(m.bytes > 10_000_000)
            assertTrue(Regex("[0-9a-f]{64}").matches(m.sha256))
        }
        assertEquals(WhisperModel.entries.size, WhisperModel.entries.map { it.sha256 }.toSet().size)
        // Larger models want more memory, never less.
        assertEquals(WhisperModel.entries.sortedBy { it.bytes }, WhisperModel.entries.sortedBy { it.minRamBytes })
    }

    @Test
    fun `a model file starts with whisper cpp's magic number`() {
        assertTrue(WhisperRules.looksLikeModel(byteArrayOf(0x6c, 0x6d, 0x67, 0x67, 0x00)))
        assertFalse(WhisperRules.looksLikeModel("RIFF".toByteArray()))
        assertFalse(WhisperRules.looksLikeModel(byteArrayOf(0x6c, 0x6d)))
    }

    @Test
    fun `threads are half the cores, two to four`() {
        assertEquals(2, WhisperRules.threads(1))
        assertEquals(2, WhisperRules.threads(4))
        assertEquals(3, WhisperRules.threads(6))
        assertEquals(4, WhisperRules.threads(8))
        assertEquals(4, WhisperRules.threads(12))
    }

    @Test
    fun `the bridge's transcript reads back as segments with their words`() {
        // As whisper_bridge.cpp wrote it for the JFK recording (host test, Base).
        val raw = "S\t0\t10640000\t And so my fellow Americans ask not\n" +
            "W\t0\t520000\t And\nW\t520000\t860000\t so\nW\t860000\t1200000\t my\nW\t1200000\t1600000\t fellow\n" +
            "W\t1600000\t2320000\t Americans\nW\t2320000\t3820000\t ask\nW\t3820000\t4200000\t not\n" +
            "S\t10640000\t12000000\t Thank you.\nW\t10640000\t11000000\t Thank\nW\t11000000\t11400000\t you.\n"
        val segments = WhisperTranscript.parse(raw.toByteArray())
        assertEquals(2, segments.size)
        assertEquals(" And so my fellow Americans ask not", segments[0].text)
        assertEquals(7, segments[0].words.size)
        assertEquals(1_600_000L, segments[0].words[4].startUs)
        assertEquals(2_320_000L, segments[0].words[4].endUs)
        val line = TranscriptLyrics.lines(segments).first()
        assertEquals("And so my fellow Americans ask not", line.text)
        // The player puts a space between words: they spell the line.
        assertEquals(line.text, line.words.joinToString(" ") { it.text })
        assertEquals(0L, line.words.first().startMs)
        assertEquals(1_600L, line.words[4].startMs)
    }

    /** A whisper.cpp model file's first 48 bytes: magic number, then its shape. */
    private fun header(vocab: Int, audioState: Int, audioLayers: Int, textLayers: Int, mels: Int = 80): ByteArray {
        val b = ByteBuffer.allocate(WhisperRules.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        b.put(byteArrayOf(0x6c, 0x6d, 0x67, 0x67))
        for (v in intArrayOf(vocab, 1500, audioState, audioState / 64, audioLayers, 448, audioState, audioState / 64, textLayers, mels, 9)) b.putInt(v)
        return b.array()
    }

    @Test
    fun `a model's alignment heads are told from its shape`() {
        assertEquals(AlignmentHeads.TINY, WhisperRules.alignmentHeads(header(51865, 384, 4, 4)))
        assertEquals(AlignmentHeads.TINY_EN, WhisperRules.alignmentHeads(header(51864, 384, 4, 4)))
        assertEquals(AlignmentHeads.BASE, WhisperRules.alignmentHeads(header(51865, 512, 6, 6)))
        assertEquals(AlignmentHeads.SMALL_EN, WhisperRules.alignmentHeads(header(51864, 768, 12, 12)))
        assertEquals(AlignmentHeads.MEDIUM, WhisperRules.alignmentHeads(header(51865, 1024, 24, 24)))
        assertEquals(AlignmentHeads.LARGE_V3, WhisperRules.alignmentHeads(header(51866, 1280, 32, 32, mels = 128)))
        assertEquals(AlignmentHeads.LARGE_V3_TURBO, WhisperRules.alignmentHeads(header(51866, 1280, 32, 4, mels = 128)))
        // Large v1 and v2 look alike but listen with different heads; a
        // distilled model has a decoder of its own.
        assertEquals(AlignmentHeads.NONE, WhisperRules.alignmentHeads(header(51865, 1280, 32, 32)))
        assertEquals(AlignmentHeads.NONE, WhisperRules.alignmentHeads(header(51866, 1280, 32, 2, mels = 128)))
        // Not a model, or too short to tell.
        assertEquals(AlignmentHeads.NONE, WhisperRules.alignmentHeads("RIFF".toByteArray() + ByteArray(44)))
        assertEquals(AlignmentHeads.NONE, WhisperRules.alignmentHeads(header(51865, 384, 4, 4).copyOf(20)))
    }

    @Test
    fun `the models offered all have alignment heads`() {
        // As their files begin: Tiny's and Base's as read from the downloaded
        // files, Small's and Large Turbo's by Whisper's published sizes.
        val shapes = mapOf(
            WhisperModel.TINY to header(51865, 384, 4, 4),
            WhisperModel.BASE to header(51865, 512, 6, 6),
            WhisperModel.SMALL to header(51865, 768, 12, 12),
            WhisperModel.LARGE_TURBO to header(51866, 1280, 32, 4, mels = 128),
        )
        assertEquals(WhisperModel.entries.toSet(), shapes.keys)
        for ((_, h) in shapes) assertTrue(WhisperRules.alignmentHeads(h) != AlignmentHeads.NONE)
        // The codes whisper_bridge.cpp reads: distinct, NONE is 0.
        assertEquals(0, AlignmentHeads.NONE.code)
        assertEquals(AlignmentHeads.entries.size, AlignmentHeads.entries.map { it.code }.toSet().size)
        assertEquals((0..10).toList(), AlignmentHeads.entries.map { it.code })
    }

    @Test
    fun `a character split by the model reads as a replacement, not a failure`() {
        // "愛" is E6 84 9B; a segment ending part-way through it.
        val raw = "S\t0\t1000000\t ".toByteArray() + byteArrayOf(0xE6.toByte(), 0x84.toByte()) + "\n".toByteArray()
        val segments = WhisperTranscript.parse(raw)
        assertEquals(1, segments.size)
        assertTrue(segments[0].text.contains('�'))
    }

    @Test
    fun `stray or broken records are skipped`() {
        val raw = "W\t5\t9\torphan word\nS\tx\t1\tbad time\nS\t0\t1000\tgood\nW\tnope\t9\tword\nW\t5\tnope\tword\nW\t5\tno end\nQ\tunknown\n"
        val segments = WhisperTranscript.parse(raw.toByteArray())
        assertEquals(listOf("good"), segments.map { it.text })
        assertTrue(segments[0].words.isEmpty())
    }

    @Test
    fun `the languages offered are whisper's codes, detect first`() {
        assertEquals("auto", WhisperRules.LANGUAGES.first())
        assertEquals(WhisperRules.LANGUAGES.size, WhisperRules.LANGUAGES.toSet().size)
        // Every language the app itself is in can be asked for.
        for (code in listOf("en", "zh", "ja", "fr", "es", "tr", "de", "it")) assertTrue(code, code in WhisperRules.LANGUAGES)
        assertTrue(WhisperRules.LANGUAGES.drop(1).all { Regex("[a-z]{2}").matches(it) })
    }
}
