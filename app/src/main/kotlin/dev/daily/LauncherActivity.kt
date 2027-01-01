package dev.daily

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.LayerDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient.FileChooserParams
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toDrawable
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// The app's one screen: the webapp in a web view, with the native pieces
// around it. Named after the old app's, see the manifest.
class LauncherActivity : ComponentActivity() {
    private val prefs get() = (application as DailyApplication).prefs
    val report get() = (application as DailyApplication).report
    private val memberSync get() = (application as DailyApplication).memberSync
    private val brief get() = (application as DailyApplication).brief
    private val handoff by lazy { Handoff(prefs) }
    private val nativeAuth by lazy { NativeAuth(this) }
    private val files by lazy { FileSaver(applicationContext) }
    private val attribution by lazy { Attribution(this) }

    private lateinit var root: LinearLayout
    private lateinit var guestBar: GuestBar
    private lateinit var content: FrameLayout
    private lateinit var refresh: ShellRefreshLayout
    private lateinit var shell: ShellWebView
    private lateinit var offline: View
    private lateinit var reading: ReadingController
    private var popup: Popup? = null

    // The page would stay empty, so it is never loaded. An update of the WebView
    // ends the app, and the next start finds the new one.
    private var isWebViewTooOld = false

    var shellColor: Int = Color.BLACK
        private set

    // Carries on from the system's splash, which has no logo when a link or a
    // notification opens the app.
    private lateinit var cover: View
    private var isDrawn = false
        set(value) {
            field = value
            cover.isVisible = !value
        }
    private var didShellFail = false
    private var requested: Uri? = null

    // The page's process ended, and nothing works in this web view anymore.
    private var isPageGone = false
    private var loadStartedAt = 0L
    private val giveUp = Runnable {
        shell.stopLoading()
        onShellFailed("timeout")
    }
    private var isAtHomeRoot = false
    private var isRestoring = false

    // Search was asked for, and opens ready to type in.
    private var isKeyboardWanted = false
    private var refreshJob: Job? = null

    // A sign-in this very page asked for and still waits on.
    private var awaitedProvider: String? = null

    // Where the member was going when the update's handoff stepped in.
    private var destination: Uri? = null

    private var onFiles: ValueCallback<Array<Uri>>? = null
    private val pickFiles = registerForActivityResult(StartActivityForResult()) { result ->
        onFiles?.onReceiveValue(pickedFiles(result.resultCode, result.data))
        onFiles = null
    }

    // Hands the result of a browser page straight back, once the browser has
    // checked that the return address is ours.
    private val authTab = AuthTabIntent.registerActivityResultLauncher(this) { result ->
        val link = result.resultUri
        val refused = result.resultCode == AuthTabIntent.RESULT_VERIFICATION_FAILED ||
            result.resultCode == AuthTabIntent.RESULT_VERIFICATION_TIMED_OUT
        val plainTab = plainTab
        this.plainTab = null
        when {
            result.resultCode == AuthTabIntent.RESULT_OK && link != null &&
                handoff.isReturn(link) -> finishHandoff(link)
            // It could not check just now: a tap on the page still gets back.
            refused && plainTab != null -> plainTab()
            // Closed: onResume takes it from here.
        }
    }
    private var plainTab: (() -> Unit)? = null
    private var pendingSession: JSONObject? = null

    // The browser's half of a sign-in, to go back to once we are in front.
    private var strayed: Uri? = null
    private var redeeming: Handoff.Purpose? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        prefs.hasOpened = true
        enableEdgeToEdge()
        shellColor = ContextCompat.getColor(this, R.color.background)
        showViews()
        brief.onState = onBriefState

        onBackPressedDispatcher.addCallback(this) { goBack() }

