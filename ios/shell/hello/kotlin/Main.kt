package tf.tryptify.ios

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ComposeUIViewController
import kotlinx.cinterop.COpaquePointer
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import platform.Foundation.NSLog
import platform.Foundation.NSTemporaryDirectory
import platform.UIKit.UIViewController
import tf.tryptify.jvm.Jni
import kotlin.math.sin
import kotlin.math.sqrt

// The shell's own test app (-Ptryptify.shellOnly=true): the entry point, the
// framework, the packaging and the C++ on a phone, without the ported app. It
// has the same functions as the real Main.kt, so the shell is the same too.

fun installNative(find: COpaquePointer, free: COpaquePointer) = Jni.install(find, free)

private var opened by mutableStateOf("nothing opened yet")
private var life by mutableStateOf("in front")

fun openUrl(url: String) { opened = url; say("openUrl $url") }
fun didEnterBackground() { life = "in the background"; say(life) }
fun willEnterForeground() { life = "in front"; say(life) }

fun MainViewController(): UIViewController = ComposeUIViewController {
    val results = remember { listOf(check("DSP", ::dsp), check("Whisper", ::whisper), check("RAR", ::rar)) }
    val stage = remember { runCatching { milkdrop() } }
    Column(
        Modifier.fillMaxSize().background(Color(0xFF101014)).padding(24.dp, 72.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        line("Tryptify shell", 28)
        results.forEach { line(it, 15) }
        line("MilkDrop: " + stage.fold({ it.second }, { "FAILED $it" }), 15)
        stage.getOrNull()?.first?.let { Image(it, null, Modifier.fillMaxWidth().aspectRatio(1f)) }
        line("$life, $opened", 13)
    }
}

@androidx.compose.runtime.Composable
private fun line(text: String, size: Int) = BasicText(text, style = TextStyle(Color.White, size.sp))

private fun say(text: String) = NSLog("tryptify-hello: " + text.replace("%", "%%"))

private fun check(name: String, what: () -> String): String =
    runCatching(what).fold({ "$name: $it" }, { "$name: FAILED $it" }).also(::say)

/** A sine through the phone's mixer with its master 6.02 dB down: it comes out half as loud. */
private fun dsp(): String {
    val bus = "Java_tf_monochrome_android_audio_dsp_MixBusProcessor_"
    val frames = 512
    val engine = Jni.callLong(bus + "nativeCreate", arrayOf(48000, frames))
    val input = FloatArray(frames) { 0.25f * sin(it * 0.05f) }
    val left = FloatArray(frames)
    val right = FloatArray(frames)
    Jni.callUnit(bus + "nativeSetBusGain", arrayOf(engine, 4, -6.0206f))
    repeat(200) { Jni.callBoolean(bus + "nativeProcess", arrayOf(engine, input, input, left, right, frames)) }
    val state = Jni.callStringOrNull(bus + "nativeGetStateJson", arrayOf(engine)).orEmpty()
    Jni.callUnit(bus + "nativeDestroy", arrayOf(engine))
    val ratio = sqrt(left.sumOf { (it * it).toDouble() } / input.sumOf { (it * it).toDouble() })
    check(ratio in 0.49..0.51) { "gain $ratio" }
    return "gain ${(ratio * 1000).toInt()}/1000 at -6.02 dB, ${state.length} characters of state"
}

private fun whisper(): String =
    Jni.callStringOrNull("Java_tf_monochrome_android_audio_transcribe_WhisperNative_systemInfo", emptyArray()).orEmpty().take(90)

private fun rar(): String {
    val native = "Java_tf_monochrome_android_glyph_style_RarNative_"
    val handle = Jni.callLong(native + "nativeOpen", arrayOf("/no/such.rar"))
    if (handle == 0L) return "no handle for a missing file"
    val said = Jni.callStringOrNull(native + "nativeError", arrayOf(handle)).orEmpty()
    Jni.callUnit(native + "nativeClose", arrayOf(handle))
    return said
}

/** projectM's own first preset, some frames in, drawn with no window and read back. */
private fun milkdrop(): Pair<ImageBitmap, String> {
    val stage = "Java_tf_tryptify_visualizer_GlStage_"
    val size = 512
    val handle = Jni.callLong(stage + "nativeCreate", arrayOf(size, size))
    check(handle != 0L) { Jni.callStringOrNull(stage + "nativeLastError", emptyArray()).orEmpty() }
    val machine = Jni.callStringOrNull(stage + "nativeDescribe", arrayOf(handle)).orEmpty()
    val bridge = "Java_tf_monochrome_android_visualizer_ProjectMNativeBridge_"
    val nowhere = NSTemporaryDirectory() + "presets"
    val engine = Jni.callLong(bridge + "nativeCreate", arrayOf(nowhere, nowhere, nowhere, size, size, 32, 24, null, null))
    check(engine != 0L) { "projectM did not start on $machine" }
    val pcm = FloatArray(1024) { 0.5f * sin(it * 0.07f) }
    repeat(90) {
        Jni.callUnit(bridge + "nativePushPcm", arrayOf(engine, pcm, pcm.size, 2, 48000))
        Jni.callBoolean(bridge + "nativeRenderFrame", arrayOf(engine, it * 16_666_667L, false))
    }
    val pixels = ByteArray(size * size * 4)
    check(Jni.callBoolean(stage + "nativeReadPixels", arrayOf(handle, pixels, size, size))) { "no pixels" }
    Jni.callUnit(bridge + "nativeRelease", arrayOf(engine))
    Jni.callUnit(stage + "nativeDestroy", arrayOf(handle))
    val lit = (0 until size * size).count { (pixels[it * 4].toInt() and 255) + (pixels[it * 4 + 1].toInt() and 255) + (pixels[it * 4 + 2].toInt() and 255) > 30 }
    say("MilkDrop: $machine, $lit of ${size * size} pixels lit")
    val image = Image.makeRaster(ImageInfo(size, size, ColorType.RGBA_8888, ColorAlphaType.OPAQUE), pixels, size * 4)
    return image.toComposeImageBitmap() to "${lit * 100 / (size * size)}% lit, $machine"
}
