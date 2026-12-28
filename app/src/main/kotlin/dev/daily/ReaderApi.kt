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
        class Rejected(codes: List<String>) : Failure("Rejected: $codes")

        // Offline, rate limited or a server error: worth another try. Unless
        // the API said no itself, it may have done what was asked.
        class Temporary(reason: String, val mayBeDone: Boolean) : Failure(reason)
    }

    private val rejections = setOf("GRAPHQL_VALIDATION_FAILED", "NOT_FOUND", "FORBIDDEN")
    private val agent = mapOf("User-Agent" to "DailyAndroid/${BuildConfig.VERSION_NAME}")
    private val renewal = Mutex()

    // The cookies that were found to belong to no one. As long as they stay
    // the same there is nothing to ask.
    @Volatile
    private var signedOutCookies: String? = null

    suspend fun request(query: String, variables: JSONObject = JSONObject()): JSONObject {
        // The page may sign in or out during any of this, so an answer only
        // says something about the cookies it was asked with.
        var cookies = cookies()
        if (cookies == null || cookies == signedOutCookies) {
            throw Failure.SignedOut()
        }
        var answer = ask(query, variables, cookies)
        if (isSignedOut(answer)) {
            // The access cookie lives for 15 minutes and /boot renews it.
            renewal.withLock {
                if (cookies() == cookies) renew(cookies!!)
            }
            cookies = cookies() ?: throw Failure.SignedOut()
            answer = ask(query, variables, cookies)
        }
        val codes = codes(answer)
        return when {
            isSignedOut(answer) -> {
                signedOutCookies = cookies
                throw Failure.SignedOut()
            }
            codes.any(rejections::contains) -> throw Failure.Rejected(codes)
            // With errors the data can be partial, which is no answer.
            answer.has("errors") -> throw Failure.Temporary("The API answered with $codes", mayBeDone = false)
            else -> answer.optJSONObject("data") ?: throw Failure.Temporary("No data", mayBeDone = true)
        }
    }

    private suspend fun ask(query: String, variables: JSONObject, cookies: String): JSONObject = try {
        PublicApi.post(BuildConfig.API_URL, query, variables, headers(cookies))
    } catch (error: IOException) {
        // Without a connection nothing left the phone.
        val isUnsent = error is UnknownHostException || error is ConnectException
        throw Failure.Temporary(error.message ?: "No connection", mayBeDone = !isUnsent)
    }

    // `native` tells the API that no page reads the answer, so that it keeps
    // what it only says once for one that does.
    private suspend fun renew(cookies: String) = try {
        runInterruptible(Dispatchers.IO) {
            val connection = URL(BuildConfig.API_URL + "boot?app_platform=native&engagement=lazy").openConnection() as HttpURLConnection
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
                if (cookies() == cookies) {
                    val store = CookieManager.getInstance()
                    answer.forEach { store.setCookie(BuildConfig.API_URL, it) }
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

    private fun cookies(): String? = CookieManager.getInstance().getCookie(BuildConfig.API_URL)

    private fun headers(cookies: String) = agent + ("Cookie" to cookies)

    private fun codes(answer: JSONObject): List<String> = answer.optJSONArray("errors").objects()
        .map { it.optJSONObject("extensions")?.text("code").orEmpty() }

    private fun isSignedOut(answer: JSONObject) = "UNAUTHENTICATED" in codes(answer)

    private const val TIMEOUT_MS = 8_000
}
