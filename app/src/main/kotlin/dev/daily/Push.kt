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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    private var report: Report? = null

    private val queue = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + queue)

    fun start(context: Context, prefs: Prefs, report: Report) {
        this.report = report
        appContext = context.applicationContext
        PushChannel.create(context)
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

    // From now on pushes for the member go to their other devices only. Does
    // nothing when no one is known here.
    fun forget() = inBackground { OneSignal.logout() }

    fun clear() = inBackground { OneSignal.Notifications.clearAllNotifications() }

    private fun ifStarted(work: () -> Unit) = try {
        work()
    } catch (error: IllegalStateException) {
        Log.i(TAG, "OneSignal did not start: ${error.message}")
        Unit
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
        // Not just by its id: OneSignal also closes the stack the push was in,
        // and would show the push again after a restart.
        ifStarted { OneSignal.Notifications.removeNotification(id) }
        // One it does not know, or knows as gone already, it leaves alone.
        context.getSystemService<NotificationManager>()?.cancel(id)
    }

    // By OneSignal's own id of the push: it also shows the same one anew, when
    // that is the last one left of a stack.
    fun isReplaced(context: Context, tap: PushTap): Boolean {
        val shown = showing(context, tap.notificationId) ?: return false
        val pushId = shown.notification.extras.getString(PushNotification.PUSH_ID)
        return if (pushId == null || tap.pushId == null) shown.postTime > tap.tappedAt else pushId != tap.pushId
    }

    // The push's own id is something only we know: any app can start the
    // activity that asks.
    fun isShowing(context: Context, id: Int, pushId: String): Boolean =
        showing(context, id)?.notification?.extras?.getString(PushNotification.PUSH_ID) == pushId

    private fun showing(context: Context, id: Int) =
        context.getSystemService<NotificationManager>()?.activeNotifications.orEmpty()
            .firstOrNull { it.id == id && it.tag == null }

    // One that was answered in place. Android then keeps it, whatever the app
    // says, until the app has posted it anew.
    suspend fun dismissAnswered(context: Context, id: Int) {
        val manager = context.getSystemService<NotificationManager>() ?: return
        showing(context, id)?.let {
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
