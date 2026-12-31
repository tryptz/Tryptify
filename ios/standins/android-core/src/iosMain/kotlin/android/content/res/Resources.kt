package android.content.res

import android.os.LocaleList
import android.os.Parcelable
import android.util.DisplayMetrics
import java.io.InputStream
import java.util.Locale
import platform.CoreGraphics.CGRectGetHeight
import platform.CoreGraphics.CGRectGetWidth
import platform.UIKit.*
import tf.tryptify.android.askMain
import tf.tryptify.android.currentWindow
import tf.tryptify.res.Res
import kotlin.math.roundToInt

/** The files of the app's assets folder, in the bundle. */
class AssetManager private constructor() {
    fun open(fileName: String): InputStream = Res.openAsset(fileName)
    fun open(fileName: String, accessMode: Int): InputStream = Res.openAsset(fileName)
    fun list(path: String): Array<String>? = Res.listAssets(path)
    fun close() = Unit

    companion object {
        const val ACCESS_UNKNOWN = 0
        const val ACCESS_RANDOM = 1
        const val ACCESS_STREAMING = 2
        const val ACCESS_BUFFER = 3

        internal val shared = AssetManager()
    }
}

class Resources internal constructor(private val given: Configuration?) {
    class Theme internal constructor()
    open class NotFoundException(message: String? = null) : RuntimeException(message)

    val theme: Theme = Theme()
    val assets: AssetManager get() = AssetManager.shared

    /** Read anew each time: the phone turns, and its text size changes. */
    val configuration: Configuration get() = given?.let { Configuration(it) } ?: Configuration.current()
    val displayMetrics: DisplayMetrics get() = DisplayMetrics.current()

    fun getString(id: Int): String = Res.string(id)
    fun getString(id: Int, vararg formatArgs: Any?): String = Res.string(id, *formatArgs)
    fun getText(id: Int): CharSequence = Res.string(id)
    fun getQuantityString(id: Int, quantity: Int): String = Res.quantityString(id, quantity)
    fun getQuantityString(id: Int, quantity: Int, vararg formatArgs: Any?): String = Res.quantityString(id, quantity, *formatArgs)
    fun getColor(id: Int): Int = Res.color(id)
    fun getColor(id: Int, theme: Theme?): Int = Res.color(id)

    companion object {
        internal val app = Resources(null)
        fun getSystem(): Resources = app
    }
}

class Configuration() : Parcelable {
    constructor(o: Configuration) : this() { setTo(o) }

    var fontScale: Float = 1f
    var orientation: Int = ORIENTATION_UNDEFINED
    var screenWidthDp: Int = 0
    var screenHeightDp: Int = 0
    var smallestScreenWidthDp: Int = 0
    var densityDpi: Int = 0
    var uiMode: Int = UI_MODE_TYPE_NORMAL
    var keyboard: Int = 1
    var layoutDirection: Int = 0
    private var held: LocaleList = LocaleList(Locale.getDefault())

    val locales: LocaleList get() = held
    @Deprecated("One language of several") val locale: Locale? get() = held[0]

    fun setLocales(locales: LocaleList?) { held = locales ?: LocaleList(Locale.getDefault()) }
    fun setLocale(loc: Locale?) { held = LocaleList(loc ?: Locale.getDefault()) }
    val isNightModeActive: Boolean get() = uiMode and UI_MODE_NIGHT_MASK == UI_MODE_NIGHT_YES

    fun setTo(o: Configuration) {
        fontScale = o.fontScale
        orientation = o.orientation
        screenWidthDp = o.screenWidthDp
        screenHeightDp = o.screenHeightDp
        smallestScreenWidthDp = o.smallestScreenWidthDp
        densityDpi = o.densityDpi
        uiMode = o.uiMode
        keyboard = o.keyboard
        layoutDirection = o.layoutDirection
        held = o.held
    }

    override fun equals(other: Any?): Boolean = other is Configuration &&
        fontScale == other.fontScale && orientation == other.orientation && screenWidthDp == other.screenWidthDp &&
        screenHeightDp == other.screenHeightDp && smallestScreenWidthDp == other.smallestScreenWidthDp &&
        densityDpi == other.densityDpi && uiMode == other.uiMode && keyboard == other.keyboard &&
        layoutDirection == other.layoutDirection && held == other.held

    override fun hashCode(): Int {
        var hash = fontScale.toRawBits()
        for (part in intArrayOf(orientation, screenWidthDp, screenHeightDp, densityDpi, uiMode)) hash = hash * 31 + part
        return hash * 31 + held.hashCode()
    }

    companion object {
        const val ORIENTATION_UNDEFINED = 0
        const val ORIENTATION_PORTRAIT = 1
        const val ORIENTATION_LANDSCAPE = 2
        const val UI_MODE_TYPE_NORMAL = 1
        const val UI_MODE_NIGHT_MASK = 0x30
        const val UI_MODE_NIGHT_UNDEFINED = 0
        const val UI_MODE_NIGHT_NO = 0x10
        const val UI_MODE_NIGHT_YES = 0x20

        /** The window as it is now. */
        internal fun current(): Configuration = askMain {
            val window = currentWindow()
            val bounds = window?.bounds ?: UIScreen.mainScreen.bounds
            val traits = window?.traitCollection ?: UIScreen.mainScreen.traitCollection
            of(
                CGRectGetWidth(bounds).toFloat(), CGRectGetHeight(bounds).toFloat(),
                UIScreen.mainScreen.scale.toFloat(), fontScaleOf(traits.preferredContentSizeCategory),
                traits.userInterfaceStyle == UIUserInterfaceStyle.UIUserInterfaceStyleDark,
            )
        }

        /** Points are Android's dp: both are the size a finger needs, whatever the screen's grain. */
        internal fun of(widthDp: Float, heightDp: Float, density: Float, fontScale: Float, dark: Boolean) = Configuration().also {
            it.fontScale = fontScale
            it.screenWidthDp = widthDp.roundToInt()
            it.screenHeightDp = heightDp.roundToInt()
            it.smallestScreenWidthDp = minOf(it.screenWidthDp, it.screenHeightDp)
            it.orientation = if (widthDp > heightDp) ORIENTATION_LANDSCAPE else ORIENTATION_PORTRAIT
            it.densityDpi = (density * DisplayMetrics.DENSITY_DEFAULT).roundToInt()
            it.uiMode = UI_MODE_TYPE_NORMAL or if (dark) UI_MODE_NIGHT_YES else UI_MODE_NIGHT_NO
        }

        /** iOS's text sizes as Android's font scale, by the size Body has in each. */
        internal fun fontScaleOf(category: String?): Float = when (category) {
            UIContentSizeCategoryExtraSmall -> 14f / 17f
            UIContentSizeCategorySmall -> 15f / 17f
            UIContentSizeCategoryMedium -> 16f / 17f
            UIContentSizeCategoryExtraLarge -> 19f / 17f
            UIContentSizeCategoryExtraExtraLarge -> 21f / 17f
            UIContentSizeCategoryExtraExtraExtraLarge -> 23f / 17f
            UIContentSizeCategoryAccessibilityMedium -> 28f / 17f
            UIContentSizeCategoryAccessibilityLarge -> 33f / 17f
            UIContentSizeCategoryAccessibilityExtraLarge -> 40f / 17f
            UIContentSizeCategoryAccessibilityExtraExtraLarge -> 47f / 17f
            UIContentSizeCategoryAccessibilityExtraExtraExtraLarge -> 53f / 17f
            else -> 1f
        }
    }
}
