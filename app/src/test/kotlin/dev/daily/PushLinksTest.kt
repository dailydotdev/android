package dev.daily

import android.app.Application
import dev.daily.shared.PushDetails
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class PushLinksTest {
    private fun url(id: String, data: String?) = Push.actionUrl(id, data?.let(::JSONObject))?.toString()

    @Test
    fun `a button opens the link the API gave it`() {
        val link = "https://daily.dev/notifications/bookmark/p1?utm_medium=push"
        assertEquals(link, url("bookmark", """{"actionUrls":{"bookmark":"$link"}}"""))
        assertNull(url("bookmark", """{"actionUrls":{"other":"$link"}}"""))
        assertNull(url("bookmark", null))
    }

    @Test
    fun `only plain links to our own site`() {
        listOf(
            "http://daily.dev/x",
            "https://evil.com/x",
            "https://daily.dev.evil.com/x",
            "https://daily.dev@evil.com/x",
            "https://user@daily.dev/x",
            "https://daily.dev:8443/x",
            "https://evil.com\\\\@daily.dev/x",
            "javascript:alert(1)",
            "dailydev://x",
            "",
        ).forEach {
            assertNull(it, url("bookmark", """{"actionUrls":{"bookmark":"$it"}}"""))
        }
    }

    @Test
    fun `the streak button works with and without links of its own`() {
        val off = "https://daily.dev/notifications/streak-reminder/off"
        assertEquals("$off?a=1", url("streak_reminder_off", """{"streakReminderOffUrl":"$off?a=1"}"""))
        assertEquals("$off?b=1", url("streak_reminder_off", """{"actionUrls":{"streak_reminder_off":"$off?b=1"}}"""))
        assertEquals(off, url("streak_reminder_off", """{"streakReminderOffUrl":"https://evil.com/"}"""))
        assertEquals(off, url("streak_reminder_off", null))
    }

    @Test
    fun `a push opens a page of ours or none`() {
        fun page(link: String) = PushNotification.page(PushDetails(null, link))?.toString()
        assertEquals("https://daily.dev/messages/u1", page("dailydev://messages/u1"))
        assertEquals("https://daily.dev/posts/p1", page("https://daily.dev/posts/p1"))
        assertNull(page("https://evil.com/"))
        assertNull(page(""))
    }
}
