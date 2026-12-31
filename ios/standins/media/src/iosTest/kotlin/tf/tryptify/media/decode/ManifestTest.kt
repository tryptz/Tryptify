package tf.tryptify.media.decode

import androidx.media3.common.C
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ManifestTest {
    private fun dash(text: String, at: String = "https://a.example/x/m.mpd") = DashManifest.parse(text.encodeToByteArray(), at)

    @Test
    fun aTimelineWithRepeats() {
        // The shape of TIDAL's.
        val plan = dash(
            """<?xml version='1.0' encoding='UTF-8'?><MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT10S">
            <Period id="0"><AdaptationSet id="0" contentType="audio" mimeType="audio/mp4"><Representation id="0" codecs="flac" bandwidth="1500000" audioSamplingRate="44100">
            <SegmentTemplate timescale="44100" initialization="https://c.example/0.mp4?t=a&amp;b=1" media="https://c.example/${'$'}Number${'$'}.mp4?t=a&amp;b=1" startNumber="1">
            <SegmentTimeline><S d="176128" r="1"/><S d="88744"/></SegmentTimeline></SegmentTemplate></Representation></AdaptationSet></Period></MPD>""",
        )
        assertEquals(3, plan.segments.size)
        assertEquals("https://c.example/3.mp4?t=a&b=1", plan.segments[2].piece.address)
        assertEquals("https://c.example/0.mp4?t=a&b=1", plan.segments[0].init!!.address)
        assertEquals(352256L * 1_000_000 / 44100, plan.segments[2].startUs)
        assertEquals(0L, plan.segments[2].offsetUs)
        assertEquals(10_000_000L, plan.durationUs)
        assertEquals(1_500_000, plan.bitrate)
    }

    @Test
    fun aTemplateByDuration() {
        val plan = dash(
            """<MPD mediaPresentationDuration="PT5.5S"><BaseURL>sound/</BaseURL><Period><AdaptationSet mimeType="video/mp4"><Representation id="v" bandwidth="9000000"/></AdaptationSet>
            <AdaptationSet mimeType="audio/webm"><SegmentTemplate media="${'$'}RepresentationID${'$'}-${'$'}Number%03d${'$'}.webm" initialization="${'$'}RepresentationID${'$'}.init" duration="2000" timescale="1000" startNumber="0"/>
            <Representation id="low" bandwidth="64000"/><Representation id="high" bandwidth="160000"/></AdaptationSet></Period></MPD>""",
        )
        assertEquals(listOf("high-000", "high-001", "high-002").map { "https://a.example/x/sound/$it.webm" }, plan.segments.map { it.piece.address })
        assertEquals("https://a.example/x/sound/high.init", plan.segments[0].init!!.address)
    }

    @Test
    fun aSegmentListWithRanges() {
        val plan = dash(
            """<MPD mediaPresentationDuration="PT4S"><Period><AdaptationSet mimeType="audio/mp4"><Representation id="a" bandwidth="1"><BaseURL>one.mp4</BaseURL>
            <SegmentList timescale="1" duration="2"><Initialization range="0-99"/><SegmentURL mediaRange="100-299"/><SegmentURL mediaRange="300-499"/></SegmentList></Representation></AdaptationSet></Period></MPD>""",
        )
        assertEquals(Piece("https://a.example/x/one.mp4", 0, 100), plan.segments[0].init)
        assertEquals(Piece("https://a.example/x/one.mp4", 300, 200), plan.segments[1].piece)
        assertEquals(2_000_000L, plan.segments[1].startUs)
    }

    @Test
    fun oneWholeFileIsReadAsOne() {
        val e = assertFailsWith<Elsewhere> {
            dash("""<MPD><Period duration="PT4S"><AdaptationSet mimeType="audio/mp4"><Representation id="a" bandwidth="1"><BaseURL>one.mp4</BaseURL><SegmentBase indexRange="1-2"/></Representation></AdaptationSet></Period></MPD>""")
        }
        assertEquals("https://a.example/x/one.mp4", e.address)
        assertNull(e.mimeType)
    }

    @Test
    fun patternsAndDurations() {
        assertEquals("a$-b-00042-7-9", DashManifest.fill("a$$-${'$'}RepresentationID${'$'}-${'$'}Number%05d${'$'}-${'$'}Time${'$'}-${'$'}Bandwidth${'$'}", "b", "9", 42, 7))
        assertEquals(3_723_500_000L, DashManifest.duration("PT1H2M3.5S"))
        assertEquals(86_400_000_000L, DashManifest.duration("P1D"))
        assertNull(DashManifest.duration(""))
        assertNull(DashManifest.duration("PT"))
    }

    @Test
    fun aMediaPlaylist() {
        val plan = HlsPlaylists.parse(
            "#EXTM3U\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:7\n#EXT-X-MAP:URI=\"i.mp4\",BYTERANGE=\"10@5\"\n#EXT-X-KEY:METHOD=AES-128,URI=\"k,1.bin\"\n" +
                "#EXTINF:3.5,\r\n#EXT-X-BYTERANGE:100@20\na.ts\n#EXTINF:4,\n#EXT-X-BYTERANGE:50\na.ts\n#EXT-X-KEY:METHOD=NONE\n#EXTINF:1.25,\n/b.ts\n#EXT-X-ENDLIST\n",
            "https://a.example/x/m.m3u8",
        )
        assertEquals(listOf(7L, 8L, 9L), plan.segments.map { it.number })
        assertEquals(Piece("https://a.example/x/a.ts", 20, 100), plan.segments[0].piece)
        assertEquals(Piece("https://a.example/x/a.ts", 120, 50), plan.segments[1].piece)
        assertEquals(Piece("https://a.example/b.ts"), plan.segments[2].piece)
        assertEquals(Piece("https://a.example/x/i.mp4", 5, 10), plan.segments[0].init)
        assertEquals("https://a.example/x/k,1.bin", plan.segments[1].lock!!.keyAddress)
        assertEquals(8, plan.segments[1].lock!!.iv!![15].toInt())  // the segment's own number
        assertNull(plan.segments[2].lock)
        assertEquals(8_750_000L, plan.durationUs)
        assertEquals(7_500_000L, plan.segments[2].startUs)
        assertTrue(!plan.live)
    }

    @Test
    fun aBroadcast() {
        val plan = HlsPlaylists.parse("#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6,\na.aac\n", "https://a.example/m.m3u8")
        assertTrue(plan.live)
        assertEquals(C.TIME_UNSET, plan.durationUs)
        assertEquals(6_000_000L, plan.refreshUs)
    }

    @Test
    fun theBestSoundOfAMaster() {
        val master = "#EXTM3U\n#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"hi\",NAME=\"x\",DEFAULT=YES,URI=\"hi.m3u8\"\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=64000,CODECS=\"mp4a.40.2\"\nlow.m3u8\n" +
            "#EXT-X-STREAM-INF:BANDWIDTH=5000000,CODECS=\"avc1.64001f,mp4a.40.2\",RESOLUTION=1x1\nvideo.m3u8\n"
        assertEquals("https://a.example/low.m3u8", HlsPlaylists.choose(master, "https://a.example/m.m3u8"))
        val grouped = master + "#EXT-X-STREAM-INF:BANDWIDTH=6000000,AUDIO=\"hi\",CODECS=\"avc1.64001f,mp4a.40.2\"\nboth.m3u8\n"
        assertEquals("https://a.example/hi.m3u8", HlsPlaylists.choose(grouped, "https://a.example/m.m3u8"))
        assertNull(HlsPlaylists.choose("#EXTM3U\n#EXTINF:1,\na.ts\n", "https://a.example/m.m3u8"))
    }

    @Test
    fun namesOfOldStations() {
        assertEquals("Björk", NativeSession.text("Björk".encodeToByteArray()))
        assertEquals("Bj\u00F6rk", NativeSession.text(byteArrayOf(0x42, 0x6A, 0xF6.toByte(), 0x72, 0x6B)))
    }
}
