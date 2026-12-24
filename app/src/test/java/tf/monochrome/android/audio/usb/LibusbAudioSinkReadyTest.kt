package tf.monochrome.android.audio.usb

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.core.app.ApplicationProvider
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.AudioDeviceInfoBuilder
import tf.monochrome.android.audio.dacshadow.NoUsbLibrary
import tf.monochrome.android.audio.dacshadow.WillingDac

/**
 * Media3 starts the audio renderer, whose start is what calls the sink's
 * play(), only once the renderer is ready, and since 1.11 that is
 * [AudioSink.hasPendingData] and nothing else. This sink takes no audio before
 * play() after a song change, so without saying that it holds a buffer the two
 * waited for each other for good (the owner's DAC, 2026-12-23).
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    application = android.app.Application::class,
    sdk = [34],
    shadows = [NoUsbLibrary::class, WillingDac::class],
    instrumentedPackages = ["tf.monochrome.android.audio.usb"],
)
class LibusbAudioSinkReadyTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private lateinit var driver: LibusbUacDriver
    private lateinit var sink: LibusbAudioSink

    private val song = Format.Builder()
        .setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setSampleRate(44_100).setChannelCount(2).setPcmEncoding(C.ENCODING_PCM_16BIT)
        .build()

    @Before
    fun openDac() {
        WillingDac.plugIn()
        driver = LibusbUacDriver(context)
        val open = LibusbUacDriver::class.java.getDeclaredField("_isOpen").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (open.get(driver) as MutableStateFlow<Boolean>).value = true
        // Android's own output: takes everything and has nothing pending.
        val android = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(AudioSink::class.java)) { _, method, _ ->
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> method.name == "handleBuffer"
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                else -> null
            }
        } as AudioSink
        sink = LibusbAudioSink(android, driver, BypassVolumeController())
    }

    private fun configure() = sink.configure(AudioSink.AudioSinkConfig.Builder(song).build())
    private fun offer() = sink.handleBuffer(
        ByteBuffer.allocateDirect(4 * 441).order(ByteOrder.nativeOrder()), 0L, 1,
    )

    /** A song change as Media3 does it: stopped, flushed, configured, and a buffer offered before play. */
    private fun changeSong() {
        sink.pause()
        sink.flush()
        configure()
    }

    @Test
    fun `a song that arrives while stopped is ready, silent until play, then plays`() {
        configure()
        sink.play()
        assertTrue(offer())
        changeSong()
        assertFalse("nothing offered yet", sink.hasPendingData())

        assertFalse("nothing reaches the DAC before play", offer())
        assertEquals(0, WillingDac.queued)
        assertTrue("Media3 starts it only if this says so", sink.hasPendingData())

        sink.play()
        assertTrue("still ready in between", sink.hasPendingData())
        assertTrue(offer())
        assertEquals(441, WillingDac.queued)
    }

    @Test
    fun `paused and resumed in the middle of a song is ready again`() {
        configure()
        sink.play()
        assertTrue(offer())
        sink.pause()
        assertFalse(offer())
        assertTrue(sink.hasPendingData())
    }

    @Test
    fun `a held buffer is forgotten by a flush and does not outlive the song`() {
        changeSong()
        offer()
        sink.flush()
        assertFalse(sink.hasPendingData())
        sink.play()
        assertTrue(offer())
        WillingDac.queued = 0
        sink.playToEndOfStream()
        assertTrue(sink.isEnded)
    }

    @Test
    fun `a song that needs another renderer keeps the DAC`() {
        configure()
        sink.play()
        assertTrue(offer())
        // FLAC to Atmos: Media3 resets the sink between the two renderers.
        sink.pause()
        sink.reset()
        assertEquals("not given to Android", 0, WillingDac.letGo)
        assertTrue("and not streaming for nobody", WillingDac.parked)

        // Android routes USB audio now, which a claim would have to wait for.
        shadowOf(audio).setOutputDevices(
            listOf(AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_USB_DEVICE).build()),
        )
        WillingDac.queued = 0
        configure()
        assertTrue("the next song is taken at once", offer())
        assertEquals(441, WillingDac.queued)
        assertFalse(WillingDac.parked)
        assertEquals("on the stream that was there", 1, WillingDac.starts)
    }

    @Test
    fun `a DAC that will not start is given back to Android, and the song plays there`() {
        WillingDac.refuses = true
        configure()
        assertEquals(1, WillingDac.letGo)
        assertTrue(offer())
        assertEquals("nothing for the DAC", 0, WillingDac.queued)
    }

    @Test
    fun `waiting for Android to leave the DAC is ready too, so the wait's limit can run`() {
        shadowOf(audio).setOutputDevices(
            listOf(AudioDeviceInfoBuilder.newBuilder().setType(AudioDeviceInfo.TYPE_USB_DEVICE).build()),
        )
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        configure()
        assertFalse(offer())
        assertTrue(sink.hasPendingData())
    }
}
