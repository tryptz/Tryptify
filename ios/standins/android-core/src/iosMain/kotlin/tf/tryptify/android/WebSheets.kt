package tf.tryptify.android

import android.app.ApplicationHost
import android.content.ActivityNotFoundException
import android.net.Uri
import android.util.Log
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.Foundation.NSBundle
import platform.Foundation.NSURL
import platform.SafariServices.SFSafariViewController
import platform.SafariServices.SFSafariViewControllerDelegateProtocol
import platform.UIKit.UIWindow
import platform.darwin.NSObject

/**
 * Pages over the app: Android's Custom Tabs. A sign-in goes through iOS's
 * sign-in sheet, which hands back the app's own link by itself; anything else
 * opens in Safari's view.
 */
internal object WebSheets {
    // UIKit holds neither the session nor a delegate: they are held here while the page is up.
    private var session: ASWebAuthenticationSession? = null
    private var page: SFSafariViewController? = null

    fun open(uri: Uri) {
        val scheme = uri.scheme?.lowercase()
        val url = NSURL.URLWithString(uri.toString())
        if (url == null || (scheme != "https" && scheme != "http")) throw ActivityNotFoundException("No browser for $scheme links")
        onMain {
            val back = callbackScheme(uri, ownSchemes)
            if (back != null) signIn(url, back) else show(url)
        }
    }

    /** The app's link schemes, from its Info.plist. */
    private val ownSchemes: List<String> by lazy {
        val types = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleURLTypes") as? List<*>
        types.orEmpty().flatMap { ((it as? Map<*, *>)?.get("CFBundleURLSchemes") as? List<*>).orEmpty() }.filterIsInstance<String>()
    }

    /**
     * The scheme a sign-in page comes back with, or null for a page that is
     * not one. Most say it in the link (redirect_uri, redirect_to). Last.fm
     * has it in the listener's own settings there: it is always the app's.
     */
    internal fun callbackScheme(uri: Uri, own: List<String>): String? {
        for (name in uri.queryParameterNames) {
            val value = uri.getQueryParameter(name) ?: continue
            own.firstOrNull { value.startsWith("$it://", ignoreCase = true) }?.let { return it }
        }
        val host = uri.host?.lowercase() ?: return null
        if ((host == "last.fm" || host.endsWith(".last.fm")) && uri.path?.startsWith("/api/auth") == true) return own.firstOrNull { it == "tryptify" }
        return null
    }

    private fun signIn(url: NSURL, scheme: String) {
        session?.cancel()
        val made = ASWebAuthenticationSession(uRL = url, callbackURLScheme = scheme) { back, error ->
            onMain {
                session = null
                // First the link, then "you are in front again": a screen that sees
                // the second without the first takes the sign-in for given up.
                val link = back?.absoluteString
                if (link != null) IosHost.openUrl(link)
                else Log.i("WebSheets", "sign-in closed: ${error?.localizedDescription}")
                ApplicationHost.uncovered()
            }
        }
        made.presentationContextProvider = anchor
        session = made
        ApplicationHost.covered()
        if (!made.start()) {
            session = null
            ApplicationHost.uncovered()
            show(url)
        }
    }

    private fun show(url: NSURL) {
        val top = topController() ?: return Log.w("WebSheets", "nothing to show the page over").let { }
        val made = SFSafariViewController(uRL = url)
        made.delegate = closed
        page = made
        ApplicationHost.covered()
        top.presentViewController(made, true, null)
    }

    /** A link came back to the app from the page. */
    fun dismiss() {
        val up = page ?: return
        page = null
        up.dismissViewControllerAnimated(true, null)
        ApplicationHost.uncovered()
    }

    // Classes, not objects: Kotlin/Native cannot build an object that is an Objective-C class.
    private val anchor = Anchor()
    private val closed = Closed()

    private class Anchor : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
        override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): UIWindow? = currentWindow()
    }

    private class Closed : NSObject(), SFSafariViewControllerDelegateProtocol {
        override fun safariViewControllerDidFinish(controller: SFSafariViewController) {
            if (page == null) return
            page = null
            ApplicationHost.uncovered()
        }
    }
}
