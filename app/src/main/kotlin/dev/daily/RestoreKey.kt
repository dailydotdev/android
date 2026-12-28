package dev.daily

import android.content.Context
import android.os.Build
import android.util.Base64
import android.webkit.CookieManager
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CreateRestoreCredentialRequest
import androidx.credentials.CreateRestoreCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetRestoreCredentialOption
import androidx.credentials.RestoreCredential
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.restorecredential.E2eeUnavailableException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.coroutines.resumeWithException

// Signs the member in on a new phone without a tap, which Google Play asks of
// every app with a sign-in. The app makes a key while the member is signed in,
// Google Play services moves it to the next phone, and there the API trades a
// signature of it for a session. The API ends a key with the session it was
// made in, so signing out ends it on every phone.
class RestoreKey(
    private val keys: Keys,
    // Says that a key was made here, and in which session. Has to stay behind
    // when the app's files move to a new phone: there the key is not ours to
    // delete but to use.
    private val marker: File,
    private val report: (outcome: String, reason: String?) -> Unit,
    private val apiUrl: String = BuildConfig.API_URL,
) {
    // What the system's keys do, as far as we need it.
    interface Keys {
        val isSupported: Boolean

        suspend fun create(options: String): String

        // Null when there is none.
        suspend fun sign(options: String): String?

        suspend fun clear()

        class Failure(reason: String) : Exception(reason)
    }

    private class Answer(val status: Int, val body: String, val cookies: List<String>) {
        val isOk get() = status in 200..299
    }

    private val turn = Mutex()

    // A phone that could not make a key is not asked again and again.
    private var lastTried: String? = null

    // Before the first page, so that it opens signed in. True when it will.
    suspend fun restore(): Boolean {
        // Before taking turns: most are signed in, and `sync` may be at it.
        if (!keys.isSupported || session() != null) {
            return false
        }
        return turn.withLock { restoreInTurn() }
    }

    private suspend fun restoreInTurn(): Boolean = when {
        // Signed out here, and the app was gone before the key was.
        marker.exists() -> {
            forget()
            false
        }
        // Of the phone alone: who is new here should not wait for the API
        // to learn that there is no key.
        !hasKey() -> false
        else -> withTimeoutOrNull(RESTORE_LIMIT_MS) { signIn() } ?: run {
            report("failed", "timeout")
            false
        }
    }

    // Once a page is there, and when the app is left. Covers whoever was signed
    // in before the app knew of keys, a new sign-in, a switch and signing out.
    suspend fun sync() = turn.withLock {
        val session = session()
        when {
            !keys.isSupported -> Unit
            session != null -> keep(hash(session))
            marker.exists() -> forget()
        }
    }

    private suspend fun hasKey(): Boolean = try {
        withTimeoutOrNull(KEY_LIMIT_MS) { keys.sign(ownOptions()) } != null
    } catch (error: Keys.Failure) {
        report("failed", error.message)
        false
    }

    private suspend fun signIn(): Boolean {
        try {
            val options = post("sign-in-options")
            if (!options.isOk) {
                throw IOException("HTTP ${options.status}")
            }
            val signature = keys.sign(options.body) ?: return false
            val answer = post("sign-in", signature)
            if (answer.status == HTTP_UNAUTHORIZED) {
                report("refused", null)
                keys.clear()
                return false
            }
            if (!answer.isOk) {
                throw IOException("HTTP ${answer.status}")
            }
            val store = CookieManager.getInstance()
            answer.cookies.forEach { store.setCookie(apiUrl, it) }
            store.flush()
            report("signed_in", null)
            return true
        } catch (error: IOException) {
            // The key is still good: the next start tries again.
            report("failed", error.message)
        } catch (error: Keys.Failure) {
            report("failed", error.message)
        }
        return false
    }

    private suspend fun keep(session: String) {
        if (session == lastTried) {
            return
        }
        lastTried = session
        try {
            if (marker.exists() && marker.readText() == session) {
                return
            }
            // Before there is a key: one that is there without it would sign
            // the member back in after signing out.
            marker.writeText("")
            val options = post("register-options", isMember = true)
            if (!options.isOk) {
                throw IOException("HTTP ${options.status}")
            }
            val answer = post("register", keys.create(options.body), isMember = true)
            if (!answer.isOk) {
                throw IOException("HTTP ${answer.status}")
            }
            marker.writeText(session)
            report("created", null)
        } catch (error: IOException) {
            report("not_created", error.message)
        } catch (error: Keys.Failure) {
            report("not_created", error.message)
        }
    }

    private suspend fun forget() {
        lastTried = null
        try {
            keys.clear()
            marker.delete()
        } catch (error: Keys.Failure) {
            // The marker stays, so this is tried again.
            report("not_cleared", error.message)
        }
    }

    // The cookie that holds the session. It stays the same for as long as the
    // session does.
    private fun session(): String? = CookieManager.getInstance().getCookie(apiUrl)
        ?.split(';')
        ?.map { it.trim().split('=', limit = 2) }
        ?.firstOrNull { it.size == 2 && it[0] in sessionCookies && it[1].isNotEmpty() }
        ?.get(1)

    private fun hash(text: String) =
        encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    private fun encode(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    // As the API has them, with a challenge no one will check.
    private fun ownOptions(): String = JSONObject()
        .put("challenge", encode(ByteArray(32).also(SecureRandom()::nextBytes)))
        .put("rpId", RP_ID)
        .put("allowCredentials", JSONArray())
        .put("userVerification", "discouraged")
        .toString()

    private suspend fun post(path: String, body: String = "{}", isMember: Boolean = false): Answer {
        val request = Request.Builder()
            .url("${apiUrl}auth/restore-key/$path")
            .header("User-Agent", "DailyAndroid/${BuildConfig.VERSION_NAME}")
            .post(body.toRequestBody(json))
        if (isMember) {
            // The API takes cookies only along with a page of ours they are from.
            request
                .header("Origin", "${Config.baseUri.scheme}://${Config.baseUri.encodedAuthority}")
                .header("Cookie", CookieManager.getInstance().getCookie(apiUrl).orEmpty())
        }
        return answerTo(client.newCall(request.build()))
    }

    private suspend fun answerTo(call: Call): Answer = suspendCancellableCoroutine { next ->
        next.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) = next.resumeWithException(e)

                override fun onResponse(call: Call, response: Response) = next.resumeWith(
                    runCatching {
                        response.use { Answer(it.code, it.body.string(), it.headers("Set-Cookie")) }
                    },
                )
            },
        )
    }

    companion object {
        // RESTORE_KEY_RP_ID in daily-api.
        private const val RP_ID = "daily.dev"
        private const val HTTP_UNAUTHORIZED = 401

        private const val KEY_LIMIT_MS = 2_000L

        // The splash is up all that time, but only for who has a key.
        private const val RESTORE_LIMIT_MS = 10_000L

        // In production, and with an API on this computer.
        private val sessionCookies = setOf("__Secure-dast", "dast")
        private val json = "application/json".toMediaType()
        private val client by lazy { OkHttpClient() }

        fun of(context: Context, report: Report) = RestoreKey(
            keys = PlayKeys(context),
            marker = File(context.noBackupFilesDir, "restore_key"),
            report = { outcome, reason ->
                report.event("restore_key", "outcome" to outcome, "reason" to reason)
            },
        )
    }
}

