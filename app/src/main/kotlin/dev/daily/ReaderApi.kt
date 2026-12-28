package dev.daily

import android.webkit.CookieManager
import dev.daily.shared.PublicApi
import dev.daily.shared.objects
import dev.daily.shared.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException

// Asks the API as the member, with the page's cookies, whether or not there
// is a page: a button on a push runs with the app closed. The session never
// leaves the app's process, so not to the watch either.
object ReaderApi {
    sealed class Failure(message: String) : Exception(message) {
        class SignedOut : Failure("Signed out")

        // The API will not take this request, now or later.
        class Rejected(val codes: List<String>) : Failure("Rejected: $codes")

        // Offline, rate limited or a server error: worth another try. Unless
        // the API said no itself, it may have done what was asked.
        class Temporary(reason: String, val mayBeDone: Boolean) : Failure(reason)
    }

    private val rejections = setOf("GRAPHQL_VALIDATION_FAILED", "NOT_FOUND", "FORBIDDEN")
    private val agent = mapOf("User-Agent" to "DailyAndroid/${BuildConfig.VERSION_NAME}")
    private val renewal = Mutex()

    // The session is in these. The rest, such as those of the page's analytics,
    // change all the time and say nothing about who is signed in.
    private val loginCookies = setOf("__Secure-dast", "dast")
    private val sessionCookies = loginCookies + "da3"

    // The session that was found to belong to no one. As long as it stays the
    // same there is nothing to ask.
    @Volatile
    private var signedOutSession: Set<String>? = null

    // For tests only.
    internal var url = BuildConfig.API_URL

    suspend fun request(query: String, variables: JSONObject = JSONObject()): JSONObject {
        // The page may sign in or out during any of this, so an answer only
        // says something about the cookies it was asked with.
        var cookies = cookies()
        if (cookies == null || session(cookies) == signedOutSession) {
            throw Failure.SignedOut()
        }
        var answer = ask(query, variables, cookies)
        if (isSignedOut(answer)) {
            // The access cookie lives for 15 minutes and /boot renews it.
            renewal.withLock {
                if (isCurrent(cookies!!)) renew(cookies!!)
            }
            cookies = cookies() ?: throw Failure.SignedOut()
            answer = ask(query, variables, cookies)
        }
        val codes = codes(answer)
        return when {
            isSignedOut(answer) -> {
                // Someone signed in while this was on its way.
                if (!isCurrent(cookies)) throw Failure.Temporary("Another session", mayBeDone = false)
                // The API takes the login away when it is no good, so one that
                // is still here was not renewed for another reason.
                if (session(cookies).any { it.substringBefore('=') in loginCookies }) {
                    throw Failure.Temporary("Not renewed", mayBeDone = false)
                }
                signedOutSession = session(cookies)
                throw Failure.SignedOut()
            }
            codes.any(rejections::contains) -> throw Failure.Rejected(codes)
            // With errors the data can be partial, which is no answer.
            answer.has("errors") -> throw Failure.Temporary("The API answered with $codes", mayBeDone = false)
            else -> answer.optJSONObject("data") ?: throw Failure.Temporary("No data", mayBeDone = true)
        }
    }

    // Whether that is still so, for whoever hears of it later.
    fun isSignedOut(): Boolean = cookies().let { it == null || session(it) == signedOutSession }

    // Whether there is a session to ask with, which may turn out to be no good.
    fun hasSession(): Boolean = session(cookies().orEmpty()).any { it.substringAfter('=', "").isNotBlank() }

    internal fun session(cookies: String): Set<String> = cookies.split(';').map(String::trim)
        .filter { it.substringBefore('=') in sessionCookies && it.substringAfter('=').isNotEmpty() }.toSet()

    private fun isCurrent(cookies: String) = session(cookies().orEmpty()) == session(cookies)

    private suspend fun ask(query: String, variables: JSONObject, cookies: String): JSONObject = try {
        PublicApi.post(url, query, variables, headers(cookies))
    } catch (error: IOException) {
        // Without a connection nothing left the phone.
        val isUnsent = error is UnknownHostException || error is ConnectException
        throw Failure.Temporary(error.message ?: "No connection", mayBeDone = !isUnsent)
    }

    // `native` tells the API that no page reads the answer, so that it keeps
    // what it only says once for one that does.
    private suspend fun renew(cookies: String) = try {
        runInterruptible(Dispatchers.IO) {
            val connection = URL(url + "boot?app_platform=native&engagement=lazy").openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = TIMEOUT_MS
                connection.readTimeout = TIMEOUT_MS
                headers(cookies).forEach(connection::setRequestProperty)
                if (connection.responseCode != 200) {
                    throw IOException("HTTP ${connection.responseCode}")
                }
                val answer = connection.headerFields.orEmpty()
                    .filterKeys { it.equals("Set-Cookie", ignoreCase = true) }
                    .values.flatten()
                // Signed out meanwhile: these would sign the member in again.
                if (isCurrent(cookies)) {
                    val store = CookieManager.getInstance()
                    answer.forEach { store.setCookie(url, it) }
                    store.flush()
                }
            } finally {
                connection.disconnect()
            }
        }
    } catch (error: IOException) {
        // The question itself was turned down before this.
        throw Failure.Temporary(error.message ?: "No connection", mayBeDone = false)
    }

    private fun cookies(): String? = CookieManager.getInstance().getCookie(url)

    private fun headers(cookies: String) = agent + ("Cookie" to cookies)

    private fun codes(answer: JSONObject): List<String> = answer.optJSONArray("errors").objects()
        .map { it.optJSONObject("extensions")?.text("code").orEmpty() }

    private fun isSignedOut(answer: JSONObject) = "UNAUTHENTICATED" in codes(answer)

    private const val TIMEOUT_MS = 8_000
}
