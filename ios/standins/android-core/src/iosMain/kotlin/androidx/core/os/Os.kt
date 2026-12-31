package androidx.core.os

import android.os.Bundle
import android.os.Handler
import android.os.LocaleList
import java.lang.Runnable
import java.util.Locale
import tf.tryptify.jvm.*

fun bundleOf(vararg pairs: Pair<String, Any?>): Bundle = Bundle().also { for ((key, value) in pairs) it.putAny(key, value) }

inline fun Handler.postDelayed(delayInMillis: Long, token: Any? = null, crossinline action: () -> Unit): Runnable {
    val runnable = Runnable { action() }
    postDelayed(runnable, token, delayInMillis)
    return runnable
}

object BundleCompat {
    fun <T : Any> getParcelable(bundle: Bundle, key: String?, clazz: Class<T>): T? = bundle.getParcelable(key, clazz)
}

class LocaleListCompat private constructor(private val list: LocaleList) {
    val isEmpty: Boolean get() = list.isEmpty
    fun size(): Int = list.size()
    operator fun get(index: Int): Locale? = list[index]
    fun toLanguageTags(): String = list.toLanguageTags()

    companion object {
        fun forLanguageTags(list: String?): LocaleListCompat = LocaleListCompat(LocaleList.forLanguageTags(list))
        fun getEmptyLocaleList(): LocaleListCompat = LocaleListCompat(LocaleList.getEmptyLocaleList())
        fun getDefault(): LocaleListCompat = LocaleListCompat(LocaleList.getDefault())
    }
}
