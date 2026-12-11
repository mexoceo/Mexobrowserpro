package com.mexo.browser.core

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.net.Uri
import android.os.Message
import android.webkit.GeolocationPermissions
import android.webkit.SslErrorHandler
import android.net.http.SslError
import java.io.ByteArrayInputStream

/** Callbacks the hosting activity implements; the tab classes stay UI-free. */
interface BrowserEvents {
    fun onProgress(tab: BrowserTab, progress: Int)
    fun onTitleChanged(tab: BrowserTab, title: String?)
    fun onPageStarted(tab: BrowserTab, url: String)
    fun onPageFinished(tab: BrowserTab, url: String, title: String?)
    fun onPageError(tab: BrowserTab, url: String, description: String)
    fun onDownloadRequested(url: String, suggestedFilename: String?, mimeType: String?, contentLength: Long)
    fun onFileChooser(filePathCallback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
    fun onPermissionRequest(request: PermissionRequest)
    fun onGeolocationPrompt(origin: String, callback: GeolocationPermissions.Callback)
    fun onShowCustomView(view: View, callback: WebChromeClient.CustomViewCallback)
    fun onHideCustomView()
    fun onCreateNewWindow(isDialog: Boolean): BrowserTab?
    fun onFavicon(tab: BrowserTab, icon: Bitmap?)
}

data class BrowserPrefs(
    val javaScriptEnabled: Boolean = true,
    val textZoom: Int = 100,
    val desktopModeDefault: Boolean = false,
    val doNotTrack: Boolean = false,
    val mediaAutoplay: Boolean = true,
    val zoomControls: Boolean = true,
    val thirdPartyCookies: Boolean = false,
    val httpsUpgrade: Boolean = true,
    val darkenWeb: Boolean = false,
    val stopAppRedirects: Boolean = false,
    val forcedZoom: Boolean = false
)

class BrowserTab(
    val id: Long,
    val isPrivate: Boolean,
    private val events: BrowserEvents
) {
    lateinit var webView: WebView
        private set

    var desktopMode: Boolean = false
    var pinned: Boolean = false
    /** Tab group colour tag: 0 = none, 1 = pink, 2 = blue, 3 = green, 4 = orange. */
    var groupTag: Int = 0
    var thumbnail: Bitmap? = null
    var showingHome: Boolean = true
    var lastErrorUrl: String? = null
    var pendingUrl: String? = null
    var errorPageActive: Boolean = false
    var favicon: Bitmap? = null
    var httpsUpgrade: Boolean = true
    var stopAppRedirects: Boolean = false
    /** Original http:// URL when the last navigation was upgraded to https. */
    var upgradedFromUrl: String? = null

    val currentUrl: String get() = webView.url ?: ""
    val title: String get() = webView.title ?: ""

    @SuppressLint("SetJavaScriptEnabled")
    fun createWebView(context: Context, prefs: BrowserPrefs): WebView {
        val wv = WebView(context)
        webView = wv
        wv.settings.apply {
            javaScriptEnabled = prefs.javaScriptEnabled
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            setSupportZoom(true)
            builtInZoomControls = prefs.zoomControls || prefs.forcedZoom
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            textZoom = prefs.textZoom
            mediaPlaybackRequiresUserGesture = !prefs.mediaAutoplay
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            // Privacy: never let WebView store form/autofill data on disk.
            saveFormData = false
        }
        if (isPrivate) {
            // Private tabs: no disk cache, cookies cleared when the tab closes.
            wv.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        }
        try {
            CookieManager.getInstance().setAcceptThirdPartyCookies(wv, prefs.thirdPartyCookies)
        } catch (_: Exception) {
        }
        desktopMode = prefs.desktopModeDefault
        httpsUpgrade = prefs.httpsUpgrade
        stopAppRedirects = prefs.stopAppRedirects
        applyDarken(prefs.darkenWeb)
        applyUserAgent()

        wv.webViewClient = MexoWebViewClient(this, events)
        wv.webChromeClient = MexoWebChromeClient(this, events)
        wv.setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
            val name = try {
                android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
            } catch (_: Exception) {
                null
            }
            events.onDownloadRequested(url, name, mimeType, contentLength)
        }
        return wv
    }

