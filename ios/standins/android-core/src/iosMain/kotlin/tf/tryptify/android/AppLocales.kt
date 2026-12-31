package tf.tryptify.android

import android.app.ScreenGeneration
import java.util.Locale
import platform.Foundation.NSLocale
import platform.Foundation.NSUserDefaults
import platform.Foundation.preferredLanguages
import tf.tryptify.res.Res

/** The language the listener picked in the app: Android 13's per-app language, kept by the app here. */
internal object AppLocales {
    private const val KEY = "tf.tryptify.language"

    /** Tags with commas between, as Android writes them; empty for the phone's own. */
    var picked: String = ""
        private set

    fun install() {
        picked = NSUserDefaults.standardUserDefaults.stringForKey(KEY).orEmpty()
        Res.languageTag = first()
    }

    fun pick(tags: String) {
        if (tags == picked) return
        picked = tags
        if (tags.isEmpty()) NSUserDefaults.standardUserDefaults.removeObjectForKey(KEY)
        else NSUserDefaults.standardUserDefaults.setObject(tags, KEY)
        onMain {
            Res.languageTag = first()
            ScreenGeneration.next()
        }
    }

    private fun first(): String? = picked.substringBefore(',').ifEmpty { null }

    /** The phone's languages, the most wanted first. */
    fun phone(): List<Locale> = NSLocale.preferredLanguages.map { Locale.forLanguageTag(it.toString()) }
}
