package android.webkit

import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.ViewGroup
import java.io.InputStream
import kotlinx.cinterop.ObjCSignatureOverride
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSError
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSJSONSerialization
import platform.Foundation.NSJSONWritingFragmentsAllowed
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorSecureConnectionFailed
import platform.Foundation.NSURLErrorTimedOut
import platform.Foundation.NSURLRequest
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.HTTPMethod
import platform.Foundation.setValue
import platform.Foundation.valueForHTTPHeaderField
import platform.UIKit.UIView
import platform.WebKit.WKFrameInfo
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationResponse
import platform.WebKit.WKNavigationResponsePolicy
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebpagePreferences
import platform.WebKit.WKWebsiteDataStore
import platform.WebKit.WKWindowFeatures
import platform.darwin.NSObject
import platform.posix.QOS_CLASS_USER_INITIATED
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import tf.tryptify.android.laterOnMain
import tf.tryptify.android.onMain
import tf.tryptify.jvm.readBytes

fun interface ValueCallback<T> {
    fun onReceiveValue(value: T)
}

fun interface DownloadListener {
    fun onDownloadStart(url: String, userAgent: String?, contentDisposition: String?, mimetype: String?, contentLength: Long)
}

interface WebResourceRequest {
    val url: Uri
    val isForMainFrame: Boolean
    val isRedirect: Boolean
    fun hasGesture(): Boolean
    val method: String
    val requestHeaders: Map<String, String>
}

class WebResourceResponse(var mimeType: String?, var encoding: String?, var data: InputStream?) {
    var statusCode: Int = 200
        private set
    var responseHeaders: Map<String, String>? = null

    constructor(mimeType: String?, encoding: String?, statusCode: Int, reasonPhrase: String, responseHeaders: Map<String, String>?, data: InputStream?) :
        this(mimeType, encoding, data) {
        this.statusCode = statusCode
        this.responseHeaders = responseHeaders
    }
}

abstract class WebResourceError {
    abstract val errorCode: Int
    abstract val description: CharSequence?
}

abstract class RenderProcessGoneDetail {
    abstract fun didCrash(): Boolean
    open fun rendererPriorityAtExit(): Int = 0
}

class ConsoleMessage(private val message: String, private val sourceId: String, private val lineNumber: Int, private val level: MessageLevel) {
    enum class MessageLevel { TIP, LOG, WARNING, ERROR, DEBUG }

    fun message(): String = message
    fun sourceId(): String = sourceId
    fun lineNumber(): Int = lineNumber
    fun messageLevel(): MessageLevel = level
}

open class WebChromeClient {
    open fun onProgressChanged(view: WebView, newProgress: Int) = Unit
    open fun onReceivedTitle(view: WebView, title: String?) = Unit

    /** iOS tells an app nothing of a page's console. */
    open fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = false
}

open class WebViewClient {
    /** Asked for each page the listener goes to, not for one the app loads. True: the app has dealt with it. */
    open fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = false

    /**
     * iOS lets nobody between a page and the net. Asked here for a page's
     * stylesheets once it is loaded, whose text is then put in their place.
     */
    open fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? = null
    open fun onPageStarted(view: WebView, url: String, favicon: Any?) = Unit
    open fun onPageCommitVisible(view: WebView, url: String) = Unit
    open fun onPageFinished(view: WebView, url: String) = Unit
    open fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = Unit
    open fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) = Unit
    open fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) = Unit
    open fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean = false

    companion object {
        const val ERROR_UNKNOWN = -1
        const val ERROR_HOST_LOOKUP = -2
        const val ERROR_CONNECT = -6
        const val ERROR_IO = -7
        const val ERROR_TIMEOUT = -8
        const val ERROR_FAILED_SSL_HANDSHAKE = -11
    }
}

