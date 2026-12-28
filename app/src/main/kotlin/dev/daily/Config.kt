package dev.daily

import android.net.Uri
import androidx.core.net.toUri

object Config {
    val baseUri: Uri = BuildConfig.BASE_URL.toUri()

    const val API_HOST = "api.daily.dev"

    // The hosts that serve the webapp. Only they get the bridge.
    private val shellHosts = setOfNotNull("daily.dev", "app.daily.dev", baseUri.host)

    val bridgeOrigins: Set<String> = setOf(
        "https://daily.dev",
        "https://app.daily.dev",
        "https://${baseUri.encodedAuthority}",
    )

    // Pages of others the shell opens in place or in a popup, because they
    // return to a daily.dev page that needs the session.
    private val guestHosts = listOf(
        "github.com",
        "slack.com",
        "accounts.google.com",
        "appleid.apple.com",
        "www.facebook.com",
        "linkedin.com",
        "paddle.com",
        "paypal.com",
    )

    fun isWeb(uri: Uri): Boolean =
        uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrEmpty()

    fun isShell(uri: Uri): Boolean =
        uri.scheme?.lowercase() == "https" && uri.host?.lowercase() in shellHosts

    // A push only opens a plain link to our own site: no user name, and no port
    // other than a local webapp's.
    fun isOwn(uri: Uri): Boolean = uri.scheme?.lowercase() == "https" &&
        uri.encodedAuthority?.lowercase() in ownAuthorities

    private val ownAuthorities = setOfNotNull("daily.dev", "app.daily.dev", baseUri.encodedAuthority)

    fun isApi(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        return uri.scheme?.lowercase() == "https" &&
            (host == API_HOST || (BuildConfig.DEBUG && host == "api.local.fylla.dev"))
    }

    // An authorization or checkout page, not any page of the host: a link to
    // a GitHub repository belongs in the browser.
    fun isGuest(uri: Uri): Boolean {
        val host = uri.host?.lowercase() ?: return false
        if (uri.scheme?.lowercase() != "https" ||
            guestHosts.none { host == it || host.endsWith(".$it") }
        ) {
            return false
        }
        if (host.endsWith("paddle.com") || host.endsWith("paypal.com")) {
            return true
        }
        val path = uri.path.orEmpty().lowercase()
        return guestPaths.any { path.contains(it) }
    }

    private val guestPaths = listOf("oauth", "/login", "/signin", "/session", "/auth", "/dialog")

    // `dailydev://posts/x` is https://daily.dev/posts/x.
    fun fromDeepLink(uri: Uri): Uri? {
        if (uri.scheme?.lowercase() == "dailydev") {
            val rest = uri.toString().substringAfter("://", "").trimStart('/')
            return "${baseUri.toString().trimEnd('/')}/$rest".toUri().takeIf(::isShell)
        }
        return uri.takeIf(::isShell)
    }
}
