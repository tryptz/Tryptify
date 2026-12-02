package tf.monochrome.android.visualizer

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The preset pack the build makes (PackProjectMPresetsTask: one xz stream
 * over a zip of stored entries) unpacks on a phone into exactly the presets
 * committed in the repository, every one of them byte for byte, with a
 * catalog entry each. Read from the app's real merged assets, as
 * [ProjectMAssetInstaller] reads them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ProjectMAssetInstallerTest {

    @Test
    fun `the packed presets unpack into exactly the committed ones`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val source = File("src/main/projectm-assets/presets")
        assertTrue("run from the app module: ${source.absolutePath}", source.isDirectory)
        val expected = source.walkTopDown().filter { it.isFile }
            .associateBy { it.relativeTo(source).invariantSeparatorsPath }

        val installed = ProjectMAssetInstaller(context).ensureInstalled()
        try {
            val unpacked = installed.presetDir.walkTopDown().filter { it.isFile }
                .associateBy { it.relativeTo(installed.presetDir).invariantSeparatorsPath }
            assertEquals(expected.keys, unpacked.keys)
            for ((path, file) in expected) {
                assertTrue("$path differs", file.readBytes().contentEquals(unpacked.getValue(path).readBytes()))
            }
            val milk = expected.keys.count { it.endsWith(".milk", ignoreCase = true) }
            assertEquals(milk, Json.parseToJsonElement(installed.catalogFile.readText()).jsonArray.size)
        } finally {
            installed.rootDir.deleteRecursively()
        }
    }

    @Test
    fun `the APK carries the xz pack and not the old zip`() {
        val assets = ApplicationProvider.getApplicationContext<Application>().assets
        assertEquals(listOf("presets.zip.xz"), assets.list("projectm")!!.toList())
    }
}
