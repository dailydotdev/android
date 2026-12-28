package dev.daily

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import com.onesignal.OneSignal
import com.onesignal.notifications.INotificationClickEvent
import com.onesignal.notifications.INotificationClickListener
import kotlinx.coroutines.delay
import org.json.JSONObject

object Push : INotificationClickListener {
    private const val TAG = "DailyPush"
    private const val POST_MS = 500L
    private const val STREAK_REMINDER_OFF = "streak_reminder_off"
    private const val STREAK_REMINDER_OFF_PATH = "notifications/streak-reminder/off"

    // OneSignal opens the push's own link after an action button too. The
    // button's link is the one the member chose, so the other is skipped.
    private var skippedLink: String? = null
    private var skippedAt = 0L
    private lateinit var appContext: Context

    fun start(context: Context, prefs: Prefs) {
        appContext = context.applicationContext
        PushChannel.create(context)
        OneSignal.initWithContext(context, BuildConfig.ONESIGNAL_APP_ID)
        // Below Android 13 no one is asked, and OneSignal would subscribe
        // everyone. Off until the member turns it on, or had it on before.
        if (!prefs.hasLaunched) {
            OneSignal.User.pushSubscription.optOut()
        }
        OneSignal.Notifications.addClickListener(this)
    }

    // Push that is still on its way over from the old app counts as on.
    fun isOn(prefs: Prefs): Boolean = OneSignal.Notifications.permission &&
        (OneSignal.User.pushSubscription.optedIn || prefs.shouldOptInToPush)

    suspend fun turnOn(report: Report): Boolean {
        if (!OneSignal.Notifications.permission &&
            !OneSignal.Notifications.requestPermission(fallbackToSettings = true)
        ) {
            report.event("push_on", "allowed" to false)
            return false
        }
        OneSignal.User.pushSubscription.optIn()
        report.event("push_on", "allowed" to true)
        return true
    }

    fun turnOff(prefs: Prefs) {
        prefs.shouldOptInToPush = false
        OneSignal.User.pushSubscription.optOut()
    }

    fun identify(userId: String, prefs: Prefs, report: Report) {
        OneSignal.login(userId)
        if (prefs.shouldOptInToPush) {
            prefs.shouldOptInToPush = false
            report.event("push_moved", "allowed" to OneSignal.Notifications.permission)
            if (OneSignal.Notifications.permission) {
                OneSignal.User.pushSubscription.optIn()
            }
        }
    }

    override fun onClick(event: INotificationClickEvent) {
        val actionId = event.result.actionId ?: return
        val page = actionUrl(actionId, event.notification.additionalData) ?: return
        skippedLink = event.notification.launchURL
        skippedAt = System.currentTimeMillis()
        appContext.startActivity(
            Intent(appContext, LinkActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(page)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    // Buttons carry no link of their own. The API sends each one's in the push's
    // data, by the button's id, so a new button needs no release of the app.
    fun actionUrl(actionId: String, data: JSONObject?): Uri? {
        ownPage(data?.optJSONObject("actionUrls")?.optString(actionId))?.let { return it }
        // The streak button came before `actionUrls` and has a link of its own.
        if (actionId != STREAK_REMINDER_OFF) {
            return null
        }
        return ownPage(data?.optString("streakReminderOffUrl"))
            ?: Config.baseUri.buildUpon().appendEncodedPath(STREAK_REMINDER_OFF_PATH).build()
    }

    private fun ownPage(link: String?): Uri? = link?.toUri()?.takeIf(Config::isOwn)

    // Takes a push that was dealt with off the screen.
    fun dismiss(context: Context, id: Int) {
        try {
            // Not just by its id: OneSignal also closes the stack the push was
            // in, and would show the push again after a restart.
            OneSignal.Notifications.removeNotification(id)
        } catch (error: IllegalStateException) {
            Log.i(TAG, "OneSignal did not start: ${error.message}")
        }
        // One it does not know, or knows as gone already, it leaves alone.
        context.getSystemService<NotificationManager>()?.cancel(id)
    }

    fun isReplaced(context: Context, id: Int, tappedAt: Long): Boolean =
        context.getSystemService<NotificationManager>()?.activeNotifications.orEmpty()
            .any { it.id == id && it.tag == null && it.postTime > tappedAt }

    // One that was answered in place. Android then keeps it, whatever the app
    // says, until the app has posted it anew.
    suspend fun dismissAnswered(context: Context, id: Int) {
        val manager = context.getSystemService<NotificationManager>() ?: return
        manager.activeNotifications.firstOrNull { it.id == id && it.tag == null }?.let {
            val same = Notification.Builder.recoverBuilder(context, it.notification)
            manager.notify(id, same.setOnlyAlertOnce(true).build())
            // A cancel right behind it would overtake it.
            delay(POST_MS)
        }
        dismiss(context, id)
    }

    fun shouldSkip(link: String): Boolean {
        val isSkipped = link == skippedLink && System.currentTimeMillis() - skippedAt < 10_000
        if (isSkipped) {
            skippedLink = null
        }
        return isSkipped
    }
}
