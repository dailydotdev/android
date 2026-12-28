package dev.daily

import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric.buildActivity
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.shadows.ShadowToast
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = android.app.Application::class, sdk = [34])
class ShareActivityTest {
    private val link = "https://a.dev/x?a=1&b=2"
    private val found = CompletableDeferred<String?>()
    private var saves = 0

    private fun build(text: String) = buildActivity(
        ShareActivity::class.java,
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
    )

    private fun open(text: String = link): ActivityController<ShareActivity> {
        val controller = build(text)
        // First to ask for the model, so the sheet gets this one.
        val saver = LinkSaver(findPost = { found.await() }, isBookmarked = { false }, bookmark = { saves++ })
        ViewModelProvider(
            controller.get().viewModelStore,
            viewModelFactory { initializer { ShareModel(RuntimeEnvironment.getApplication(), saver) } },
        )[ShareModel::class.java]
        return controller.setup().also { idle() }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun View.texts(): List<TextView> = when {
        !isVisible -> emptyList()
        this is TextView -> listOf(this)
        this is ViewGroup -> children.flatMap { it.texts() }.toList()
        else -> emptyList()
    }

    private fun ActivityController<ShareActivity>.texts() =
        get().findViewById<View>(android.R.id.content).texts()

    private fun ActivityController<ShareActivity>.shows(text: String) =
        texts().any { it.text.toString() == text }

    private fun ActivityController<ShareActivity>.tap(label: String) {
        texts().first { it.text.toString() == label }.performClick()
        idle()
    }

    @Test
    fun `nothing is sent until the member chooses`() {
        val sheet = open()

        assertTrue(sheet.shows(link))
        assertTrue(sheet.shows("Save to bookmarks"))
        assertTrue(sheet.shows("Post to a squad"))
        assertFalse(sheet.get().isFinishing)
    }

    @Test
    fun `a rotation does not send a save again`() {
        val sheet = open()
        sheet.tap("Save to bookmarks")
        assertTrue(sheet.shows("Saving to bookmarks"))
        assertFalse(sheet.shows("Save to bookmarks"))

        sheet.recreate()
        idle()
        assertTrue(sheet.shows("Saving to bookmarks"))

        found.complete("p1")
        idle()
        assertTrue(sheet.shows("Bookmarked"))
        assertNull(ShadowToast.getLatestToast())

        sheet.recreate()
        idle()
        assertTrue(sheet.shows("Bookmarked"))
        assertEquals(1, saves)
    }

    @Test
    fun `a second tap does not send a save again`() {
        val sheet = open()
        val button = sheet.texts().first { it.text.toString() == "Save to bookmarks" }
        button.performClick()
        button.performClick()
        found.complete("p1")
        idle()

        assertEquals(1, saves)
    }

    @Test
    fun `without a session it asks for a sign-in`() {
        val sheet = build(link).setup()
        idle()
        sheet.tap("Save to bookmarks")
        // The API is asked on another thread.
        val end = System.currentTimeMillis() + 5_000
        while (sheet.shows("Saving to bookmarks") && System.currentTimeMillis() < end) {
            Thread.sleep(10)
            idle()
        }
        assertTrue(sheet.shows("Log in to save this link"))

        sheet.tap("Open daily.dev")
        assertEquals("daily.dev", shadowOf(sheet.get()).nextStartedActivity.data?.host)
    }

    @Test
    fun `a closed sheet still saves, and says so`() {
        val sheet = open()
        sheet.tap("Save to bookmarks")
        sheet.get().onBackPressedDispatcher.onBackPressed()
        assertTrue(sheet.get().isFinishing)
        sheet.pause().stop().destroy()

        found.complete("p1")
        idle()
        assertEquals(1, saves)
        assertEquals("Bookmarked", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `an unknown link can be posted instead`() {
        val sheet = open()
        sheet.tap("Save to bookmarks")
        found.complete(null)
        idle()
        assertTrue(sheet.shows("Not on daily.dev yet"))

        sheet.tap("Post it")
        val opened = shadowOf(sheet.get()).nextStartedActivity
        assertEquals(LinkActivity::class.java.name, opened.component?.className)
        assertEquals(link, opened.data?.getQueryParameter("link"))
        assertEquals("share_target", opened.data?.getQueryParameter("utm_campaign"))
        assertTrue(sheet.get().isFinishing)
        assertEquals(0, saves)
    }

    @Test
    fun `a text without a link has nothing to offer`() {
        val sheet = open("Just words")

        assertTrue(sheet.shows("There's no link here to share."))
        assertFalse(sheet.shows("Save to bookmarks"))
        sheet.tap("Close")
        assertTrue(sheet.get().isFinishing)
    }

    @Test
    fun `a tap outside closes the sheet`() {
        val sheet = open()
        val root = sheet.get().findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        root.performClick()

        assertTrue(sheet.get().isFinishing)
    }
}
