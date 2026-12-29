package dev.daily

import android.annotation.SuppressLint
import android.app.Activity
import android.net.Uri
import android.os.Message
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

object WebViews {
    // The first Chrome the site starts on: its scripts use `static {}` blocks,
    // and an older one shows an empty page.
    private const val OLDEST_CHROME = 94

    private val chrome = Regex("""\bChrome/(\d+)""")

    // By what the page is told and not by the version of the package, which some
    // phone makers count in their own way. One that does not say is let through.
    fun isTooOld(userAgent: String): Boolean {
        val version = chrome.find(userAgent)?.groupValues?.get(1)?.toIntOrNull() ?: return false
        return version < OLDEST_CHROME
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            // The system's font size scales text in an app; Chrome, and so
            // the old app, laid the page out at its own size.
            textZoom = 100
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PAYMENT_REQUEST)) {
            WebSettingsCompat.setPaymentRequestEnabled(webView.settings, true)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
    }

    // A new window arrives without its address: a web view that is never
    // shown takes the first one and hands it over. Redirect links of the API
    // count the read, so those load there, with the member's cookies, and the
    // address they lead to is the one handed over.
    fun catchFirstUrl(activity: Activity, message: Message, onUrl: (Uri) -> Unit) {
        val catcher = WebView(activity)
        catcher.settings.javaScriptEnabled = true
        fun done(uri: Uri) {
            catcher.stopLoading()
            catcher.post { catcher.destroy() }
            onUrl(uri)
        }
        catcher.webViewClient = object : WebViewClient() {
            private var isDone = false

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                if (Config.isApi(request.url)) {
                    return false
                }
                if (!isDone) {
                    isDone = true
                    done(request.url)
                }
                return true
            }
        }
        (message.obj as WebView.WebViewTransport).webView = catcher
        message.sendToTarget()
    }
}

// A video that asks for the whole screen gets it.
open class FullscreenChromeClient(private val activity: Activity) : WebChromeClient() {
    private var screen: View? = null
    private var onHidden: CustomViewCallback? = null

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        if (screen != null) {
            callback.onCustomViewHidden()
            return
        }
        screen = view
        onHidden = callback
        (activity.window.decorView as FrameLayout).addView(
            view,
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        bars().apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onHideCustomView() {
        (activity.window.decorView as FrameLayout).removeView(screen)
        screen = null
        onHidden?.onCustomViewHidden()
        onHidden = null
        bars().show(WindowInsetsCompat.Type.systemBars())
    }

    val isFullscreen: Boolean get() = screen != null

    private fun bars() = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
}
