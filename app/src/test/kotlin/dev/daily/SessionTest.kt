package dev.daily

import android.app.Application
import android.webkit.CookieManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class SessionTest {
    @Test
    fun `it follows the cookies of the page`() {
        val store = CookieManager.getInstance()
        store.removeAllCookies(null)
        assertFalse(Session.isSignedIn())
        store.setCookie(BuildConfig.BASE_URL, "__Secure-dast=c")
        assertTrue(Session.isSignedIn())
        store.setCookie("https://github.com/", "dast=other")
        store.setCookie(BuildConfig.BASE_URL, "__Secure-dast=")
        assertFalse(Session.isSignedIn())
    }

    @Test
    fun `either cookie of a login counts`() {
        assertTrue(Session.hasLogin("da2=x; da3=a.b"))
        // The other one is gone after 15 minutes and comes back by itself.
        assertTrue(Session.hasLogin("_ga=1; __Secure-dast=c=="))
        assertTrue(Session.hasLogin("dast=c"))
    }

    @Test
    fun `a visitor has cookies but no login`() {
        assertFalse(Session.hasLogin(null))
        assertFalse(Session.hasLogin(""))
        assertFalse(Session.hasLogin("da2=x; das=y; mydast=1"))
        assertFalse(Session.hasLogin("da3=; __Secure-dast= "))
    }
}
