package dev.daily.shared

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchLinkTest {
    private fun push(category: String, link: String, target: String? = "t1", action: PushAction? = null) =
        WatchLink.of(PushDetails(PushCategory.of(category), null, target, null, link), action)

    @Test
    fun `a push opens what it is about`() {
        val brief = "dailydev://posts/dec-28-b1?utm_source=notification"

        assertEquals(WatchLink.Brief("b1", isListening = false), push("daily.briefing", brief, "b1"))
        assertEquals(
            WatchLink.Brief("b1", isListening = true),
            push("daily.briefing", brief, "b1", PushAction.LISTEN),
        )
        assertEquals(WatchLink.Post("big-news-p1"), push("daily.post", "dailydev://posts/big-news-p1?utm_source=x"))
        assertEquals(WatchLink.Post("p1"), push("daily.comment", "https://daily.dev/posts/p1#c-c1", "c1"))
        // A push without buttons.
        assertEquals(WatchLink.Post("p1"), push("", "dailydev://posts/p1", null))
    }

    @Test
    fun `what the watch has no screen for stays on the phone`() {
        assertNull(push("daily.message", "dailydev://messages/u2"))
        assertNull(push("daily.post", "dailydev://posts"))
        assertNull(push("daily.post", "mailto:hi@daily.dev"))
        // Done without opening an app.
        assertNull(push("daily.post", "dailydev://posts/p1", action = PushAction.UPVOTE))
    }

    @Test
    fun `a link survives the way to the watch`() {
        listOf(
            WatchLink.Post("big-news-p1"),
            WatchLink.Brief("b1", isListening = true),
            WatchLink.Brief("b1", isListening = false),
            WatchLink.Today,
        ).forEach { assertEquals(it, WatchLink.of(Uri.parse(it.uri.toString()))) }
        assertNull(WatchLink.of(Uri.parse("https://daily.dev/posts/p1")))
        assertNull(WatchLink.of(Uri.parse("dailywatch://post")))
        assertNull(WatchLink.of(null as Uri?))
    }
}
