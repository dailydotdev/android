package dev.daily

import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

// Brings a session from the browser into the app. The browser page gets a
// one-time code for the member signed in there and returns it to this app
// alone: the browser checks our signing key, or addresses our package. The
// code is worthless without the verifier, which never leaves the app.
class Handoff(
    private val prefs: Prefs,
    private val now: () -> Long = System::currentTimeMillis,
) {
    sealed interface Purpose {
        // What reports call it.
        val label: String

        // The old app's session, once, after the update.
        data object Migration : Purpose {
            override val label = "update"
        }

        // A sign-in the page is waiting for.
        data class SignIn(val provider: String) : Purpose {
            override val label get() = provider
        }
    }

    data class Result(
        val purpose: Purpose,
        val code: String?,
        // Nobody to bring over, as opposed to an attempt that failed.
        val isSignedOut: Boolean,
        val verifier: String,
        val hadPush: Boolean,
    )

    fun begin(purpose: Purpose, signupIntent: String? = null): Uri {
        val verifier = randomToken()
        prefs.pendingHandoff = JSONObject()
            .put("verifier", verifier)
            .put("startedAt", now())
            .put("provider", (purpose as? Purpose.SignIn)?.provider)
            .toString()

        return Config.baseUri.buildUpon()
            .path(START_PATH)
            .appendQueryParameter("challenge", challengeOf(verifier))
            .apply {
                if (purpose is Purpose.SignIn) {
                    appendQueryParameter("provider", purpose.provider)
                    signupIntent?.let { appendQueryParameter("intent", it) }
                }
            }
            .build()
    }

    val isPending: Boolean get() = pendingPurpose != null

    val pendingPurpose: Purpose? get() = prefs.pendingHandoff?.let { purposeOf(JSONObject(it)) }

    fun isReturn(uri: Uri): Boolean = Config.isShell(uri) && uri.path == RETURN_PATH

    fun isStart(uri: Uri): Boolean = Config.isShell(uri) && uri.path == START_PATH

    // The browser's own page, that Android opened here instead: the way back
    // from the provider is a link of ours. The address to continue at in the
    // browser, where the member is signed in by now. Null when it is not the
    // sign-in we wait for, or came here before: it would only come again.
    fun resume(uri: Uri): Uri? {
        val pending = prefs.pendingHandoff?.let(::JSONObject) ?: return null
        if (!isStart(uri) || !pending.has("provider") || pending.optBoolean("resumed") ||
            uri.getQueryParameter("challenge") != challengeOf(pending.getString("verifier"))
        ) {
            return null
        }
        prefs.pendingHandoff = pending.put("resumed", true).toString()

        // Whether the page returns by itself is up to the tab it opens in.
        return uri.buildUpon().clearQuery().fragment(null).apply {
            uri.queryParameterNames.filter { it != AUTO }.forEach { name ->
                appendQueryParameter(name, uri.getQueryParameter(name))
            }
        }.build()
    }

    // Null when the app did not ask for it, or asked too long ago: a link
    // made elsewhere can never sign the member in to another account.
    fun finish(uri: Uri): Result? {
        val pending = prefs.pendingHandoff?.let(::JSONObject) ?: return null
        prefs.pendingHandoff = null
        if (now() - pending.getLong("startedAt") !in 0..MAX_AGE_MS) {
            return null
        }

        val params = Uri.Builder().encodedQuery(uri.encodedFragment.orEmpty()).build()
        return Result(
            purpose = purposeOf(pending),
            code = params.getQueryParameter("code")?.takeIf(String::isNotBlank),
            isSignedOut = params.getQueryParameter("error") == "signed-out",
            verifier = pending.getString("verifier"),
            hadPush = params.getQueryParameter("push") == "1",
        )
    }

    fun cancel() {
        prefs.pendingHandoff = null
    }

    private fun purposeOf(pending: JSONObject): Purpose = if (pending.has("provider")) {
        Purpose.SignIn(pending.getString("provider"))
    } else {
        Purpose.Migration
    }

    private fun randomToken(): String =
        encode(ByteArray(32).also(SecureRandom()::nextBytes))

    companion object {
        const val START_PATH = "/android/handoff"
        const val RETURN_PATH = "/android/session"
        private const val AUTO = "auto"
        private const val MAX_AGE_MS = 15 * 60 * 1000L

        // The page returns by itself in a tab that will catch it, and asks
        // for a tap anywhere else.
        fun returning(start: Uri): Uri =
            start.buildUpon().appendQueryParameter(AUTO, "1").build()

        fun challengeOf(verifier: String): String = encode(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )

        private fun encode(bytes: ByteArray): String =
            Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }
}
