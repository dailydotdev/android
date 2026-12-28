package dev.daily

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import com.onesignal.OneSignal
import com.onesignal.notifications.INotificationClickEvent
import com.onesignal.notifications.INotificationClickListener

object Push : INotificationClickListener {
    private const val TAG = "DailyPush"
    private const val STREAK_REMINDER_OFF = "streak_reminder_off"
    private const val STREAK_REMINDER_OFF_PATH = "notifications/streak-reminder/off"

    // OneSignal opens the push's own link after an action button too. The
    // button's link is the one the member chose, so the other is skipped.
    private var skippedLink: String? = null
    private var skippedAt = 0L
    private lateinit var appContext: Context

    fun start(context: Context, prefs: Prefs) {
        appContext = context.applicationContext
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

    // The member signed out. Their pushes, with what people wrote to them, go
    // to their other devices only from now on, and those on the screen go too.
    // Whether push is on stays as it is, for the next one to sign in.
    fun forgetIfSignedOut() {
        if (Session.isSignedIn()) {
            return
        }
        try {
            if (OneSignal.User.externalId.isEmpty()) {
                return
            }
            OneSignal.logout()
            OneSignal.Notifications.clearAllNotifications()
        } catch (error: IllegalStateException) {
            Log.i(TAG, "OneSignal did not start: ${error.message}")
        }
    }

    override fun onClick(event: INotificationClickEvent) {
        if (event.result.actionId != STREAK_REMINDER_OFF) {
            return
        }
        skippedLink = event.notification.launchURL
        skippedAt = System.currentTimeMillis()
        val link = event.notification.additionalData?.optString("streakReminderOffUrl")
            ?.takeIf(String::isNotEmpty)
            ?: Config.baseUri.buildUpon().appendEncodedPath(STREAK_REMINDER_OFF_PATH).toString()
        appContext.startActivity(
            Intent(appContext, LinkActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .setData(link.toUri())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    fun shouldSkip(link: String): Boolean {
        val isSkipped = link == skippedLink && System.currentTimeMillis() - skippedAt < 10_000
        if (isSkipped) {
            skippedLink = null
        }
        return isSkipped
    }
}