    fun applyUserAgent() {
        val ua = if (desktopMode) DESKTOP_UA else MOBILE_UA
        webView.settings.userAgentString = ua
        webView.settings.useWideViewPort = desktopMode
        webView.settings.loadWithOverviewMode = true
    }

    /**
     * "Darken websites" (enhanced dark mode): let the WebView engine darken
     * page colours algorithmically. Available on Android 13+; older versions
     * keep the page as-is (the Extensions night-mode module still works).
     */
    fun applyDarken(on: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try {
                webView.settings.isAlgorithmicDarkeningAllowed = on
            } catch (_: Exception) {
            }
        }
    }

    fun applyDesktopMode(on: Boolean) {
        desktopMode = on
        applyUserAgent()
    }

    fun load(rawUrl: String, prefs: BrowserPrefs) {
        showingHome = false
        lastErrorUrl = null
        errorPageActive = false
        // "Always use secure connections": upgrade http:// navigations to
        // https:// first; the error page offers the original if it fails.
        var url = rawUrl
        upgradedFromUrl = null
        if (prefs.httpsUpgrade && url.startsWith("http://")) {
            upgradedFromUrl = url
            url = "https://" + url.removePrefix("http://")
        }
        if (prefs.doNotTrack) {
            webView.loadUrl(url, mapOf("DNT" to "1"))
        } else {
            webView.loadUrl(url)
        }
    }

    fun destroy() {
        try {
            if (isPrivate) {
                webView.clearHistory()
                webView.clearCache(true)
            }
            webView.stopLoading()
            webView.webChromeClient = null
            webView.destroy()
        } catch (_: Exception) {
        }
        thumbnail = null
    }

    companion object {
        const val MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        const val HOME_URL = "mexo://home"
    }
}

