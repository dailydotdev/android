package dev.daily

import android.content.Context
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import dev.daily.shared.PushCategory
import dev.daily.shared.PushDetails

// The kinds of push a member can silence one by one in the system's settings.
// An id can never change: their choice hangs on it.
enum class PushChannel(val id: String, @param:StringRes private val label: Int, private val importance: Int) {
    MESSAGES("messages", R.string.channel_messages, NotificationManagerCompat.IMPORTANCE_HIGH),
    COMMENTS("comments", R.string.channel_comments, NotificationManagerCompat.IMPORTANCE_DEFAULT),
    POSTS("posts", R.string.channel_posts, NotificationManagerCompat.IMPORTANCE_DEFAULT),
    REMINDERS("reminders", R.string.channel_reminders, NotificationManagerCompat.IMPORTANCE_DEFAULT),
    BRIEFINGS("briefings", R.string.channel_briefings, NotificationManagerCompat.IMPORTANCE_DEFAULT),
    OTHER("other", R.string.channel_other, NotificationManagerCompat.IMPORTANCE_DEFAULT);

    // The member turned it off.
    fun isOff(context: Context): Boolean = NotificationManagerCompat.from(context)
        .getNotificationChannelCompat(id)?.importance == NotificationManagerCompat.IMPORTANCE_NONE

    companion object {
        fun create(context: Context) = NotificationManagerCompat.from(context).createNotificationChannelsCompat(
            entries.map {
                // Lights and vibration as on OneSignal's own channel.
                NotificationChannelCompat.Builder(it.id, it.importance)
                    .setName(context.getString(it.label))
                    .setLightsEnabled(true)
                    .setVibrationEnabled(true)
                    .build()
            },
        )

        // Null for a push from before the API named its type.
        fun of(details: PushDetails): PushChannel? {
            val type = details.type ?: return null
            return when {
                // Before the category: a reading reminder can carry a post,
                // and then has a post's buttons.
                type == "reminder" || type.startsWith("streak_") -> REMINDERS
                type == "company_support_message" -> MESSAGES
                type == "digest_ready" -> BRIEFINGS
                else -> when (details.category) {
                    PushCategory.MESSAGE, PushCategory.MESSAGE_REQUEST -> MESSAGES
                    PushCategory.COMMENT, PushCategory.POST_MENTION -> COMMENTS
                    PushCategory.POST -> POSTS
                    PushCategory.BOOKMARK_REMINDER -> REMINDERS
                    PushCategory.BRIEFING -> BRIEFINGS
                    PushCategory.FOLLOWER, null -> OTHER
                }
            }
        }
    }
}
