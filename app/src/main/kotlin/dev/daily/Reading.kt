package dev.daily

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.RectF
import android.net.Uri
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.core.net.toUri
import org.json.JSONArray
import org.json.JSONObject

// Read on a post page: the article opens behind the app's web view, and the
// post page sinks into a drawer at the bottom, drawn by the web layer. The
// counterpart of Reading.swift in the ios repo, with the same messages.
class ReadingController(
    private val activity: LauncherActivity,
    private val container: FrameLayout,
    private val shell: ShellWebView,
    private val dispatch: (event: String, detail: Any?) -> Unit,
) {
    private var article: ArticleWebView? = null
    private var wrap: FrameLayout? = null
    private var move: ValueAnimator? = null
    private var isStepped = false
    private var isLoading = false
    private var isSecure = false
    private var loadError: String? = null
    private var pageColor: Int? = null
    private var lastScrollY = 0
    private var lastTapAt = 0L

    // Asked for last. A load that failed before it drew anything leaves the
    // web view on the page before it, so the controls work from this one.
    private var lastRequested: Uri? = null

    // The article's process ended while the app was out of view.
    private var isGone = false

    private val density = activity.resources.displayMetrics.density

    val isOpen: Boolean get() = article != null

    fun handle(payload: JSONObject) {
        when (payload.optString("action")) {
            "open" -> webUri(payload, "url")?.let(::open)
            "close" -> close()
            "touch" -> touch(payload)
            "reload" -> article?.let {
                val requested = lastRequested
                if (loadError != null && requested != null) {
                    it.loadUrl(requested.toString())
                } else {
                    it.reload()
                }
            }
            "back" -> article?.takeIf { it.canGoBack() }?.goBack()
            "forward" -> article?.takeIf { it.canGoForward() }?.goForward()
            "external" -> {
                val uri = webUri(payload, "url")
                    ?: article?.url?.toUri()?.takeIf { payload.isNull("url") }
                    ?: lastRequested?.takeIf { payload.isNull("url") }
                uri?.let { Browser.openOutside(activity, it) }
            }
        }
    }

    // Only web pages: a URL from the web layer must never launch another app.
    private fun webUri(payload: JSONObject, key: String): Uri? =
        payload.optString(key).takeIf(String::isNotEmpty)?.toUri()?.takeIf(Config::isWeb)

    private fun touch(payload: JSONObject) {
        // With no article behind it, a boundary would hand the top of the app
        // to an empty container (a late message after a close).
        if (!isOpen) {
            return
        }

        shell.passthroughBoundary =
            if (payload.isNull("boundary")) null else payload.getDouble("boundary").toFloat()
        shell.touchIslands = payload.optJSONArray("islands").toRects()

        if (!payload.isNull("floor")) {
            val limit = (container.height - 100 * density).coerceAtLeast(0f)
            val floor = (payload.getDouble("floor").toFloat() * density).coerceIn(0f, limit)
            moveFloor(floor.toInt(), payload.optLong("duration", 0))
        }
        if (payload.has("up") && payload.optBoolean("up") != isStepped) {
            isStepped = payload.optBoolean("up")
            step()
        }
    }

    private fun JSONArray?.toRects(): List<RectF> = (0 until (this?.length() ?: 0)).mapNotNull {
        val rect = this!!.optJSONArray(it)?.takeIf { sides -> sides.length() == 4 }
            ?: return@mapNotNull null
        val (x, y, width, height) = List(4) { side -> rect.optDouble(side, 0.0).toFloat() }
        RectF(x, y, x + width, y + height)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun open(uri: Uri) {
        // Opened from the post page's own Read or link: the reader's tap.
        lastTapAt = SystemClock.uptimeMillis()
        lastRequested = uri
        article?.let {
            it.loadUrl(uri.toString())
            return
        }

        val article = ArticleWebView(activity)
        WebViews.configure(article)
        article.setBackgroundColor(activity.shellColor)
        article.webViewClient = Client()
        article.webChromeClient = Chrome()
        article.setDownloadListener { url, _, _, _, _ ->
            // Only soon after a tap: a page may not send the reader away.
            if (SystemClock.uptimeMillis() - lastTapAt < TAP_WINDOW_MS) {
                url.toUri().takeIf(Config::isWeb)?.let { Browser.openOutside(activity, it) }
            }
        }
        article.onReaderScroll = { y ->
            val points = (y / density).toInt()
            if (points != lastScrollY) {
                lastScrollY = points
                dispatch("reading-scroll", JSONObject().put("y", points))
            }
        }

        val wrap = FrameLayout(activity)
        wrap.addView(article, match())
        wrap.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, STEP_RADIUS * density)
            }
        }
        container.addView(wrap, 0, match())
        this.wrap = wrap
        this.article = article
        lastScrollY = 0

        shell.setBackgroundColor(Color.TRANSPARENT)
        activity.onReadingChanged()
        article.loadUrl(uri.toString())
    }

    private fun match() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )

    // The article ends where the drawer's controls begin, as every in-app
    // browser ends the page above its own chrome.
    private fun moveFloor(floor: Int, duration: Long) {
        val wrap = wrap ?: return
        val params = wrap.layoutParams as FrameLayout.LayoutParams
        move?.cancel()
        if (params.bottomMargin == floor) {
            return
        }
        if (duration <= 0) {
            params.bottomMargin = floor
            wrap.layoutParams = params
            return
        }
        move = ValueAnimator.ofInt(params.bottomMargin, floor).apply {
            this.duration = duration
            interpolator = travel
            addUpdateListener {
                params.bottomMargin = it.animatedValue as Int
                wrap.layoutParams = params
            }
            start()
        }
    }

    // Up, the page steps back behind the post inside a dark frame.
    private fun step() {
        val wrap = wrap ?: return
        wrap.clipToOutline = isStepped
        val scale = if (isStepped) STEP_SCALE else 1f
        wrap.animate().scaleX(scale).scaleY(scale).setDuration(300).setInterpolator(travel).start()
        activity.onReadingChanged()
    }

    // The color around the article: its own at rest, the app's when the post
    // stands over it.
    val frameColor: Int? get() = if (isOpen && !isStepped) pageColor else null

    fun close() {
        val article = article ?: return
        move?.cancel()
        container.removeView(wrap)
        article.stopLoading()
        article.destroy()
        this.article = null
        wrap = null
        isStepped = false
        isLoading = false
        loadError = null
        pageColor = null
        lastRequested = null
        lastTapAt = 0
        isGone = false
        shell.passthroughBoundary = null
        shell.touchIslands = emptyList()
        shell.setBackgroundColor(activity.shellColor)
        activity.onReadingChanged()
    }

    fun onPause() {
        article?.onPause()
    }

    fun onResume() {
        if (isGone) {
            openAgain()
        }
        article?.onResume()
    }

    private fun openAgain() {
        val again = lastRequested
        val wasStepped = isStepped
        close()
        if (again != null) {
            open(again)
            isStepped = wasStepped
            step()
        }
    }

    private fun sendState() {
        val article = article ?: return
        val shown = if (loadError != null) lastRequested?.toString() else article.url
        dispatch(
            "reading-state",
            JSONObject()
                .put("url", shown ?: JSONObject.NULL)
                .put("title", article.title ?: JSONObject.NULL)
                .put("canGoBack", article.canGoBack())
                .put("canGoForward", article.canGoForward())
                .put("loading", isLoading)
                .put("secure", isSecure)
                .put("error", loadError ?: JSONObject.NULL),
        )
    }

    // True when the article should not load it itself.
    private fun route(uri: Uri, isTap: Boolean): Boolean {
        if (!Config.isWeb(uri)) {
            // Another app opens only on the reader's own tap, and only the
            // system's own kinds: a page can fake a tap.
            if (isTap && uri.scheme?.lowercase() in otherAppSchemes) {
                Browser.openApp(activity, uri.toString())
            }
            return true
        }
        if (isTap && Config.isShell(uri)) {
            // The web layer closes the drawer and routes to it.
            dispatch("reading-link", JSONObject().put("url", uri.toString()))
            return true
        }
        lastRequested = uri
        if (isTap) {
            lastTapAt = SystemClock.uptimeMillis()
        }
        return false
    }

    private inner class Client : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.isForMainFrame &&
                route(request.url, isTap = request.hasGesture() && !request.isRedirect)

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            loadError = null
            isLoading = true
            isSecure = url.startsWith("https:")
            sendState()
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            readColor()
            sendState()
        }

        override fun onPageFinished(view: WebView, url: String) {
            isLoading = false
            readColor()
            sendState()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            sendState()
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (request.isForMainFrame) {
                loadError = error.description?.toString() ?: "The page could not be loaded"
                isLoading = false
                // The web layer says why; Chromium's own error page would
                // show the address behind it.
                view.loadUrl("about:blank")
                sendState()
            }
        }

        // A heavy page can lose its process; load it again rather than let
        // the app go down with it.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view === article) {
                activity.report.event(
                    "page_crashed",
                    "view" to "article",
                    "crashed" to detail.didCrash(),
                    "visible" to activity.isInView,
                )
                // Out of view it would only be taken again: onResume does it.
                if (activity.isInView) openAgain() else isGone = true
            }
            return true
        }
    }

    private inner class Chrome : FullscreenChromeClient(activity) {
        override fun onReceivedTitle(view: WebView, title: String?) = sendState()

        // A new window from the article opens in the article.
        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message,
        ): Boolean {
            if (!isUserGesture) {
                return false
            }
            WebViews.catchFirstUrl(activity, resultMsg) { uri ->
                if (!route(uri, isTap = true)) {
                    article?.loadUrl(uri.toString())
                }
            }
            return true
        }
    }

    private fun readColor() {
        article?.evaluateJavascript(PAGE_COLOR_SCRIPT) { result ->
            val parts = result.trim('"').split(',').mapNotNull(String::toIntOrNull)
            if (parts.size == 3 && isOpen) {
                pageColor = Color.rgb(parts[0], parts[1], parts[2])
                activity.onReadingChanged()
            }
        }
    }

    private companion object {
        const val STEP_SCALE = 0.94f
        const val STEP_RADIUS = 16f
        const val TAP_WINDOW_MS = 10_000L
        val travel = PathInterpolator(0.32f, 0.72f, 0f, 1f)
        val otherAppSchemes = setOf("mailto", "tel", "sms", "smsto", "geo", "market")

        // Any CSS color comes back as opaque sRGB, laid over white as the
        // page itself shows it.
        const val PAGE_COLOR_SCRIPT = """
            (() => {
              const opaque = (value) =>
                value && value !== 'transparent' && !/rgba\([^)]*,\s*0\)$/.test(value);
              const body = document.body ? getComputedStyle(document.body).backgroundColor : '';
              const root = getComputedStyle(document.documentElement).backgroundColor;
              const context = document.createElement('canvas').getContext('2d');
              if (!context) { return ''; }
              context.fillStyle = '#fff';
              context.fillRect(0, 0, 1, 1);
              context.fillStyle = opaque(body) ? body : opaque(root) ? root : '#fff';
              context.fillRect(0, 0, 1, 1);
              return [...context.getImageData(0, 0, 1, 1).data].slice(0, 3).join(',');
            })()
        """
    }
}
