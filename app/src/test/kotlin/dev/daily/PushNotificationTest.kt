package dev.daily

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import dev.daily.shared.PushAction
import dev.daily.shared.PushCategory
import dev.daily.shared.PushDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowShortcutManager
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class PushNotificationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    private fun details(category: PushCategory?, type: String? = "some_type") =
        PushDetails(category, type, "t1", null, "dailydev://posts/p1?utm_medium=push")

    // As OneSignal has it when it hands it over.
    private fun push(
        details: PushDetails,
        id: Int = 7,
        title: String = "Ido",
        channel: String = "fcm_fallback_notification_channel",
    ): Notification = PushNotification.customize(
        context,
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_onesignal_default)
            .setContentTitle(title)
            .setContentText("Hi")
            .setLargeIcon(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
            .addAction(0, "Theirs", null),
        details,
        id,
    ).build()

    private fun actions(notification: Notification) =
        (0 until NotificationCompat.getActionCount(notification)).map { NotificationCompat.getAction(notification, it)!! }

    @Test
    fun `each category has its own buttons and none of OneSignal's`() {
        PushCategory.entries.forEach { category ->
            val actions = actions(push(details(category)))
            assertEquals(category.actions.map { context.getString(PushNotification.label(it)) }, actions.map { it.title })
            assertTrue(actions.all { it.isAuthenticationRequired })
        }
        assertEquals(listOf("Theirs"), actions(push(details(null))).map { it.title })
        // Nothing to act on.
        val aimless = details(PushCategory.POST).copy(targetId = null)
        assertEquals(listOf("Theirs"), actions(push(aimless)).map { it.title })
    }

    @Test
    fun `text is asked for on the push, and only that intent can be written to`() {
        val (reply, upvote) = actions(push(details(PushCategory.COMMENT)))
        assertEquals("Write a reply", reply.remoteInputs?.single()?.label)
        assertEquals(PendingIntent.FLAG_MUTABLE, shadowOf(reply.actionIntent).flags and PendingIntent.FLAG_MUTABLE)
        assertEquals(
            PushActionReceiver::class.java.name,
            shadowOf(reply.actionIntent).savedIntent.component?.className,
        )
        assertNull(upvote.remoteInputs)
        assertEquals(PendingIntent.FLAG_IMMUTABLE, shadowOf(upvote.actionIntent).flags and PendingIntent.FLAG_IMMUTABLE)
        assertFalse(reply.allowGeneratedReplies)
        assertEquals("Add a comment", actions(push(details(PushCategory.POST_MENTION)))[0].remoteInputs?.single()?.label)
        assertTrue(actions(push(details(PushCategory.MESSAGE)))[0].allowGeneratedReplies)
    }

    @Test
    fun `buttons of two pushes do not mix up what they act on`() {
        val first = actions(push(details(PushCategory.POST).copy(targetId = "p1"), id = 1))
        val second = actions(push(details(PushCategory.POST).copy(targetId = "p2"), id = 2))
        val taps = (first + second).map { PushTap.from(shadowOf(it.actionIntent).savedIntent, 5)!! }

        assertEquals(PushCategory.POST.actions + PushCategory.POST.actions, taps.map { it.action })
        assertEquals(List(3) { "p1" to 1 } + List(3) { "p2" to 2 }, taps.map { it.details.targetId to it.notificationId })
        assertNotEquals(first[0].actionIntent, second[0].actionIntent)
        // And it all survives the way through WorkManager.
        val tap = taps[0].copy(text = "a\nb")
        assertEquals(tap, PushTap.from(tap.data()))
    }

    @Test
    fun `listen opens the briefing and plays it`() {
        val briefing = details(PushCategory.BRIEFING).copy(link = "dailydev://posts/b1?utm_medium=push")
        val intent = shadowOf(actions(push(briefing)).single().actionIntent)
        assertTrue(intent.isActivity)
        assertEquals("https://daily.dev/posts/b1?utm_medium=push&listen=true", intent.savedIntent.dataString)
        assertEquals(listOf("Theirs"), actions(push(briefing.copy(link = "https://evil.com/"))).map { it.title })
    }

    @Test
    fun `a push goes to the channel of what it is about`() {
        fun channel(type: String?, category: PushCategory? = null) = push(details(category, type)).channelId
        assertEquals("messages", channel("direct_message", PushCategory.MESSAGE))
        assertEquals("messages", channel("company_support_message"))
        assertEquals("comments", channel("comment_reply", PushCategory.COMMENT))
        assertEquals("posts", channel("source_post_added", PushCategory.POST))
        assertEquals("reminders", channel("reminder", PushCategory.POST))
        assertEquals("reminders", channel("streak_saver"))
        assertEquals("briefings", channel("briefing_ready", PushCategory.BRIEFING))
        assertEquals("other", channel("user_follow", PushCategory.FOLLOWER))
        assertEquals("other", channel("something_new"))
        assertEquals("fcm_fallback_notification_channel", channel(null))
    }

    @Test
    fun `a channel the member turned off is known`() {
        PushChannel.create(context)
        assertFalse(PushChannel.COMMENTS.isOff(context))
        val manager = context.getSystemService<NotificationManager>()!!
        manager.deleteNotificationChannel("comments")
        manager.createNotificationChannel(NotificationChannel("comments", "Comments", NotificationManager.IMPORTANCE_NONE))
        assertTrue(PushChannel.COMMENTS.isOff(context))
    }

    @Test
    fun `a push shown again keeps its channel but not its sound`() {
        val again = push(details(PushCategory.POST), channel = "restored_OS_notifications")
        assertEquals("posts", again.channelId)
        assertEquals(Notification.GROUP_ALERT_SUMMARY, again.groupAlertBehavior)
        assertEquals(Notification.GROUP_ALERT_ALL, push(details(PushCategory.POST)).groupAlertBehavior)
    }

    @Test
    fun `a direct message is a conversation with its sender`() {
        val message = push(details(PushCategory.MESSAGE, "direct_message"))
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(message)!!
        assertEquals("Hi", style.messages.single().text)
        assertEquals("Ido", style.messages.single().person?.name)
        assertEquals("chat:t1", message.shortcutId)
        assertEquals("chat:t1", message.locusId?.id)

        // Its title says what happened, not who it is from.
        val accepted = push(details(PushCategory.MESSAGE, "direct_message_request_accepted"), title = "Request accepted")
        assertNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(accepted))
        assertNull(accepted.shortcutId)
    }

    @Test
    fun `a watch with our app opens the push there`() {
        fun watchButtons() = NotificationCompat.WearableExtender(push(details(PushCategory.BRIEFING, "briefing_ready"))).actions
        assertTrue(watchButtons().isEmpty())

        context.getSharedPreferences("watch", Context.MODE_PRIVATE).edit().putString("sent", "{}").commit()
        val links = watchButtons().map { shadowOf(it.actionIntent).savedIntent.dataString }
        assertEquals(listOf("dailywatch://brief/t1?listen=1", "dailywatch://brief/t1"), links)
        assertEquals(1, push(details(PushCategory.BRIEFING, "briefing_ready")).actions.size)
    }

    // Robolectric's own does nothing here.
    @Implements(ShortcutManager::class)
    class Shortcuts : ShadowShortcutManager() {
        @Implementation(minSdk = 30)
        override fun removeLongLivedShortcuts(shortcutIds: List<String>) = removeDynamicShortcuts(shortcutIds)
    }

    @Test
    @Robolectric(shadows = [Shortcuts::class])
    fun `only three conversations stay, and none after signing out`() {
        fun ids() = ShortcutManagerCompat.getDynamicShortcuts(context).map { it.id }.toSet()
        (1..5).forEach { push(details(PushCategory.MESSAGE, "direct_message").copy(targetId = "u$it")) }
        assertEquals(3, ids().size)
        assertTrue("chat:u5" in ids())

        Conversations.clear(context)
        assertTrue(ids().isEmpty())
    }

    @Test
    @Robolectric(sdk = [26])
    fun `the oldest Android has the buttons too`() {
        val message = push(details(PushCategory.MESSAGE, "direct_message"))
        assertEquals("messages", message.channelId)
        assertEquals(PushAction.REPLY, PushTap.from(shadowOf(message.actions.single().actionIntent).savedIntent, 0)?.action)
    }
}
