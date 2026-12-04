package tf.monochrome.android.visualizer

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * MilkDrop's presets on the phone: the pack is an asset of the APK, and it
 * is unpacked into the app's own files. What unpacking is, and the catalog
 * written beside the presets, is [ProjectMPresetPack], which the Windows
 * build uses too.
 */
@Singleton
class ProjectMAssetInstaller @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val pack = ProjectMPresetPack(File(context.filesDir, "projectm")) {
        context.assets.open(ProjectMPresetPack.PACK_PATH)
    }

    /** The presets, unpacked if they were not: see [ProjectMPresetPack.ensureInstalled]. */
    fun ensureInstalled(): InstalledProjectMAssets = pack.ensureInstalled()
}
