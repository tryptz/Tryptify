package androidx.browser.customtabs

import android.content.Context
import android.content.Intent
import android.net.Uri
import tf.tryptify.android.WebSheets

class CustomTabsIntent private constructor(val intent: Intent) {
    /** Throws ActivityNotFoundException for a link no browser opens. */
    fun launchUrl(context: Context, url: Uri) {
        intent.data = url
        WebSheets.open(url)
    }

    class Builder {
        fun setShowTitle(showTitle: Boolean): Builder = this
        fun setToolbarColor(color: Int): Builder = this
        fun setShareState(shareState: Int): Builder = this
        fun setUrlBarHidingEnabled(enabled: Boolean): Builder = this
        fun build(): CustomTabsIntent = CustomTabsIntent(Intent(Intent.ACTION_VIEW))
    }
}