private class PlayKeys(private val context: Context) : RestoreKey.Keys {
    private val manager by lazy { CredentialManager.create(context) }

    override val isSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    override suspend fun create(options: String): String = try {
        try {
            create(options, isInCloud = true)
        } catch (_: E2eeUnavailableException) {
            // No backup or no screen lock. A move from phone to phone still
            // takes the key along.
            create(options, isInCloud = false)
        }
    } catch (error: CreateCredentialException) {
        throw RestoreKey.Keys.Failure(error.type)
    } catch (_: IllegalArgumentException) {
        throw RestoreKey.Keys.Failure("options")
    }

    private suspend fun create(options: String, isInCloud: Boolean): String {
        val response = manager.createCredential(context, CreateRestoreCredentialRequest(options, isInCloud))
        return (response as CreateRestoreCredentialResponse).responseJson
    }

    override suspend fun sign(options: String): String? = try {
        val request = GetCredentialRequest(listOf(GetRestoreCredentialOption(options)))
        (manager.getCredential(context, request).credential as? RestoreCredential)?.authenticationResponseJson
    } catch (_: NoCredentialException) {
        null
    } catch (_: GetCredentialProviderConfigurationException) {
        // No Play services, or too old for this.
        null
    } catch (error: GetCredentialException) {
        throw RestoreKey.Keys.Failure(error.type)
    } catch (_: IllegalArgumentException) {
        throw RestoreKey.Keys.Failure("options")
    }

    override suspend fun clear() = try {
        manager.clearCredentialState(
            ClearCredentialStateRequest(ClearCredentialStateRequest.TYPE_CLEAR_RESTORE_CREDENTIAL),
        )
    } catch (error: ClearCredentialException) {
        throw RestoreKey.Keys.Failure(error.type)
    }
}
