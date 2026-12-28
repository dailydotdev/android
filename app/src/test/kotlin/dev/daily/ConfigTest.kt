package dev.daily

import androidx.core.net.toUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = android.app.Application::class, sdk = [34])
class ConfigTest {
    @Test
    fun `only our own https hosts belong in the shell`() {
        assertTrue(Config.isShell("https://daily.dev/posts/x".toUri()))
        assertTrue(Config.isShell("https://app.daily.dev/".toUri()))
        listOf(
            "http://daily.dev/",
            "https://daily.dev.evil.com/",
            "https://evil.com/?https://daily.dev",
            "https://daily.dev@evil.com/",
            "https://blog.daily.dev/",
            "javascript:alert(1)",
        ).forEach { assertFalse(it, Config.isShell(it.toUri())) }
    }

    @Test
    fun `an authorization stays in the app, any other page of the host leaves`() {
        assertTrue(Config.isGuest("https://github.com/login/oauth/authorize?x=1".toUri()))
        assertTrue(Config.isGuest("https://checkout.paypal.com/x".toUri()))
        assertFalse(Config.isGuest("https://github.com/dailydotdev/apps".toUri()))
        assertFalse(Config.isGuest("https://notgithub.com/login/oauth".toUri()))
        assertFalse(Config.isGuest("http://github.com/login/oauth".toUri()))
    }

    @Test
    fun `push links open the page they name`() {
        assertEquals(
            "https://daily.dev/posts/x?y=1",
            Config.fromDeepLink("dailydev://posts/x?y=1".toUri()).toString(),
        )
        assertEquals("https://daily.dev/", Config.fromDeepLink("dailydev://".toUri()).toString())
        // The scheme is open to every app, the host is not up to it.
        assertEquals(
            "daily.dev",
            Config.fromDeepLink("dailydev:////evil.com/x".toUri())?.host,
        )
        assertNull(Config.fromDeepLink("https://evil.com/posts/x".toUri()))
    }
}
