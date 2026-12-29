package dev.daily

import android.webkit.CookieManager

// The page says who signed in, but not that they signed out. The API takes
// these cookies away then: a short-lived one and the one that renews it.
object Session {
    private val names = setOf("da3", "__Secure-dast", "dast")

    fun isSignedIn(): Boolean = hasLogin(CookieManager.getInstance().getCookie(BuildConfig.BASE_URL))

    fun hasLogin(cookies: String?): Boolean = cookies.orEmpty().split(';').any {
        it.substringBefore('=').trim() in names && it.substringAfter('=', "").isNotBlank()
    }
}
