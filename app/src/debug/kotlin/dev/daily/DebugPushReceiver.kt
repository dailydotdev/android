package dev.daily

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import dev.daily.shared.PushCategory
import dev.daily.shared.PushDetails

// Shows a push as the API would send it, without OneSignal. See the README.
class DebugPushReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val details = PushDetails(
            category = PushCategory.of(intent.getStringExtra("category")),
            type = intent.getStringExtra("type"),
            targetId = intent.getStringExtra("targetId"),
            recipientId = intent.getStringExtra("recipientId"),
            link = intent.getStringExtra("link"),
        )
        // Give one to replace a push, as a newer message does.
        val id = intent.getIntExtra("id", System.currentTimeMillis().toInt())
        val body = intent.getStringExtra("body") ?: "Body"
        val page = Intent(context, LinkActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(PushNotification.page(details) ?: Links.home)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val builder = NotificationCompat.Builder(context, PushChannel.OTHER.id)
            .setSmallIcon(R.drawable.ic_stat_onesignal_default)
            .setContentTitle(intent.getStringExtra("title") ?: "Title")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setLargeIcon(BitmapFactory.decodeResource(context.resources, R.mipmap.ic_maskable))
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntentCompat.getActivity(context, id, page, PendingIntent.FLAG_UPDATE_CURRENT, false),
            )
        NotificationManagerCompat.from(context)
            .notify(id, PushNotification.customize(context, builder, details, id).build())
    }
}
