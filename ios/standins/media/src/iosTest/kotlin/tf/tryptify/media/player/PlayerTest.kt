package tf.tryptify.media.player

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import java.io.IOException
import java.nio.ByteBuffer
import platform.Foundation.NSDate
import platform.Foundation.NSRunLoop
import platform.Foundation.dateWithTimeIntervalSinceNow
import platform.Foundation.runUntilDate
import tf.tryptify.media.PcmFormat
import tf.tryptify.media.PcmRequest
import tf.tryptify.media.PcmSource
import kotlin.concurrent.Volatile
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The player with a song made of numbers and a sink that plays at once what it is given. */
class PlayerTest {

    /** "song:<ms>" is that long; "bad:" does not open. Each sample is its frame's number. */
    private class Song : PcmSource {
        override var listener: PcmSource.Listener? = null
        private var frames = 0L
        private var at = 0L
        override lateinit var format: PcmFormat

        override fun open(request: PcmRequest): PcmFormat {
            if (request.uri.startsWith("bad:")) throw androidx.media3.common.ParserException.createForMalformedContainer("bad", null)
            if (request.uri.startsWith("gone:")) throw java.io.FileNotFoundException("gone")
            val ms = request.uri.substringAfter(":").toLong()
            frames = ms * RATE / 1000
            format = PcmFormat(RATE, 1, C.ENCODING_PCM_16BIT, durationUs = ms * 1000, decoderName = "test")
            return format
        }

        override fun read(into: ByteBuffer): Int {
            if (at >= frames) return PcmSource.READ_END
            val n = minOf(into.remaining() / 2L, frames - at).toInt()
            repeat(n) { into.putShort((at++ % 30_000).toShort()) }
            return n
        }

        override fun seekTo(positionUs: Long): Long {
            at = positionUs * RATE / 1_000_000
            return at * 1_000_000 / RATE
        }

        override val bufferedPositionUs: Long get() = C.TIME_END_OF_SOURCE
        override fun cancel() {}
        override fun close() {}
    }

    /** Takes sound at most [speed] times as fast as it would be heard. */
    private class Sink(private val speed: Int = 20) : AudioSink {
        @Volatile var taken = 0L
        private var startUs = Long.MIN_VALUE
        private var playedUs = 0L
        private var since = 0L
        private var playing = false
        private var writtenUs = 0L
        private var params = PlaybackParameters.DEFAULT
        private var ended = false

        private fun now() = android.os.SystemClock.elapsedRealtimeNanos() / 1000
        private fun advance() {
            val t = now()
            if (playing) playedUs = minOf(writtenUs, playedUs + (t - since) * speed)
            since = t
        }

        override fun setListener(listener: AudioSink.Listener) {}
        override fun supportsFormat(format: Format) = true
        override fun getFormatSupport(format: Format) = AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
        override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
            advance()
            return if (startUs == Long.MIN_VALUE) AudioSink.CURRENT_POSITION_NOT_SET else startUs + playedUs
        }