private class MexoWebViewClient(
    private val tab: BrowserTab,
    private val events: BrowserEvents
) : WebViewClient() {

    private val emptyResponse: WebResourceResponse
        get() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))

    override fun shouldInterceptRequest(
        view: WebView,
        request: WebResourceRequest
    ): WebResourceResponse? {
        val url = request.url.toString()
        val scheme = request.url.scheme?.lowercase()
        if (scheme == "http" || scheme == "https") {
            val pageHost = try {
                view.url?.let { Uri.parse(it).host }
            } catch (_: Exception) {
                null
            }
            val verdict = AdBlocker.decide(
                url, pageHost, inferKind(request), request.isForMainFrame
            )
            if (verdict != Verdict.ALLOW) {
                return emptyResponse
            }
        }
        return super.shouldInterceptRequest(view, request)
    }

    /** Best-effort resource type from the Accept header and URL extension. */
    private fun inferKind(request: WebResourceRequest): ResourceKind {
        if (request.isForMainFrame) return ResourceKind.DOCUMENT
        val accept = request.requestHeaders?.get("Accept") ?: ""
        val url = request.url.toString().lowercase()
        val path = url.substringBefore('?')
        return when {
            accept.contains("text/css") || path.endsWith(".css") -> ResourceKind.STYLESHEET
            accept.startsWith("image/") || path.endsWith(".png") || path.endsWith(".jpg") ||
                path.endsWith(".jpeg") || path.endsWith(".gif") || path.endsWith(".webp") ||
                path.endsWith(".svg") || path.endsWith(".ico") -> ResourceKind.IMAGE
            path.endsWith(".js") || path.endsWith(".mjs") -> ResourceKind.SCRIPT
            path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".ttf") ||
                path.endsWith(".otf") || accept.contains("font/") -> ResourceKind.FONT
            path.endsWith(".mp4") || path.endsWith(".webm") || path.endsWith(".mp3") ||
                path.endsWith(".m3u8") || accept.startsWith("video/") ||
                accept.startsWith("audio/") -> ResourceKind.MEDIA
            accept.contains("text/html") -> ResourceKind.SUBDOCUMENT
            request.requestHeaders?.containsKey("X-Requested-With") == true -> ResourceKind.XHR
            else -> ResourceKind.OTHER
        }
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme == "http" && tab.httpsUpgrade && request.isForMainFrame) {
            tab.upgradedFromUrl = uri.toString()
            view.loadUrl("https://" + uri.toString().removePrefix("http://"))
            return true
        }
        return when (scheme) {
            "http", "https", "about", "data", "blob" -> false // WebView handles it
            else -> {
                // "Stop App Redirects": keep the user in the browser instead
                // of letting pages bounce them into other apps.
                if (tab.stopAppRedirects) return true
                // tel:, mailto:, sms:, intent:, market: and other app links
                try {
                    val intent = if (scheme == "intent") {
                        android.content.Intent.parseUri(uri.toString(), android.content.Intent.URI_INTENT_SCHEME)
                    } else {
                        android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                    }
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    view.context.startActivity(intent)
                    true
                } catch (_: Exception) {
                    true // No app can handle it: swallow instead of showing an error page.
                }
            }
        }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (favicon != null) tab.favicon = favicon
        events.onPageStarted(tab, url)
    }

    override fun onPageFinished(view: WebView, url: String) {
        events.onPageFinished(tab, url, view.title)
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) {
            events.onPageError(tab, request.url.toString(), error.description?.toString() ?: "Page failed to load")
        }
    }

    @Suppress("DEPRECATION")
    override fun onReceivedError(view: WebView, errorCode: Int, description: String, failingUrl: String) {
        events.onPageError(tab, failingUrl, description)
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        // Never bypass SSL errors. Cancel and show the error page.
        handler.cancel()
        events.onPageError(tab, error.url, "SSL certificate error. This site is not secure, so Mexo Browser blocked it.")
    }

    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
        // Treat a dead renderer like a page error so the activity can rebuild the tab.
        events.onPageError(tab, view.url ?: "", "The page process stopped. Tap retry to reload.")
        return true
    }
}

private class MexoWebChromeClient(
    private val tab: BrowserTab,
    private val events: BrowserEvents
) : WebChromeClient() {

    override fun onProgressChanged(view: WebView, newProgress: Int) {
        events.onProgress(tab, newProgress)
    }

    override fun onReceivedTitle(view: WebView, title: String?) {
        events.onTitleChanged(tab, title)
    }

    override fun onReceivedIcon(view: WebView, icon: Bitmap?) {
        tab.favicon = icon
        events.onFavicon(tab, icon)
    }

    override fun onShowFileChooser(
        webView: WebView,
        filePathCallback: ValueCallback<Array<Uri>>,
        fileChooserParams: FileChooserParams
    ): Boolean = events.onFileChooser(filePathCallback, fileChooserParams)

    override fun onPermissionRequest(request: PermissionRequest) {
        events.onPermissionRequest(request)
    }

    override fun onGeolocationPermissionsShowPrompt(
        origin: String,
        callback: GeolocationPermissions.Callback
    ) {
        events.onGeolocationPrompt(origin, callback)
    }

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        events.onShowCustomView(view, callback)
    }

    override fun onHideCustomView() {
        events.onHideCustomView()
    }

    override fun onCreateWindow(
        view: WebView,
        isDialog: Boolean,
        isUserGesture: Boolean,
        resultMsg: Message
    ): Boolean {
        val newTab = events.onCreateNewWindow(isDialog) ?: return false
        val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
        transport.webView = newTab.webView
        resultMsg.sendToTarget()
        return true
    }
}
