package dev.daily

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import com.onesignal.OneSignal
import com.onesignal.notifications.INotificationClickEvent
import com.onesignal.notifications.INotificationClickListener
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object Push : INotificationClickListener {
    private const val TAG = "DailyPush"
    private const val STREAK_REMINDER_OFF = "streak_reminder_off"
    private const val STREAK_REMINDER_OFF_PATH = "notifications/streak-reminder/off"

    // OneSignal opens the push's own link after an action button too. The
    // button's link is the one the member chose, so the other is skipped.
    private var skippedLink: String? = null
    private var skippedAt = 0L
    private lateinit var appContext: Context
    private var report: Report? = null

    private val queue = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + queue)

    fun start(context: Context, prefs: Prefs, report: Report) {
        this.report = report
        appContext = context.applicationContext
        OneSignal.initWithContext(context, BuildConfig.ONESIGNAL_APP_ID)
        // Below Android 13 no one is asked, and OneSignal would subscribe
        // everyone. Off until the member turns it on, or had it on before.
        if (!prefs.hasLaunched) {
            prefs.shouldOptOutOfPush = true
        }
        inBackground {
            OneSignal.Notifications.addClickListener(this)
            if (prefs.shouldOptOutOfPush) {
                optOut(prefs)
            }
        }
    }

    // OneSignal gets ready on its own thread, and makes whoever needs it wait. On
    // the main thread it gives up after a few seconds and throws, which a slow
    // phone gets to. So here instead, one at a time and in the order asked.
    private fun inBackground(work: suspend () -> Unit) {
        scope.launch { whenReady(work) }
    }

    // Null when OneSignal did not get ready here either.
    private suspend fun <T> whenReady(work: suspend () -> T): T? = withContext(queue) {
        try {
            work()
        } catch (error: CancellationException) {
            throw error
        } catch (error: IllegalStateException) {
            Log.i(TAG, "OneSignal did not start: ${error.message}")
            report?.event("push_not_ready", "reason" to error.message)
            null
        }
    }

    private fun optIn(prefs: Prefs) {
        OneSignal.User.pushSubscription.optIn()
        prefs.shouldOptOutOfPush = false
    }

    private fun optOut(prefs: Prefs) {
        // Tried again on the next start if this one fails.
        prefs.shouldOptOutOfPush = true
        OneSignal.User.pushSubscription.optOut()
        prefs.shouldOptOutOfPush = false
    }

    // Push that is still on its way over from the old app counts as on.
    suspend fun isOn(prefs: Prefs): Boolean = whenReady {
        OneSignal.Notifications.permission &&
            (OneSignal.User.pushSubscription.optedIn || prefs.shouldOptInToPush)
    } ?: false

    suspend fun turnOn(prefs: Prefs, report: Report): Boolean = whenReady {
        val isAllowed = OneSignal.Notifications.permission ||
            OneSignal.Notifications.requestPermission(fallbackToSettings = true)
        if (isAllowed) {
            optIn(prefs)
        }
        report.event("push_on", "allowed" to isAllowed)
        isAllowed
    } ?: false

    fun turnOff(prefs: Prefs) = inBackground {
        prefs.shouldOptInToPush = false
        optOut(prefs)
    }

    fun identify(userId: String, prefs: Prefs, report: Report) = inBackground {
        OneSignal.login(userId)
        if (prefs.shouldOptInToPush) {
            val isAllowed = OneSignal.Notifications.permission
            if (isAllowed) {
                optIn(prefs)
            }
            prefs.shouldOptInToPush = false
            report.event("push_moved", "allowed" to isAllowed)
        }
    }

    // The member signed out. Their pushes, with what people wrote to them, go
    // to their other devices only from now on, and those on the screen go too.
    // Whether push is on stays as it is, for the next one to sign in.
    fun forgetIfSignedOut() {
        if (Session.isSignedIn()) {
            return
        }
        inBackground {
            if (OneSignal.User.externalId.isNotEmpty()) {
                OneSignal.logout()
                OneSignal.Notifications.clearAllNotifications()
            }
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