class WebSettings internal constructor(private val view: WebView) {
    var javaScriptEnabled: Boolean = false
    var domStorageEnabled: Boolean = false
    var databaseEnabled: Boolean = false
    var allowFileAccess: Boolean = false
    var allowContentAccess: Boolean = false
    var javaScriptCanOpenWindowsAutomatically: Boolean = false
    var mediaPlaybackRequiresUserGesture: Boolean = true
    var loadWithOverviewMode: Boolean = false
    var useWideViewPort: Boolean = false
    var builtInZoomControls: Boolean = false
    var displayZoomControls: Boolean = false
    var blockNetworkLoads: Boolean = false
    var cacheMode: Int = -1
    var mixedContentMode: Int = 1
    var textZoom: Int = 100
    fun setSupportMultipleWindows(support: Boolean) = Unit
    fun setSupportZoom(support: Boolean) = Unit

    /** Null is iOS's own. */
    var userAgentString: String?
        get() = view.web.customUserAgent
        set(value) { view.web.customUserAgent = value }
}

/** Android's web page view over WKWebView. All on the main thread. */
open class WebView(context: Context) : ViewGroup(context) {
    private val events = Events()
    internal val web: WKWebView by lazy {
        WKWebView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0), configuration = WKWebViewConfiguration()).also {
            it.navigationDelegate = events
            it.UIDelegate = events
            it.allowsBackForwardNavigationGestures = false
        }
    }

    override fun onCreateUiView(): UIView = super.onCreateUiView().also { it.addSubview(web) }
    override fun placeChildren() { web.setFrame(uiView.bounds) }

    val settings: WebSettings = WebSettings(this)
    var webViewClient: WebViewClient = WebViewClient()
    var webChromeClient: WebChromeClient? = null
    private var downloads: DownloadListener? = null
    fun setDownloadListener(listener: DownloadListener?) { downloads = listener }

    val url: String? get() = web.URL?.absoluteString
    val title: String? get() = web.title
    val progress: Int get() = (web.estimatedProgress * 100).toInt()

    /** The page the app itself asked for last, about which its client is not asked. */
    private var asked: String? = null
    private var destroyed = false

    fun loadUrl(url: String) = loadUrl(url, emptyMap())
    fun loadUrl(url: String, additionalHttpHeaders: Map<String, String>) {
        if (destroyed) return
        if (url.startsWith("javascript:")) return evaluateJavascript(Uri.decode(url.removePrefix("javascript:")), null)
        val address = NSURL.URLWithString(url) ?: return Log.w("WebView", "not a link").let { }
        val request = NSMutableURLRequest(uRL = address)
        additionalHttpHeaders.forEach { (name, value) -> request.setValue(value, forHTTPHeaderField = name) }
        asked = address.absoluteString
        web.loadRequest(request)
    }

    fun loadData(data: String, mimeType: String?, encoding: String?) = loadDataWithBaseURL(null, data, mimeType, encoding, null)
    fun loadDataWithBaseURL(baseUrl: String?, data: String, mimeType: String?, encoding: String?, historyUrl: String?) {
        if (destroyed) return
        val base = baseUrl?.let { NSURL.URLWithString(it) }
        asked = base?.absoluteString ?: "about:blank"
        web.loadHTMLString(data, baseURL = base)
    }

    fun reload() { web.reload() }
    fun stopLoading() = web.stopLoading()
    fun canGoBack(): Boolean = web.canGoBack
    fun canGoForward(): Boolean = web.canGoForward
    fun goBack() { web.goBack() }
    fun goForward() { web.goForward() }
    fun clearHistory() = Unit
    fun clearCache(includeDiskFiles: Boolean) = Unit
    fun onPause() = Unit
    fun onResume() = Unit

    override fun setBackgroundColor(color: Int) {
        super.setBackgroundColor(color)
        web.opaque = color ushr 24 == 255
        web.backgroundColor = uiView.backgroundColor
        web.scrollView.backgroundColor = uiView.backgroundColor
    }

    /** The answer is JSON, as Android gives it: a string has its quotes. */
    fun evaluateJavascript(script: String, resultCallback: ValueCallback<String>?) {
        if (destroyed) return
        web.evaluateJavaScript(script) { result, error ->
            if (error != null) Log.d("WebView", "script: ${error.localizedDescription}")
            resultCallback?.onReceiveValue(jsonOf(result))
        }
    }

    private fun jsonOf(value: Any?): String {
        // NaN has no JSON, and iOS ends the app that asks for it.
        if (value == null || (value is Double && !value.isFinite())) return "null"
        val data = try {
            NSJSONSerialization.dataWithJSONObject(value, NSJSONWritingFragmentsAllowed, null)
        } catch (e: Throwable) {
            null
        }
        return data?.let { NSString.create(data = it, encoding = NSUTF8StringEncoding) as String? } ?: "null"
    }

    /** Lets the page and all that listens to it go. */
    fun destroy() {
        if (destroyed) return
        destroyed = true
        web.stopLoading()
        web.navigationDelegate = null
        web.UIDelegate = null
        web.configuration.userContentController.removeAllUserScripts()
        web.configuration.userContentController.removeAllScriptMessageHandlers()
        web.removeFromSuperview()
    }

    // --- How far the page is, asked while it loads

    private var watching = false
    private var lastProgress = -1
    private var lastTitle: String? = null

    private fun watch() {
        if (watching) return
        watching = true
        fun look() {
            if (destroyed) return
            val now = progress
            if (now != lastProgress) {
                lastProgress = now
                webChromeClient?.onProgressChanged(this, now)
            }
            val name = web.title
            if (!name.isNullOrEmpty() && name != lastTitle) {
                lastTitle = name
                webChromeClient?.onReceivedTitle(this, name)
            }
            if (web.loading) laterOnMain(100) { look() } else {
                watching = false
                if (lastProgress != 100) {
                    lastProgress = 100
                    webChromeClient?.onProgressChanged(this, 100)
                }
            }
        }
        look()
    }

    private class Asked(
        override val url: Uri, override val isForMainFrame: Boolean, override val method: String = "GET",
        private val gesture: Boolean = false, override val requestHeaders: Map<String, String> = emptyMap(),
    ) : WebResourceRequest {
        override val isRedirect: Boolean get() = false
        override fun hasGesture(): Boolean = gesture
    }

    private fun failed(error: NSError, address: String?) {
        // Stopped by the app, or turned into a download: no error to anyone.
        if (error.domain == NSURLErrorDomain && error.code == NSURLErrorCancelled) return
        if (error.domain == "WebKitErrorDomain" && error.code == 102L) return
        val code = if (error.domain != NSURLErrorDomain) WebViewClient.ERROR_UNKNOWN else when (error.code) {
            NSURLErrorCannotFindHost -> WebViewClient.ERROR_HOST_LOOKUP
            NSURLErrorCannotConnectToHost, NSURLErrorNotConnectedToInternet -> WebViewClient.ERROR_CONNECT
            NSURLErrorTimedOut -> WebViewClient.ERROR_TIMEOUT
            NSURLErrorSecureConnectionFailed -> WebViewClient.ERROR_FAILED_SSL_HANDSHAKE
            else -> WebViewClient.ERROR_IO
        }
        webViewClient.onReceivedError(this, Asked(Uri.parse(address.orEmpty()), true), object : WebResourceError() {
            override val errorCode: Int = code
            override val description: CharSequence = error.localizedDescription
        })
    }

    /** [WebViewClient.shouldInterceptRequest], for stylesheets. */
    private fun replaceStyles() {
        val client = webViewClient
        val find = "JSON.stringify(Array.from(document.querySelectorAll('link[rel~=\"stylesheet\"]')).map(function (l) { return l.href }))"
        web.evaluateJavaScript(find) { result, _ ->
            val links = Regex("\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(result as? String ?: return@evaluateJavaScript)
                .map { it.groupValues[1].replace("\\/", "/") }.toList()
            // It may go to the net for it, as on Android's own thread.
            dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED.toLong(), 0u)) {
                for (link in links) {
                    val response = try {
                        client.shouldInterceptRequest(this, Asked(Uri.parse(link), false))
                    } catch (e: Exception) {
                        null
                    } ?: continue
                    val text = response.data?.use { it.readBytes().decodeToString() } ?: continue
                    onMain {
                        if (!destroyed) web.evaluateJavaScript(
                            "(function (href, css) { document.querySelectorAll('link').forEach(function (l) { if (l.href === href) {" +
                                " var s = document.createElement('style'); s.textContent = css; l.replaceWith(s) } }) })(${jsonOf(link)}, ${jsonOf(text)})",
                            null,
                        )
                    }
                }
            }
        }
    }

    private inner class Events : NSObject(), WKNavigationDelegateProtocol, WKUIDelegateProtocol {
        private val view: WebView get() = this@WebView

        override fun webView(
            webView: WKWebView,
            decidePolicyForNavigationAction: WKNavigationAction,
            preferences: WKWebpagePreferences,
            decisionHandler: (WKNavigationActionPolicy, WKWebpagePreferences?) -> Unit,
        ) {
            preferences.allowsContentJavaScript = settings.javaScriptEnabled
            val request = decidePolicyForNavigationAction.request
            val address = request.URL?.absoluteString.orEmpty()
            val frame: WKFrameInfo? = decidePolicyForNavigationAction.targetFrame
            val main = frame?.mainFrame ?: true
            val own = address == asked || address == "about:blank"
            if (main && own) asked = null
            val method = request.HTTPMethod ?: "GET"
            val taken = main && !own && method == "GET" &&
                webViewClient.shouldOverrideUrlLoading(view, Asked(Uri.parse(address), true, method, gesture = true))
            decisionHandler(
                if (taken) WKNavigationActionPolicy.WKNavigationActionPolicyCancel else WKNavigationActionPolicy.WKNavigationActionPolicyAllow,
                preferences,
            )
        }

        override fun webView(
            webView: WKWebView,
            decidePolicyForNavigationResponse: WKNavigationResponse,
            decisionHandler: (WKNavigationResponsePolicy) -> Unit,
        ) {
            val response = decidePolicyForNavigationResponse.response
            val disposition = (response as? NSHTTPURLResponse)?.valueForHTTPHeaderField("Content-Disposition")
            val isFile = !decidePolicyForNavigationResponse.canShowMIMEType || disposition?.trim()?.startsWith("attachment", ignoreCase = true) == true
            if (!isFile) return decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow)
            decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyCancel)
            downloads?.onDownloadStart(
                response.URL?.absoluteString.orEmpty(), web.customUserAgent, disposition, response.MIMEType, response.expectedContentLength,
            )
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didStartProvisionalNavigation: WKNavigation?) {
            watch()
            webViewClient.onPageStarted(view, url.orEmpty(), null)
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didCommitNavigation: WKNavigation?) {
            webViewClient.doUpdateVisitedHistory(view, url, false)
            webViewClient.onPageCommitVisible(view, url.orEmpty())
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
            replaceStyles()
            webViewClient.onPageFinished(view, url.orEmpty())
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) =
            failed(withError, withError.userInfo["NSErrorFailingURLStringKey"] as? String ?: url)

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didFailNavigation: WKNavigation?, withError: NSError) = failed(withError, url)

        override fun webViewWebContentProcessDidTerminate(webView: WKWebView) {
            val handled = webViewClient.onRenderProcessGone(view, object : RenderProcessGoneDetail() {
                // iOS ends it for memory more often than it crashes, and does not say which.
                override fun didCrash(): Boolean = false
            })
            if (!handled) web.reload()
        }

        /** A link for a new window opens in this one, as in a WebView without windows. */
        override fun webView(
            webView: WKWebView,
            createWebViewWithConfiguration: WKWebViewConfiguration,
            forNavigationAction: WKNavigationAction,
            windowFeatures: WKWindowFeatures,
        ): WKWebView? {
            val request: NSURLRequest = forNavigationAction.request
            asked = request.URL?.absoluteString
            web.loadRequest(request)
            return null
        }
    }
}

/** The cookies of every page the app shows. */
class CookieManager private constructor() {
    fun setAcceptCookie(accept: Boolean) = Unit
    fun acceptCookie(): Boolean = true
    fun setAcceptThirdPartyCookies(webView: WebView, accept: Boolean) = Unit
    fun flush() = Unit

    fun removeAllCookies(callback: ValueCallback<Boolean>?) = onMain {
        val store = WKWebsiteDataStore.defaultDataStore().httpCookieStore
        store.getAllCookies { cookies ->
            val all = cookies.orEmpty().filterIsInstance<NSHTTPCookie>()
            all.forEach { store.deleteCookie(it, null) }
            callback?.onReceiveValue(all.isNotEmpty())
        }
    }

    companion object {
        private val one = CookieManager()
        fun getInstance(): CookieManager = one
    }
}