        override fun configure(audioSinkConfig: AudioSink.AudioSinkConfig) {}
        override fun play() { advance(); playing = true }
        override fun pause() { advance(); playing = false }
        override fun handleDiscontinuity() {}
        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            advance()
            if (startUs == Long.MIN_VALUE) startUs = presentationTimeUs
            if (writtenUs - playedUs > 500_000) return false
            assertTrue(kotlin.math.abs(presentationTimeUs - (startUs + writtenUs)) < 50, "sound does not join")
            val frames = buffer.remaining() / 2
            writtenUs += frames * 1_000_000L / RATE
            taken += frames
            buffer.position(buffer.limit())
            ended = false
            return true
        }

        override fun playToEndOfStream() { ended = true }
        override fun isEnded(): Boolean { advance(); return ended && !hasPendingData() }
        override fun hasPendingData(): Boolean { advance(); return writtenUs > playedUs }
        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) { params = playbackParameters }
        override fun getPlaybackParameters() = params
        override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {}
        override fun getSkipSilenceEnabled() = false
        override fun setAudioAttributes(audioAttributes: AudioAttributes) {}
        override fun getAudioAttributes(): AudioAttributes? = null
        override fun setAudioSessionId(audioSessionId: Int) {}
        override fun setVolume(volume: Float) {}
        override fun flush() { startUs = Long.MIN_VALUE; playedUs = 0; writtenUs = 0; ended = false; since = now() }
        override fun reset() { flush(); playing = false }
    }

    private class Log : Player.Listener {
        val told = ArrayList<String>()
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { told += "item ${mediaItem?.mediaId} $reason" }
        override fun onPlaybackStateChanged(playbackState: Int) { told += "state $playbackState" }
        override fun onIsPlayingChanged(isPlaying: Boolean) { told += "playing $isPlaying" }
        override fun onPlayerError(error: PlaybackException) { told += "error ${error.errorCodeName}" }
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            told += "jump $reason ${oldPosition.mediaItem?.mediaId}@${oldPosition.positionMs}>${newPosition.mediaItem?.mediaId}@${newPosition.positionMs}"
        }
    }

    private val sink = Sink()
    private lateinit var player: ExoPlayer
    private lateinit var log: Log

    @BeforeTest
    fun setUp() {
        // The player asks for the app's context, as on Android, and a test has no app.
        tf.tryptify.android.IosHost.start { android.app.Application() }
        Parts.pcmSource = { Song() }
        Parts.keepAwake = {}
        val nothing = DataSource.Factory { throw IOException("not used") }
        player = ExoPlayer.Builder(
            tf.tryptify.android.AppContext.current,
            object : RenderersFactory { override fun createAudioSink(): AudioSink = sink },
            ProgressiveMediaSource.Factory(nothing),
        ).build()
        log = Log()
        player.addListener(log)
    }

    @AfterTest
    fun tearDown() = player.release()

    private fun song(id: String, uri: String) = MediaItem.Builder().setMediaId(id).setUri(uri).build()

    private fun spin(ms: Long = 5000, until: () -> Boolean) {
        val end = android.os.SystemClock.elapsedRealtime() + ms
        while (!until() && android.os.SystemClock.elapsedRealtime() < end) {
            NSRunLoop.mainRunLoop.runUntilDate(NSDate.dateWithTimeIntervalSinceNow(0.005))
        }
        assertTrue(until(), "waited in vain: ${log.told}")
    }

    @Test
    fun twoSongsJoinWithoutAGap() {
        player.setMediaItems(listOf(song("a", "song:2000"), song("b", "song:3000")))
        player.prepare()
        player.play()
        spin { player.playbackState == Player.STATE_ENDED }
        assertEquals(5L * RATE, sink.taken)
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(3000, player.duration)
        assertEquals(
            listOf(
                "item a ${Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED}", "state ${Player.STATE_BUFFERING}",
                "state ${Player.STATE_READY}", "playing true", "jump 0 a@2000>b@0", "item b ${Player.MEDIA_ITEM_TRANSITION_REASON_AUTO}",
                "state ${Player.STATE_ENDED}", "playing false",
            ),
            log.told,
        )
    }

    @Test
    fun aSongAddedLateStillFollows() {
        player.setMediaItem(song("a", "song:20000"))
        player.prepare()
        player.play()
        spin { player.currentPosition > 3000 }
        player.addMediaItem(song("b", "song:1000"))
        spin { player.currentMediaItemIndex == 1 }
        player.removeMediaItem(0)
        assertEquals(0, player.currentMediaItemIndex)
        assertEquals("b", player.currentMediaItem?.mediaId)
        spin { player.playbackState == Player.STATE_ENDED }
        assertEquals(21L * RATE, sink.taken)
    }

    @Test
    fun aSeekIsShownAtOnceAndPlaysFromThere() {
        player.setMediaItem(song("a", "song:60000"), 10_000)
        assertEquals(10_000, player.currentPosition)
        player.prepare()
        spin { player.playbackState == Player.STATE_READY }
        player.seekTo(50_000)
        assertEquals(50_000, player.currentPosition)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertTrue(log.told.contains("jump ${Player.DISCONTINUITY_REASON_SEEK} a@10000>a@50000"), "${log.told}")
        player.play()
        spin { player.currentPosition > 51_000 }
        assertTrue(player.isPlaying)
    }

    @Test
    fun aRepeatedSongIsToldAsOne() {
        player.repeatMode = Player.REPEAT_MODE_ONE
        player.setMediaItem(song("a", "song:1000"))
        player.prepare()
        player.play()
        spin { log.told.contains("item a ${Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT}") }
        assertTrue(player.isPlaying)
    }

    @Test
    fun aClipStartsAtZeroAndEndsAtItsEnd() {
        val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(5000).setEndPositionMs(7000).build()
        player.setMediaItem(song("a", "song:60000").buildUpon().setClippingConfiguration(clip).build())
        player.prepare()
        player.play()
        spin { player.playbackState == Player.STATE_ENDED }
        assertEquals(2000, player.duration)
        assertEquals(2L * RATE, sink.taken)
    }

    @Test
    fun errorsHaveMedia3sNames() {
        player.setMediaItem(song("a", "bad:1"))
        player.prepare()
        player.play()
        spin { player.playerError != null }
        assertEquals(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, player.playerError?.errorCode)
        assertEquals(Player.STATE_IDLE, player.playbackState)
        assertTrue(player.playWhenReady)

        // The app's way out: another song, prepared again.
        player.setMediaItem(song("b", "gone:1"))
        player.prepare()
        assertEquals(null, player.playerError)
        spin { player.playerError != null }
        assertEquals(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND, player.playerError?.errorCode)
    }

    @Test
    fun aBadSongFailsOnlyWhenItsTurnComes() {
        player.setMediaItems(listOf(song("a", "song:3000"), song("b", "bad:1")))
        player.prepare()
        player.play()
        spin { player.playerError != null }
        assertEquals(3L * RATE, sink.taken)
        assertEquals("b", player.currentMediaItem?.mediaId)
    }

    private companion object {
        const val RATE = 44_100
    }
}
