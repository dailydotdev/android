package dev.daily

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import androidx.core.content.getSystemService
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.daily.shared.PushAction
import dev.daily.shared.PushCategory
import dev.daily.shared.PushDetails
import dev.daily.shared.PublicApi
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Robolectric
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class PushActionWorkerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService<NotificationManager>()!!

    private fun tap(action: PushAction, category: PushCategory, text: String? = null) = PushTap(
        action,
        PushDetails(category, "comment_reply", "t1", null, "dailydev://posts/p1"),
        notificationId = 7,
        text = text,
        // After the push that `run` posts.
        tappedAt = System.currentTimeMillis() + 60_000,
    )

    // No one is signed in, so a run that gets as far as asking fails with that.
    private fun run(tap: PushTap, attempt: Int): Notification {
        manager.notify(tap.notificationId, Notification())
        runBlocking {
            TestListenableWorkerBuilder<PushActionWorker>(context, tap.data(), runAttemptCount = attempt).build().doWork()
        }
        return manager.activeNotifications.single().notification
    }

    private fun Notification.title() = extras.getString(Notification.EXTRA_TITLE)
    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Before
    fun setUp() {
        manager.cancelAll()
        PushChannel.create(context)
        CookieManager.getInstance().removeAllCookies(null)
    }

    @Test
    fun `text that may be out already is not sent again but brought back`() {
        val notice = run(tap(PushAction.REPLY, PushCategory.COMMENT, "My answer"), attempt = 1)
        assertEquals("Your reply may not have been sent", notice.title())
        assertEquals("\"My answer\"\nTap to check in the app.", notice.text())
        assertEquals("https://daily.dev/posts/p1", shadowOf(notice.contentIntent).savedIntent.dataString)
    }

    @Test
    fun `a failure takes the push's place and says to log in when signed out`() {
        val reply = run(tap(PushAction.REPLY, PushCategory.COMMENT, "My answer"), attempt = 0)
        assertEquals("Your reply wasn't sent", reply.title())
        assertEquals("\"My answer\"\nTap to log in and try again.", reply.text())
        manager.cancelAll()

        // These are done over: the outcome is the same.
        val upvote = run(tap(PushAction.UPVOTE, PushCategory.COMMENT), attempt = 1)
        assertEquals("Upvote didn't go through", upvote.title())
        assertEquals("Tap to log in and try again.", upvote.text())
    }

    @Test
    fun `a message that took the place of the answered one stays`() {
        manager.notify(7, Notification())
        val answered = tap(PushAction.REPLY, PushCategory.MESSAGE, "My answer").copy(tappedAt = 1)
        runBlocking { TestListenableWorkerBuilder<PushActionWorker>(context, answered.data()).build().doWork() }
        assertTrue(manager.activeNotifications.any { it.id == 7 })
    }

    @Test
    fun `the same push shown anew is still the answered one`() {
        fun show(pushId: String) = manager.notify(
            7,
            Notification.Builder(context, PushChannel.OTHER.id)
                .addExtras(Bundle().apply { putString(PushNotification.PUSH_ID, pushId) }).build(),
        )
        // Posted after the tap, all of them.
        val tapped = tap(PushAction.UPVOTE, PushCategory.COMMENT).copy(tappedAt = 1, pushId = "a")
        show("a")
        assertFalse(Push.isReplaced(context, tapped))
        assertTrue(Push.isShowing(context, 7, "a"))
        show("b")
        assertTrue(Push.isReplaced(context, tapped))
        assertFalse(Push.isShowing(context, 7, "a"))
    }

    @Test
    fun `a locked phone says so, and keeps a button that can be used later`() {
        val upvote = tap(PushAction.UPVOTE, PushCategory.COMMENT).copy(isLocked = true)
        manager.notify(7, Notification())
        runBlocking { TestListenableWorkerBuilder<PushActionWorker>(context, upvote.data()).build().doWork() }
        assertTrue(manager.activeNotifications.any { it.id == 7 })
        assertEquals("Unlock your phone, then try again.", manager.activeNotifications.single { it.id != 7 }.notification.text())
        manager.cancelAll()

        val reply = run(tap(PushAction.REPLY, PushCategory.COMMENT, "My answer").copy(isLocked = true), attempt = 0)
        assertEquals("\"My answer\"\nUnlock your phone, then try again.", reply.text())
    }

    @Test
    fun `text that is known to be out is not reported as lost`() {
        val sent = tap(PushAction.REPLY, PushCategory.COMMENT, "My answer")
        manager.notify(7, Notification())
        val worker = TestListenableWorkerBuilder<PushActionWorker>(context, sent.data(), runAttemptCount = 1).build()
        Prefs(context).sentWork = worker.id.toString()
        runBlocking { worker.doWork() }
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test
    fun `text typed on a push reaches the work`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            androidx.work.Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val typed = tap(PushAction.REPLY, PushCategory.COMMENT).putInto(Intent(context, PushActionReceiver::class.java))
        RemoteInput.addResultsToIntent(
            arrayOf(RemoteInput.Builder(PushNotification.TEXT).build()),
            typed,
            Bundle().apply { putCharSequence(PushNotification.TEXT, "Typed") },
        )
        PushActionReceiver().onReceive(context, typed)

        val work = WorkManager.getInstance(context)
            .getWorkInfosByTag(PushActionWorker::class.java.name).get()
        assertEquals(1, work.size)
        // Or it goes on during the next test.
        while (work.any { WorkManager.getInstance(context).getWorkInfoById(it.id).get()?.state?.isFinished != true }) {
            Thread.sleep(20)
        }
        assertEquals("Typed", PushTap.from(typed, 2)?.text)
        assertEquals(2L, PushTap.from(typed, 2)?.tappedAt)
    }

    @Test
    fun `text too long for the work is brought back at once`() {
        PushActionWorker.enqueue(context, tap(PushAction.COMMENT, PushCategory.POST_MENTION, "x".repeat(11_000)))
        assertEquals("Your comment wasn't posted", manager.activeNotifications.single().notification.title())
    }

    // The system would by itself, on a connection it used before.
    @Test
    fun `a request the server got is not sent again when the connection drops`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse(body = "{}"))
            server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
            server.enqueue(MockResponse(body = "{}"))
            server.start()
            val url = server.url("/").toString()
            runBlocking { PublicApi.post(url, "{ a }", JSONObject()) }
            assertThrows(IOException::class.java) { runBlocking { PublicApi.post(url, "{ b }", JSONObject()) } }
            assertEquals(2, server.requestCount)
            assertTrue(server.takeRequest().body!!.utf8().contains("{ a }"))
        }
    }
}
