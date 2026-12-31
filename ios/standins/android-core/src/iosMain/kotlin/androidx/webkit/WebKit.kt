package androidx.webkit

import android.net.Uri
import android.webkit.WebSettings
import android.webkit.WebView
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.darwin.NSObject

object WebViewFeature {
    const val WEB_MESSAGE_LISTENER = "WEB_MESSAGE_LISTENER"
    const val ALGORITHMIC_DARKENING = "ALGORITHMIC_DARKENING"
    const val SAFE_BROWSING_ENABLE = "SAFE_BROWSING_ENABLE"
    const val DOCUMENT_START_SCRIPT = "DOCUMENT_START_SCRIPT"

    /** iOS does not darken a page by itself, nor ask Google about it: there is nothing to switch. */
    fun isFeatureSupported(feature: String): Boolean = feature == WEB_MESSAGE_LISTENER
}

object WebSettingsCompat {
    fun setAlgorithmicDarkeningAllowed(settings: WebSettings, allow: Boolean) = Unit
    fun setSafeBrowsingEnabled(settings: WebSettings, enabled: Boolean) = Unit
}

class WebMessageCompat(val data: String?)

abstract class JavaScriptReplyProxy {
    abstract fun postMessage(message: String)
}

object WebViewCompat {
    fun interface WebMessageListener {
        fun onPostMessage(view: WebView, message: WebMessageCompat, sourceOrigin: Uri, isMainFrame: Boolean, replyProxy: JavaScriptReplyProxy)
    }

    /**
     * Gives pages of [allowedOriginRules], and no others, an object
     * [jsObjectName] whose postMessage reaches [listener].
     */
    fun addWebMessageListener(webView: WebView, jsObjectName: String, allowedOriginRules: Set<String>, listener: WebMessageListener) {
        require(jsObjectName.all { it.isLetterOrDigit() || it == '_' }) { "jsObjectName" }
        val controller = webView.web.configuration.userContentController
        // The message's own origin is what counts; the object is only not shown to others.
        val rules = allowedOriginRules.joinToString(",") { "'" + it.trimEnd('/').replace("'", "") + "'" }
        val script = "(function () { var ok = [$rules]; if (ok.indexOf('*') < 0 && ok.indexOf(location.origin) < 0) return;" +
            " window.$jsObjectName = { postMessage: function (m) { window.webkit.messageHandlers.$jsObjectName.postMessage(String(m)) } } })()"
        controller.addUserScript(WKUserScript(script, WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, false))
        controller.addScriptMessageHandler(Handler(webView, allowedOriginRules, listener), jsObjectName)
    }

    private class Handler(private val view: WebView, private val rules: Set<String>, private val listener: WebMessageListener) :
        NSObject(), WKScriptMessageHandlerProtocol {
        override fun userContentController(userContentController: WKUserContentController, didReceiveScriptMessage: WKScriptMessage) {
            val from = didReceiveScriptMessage.frameInfo.securityOrigin
            val port = from.port.takeIf { it != 0L }?.let { ":$it" }.orEmpty()
            val origin = "${from.protocol}://${from.host}$port"
            if ("*" !in rules && rules.none { it.trimEnd('/') == origin }) return
            listener.onPostMessage(
                view, WebMessageCompat(didReceiveScriptMessage.body as? String), Uri.parse(origin), didReceiveScriptMessage.frameInfo.mainFrame, NoReply,
            )
        }
    }

    /** The app's pages never listen for one. */
    private object NoReply : JavaScriptReplyProxy() {
        override fun postMessage(message: String) = throw UnsupportedOperationException("A page cannot be answered on iOS")
    }
}
