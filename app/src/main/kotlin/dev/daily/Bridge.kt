package dev.daily

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

// The web layer's `DailyAndroid` (packages/shared/src/lib/nativeBridge.ts in
// apps). It rides on a web message listener rather than a JavascriptInterface,
// which every frame of the page could call, ads included.
class Bridge(
    private val webView: WebView,
    private val onMessage: (name: String, payload: Any?) -> Unit,
) {
    // False when the phone's WebView is too old for it: the page then behaves
    // as in any browser.
    fun install(): Boolean {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            return false
        }

        WebViewCompat.addWebMessageListener(
            webView,
            PORT,
            Config.bridgeOrigins,
        ) { _, message, _, isMainFrame, _ ->
            if (isMainFrame) {
                message.data?.let(::receive)
            }
        }
        val handlers =
            if (SystemSpeech.isAvailable(webView.context)) HANDLERS + BRIEF_AUDIO else HANDLERS
        val script = webView.context.resources.openRawResource(R.raw.bridge)
            .bufferedReader().use { it.readText() }
            .replace("__HANDLERS__", handlers.joinToString(",") { "'$it'" })
            .replace("__VERSION__", BuildConfig.VERSION_CODE.toString())
        WebViewCompat.addDocumentStartJavaScript(webView, script, Config.bridgeOrigins)
        return true
    }

    private fun receive(data: String) {
        try {
            val message = JSONObject(data)
            val payload = JSONTokener(message.optString("payload", "null")).nextValue()
            onMessage(message.getString("name"), payload.takeIf { it != JSONObject.NULL })
        } catch (_: JSONException) {
            // Not one of ours.
        }
    }

    companion object {
        private const val PORT = "DailyAndroidPort"

        // What `DailyAndroid.supports` answers for. The page keeps its web
        // behavior for everything else (`status-bar`, purchases, app icons).
        private val HANDLERS = listOf(
            "haptic",
            "nav-state",
            "reading",
            "native-auth",
            "session-handoff",
            "session-handoff-done",
            "push-state",
            "push-user-id",
            "push-subscribe",
            "push-unsubscribe",
        )

        // Only on a phone with a voice to read with.
        private const val BRIEF_AUDIO = "brief-audio"
    }
}
