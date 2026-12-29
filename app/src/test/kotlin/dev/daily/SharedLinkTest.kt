package dev.daily

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = android.app.Application::class, sdk = [34])
class SharedLinkTest {
    private fun send(text: CharSequence? = null, subject: String? = null) = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)
        .putExtra(Intent.EXTRA_SUBJECT, subject)

    @Test
    fun `the first web link in the text is the one`() {
        listOf(
            "https://a.dev/x",
            "  https://a.dev/x\n",
            "Look at this: https://a.dev/x, and https://b.dev",
            "“A quote”\u00A0“https://a.dev/x”",
            "“A quote”https://a.dev/x",
            "Read https://a.dev/x.",
            "(https://a.dev/x)",
            "[A title](https://a.dev/x).",
            "[https://a.dev/x](https://a.dev/x)",
            "標題:https://a.dev/x。",
            "Really? https://a.dev/x?!",
            "<https://a.dev/x>",
            "mailto:me@a.dev ftp://a.dev https://localhost https://a.dev/x",
        ).forEach { assertEquals(it, "https://a.dev/x", SharedLink.firstLink(it)) }
    }

    @Test
    fun `a link keeps everything that is its own`() {
        listOf(
            "HTTPS://A.dev/X",
            "http://a.dev/x?a=1&b=2+3#c",
            "https://a.dev/x_(y)",
            "https://a.dev/x/",
            "https://web.archive.org/web/https://a.dev/x",
            "https://münchen.de/straße?q=日本",
        ).forEach { assertEquals(it, SharedLink.firstLink("see $it")) }
    }

    @Test
    fun `a link by itself is not touched`() {
        listOf("https://en.wikipedia.org/wiki/Airplane!", "https://a.dev/x.", "https://a.dev/it’s-here").forEach {
            assertEquals(it, SharedLink.firstLink(it))
        }
        assertNull(SharedLink.firstLink("see https://a.dev/" + ".".repeat(100_000)))
    }

    @Test
    fun `only a web address of a sane length is a link`() {
        assertTrue(SharedLink.isWebLink("https://a.dev"))
        listOf(
            "",
            "a.dev",
            "https://",
            "https://localhost/x",
            "javascript:alert(1)//a.dev",
            "intent://a.dev#Intent;scheme=https;end",
            "file:///data/data/dev.daily/x.y",
            "https://a.dev/" + "x".repeat(10_000),
        ).forEach { assertFalse(it, SharedLink.isWebLink(it)) }
    }

    @Test
    fun `the subject counts when the text has no link`() {
        assertEquals("https://a.dev", SharedLink.from(send("https://a.dev", "https://b.dev")))
        assertEquals("https://b.dev", SharedLink.from(send("No link", "https://b.dev")))
        assertEquals("https://b.dev", SharedLink.from(send(null, "https://b.dev")))
        assertEquals("https://a.dev", SharedLink.from(send(StringBuilder("https://a.dev"))))
        assertNull(SharedLink.from(send("No link", "None here")))
        assertNull(SharedLink.from(Intent()))
        assertNull(SharedLink.from(Intent().putExtra(Intent.EXTRA_TEXT, 7)))
    }

    @Test
    fun `the composer gets the link as it was shared`() {
        listOf(
            "https://a.dev/x?a=1&b=2+3&link=y#part",
            "https://a.dev/100%25?q=a%26b%20c&utm_source=other",
            "https://münchen.de/straße?q=日本 語",
        ).forEach { link ->
            val opened = Links.intent(
                RuntimeEnvironment.getApplication(),
                Links.compose(link),
                "share_target",
            ).data!!
            // As the activities pass it on, with parameters of their own.
            val page = Uri.parse(opened.toString()).buildUpon()
                .appendQueryParameter("android", "true").build()

            assertEquals("/squads/create", page.path)
            assertEquals(link, page.getQueryParameter("link"))
            assertEquals("android", page.getQueryParameter("utm_source"))
            assertEquals("share_target", page.getQueryParameter("utm_campaign"))
            assertNull(page.fragment)
            // The page reads a bare "+" as a space.
            assertFalse(page.encodedQuery!!.contains("+"))
        }
    }
}
