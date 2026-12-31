package tf.tryptify.android

import android.app.ApplicationHost
import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import kotlinx.cinterop.ObjCSignatureOverride
import platform.CoreGraphics.CGRectGetMaxY
import platform.CoreGraphics.CGRectGetMidX
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.UIKit.UIActivityItemSourceProtocol
import platform.UIKit.UIActivityType
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenNotificationSettingsURLString
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.popoverPresentationController
import platform.darwin.NSObject
import tf.tryptify.jvm.FilePaths

/** What startActivity does on an iPhone: the share sheet, a link in its app, iOS's Settings, or the app's own screen. */
internal object IntentLauncher {
    fun start(context: Context, intent: Intent) {
        when {
            intent.action == Intent.ACTION_CHOOSER ->
                start(context, intent.getParcelableExtra(Intent.EXTRA_INTENT) ?: throw nobody(intent))
            intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE -> share(intent)
            intent.component != null -> own(intent)
            intent.action == Intent.ACTION_MAIN -> Unit // The app is open already.
            settings(intent) != null -> openSystem(settings(intent)!!)
            intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_SENDTO -> {
                val uri = intent.data ?: throw nobody(intent)
                if (!canOpen(uri)) throw nobody(intent)
                if (uri.scheme == ContentResolver.SCHEME_CONTENT || uri.scheme == ContentResolver.SCHEME_FILE) show(uri) else openSystem(uri.toString())
            }
            else -> throw nobody(intent)
        }
    }

    fun canStart(intent: Intent): Boolean = when {
        intent.action == Intent.ACTION_CHOOSER || intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_MAIN -> true
        settings(intent) != null -> true
        intent.action == Intent.ACTION_VIEW || intent.action == Intent.ACTION_SENDTO -> intent.data?.let { canOpen(it) } == true
        else -> false
    }

    /** iOS says no for another app's scheme that Info.plist does not list, so only the system's own are asked about. */
    fun canOpen(uri: Uri): Boolean = when (uri.scheme?.lowercase()) {
        "https", "http", "mailto", "tel", "sms", "content", "file" -> true
        null, "" -> false
        else -> NSURL.URLWithString(uri.toString())?.let { url -> askMain { UIApplication.sharedApplication.canOpenURL(url) } } == true
    }

    private fun nobody(intent: Intent) = ActivityNotFoundException("No Activity found to handle $intent")

    private fun settings(intent: Intent): String? = when (intent.action) {
        Settings.ACTION_APP_NOTIFICATION_SETTINGS -> UIApplicationOpenNotificationSettingsURLString
        Settings.ACTION_SETTINGS, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Settings.ACTION_APP_LOCALE_SETTINGS -> UIApplicationOpenSettingsURLString
        else -> null
    }

    fun openSystem(link: String) {
        val url = NSURL.URLWithString(link) ?: throw ActivityNotFoundException("Not a link: $link")
        onMain {
            UIApplication.sharedApplication.openURL(url, emptyMap<Any?, Any>()) { done ->
                if (!done) Log.w("IntentLauncher", "iOS did not open the ${url.scheme} link")
            }
        }
    }

    private fun own(intent: Intent) {
        val activity = ApplicationHost.activity ?: throw nobody(intent)
        if (intent.component?.className != activity::class.qualifiedName) throw nobody(intent)
        onMain { IosHost.deliver(intent) }
    }

    /** A file's contents: iOS's sheet offers a look at it and the apps that open it. */
    private fun show(uri: Uri) {
        share(Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uri))
    }

    private fun share(intent: Intent) {
        val items = ArrayList<Any>()
        fun add(uri: Uri) {
            val file = AppContext.current.contentResolver.fileOf(uri)
            // A file, by where it really is, so the other app gets its name and its type.
            items += if (file != null) NSURL.fileURLWithPath(FilePaths.real(file.path)) else NSURL.URLWithString(uri.toString()) ?: return
        }
        val one = intent.extras?.get(Intent.EXTRA_STREAM)
        if (one is Uri) add(one)
        if (one is List<*>) one.forEach { if (it is Uri) add(it) }
        intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.let { text ->
            // A bare link as a link: Messages then shows its card.
            items += if (text.startsWith("https://") && text.none { it.isWhitespace() }) NSURL.URLWithString(text) ?: text else text
        }
        if (items.isEmpty()) throw nobody(intent)
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        onMain {
            val top = topController() ?: return@onMain Log.w("IntentLauncher", "nothing to show the share sheet over").let { }
            val given = if (subject == null) items else items.map { Item(it, subject) }
            val sheet = UIActivityViewController(activityItems = given, applicationActivities = null)
            sheet.completionWithItemsHandler = { _, _, _, _ -> ApplicationHost.uncovered() }
            // An iPad shows it as a bubble, and must be told from where.
            sheet.popoverPresentationController?.let {
                it.sourceView = top.view
                it.sourceRect = CGRectMake(CGRectGetMidX(top.view.bounds), CGRectGetMaxY(top.view.bounds) - 40.0, 1.0, 1.0)
            }
            ApplicationHost.covered()
            top.presentViewController(sheet, true, null)
        }
    }

    /** What is shared, with the subject a mail of it gets. */
    private class Item(private val item: Any, private val subject: String) : NSObject(), UIActivityItemSourceProtocol {
        override fun activityViewControllerPlaceholderItem(activityViewController: UIActivityViewController): Any = item
        @ObjCSignatureOverride
        override fun activityViewController(activityViewController: UIActivityViewController, itemForActivityType: UIActivityType?): Any? = item
        @ObjCSignatureOverride
        override fun activityViewController(activityViewController: UIActivityViewController, subjectForActivityType: UIActivityType?): String = subject
    }
}
