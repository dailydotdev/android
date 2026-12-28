package dev.daily

import android.app.Notification
import android.content.Context
import android.content.pm.ShortcutInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat

// Direct messages where the system keeps conversations: a section of their own
// above other notifications, with the sender's face. For that it wants a
// shortcut to each conversation, which goes when the member signs out.
object Conversations {
    private const val PREFIX = "chat:"
    private const val CAMPAIGN = "conversation"

    // The system has room for about ten next to the app's own four, but only the
    // latest few are of any use to it.
    private const val LIMIT = 3

    // `plain` is the push as it is without us.
    fun style(context: Context, builder: NotificationCompat.Builder, plain: Notification, userId: String) {
        val name = plain.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)
        if (name.isNullOrBlank()) {
            return
        }
        val sender = Person.Builder()
            .setKey(userId)
            .setName(name)
            .setIcon(plain.getLargeIcon()?.let { IconCompat.createFromIcon(context, it) })
            .build()
        val member = Person.Builder().setName(context.getString(R.string.push_you)).build()
        builder.setCategory(NotificationCompat.CATEGORY_MESSAGE).setStyle(
            NotificationCompat.MessagingStyle(member).addMessage(
                plain.extras.getCharSequence(NotificationCompat.EXTRA_TEXT),
                plain.`when`,
                sender,
            ),
        )
        // There is no such section before Android 11, and hardly any room for
        // shortcuts.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val shortcut = shortcut(context, userId, sender)
            publish(context, shortcut)
            builder.setShortcutInfo(shortcut)
        }
    }

    fun clear(context: Context) {
        // Android holds on to those a notification used, after they are gone
        // from the app's own list.
        val held = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_CACHED)
        val ours = (ShortcutManagerCompat.getDynamicShortcuts(context) + held)
            .map { it.id }
            .filter { it.startsWith(PREFIX) }
            .distinct()
        if (ours.isNotEmpty()) {
            ShortcutManagerCompat.removeLongLivedShortcuts(context, ours)
        }
    }

    private fun shortcut(context: Context, userId: String, sender: Person) =
        ShortcutInfoCompat.Builder(context, PREFIX + userId)
            .setShortLabel(sender.name!!)
            .setIcon(sender.icon)
            .setPerson(sender)
            .setLongLived(true)
            .setLocusId(LocusIdCompat(PREFIX + userId))
            .setCategories(setOf(ShortcutInfo.SHORTCUT_CATEGORY_CONVERSATION))
            .setIntent(Links.intent(context, Links.messages(userId), CAMPAIGN))
            .build()

    private fun publish(context: Context, shortcut: ShortcutInfoCompat) {
        val published = ShortcutManagerCompat.getDynamicShortcuts(context)
            .filter { it.id.startsWith(PREFIX) }
            .sortedByDescending { it.lastChangedTimestamp }
        // The system limits how often an app may do this from the background,
        // and a lively conversation would use it up.
        val latest = published.firstOrNull()
        if (latest?.id == shortcut.id && latest.shortLabel.toString() == shortcut.shortLabel.toString()) {
            return
        }
        // Before the new one goes in, so that there is always room.
        val gone = published.filter { it.id != shortcut.id }.drop(LIMIT - 1).map { it.id }
        if (gone.isNotEmpty()) {
            ShortcutManagerCompat.removeDynamicShortcuts(context, gone)
        }
        ShortcutManagerCompat.pushDynamicShortcut(context, shortcut)
    }
}
