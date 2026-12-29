package dev.daily

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.app.NotificationCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.app.RemoteInput
import androidx.core.net.toUri
import com.onesignal.notifications.INotificationReceivedEvent
import com.onesignal.notifications.INotificationServiceExtension
import dev.daily.shared.PushAction
import dev.daily.shared.PushCategory
import dev.daily.shared.PushDetails

// OneSignal makes this one itself, by the name in the manifest, and calls it
// for every push before showing it, also with the app closed.
class PushService : INotificationServiceExtension {
    override fun onNotificationReceived(event: INotificationReceivedEvent) {
        val push = event.notification
        val pushed = PushDetails(push.additionalData, push.launchURL)
        if (PushChannel.of(pushed)?.isOff(event.context) == true) {
            // Android would hide the push itself, but not the header OneSignal
            // puts over a stack: that one is in a channel of its own.
            event.preventDefault(true)
            return
        }
        // Its buttons are for whoever it came for, not for who is there later.
        val details = pushed.copy(recipientId = pushed.recipientId ?: Prefs(event.context).memberId)
        push.setExtender { builder ->
            // The id is only final here: a push that replaces another one takes
            // over its id after this method has returned.
            PushNotification.customize(event.context, builder, details, push.androidNotificationId, push.notificationId)
        }
    }
}

object PushNotification {
    const val TEXT = "text"
    const val PUSH_ID = "dev.daily.PUSH_ID"
    private const val DIRECT_MESSAGE = "direct_message"

    // Where OneSignal puts a push it shows again: after a restart, or when it is
    // the last one left of a stack.
    private const val RESTORED_CHANNEL = "restored_OS_notifications"

    // Everything the app adds to a push happens here.
    fun customize(
        context: Context,
        builder: NotificationCompat.Builder,
        details: PushDetails,
        id: Int,
        pushId: String? = null,
    ): NotificationCompat.Builder {
        val plain = builder.build()
        builder.addExtras(Bundle().apply { putString(PUSH_ID, pushId) })
        val channel = PushChannel.of(details)
        if (channel != null) {
            builder.setChannelId(channel.id)
            // In its own channel it would make a sound once more.
            if (plain.channelId == RESTORED_CHANNEL) builder.setSilent(true)
            // What people wrote stays off a lock screen that hides such things.
            if (channel == PushChannel.MESSAGES || channel == PushChannel.COMMENTS) {
                builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            }
        }
        val targetId = details.targetId
        // Not an accepted message request: its title is no one's name.
        if (targetId != null && details.type == DIRECT_MESSAGE) {
            Conversations.style(context, builder, plain, targetId)
        }
        val buttons = details.category?.actions.orEmpty()
            .mapNotNull { action -> action(context, action, details, id, pushId)?.let { action to it } }.toMap()
        val actions = buttons.values
        if (actions.isNotEmpty()) {
            // Buttons the API sent for apps without ours.
            builder.clearActions()
            actions.forEach(builder::addAction)
        }
        WatchPush.extender(context, details, buttons)?.let(builder::extend)
        return builder
    }

    // The page a push opens, if it is one of ours.
    fun page(details: PushDetails): Uri? =
        details.link?.toUri()?.let(Config::fromDeepLink)?.takeIf(Config::isOwn)

    @StringRes
    fun label(action: PushAction): Int = when (action) {
        PushAction.REPLY -> R.string.push_reply
        PushAction.COMMENT -> R.string.push_comment
        PushAction.ACCEPT -> R.string.push_accept
        PushAction.DECLINE -> R.string.push_decline
        PushAction.UPVOTE -> R.string.push_upvote
        PushAction.BOOKMARK -> R.string.push_bookmark
        PushAction.REMIND_IN_AN_HOUR -> R.string.push_remind_in_an_hour
        PushAction.REMIND_TOMORROW -> R.string.push_remind_tomorrow
        PushAction.FOLLOW_BACK -> R.string.push_follow_back
        PushAction.LISTEN -> R.string.push_listen
    }

    // Phones leave these out; watches show them.
    @DrawableRes
    private fun icon(action: PushAction): Int = when (action) {
        PushAction.REPLY -> R.drawable.ic_push_reply
        PushAction.COMMENT -> R.drawable.ic_push_comment
        PushAction.ACCEPT -> R.drawable.ic_push_accept
        PushAction.DECLINE -> R.drawable.ic_close
        PushAction.UPVOTE -> R.drawable.ic_push_upvote
        PushAction.BOOKMARK -> R.drawable.ic_bookmarks
        PushAction.REMIND_IN_AN_HOUR -> R.drawable.ic_push_in_an_hour
        PushAction.REMIND_TOMORROW -> R.drawable.ic_push_tomorrow
        PushAction.FOLLOW_BACK -> R.drawable.ic_push_follow
        PushAction.LISTEN -> R.drawable.ic_push_listen
    }

    // Null when the push lacks what the button would act on.
    private fun action(
        context: Context,
        action: PushAction,
        details: PushDetails,
        id: Int,
        pushId: String?,
    ): NotificationCompat.Action? {
        val intent = if (action.opensApp) {
            listen(context, page(details) ?: return null, id, pushId)
        } else {
            if (details.targetId == null) return null
            tap(context, PushTap(action, details, id, pushId = pushId))
        }
        return NotificationCompat.Action.Builder(icon(action), context.getString(label(action)), intent)
            // They act as the member, so not from a locked phone.
            .setAuthenticationRequired(true)
            .setShowsUserInterface(action.opensApp)
            .setAllowGeneratedReplies(details.category == PushCategory.MESSAGE)
            .setSemanticAction(
                when (action) {
                    PushAction.REPLY, PushAction.COMMENT -> NotificationCompat.Action.SEMANTIC_ACTION_REPLY
                    PushAction.UPVOTE -> NotificationCompat.Action.SEMANTIC_ACTION_THUMBS_UP
                    else -> NotificationCompat.Action.SEMANTIC_ACTION_NONE
                },
            )
            .apply {
                if (action.takesText) {
                    val hint = if (action == PushAction.COMMENT) R.string.push_add_comment else R.string.push_write_reply
                    addRemoteInput(RemoteInput.Builder(TEXT).setLabel(context.getString(hint)).build())
                }
            }
            .build()
    }

    // The push's id and the action's name keep the intents of two buttons
    // apart: extras alone do not.
    private fun tap(context: Context, tap: PushTap): PendingIntent =
        PendingIntentCompat.getBroadcast(
            context,
            tap.notificationId,
            tap.putInto(Intent(context, PushActionReceiver::class.java)),
            PendingIntent.FLAG_UPDATE_CURRENT,
            // The system writes the text into it. No one else can: it names our
            // own receiver.
            tap.action.takesText,
        )!!

    // An activity straight away: Android stops a receiver from opening one.
    private fun listen(context: Context, page: Uri, id: Int, pushId: String?): PendingIntent = PendingIntentCompat.getActivity(
        context,
        id,
        Intent(context, LinkActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(page.buildUpon().appendQueryParameter("listen", "true").build())
            .putExtra(LinkActivity.NOTIFICATION_ID, id)
            .putExtra(PUSH_ID, pushId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT,
        false,
    )!!
}