        val restored = savedInstanceState?.getString(STATE_URL)?.toUri()
        // Closed by the system while the browser stands over it: the answer
        // is still to come.
        isTabOpen = savedInstanceState?.getBoolean(STATE_TAB_OPEN) == true && handoff.isPending
        val isWaiting = isTabOpen
        if (isWebViewTooOld) {
            showUpdate()
        }
        lifecycleScope.launch {
            attribution.load(intent)
            if (isWaiting || isWebViewTooOld) {
                return@launch
            }
            if (restored != null) {
                load(restored)
            } else {
                restoreSession()
                start(intent)
            }
        }
    }

    // On a new phone, for a member who was signed in on the old one.
    private suspend fun restoreSession() {
        // Already on the way in.
        if (intent.data?.let(Config::fromDeepLink)?.let(handoff::isReturn) == true) {
            return
        }
        isRestoring = true
        try {
            if ((application as DailyApplication).restoreKey.restore()) {
                prefs.migrationAttemptsLeft = 0
            }
        } finally {
            isRestoring = false
        }
    }

    private fun start(intent: Intent) {
        val link = intent.data?.let(Config::fromDeepLink)
        if (link != null && handoff.isReturn(link)) {
            finishHandoff(link)
            return
        }
        val isStray = link != null && handoff.isStart(link)
        if (isStray && returnToBrowser(link)) {
            return
        }
        destination = link.takeUnless { isStray }
        if (!startMigration()) {
            loadDestination()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val link = intent.data?.let(Config::fromDeepLink)
        if (isRestoring) {
            // It opens once the member is signed in, or not. Tapping the icon
            // meanwhile leaves the link the app was opened with.
            if (link != null) setIntent(intent)
            return
        }
        setIntent(intent)
        if (link == null || isWebViewTooOld) {
            return
        }
        if (handoff.isReturn(link)) {
            finishHandoff(link)
            return
        }
        if (handoff.isStart(link)) {
            // Not ours to go on with: onResume ends what was pending.
            returnToBrowser(link)
            return
        }
        popup?.close()
        // The handoff's tab is gone with this link; it is offered again on
        // the next start.
        cancelHandoff("interrupted")
        awaitedProvider = null
        load(attribution.addTo(link))
    }

    override fun onResume() {
        super.onResume()
        if (!isPageGone) {
            shell.onResume()
            reading.onResume()
        }
        strayed?.let {
            strayed = null
            openStrayed(it)
            return
        }
        // Back without a link: the browser tab was closed. A link arrives
        // before this, in onNewIntent.
        if (isTabOpen && handoff.isPending) {
            endSignIn("closed")
        }
        isTabOpen = false
        // Unless a link or the end of a sign-in has loaded another by now.
        if (isPageGone) {
            load(requested ?: Config.baseUri)
        }
        HappeningNowWidget.refreshIfPlaced(this)
    }

    override fun onPause() {
        shell.onPause()
        reading.onPause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        memberSync.run()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_TAB_OPEN, isTabOpen)
        shell.url?.toUri()?.takeIf(Config::isShell)?.let {
            outState.putString(STATE_URL, it.buildUpon().fragment(null).build().toString())
        }
    }

    override fun onDestroy() {
        popup?.close()
        reading.close()
        root.removeCallbacks(giveUp)
        // Goes on playing; another screen may listen by now.
        if (brief.onState === onBriefState) brief.onState = null
        shell.destroy()
        super.onDestroy()
    }

    // region Views

    private fun showViews() {
        buildViews()
        setContentView(root)
        addContentView(cover, match())
    }

    // Only the views: a sign-in may be under way, and goes on.
    private fun replacePage() {
        isPageGone = false
        if (shellChrome.isFullscreen) shellChrome.onHideCustomView()
        popup?.close()
        reading.close()
        refreshJob?.cancel()
        root.removeCallbacks(giveUp)
        val old = shell
        showViews()
        isDrawn = false
        old.destroy()
    }

    val isInView get() = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun buildViews() {
        shell = ShellWebView(this)
        WebViews.configure(shell)
        isWebViewTooOld = WebViews.isTooOld(shell.settings.userAgentString)
        shell.settings.userAgentString += " DailyAndroid/${BuildConfig.VERSION_NAME}"
        shell.setBackgroundColor(shellColor)
        shell.webViewClient = ShellClient()
        shell.webChromeClient = shellChrome
        shell.setDownloadListener { url, agent, disposition, type, _ ->
            if (url.startsWith("blob:")) {
                runInShell("window.__dailySaveBlob?.(${JSONObject.quote(url)})")
            } else {
                url.toUri().takeIf(Config::isWeb)
                    ?.let { files.download(it, agent, disposition, type) }
            }
        }
        if (!Bridge(shell, ::onMessage).install()) {
            report.event("bridge_missing", "webview" to WebView.getCurrentWebViewPackage()?.versionName)
        }

        refresh = ShellRefreshLayout(this, shell).apply {
            setColorSchemeColors(Color.WHITE)
            setProgressBackgroundColorSchemeResource(R.color.surface)
            setOnRefreshListener(::refreshPage)
        }
        offline = buildNotice(
            getString(R.string.offline_title),
            getString(R.string.offline_message),
            R.string.retry,
            ::retry,
        ).apply { isVisible = false }
        cover = ImageView(this).apply {
            setImageResource(R.drawable.ic_splash)
            scaleType = ImageView.ScaleType.CENTER
            setBackgroundColor(shellColor)
            isClickable = true
            contentDescription = getString(R.string.loading)
        }
        content = FrameLayout(this).apply {
            addView(refresh, match())
            addView(offline, match())
        }
        guestBar = GuestBar(this) { leaveGuest() }.apply { isVisible = false }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(guestBar, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        reading = ReadingController(this, content, shell, ::dispatch)
        paintBars()

        // The page keeps clear of the system bars here, so it never needs to
        // know about them; its own `env(safe-area-inset-*)` stay zero.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            view.updatePadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard))
            paintBars()
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun match() = FrameLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.MATCH_PARENT,
    )

    // Takes the place of the page for good. The system names the app to update:
    // the WebView's own, or Chrome on Android 9 and older.
    private fun showUpdate() {
        val webView = WebView.getCurrentWebViewPackage()
        report.event("webview_too_old", "webview" to webView?.versionName)
        val name = webView?.applicationInfo?.loadLabel(packageManager) ?: getString(R.string.webview)
        val notice = buildNotice(
            getString(R.string.update_title, name),
            getString(R.string.update_message),
            R.string.update,
        ) { Browser.openStore(this, webView?.packageName ?: "com.google.android.webview") }
        content.addView(notice, match())
        refresh.isInvisible = true
        isDrawn = true
    }

    private fun buildNotice(
        title: String,
        message: String,
        action: Int,
        onAction: () -> Unit,
    ): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        setBackgroundColor(ContextCompat.getColor(context, R.color.background))
        val gap = (16 * resources.displayMetrics.density).toInt()
        fun text(value: String, size: Float) = TextView(context).apply {
            text = value
            textSize = size
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        addView(text(title, 20f).apply { setPadding(gap, 0, gap, 0) })
        addView(text(message, 15f).apply { setPadding(gap, gap / 2, gap, gap) })
        addView(
            Button(context).apply {
                setText(action)
                setOnClickListener { onAction() }
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
    }

    fun onReadingChanged() {
        refresh.isEnabled = !reading.isOpen && !guestBar.isVisible
        paintBars()
    }

    private fun paintBars() {
        val color = if (guestBar.isVisible) {
            ContextCompat.getColor(this, R.color.surface)
        } else if (reading.isOpen) {
            reading.frameColor ?: ContextCompat.getColor(this, R.color.background)
        } else {
            shellColor
        }
        // Under the article it is the drawer that reaches the bottom.
        val bottom = if (reading.isOpen) shellColor else color
        root.background = LayerDrawable(arrayOf(color.toDrawable(), bottom.toDrawable())).apply {
            setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
            setLayerHeight(1, root.paddingBottom)
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = isLight(color)
            isAppearanceLightNavigationBars = isLight(bottom)
        }
    }

    private fun isLight(color: Int) = ColorUtils.calculateLuminance(color) > 0.5

    // endregion

    // region Navigation

    private fun load(uri: Uri) {
        if (isPageGone) {
            replacePage()
        }
        showOffline(false)
        didShellFail = false
        requested = uri
        isKeyboardWanted = Links.isReadyToType(uri)
        if (isKeyboardWanted) {
            // Without it the page has no focus to give, and says nothing.
            shell.requestFocus()
        }
        // A network that is up but answers nothing reports no error for
        // minutes, over an empty page.
        root.removeCallbacks(giveUp)
        root.postDelayed(giveUp, LOAD_LIMIT_MS)
        loadStartedAt = SystemClock.elapsedRealtime()
        shell.loadUrl(uri.toString())
    }

    private fun onShellFailed(reason: String) {
        report.event("page_failed", "reason" to reason, "online" to isOnline())
        loadStartedAt = 0
        root.removeCallbacks(giveUp)
        didShellFail = true
        isDrawn = true
        showOffline(true)
    }

    private fun loadDestination() {
        load(attribution.addTo(destination ?: Config.baseUri))
        destination = null
    }

    // The page behind is the browser's own error, which a screen reader would
    // still find.
    private fun showOffline(isOffline: Boolean) {
        offline.isVisible = isOffline
        refresh.isInvisible = isOffline
    }

    private fun retry() {
        if (isRestoring) {
            return
        }
        // Without a connection the first start could not sign the member in.
        lifecycleScope.launch {
            val before = intent
            restoreSession()
            // A link came in meanwhile.
            if (intent !== before) start(intent) else reload()
        }
    }

    private fun reload() {
        if (didShellFail) {
            // Where the member was going, should the move come first.
            destination = destination ?: loadedUri ?: requested
            if (startMigration()) {
                showOffline(false)
                return
            }
            destination = null
        }
        showOffline(false)
        didShellFail = false
        if (loadedUri != null) shell.reload() else load(requested ?: Config.baseUri)
    }

    // Null for the empty page before the first one arrives.
    private val loadedUri: Uri? get() = shell.url?.toUri()?.takeIf(Config::isWeb)

    private fun leaveGuest() {
        // Back to the page that sent the member there.
        val history = shell.copyBackForwardList()
        val steps = (history.currentIndex - 1 downTo 0)
            .firstOrNull { Config.isShell(history.getItemAtIndex(it).url.toUri()) }
            ?.let { it - history.currentIndex }
        if (steps != null) shell.goBackOrForward(steps) else loadDestination()
    }

    private fun goBack() {
        when {
            shellChrome.isFullscreen -> shellChrome.onHideCustomView()
            popup != null -> popup?.goBack()
            guestBar.isVisible -> if (shell.canGoBack()) shell.goBack() else leaveGuest()
            // The page first: a sheet, a menu or the reading drawer closes.
            else -> shell.evaluateJavascript("!!window.dailyNative?.back?.()") { used ->
                when {
                    used == "true" -> Unit
                    isAtHomeRoot || !shell.canGoBack() -> moveTaskToBack(true)
                    else -> shell.goBack()
                }
            }
        }
    }

    // Leaves the shell where it is unless the address belongs in it.
    private fun route(uri: Uri, hasGesture: Boolean): Boolean {
        val isInGuest = shell.url?.toUri()?.let { !Config.isShell(it) } == true
        return when {
            // Only the app itself goes there, with a code it asked for.
            handoff.isReturn(uri) -> true
            Config.isShell(uri) || Config.isApi(uri) || Config.isGuest(uri) -> false
            Config.isWeb(uri) -> {
                // An authorization may lead through hosts we do not know
                // (a company's own sign-in).
                if (isInGuest && guestBar.isVisible) {
                    return false
                }
                Browser.openTab(this, uri)
                true
            }
            else -> {
                if (hasGesture) Browser.openApp(this, uri.toString())
                true
            }
        }
    }

    private fun onShellMoved(url: String?) {
        val uri = url?.toUri() ?: return
        val isGuest = Config.isWeb(uri) && !Config.isShell(uri) && !Config.isApi(uri)
        guestBar.host = uri.host
        guestBar.isVisible = isGuest
        onReadingChanged()
    }

    private inner class ShellClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.isForMainFrame && route(request.url, request.hasGesture()).also { isElsewhere ->
                if (isElsewhere) root.removeCallbacks(giveUp)
            }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            // A full load of the app closes the article behind it.
            reading.close()
            isAtHomeRoot = false
            onShellMoved(url)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            root.removeCallbacks(giveUp)
            isDrawn = true
            // An error page of the browser's own is one that failed.
            if (loadStartedAt > 0 && !didShellFail) {
                report.event("page_shown", "ms" to SystemClock.elapsedRealtime() - loadStartedAt)
            }
            loadStartedAt = 0
        }

        override fun onPageFinished(view: WebView, url: String) {
            isDrawn = true
            if (!didShellFail) {
                showOffline(false)
                memberSync.run()
                // Again after a load that failed: the connection may be back.
                HappeningNowWidget.refreshIfPlaced(this@LauncherActivity)
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            if (request.isForMainFrame) {
                onShellFailed("error ${error.errorCode}")
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            response: WebResourceResponse,
        ) {
            if (request.isForMainFrame && response.statusCode >= 500 && Config.isShell(request.url)) {
                report.event("page_failed", "reason" to "http ${response.statusCode}", "online" to true)
            }
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            // Nothing is ever loaded behind the notice to update.
            if (view !== shell || isPageGone || isWebViewTooOld) {
                return true
            }
            report.event(
                "page_crashed",
                "view" to "app",
                "crashed" to detail.didCrash(),
                "visible" to isInView,
            )
            isPageGone = true
            // It no longer waits for the answer: another page takes it.
            awaitedProvider = null
            root.removeCallbacks(giveUp)
            // Unless it was still on its way to one, a link just opened say.
            if (loadStartedAt == 0L) {
                view.url?.toUri()?.takeIf(Config::isShell)?.let { requested = it }
            }
            // Android takes the process to free memory. Loaded again out of view,
            // the page would only be taken again, over and over: onResume does it.
            if (isInView) {
                load(requested ?: Config.baseUri)
            }
            return true
        }
    }

    private val shellChrome by lazy {
        object : FullscreenChromeClient(this) {
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message,
            ): Boolean {
                // As a browser's popup blocker.
                if (!isUserGesture) {
                    return false
                }
                popup?.close()
                popup = Popup(resultMsg)
                return true
            }

            override fun onShowFileChooser(
                webView: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean = chooseFiles(callback, params)
        }
    }

    // endregion

    // region Popups

    // A window the page opened. Until its first address is known it is not
    // shown: most are links that belong in the browser. An authorization or
    // a checkout stays, over the app, because it reports to its opener.
    private inner class Popup(message: Message) {
        private val web = WebView(this@LauncherActivity)
        private val bar = GuestBar(this@LauncherActivity) { close() }
        private val panel = LinearLayout(this@LauncherActivity).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = false
            isClickable = true
            setBackgroundColor(ContextCompat.getColor(context, R.color.background))
            addView(bar, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }

        init {
            WebViews.configure(web)
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = request.isForMainFrame && routePopup(request.url)

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    bar.host = url.toUri().host
                }

                override fun onRenderProcessGone(
                    view: WebView,
                    detail: RenderProcessGoneDetail,
                ): Boolean {
                    report.event("page_crashed", "view" to "popup", "crashed" to detail.didCrash())
                    close()
                    return true
                }
            }
            web.webChromeClient = object : FullscreenChromeClient(this@LauncherActivity) {
                override fun onCloseWindow(window: WebView) = close()
            }
            content.addView(panel, match())
            (message.obj as WebView.WebViewTransport).webView = web
            message.sendToTarget()
        }

        private fun routePopup(uri: Uri): Boolean {
            if (Config.isGuest(uri) || (panel.isVisible && Config.isWeb(uri))) {
                panel.isVisible = true
                return false
            }
            // Loads unseen: a redirect link counts the read with the
            // member's cookies, then leads on.
            if (Config.isApi(uri)) {
                return false
            }
            close()
            when {
                handoff.isReturn(uri) -> Unit
                Config.isShell(uri) -> load(uri)
                Config.isWeb(uri) -> Browser.openTab(this@LauncherActivity, uri)
                else -> Browser.openApp(this@LauncherActivity, uri.toString())
            }
            return true
        }

        fun goBack() {
            if (web.canGoBack()) web.goBack() else close()
        }

        fun close() {
            if (popup !== this) {
                return
            }
            popup = null
            content.removeView(panel)
            // Not from inside its own callback.
            web.post { web.destroy() }
        }
    }

    // endregion

    // region Bridge

    private fun onMessage(name: String, payload: Any?) {
        val body = payload as? JSONObject
        when (name) {
            "haptic" -> playHaptic(body?.optString("style"))
            "nav-state" -> isAtHomeRoot = body?.optBoolean("isHome") == true
            "reading" -> body?.let(reading::handle)
            "native-auth" -> body?.let(::signIn)
            "session-handoff" -> {
                dispatch("session-handoff", pendingSession)
                if (pendingSession == null) redeeming = null
                pendingSession = null
            }
            // Until then the move is offered again on the next start.
            "session-handoff-done" -> redeeming?.let {
                redeeming = null
                reportHandoff(it, if (payload == true) "signed_in" else "refused")
                if (payload == true) {
                    prefs.migrationAttemptsLeft = 0
                    // Kept in memory for a while otherwise, and lost with it.
                    CookieManager.getInstance().flush()
                }
            }
            "push-state" -> lifecycleScope.launch { dispatch("push-state", Push.isOn(prefs)) }
            // A page starts with who was there last, and may say so after they
            // signed out.
            "push-user-id" -> (payload as? String)?.takeIf { ReaderApi.hasSession() }?.let {
                // Signed in, whichever way: nothing left to bring over.
                prefs.migrationAttemptsLeft = 0
                CookieManager.getInstance().flush()
                if (prefs.memberId != it) {
                    (application as DailyApplication).forgetMember()
                    prefs.memberId = it
                    memberSync.run()
                }
                Push.identify(it, prefs, report)
            }
            "push-subscribe" -> lifecycleScope.launch { dispatch("push-subscribe", Push.turnOn(prefs, report)) }
            "push-unsubscribe" -> Push.turnOff(prefs)
            "brief-audio" -> body?.let(brief::handle)
            "page-look" -> body?.let(::onPageLook)
            "field-focused" -> if (isKeyboardWanted) {
                isKeyboardWanted = false
                WindowCompat.getInsetsController(window, shell).show(WindowInsetsCompat.Type.ime())
            }
            "share" -> body?.let(::share)
            "save-file" -> body?.let(::saveFile)
        }
    }

    // Only to our own pages: an authorization page in the shell hears nothing.
    private fun runInShell(script: String) {
        // It would start the process again.
        if (isPageGone) {
            return
        }
        if (shell.url?.toUri()?.let(Config::isShell) == true) {
            shell.evaluateJavascript(script, null)
        }
    }

    private fun dispatch(event: String, detail: Any?) {
        // Wrapped in an array to encode any value, strings included.
        val json = JSONArray().put(detail ?: JSONObject.NULL).toString()
        runInShell(
            "window.dispatchEvent(new CustomEvent(${JSONObject.quote(event)}, { detail: $json[0] }))",
        )
    }

    private val onBriefState = { state: BriefPlayer.State ->
        dispatch(
            "brief-audio-state",
            JSONObject().put("id", state.id ?: JSONObject.NULL).put("isPlaying", state.isPlaying),
        )
    }

    private fun playHaptic(style: String?) {
        val feedback = when (style) {
            "success" -> HapticFeedbackConstantsCompat.CONFIRM
            "medium" -> HapticFeedbackConstantsCompat.CONTEXT_CLICK
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        ViewCompat.performHapticFeedback(shell, feedback)
    }

    private fun onPageLook(body: JSONObject) {
        val rgb = body.optJSONArray("color")
        if (rgb?.length() == 3) {
            shellColor = Color.rgb(rgb.optInt(0), rgb.optInt(1), rgb.optInt(2))
            if (!reading.isOpen) {
                shell.setBackgroundColor(shellColor)
            }
            paintBars()
        }
        // Bounded, so a bad value cannot push the spinner off screen.
        val density = resources.displayMetrics.density
        val top = (body.optDouble("topChrome", 0.0).coerceIn(0.0, 200.0) * density).toInt()
        refresh.setProgressViewOffset(false, top - refresh.progressCircleDiameter, top + (32 * density).toInt())
    }

    // The web layer refetches what is on screen and answers when it is done;
    // a page that cannot is reloaded. An answer that never comes ends the
    // spinner after a cap.
    private fun refreshPage() {
        refreshJob?.cancel()
        refresh.announceForAccessibility(getString(R.string.refreshing))
        shell.evaluateJavascript(
            "(() => { const refresh = window.dailyNative?.refresh; if (!refresh) { return false; } " +
                "window.__dailyRefreshed = false; " +
                "Promise.resolve(refresh()).finally(() => { window.__dailyRefreshed = true; }); " +
                "return true; })()",
        ) { started ->
            refreshJob = lifecycleScope.launch {
                if (started != "true") {
                    shell.reload()
                    delay(RELOAD_SPIN_MS)
                } else {
                    var isDone = false
                    var waited = 0L
                    while (!isDone && waited < REFRESH_LIMIT_MS) {
                        delay(REFRESH_POLL_MS)
                        waited += REFRESH_POLL_MS
                        shell.evaluateJavascript("window.__dailyRefreshed === true") {
                            isDone = it == "true"
                        }
                    }
                }
                refresh.isRefreshing = false
            }
        }
    }

    private fun share(body: JSONObject) {
        val text = listOf("text", "url").map { body.optString(it) }.filter(String::isNotBlank)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text.joinToString("\n"))
        body.optString("title").takeIf(String::isNotBlank)
            ?.let { send.putExtra(Intent.EXTRA_TITLE, it).putExtra(Intent.EXTRA_SUBJECT, it) }
        // It is from daily.dev already.
        val ourselves = arrayOf(ComponentName(this, ShareActivity::class.java))
        startActivity(
            Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ourselves),
        )
    }

    private fun saveFile(body: JSONObject) {
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val isSaved = body.has("data") &&
                files.save(body.optString("name"), body.optString("type"), body.optString("data"))
            launch(kotlinx.coroutines.Dispatchers.Main) {
                val note = if (isSaved) R.string.saved_to_downloads else R.string.save_failed
                Toast.makeText(this@LauncherActivity, note, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // endregion

    // region Sign-in and session

    private var isTabOpen = false

    private fun signIn(body: JSONObject) {
        val provider = body.optString("provider")
        val canUseBrowser = body.optBoolean("browser")
        awaitedProvider = provider
        if (provider != "google") {
            signInWithBrowser(provider, body)
            return
        }
        lifecycleScope.launch {
            when (val result = nativeAuth.google()) {
                is NativeAuth.Result.Token -> replySignIn(
                    provider,
                    JSONObject()
                        .put("token", result.token)
                        .put("nonce", result.nonce)
                        .put("name", result.name),
                )
                NativeAuth.Result.Cancelled -> replySignIn(
                    provider,
                    JSONObject().put("error", "Cancelled").put("cancelled", true),
                )
                // No Play services, no Google account on the device: the
                // browser can still do it.
                is NativeAuth.Result.Failed -> {
                    // The page hears nothing of it when the browser takes over.
                    report.event(
                        "sign_in_failed",
                        "provider" to provider,
                        "code" to result.code,
                        "reason" to result.reason,
                        "browser" to canUseBrowser,
                    )
                    if (canUseBrowser) {
                        signInWithBrowser(provider, body)
                    } else {
                        replySignIn(
                            provider,
                            JSONObject().put("error", result.reason).put("code", result.code),
                        )
                    }
                }
            }
        }
    }

    private fun signInWithBrowser(provider: String, body: JSONObject) {
        val intent = body.optString("signupIntent").takeIf(String::isNotEmpty)
        val uri = handoff.begin(Handoff.Purpose.SignIn(provider), intent)
        isTabOpen = openHandoff(uri)
        if (isTabOpen) {
            reportHandoff(Handoff.Purpose.SignIn(provider), "opened")
        } else {
            cancelHandoff("no_browser")
            replySignIn(provider, JSONObject().put("error", "No browser"))
        }
    }

    private fun openHandoff(uri: Uri, browserPackage: String? = null): Boolean {
        val browser = browserPackage ?: Browser.tabPackage(this)
        if (browser == null || !CustomTabsClient.isAuthTabSupported(this, browser)) {
            return Browser.openTab(this, uri, browserPackage)
        }
        plainTab = {
            isTabOpen = Browser.openTab(this, uri, browserPackage)
        }
        val tab = AuthTabIntent.Builder().build()
        tab.intent.setPackage(browser)
        tab.intent.putExtra(Intent.EXTRA_REFERRER, Browser.referrer(this))
        return try {
            tab.launch(
                authTab,
                Handoff.returning(uri),
                Config.baseUri.host.orEmpty(),
                Handoff.RETURN_PATH,
            )
            true
        } catch (_: ActivityNotFoundException) {
            Browser.openTab(this, uri, browserPackage)
        }
    }

    // Android may open the browser's page here on the way back from the
    // provider. This web view knows nothing of that sign-in, so the page can
    // only finish where it began.
    private fun returnToBrowser(link: Uri): Boolean {
        val uri = handoff.resume(link) ?: return false
        handoff.pendingPurpose?.let { reportHandoff(it, "resumed") }
        // A tab opened before onResume would count as closed there.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            openStrayed(uri)
        } else {
            strayed = uri
        }
        return true
    }

    private fun openStrayed(uri: Uri) {
        isTabOpen = openHandoff(uri)
        if (!isTabOpen) {
            endSignIn("no_browser")
        }
    }

    // Ended without an answer from the browser.
    private fun endSignIn(outcome: String) {
        cancelHandoff(outcome)
        val provider = awaitedProvider
        if (provider != null) {
            replySignIn(provider, JSONObject().put("error", "Closed").put("cancelled", true))
        } else {
            loadDestination()
        }
    }

    private fun reportHandoff(purpose: Handoff.Purpose, outcome: String) =
        report.event("handoff", "purpose" to purpose.label, "outcome" to outcome)

    private fun cancelHandoff(outcome: String) {
        handoff.pendingPurpose?.let { reportHandoff(it, outcome) }
        handoff.cancel()
    }

    private fun replySignIn(provider: String, reply: JSONObject) {
        awaitedProvider = null
        dispatch("native-auth", reply.put("provider", provider))
    }

    // The first start after the update from the old app: the session is in
    // the browser it ran in, so ask for it there. False when there is
    // nothing to ask, or no one to ask.
    private fun startMigration(): Boolean {
        if (prefs.migrationAttemptsLeft <= 0) {
            return false
        }
        if (!isOnline()) {
            return false
        }
        val browser = Browser.packageOfOldApp(this)
        if (browser == null) {
            reportHandoff(Handoff.Purpose.Migration, "no_browser")
            prefs.migrationAttemptsLeft = 0
            return false
        }
        prefs.migrationAttemptsLeft -= 1
        isTabOpen = openHandoff(handoff.begin(Handoff.Purpose.Migration), browser)
        if (isTabOpen) {
            reportHandoff(Handoff.Purpose.Migration, "opened")
        } else {
            cancelHandoff("no_browser")
        }
        return isTabOpen
    }

    private fun finishHandoff(link: Uri) {
        isTabOpen = false
        val result = handoff.finish(link)
        if (result == null) {
            // Not one we asked for, or not in time.
            report.event("handoff", "outcome" to "unexpected")
            if (loadedUri == null) loadDestination()
            return
        }

        reportHandoff(
            result.purpose,
            when {
                result.isSignedOut -> "signed_out"
                result.code == null -> "failed"
                else -> "returned"
            },
        )

        if (result.purpose == Handoff.Purpose.Migration) {
            prefs.shouldOptInToPush = result.hadPush || prefs.shouldOptInToPush
            if (result.isSignedOut) {
                prefs.migrationAttemptsLeft = 0
            }
        }

        val provider = (result.purpose as? Handoff.Purpose.SignIn)?.provider
        val code = result.code
        when {
            provider != null && provider == awaitedProvider -> replySignIn(
                provider,
                if (code == null) {
                    JSONObject().put("error", "No code from the browser")
                } else {
                    JSONObject().put(
                        "handoff",
                        JSONObject().put("code", code).put("verifier", result.verifier),
                    )
                },
            )
            code == null -> loadDestination()
            // No page is waiting (the update, or the app was closed
            // meanwhile): one of ours takes the code and moves on.
            else -> {
                val next = attribution.addTo(destination ?: Config.baseUri)
                destination = null
                // Never in the address, which others can make up: the page
                // asks for it.
                redeeming = result.purpose
                pendingSession = JSONObject()
                    .put("code", code)
                    .put("verifier", result.verifier)
                    .put("next", "${next.encodedPath}?${next.encodedQuery}")
                load(
                    Config.baseUri.buildUpon().path(Handoff.RETURN_PATH)
                        .appendQueryParameter("android", "true").build(),
                )
            }
        }
    }

    private fun isOnline(): Boolean {
        val connectivity = getSystemService<ConnectivityManager>() ?: return true
        return connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    // endregion

    // region Files

    private fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
        onFiles?.onReceiveValue(null)
        onFiles = callback
        val types = params.acceptTypes.flatMap { it.split(',') }.map(String::trim)
            .mapNotNull(::mimeOf).distinct()
        val pick = Intent(Intent.ACTION_GET_CONTENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(types.singleOrNull() ?: "*/*")
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
        if (types.size > 1) {
            pick.putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
        }
        return try {
            pickFiles.launch(Intent.createChooser(pick, params.title))
            true
        } catch (_: ActivityNotFoundException) {
            onFiles = null
            false
        }
    }

    private fun mimeOf(accept: String): String? = when {
        accept.isEmpty() -> null
        accept.startsWith(".") -> android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(accept.drop(1).lowercase())
        else -> accept
    }

    private fun pickedFiles(resultCode: Int, data: Intent?): Array<Uri>? {
        if (resultCode != RESULT_OK || data == null) {
            return null
        }
        val many = data.clipData?.let { clip -> List(clip.itemCount) { clip.getItemAt(it).uri } }
        return (many ?: listOfNotNull(data.data)).filterNotNull()
            // Another app's file only: a picker must not hand over our own.
            .filter { it.scheme == "content" }
            .toTypedArray()
    }

    // endregion

    private companion object {
        const val STATE_URL = "url"
        const val STATE_TAB_OPEN = "tab_open"
        const val LOAD_LIMIT_MS = 20_000L
        const val REFRESH_LIMIT_MS = 10_000L
        const val REFRESH_POLL_MS = 100L
        const val RELOAD_SPIN_MS = 1_000L
    }
}
