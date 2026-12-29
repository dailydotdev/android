package dev.daily

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import androidx.core.app.RemoteInput
import androidx.core.content.getSystemService
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.daily.shared.PushAction
import dev.daily.shared.PushDetails
import dev.daily.shared.text
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

// A button of ours that was tapped, on its way from the notification to the
// receiver and from there to the worker.
data class PushTap(
    val action: PushAction,
    val details: PushDetails,
    val notificationId: Int,
    val text: String? = null,
    val tappedAt: Long = 0,
    // OneSignal's id of the push. Null for one from before the app kept it.
    val pushId: String? = null,
    // On a phone that has to be unlocked first.
    val isLocked: Boolean = false,
) {
    fun putInto(intent: Intent): Intent = intent.setAction(action.id)
        .putExtra(PUSH, json())
        .putExtra(NOTIFICATION_ID, notificationId)

    // Throws IllegalStateException when the text is longer than work may carry.
    fun data(): Data = Data.Builder()
        .putString(ACTION, action.id)
        .putString(PUSH, json())
        .putInt(NOTIFICATION_ID, notificationId)
        .putString(TEXT, text)
        .putLong(TAPPED_AT, tappedAt)
        .putBoolean(IS_LOCKED, isLocked)
        .build()

    private fun json() = JSONObject()
        .put("category", details.category?.id)
        .put("type", details.type)
        .put("targetId", details.targetId)
        .put("recipientId", details.recipientId)
        .put("link", details.link)
        .put(PUSH_ID, pushId)
        .toString()

    companion object {
        private const val ACTION = "action"
        private const val PUSH = "push"
        private const val NOTIFICATION_ID = "notificationId"
        private const val TEXT = "text"
        private const val TAPPED_AT = "tappedAt"
        private const val IS_LOCKED = "isLocked"
        private const val PUSH_ID = "pushId"

        fun from(intent: Intent, now: Long): PushTap? {
            return PushTap(
                action = PushAction.of(intent.action) ?: return null,
                details = details(intent.getStringExtra(PUSH)) ?: return null,
                notificationId = intent.getIntExtra(NOTIFICATION_ID, 0),
                text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(PushNotification.TEXT)?.toString(),
                tappedAt = now,
                pushId = pushId(intent.getStringExtra(PUSH)),
            )
        }

        fun from(data: Data): PushTap? {
            return PushTap(
                action = PushAction.of(data.getString(ACTION)) ?: return null,
                details = details(data.getString(PUSH)) ?: return null,
                notificationId = data.getInt(NOTIFICATION_ID, 0),
                text = data.getString(TEXT),
                tappedAt = data.getLong(TAPPED_AT, 0),
                pushId = pushId(data.getString(PUSH)),
                isLocked = data.getBoolean(IS_LOCKED, false),
            )
        }

        private fun details(json: String?): PushDetails? =
            json?.let(::JSONObject)?.let { PushDetails(it, it.text("link")) }

        private fun pushId(json: String?): String? = json?.let(::JSONObject)?.text(PUSH_ID)
    }
}

// Has a few seconds and may not go online, so the work goes to WorkManager.
class PushActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tap = PushTap.from(intent, System.currentTimeMillis()) ?: return
        // The system asks to unlock first, but before Android 12 only for text,
        // and not when the button was tapped on a watch.
        val isLocked = Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            context.getSystemService<KeyguardManager>()?.isDeviceLocked == true
        val enqueued = PushActionWorker.enqueue(context, tap.copy(isLocked = isLocked)) ?: return
        // Until it is written down the text exists only here.
        val receiver = goAsync()
        enqueued.result.addListener({ receiver?.finish() }, Runnable::run)
    }
}

class PushActionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val tap = PushTap.from(inputData) ?: return Result.success()
        if (tap.isLocked) {
            // Any other button can still be used once it is unlocked.
            if (tap.action.takesText) {
                giveUp(tap, PushFailure.Reason.LOCKED)
            } else {
                PushFailure.show(applicationContext, tap, PushFailure.Reason.LOCKED)
            }
            return Result.success()
        }
        val prefs = Prefs(applicationContext)
        val runner = PushActionRunner(prefs.memberId)
        val isRerun = runAttemptCount > 0
        if (prefs.sentWork == "$id reported") return Result.success()
        val isSent = tap.action.takesText && prefs.sentWork == id.toString()
        // WorkManager starts work over when the process died under it, and no
        // one can tell how far it got. Text must not go out twice; the other
        // buttons end up the same however often they are done.
        if (tap.action.takesText && isRerun && !isSent) {
            giveUp(tap, PushFailure.Reason.UNCERTAIN)
            return Result.success()
        }
        val followUp = try {
            if (isSent) runner.afterwards(tap) else runner.run(tap)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.i(TAG, "${tap.action.id}: ${error.message}")
            if (!isRerun || !isDoneBefore(tap.action, error)) {
                giveUp(
                    tap,
                    when (error) {
                        is ReaderApi.Failure.SignedOut -> PushFailure.Reason.SIGNED_OUT
                        is PushActionRunner.Unanswered -> PushFailure.Reason.UNCERTAIN
                        else -> PushFailure.Reason.FAILED
                    },
                )
                return Result.success()
            }
            null
        }
        // Should the process die from here on, the text is known to be out.
        if (tap.action.takesText) prefs.sentWork = id.toString()
        val isLast = dismiss(tap)
        try {
            followUp?.invoke(isLast)
            // Reporting it again would count the message twice.
            if (followUp != null) prefs.sentWork = "$id reported"
        } catch (error: ReaderApi.Failure) {
            Log.i(TAG, "After ${tap.action.id}: ${error.message}")
        }
        return Result.success()
    }

    // The API no longer finds a request that was answered.
    private fun isDoneBefore(action: PushAction, error: Exception) =
        (action == PushAction.ACCEPT || action == PushAction.DECLINE) &&
            error is ReaderApi.Failure.Rejected && "NOT_FOUND" in error.codes

    // The failure takes the push's place: a push with text in it would show a
    // spinner forever.
    private suspend fun giveUp(tap: PushTap, reason: PushFailure.Reason) {
        PushFailure.show(applicationContext, tap, reason)
        dismiss(tap)
    }

    // False when a newer push has taken the place of the one that was tapped,
    // as the next message of a conversation does: that one stays.
    private suspend fun dismiss(tap: PushTap): Boolean {
        if (Push.isReplaced(applicationContext, tap)) {
            return false
        }
        if (tap.action.takesText) {
            Push.dismissAnswered(applicationContext, tap.notificationId)
        } else {
            Push.dismiss(applicationContext, tap.notificationId)
        }
        return true
    }

    // Before Android 12 urgent work runs as a foreground service, which has to
    // show something.
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val action = PushTap.from(inputData)?.action
        return ForegroundInfo(
            id.hashCode(),
            NotificationCompat.Builder(applicationContext, PushChannel.OTHER.id)
                .setSmallIcon(R.drawable.ic_stat_onesignal_default)
                .setContentTitle(applicationContext.getString(action?.let(PushNotification::label) ?: R.string.app_name))
                .setProgress(0, 0, true)
                .setSilent(true)
                .build(),
        )
    }

    companion object {
        private const val TAG = "DailyPush"

        // No constraint and no retry: offline the member hears so at once,
        // rather than have a reply go out hours later.
        fun enqueue(context: Context, tap: PushTap): Operation? {
            val data = try {
                tap.data()
            } catch (_: IllegalStateException) {
                PushFailure.show(context, tap, PushFailure.Reason.FAILED)
                Push.dismiss(context, tap.notificationId)
                return null
            }
            val request = OneTimeWorkRequestBuilder<PushActionWorker>()
                .setInputData(data)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            val manager = WorkManager.getInstance(context)
            if (tap.action.takesText) {
                return manager.enqueue(request)
            }
            // The button stays until the work is done, and can be tapped again.
            val name = "${tap.notificationId}:${tap.action.id}:${tap.details.targetId}"
            return manager.enqueueUniqueWork(name, ExistingWorkPolicy.KEEP, request)
        }
    }
}

// Says that a button did not do its work, and brings the member's text back.
object PushFailure {
    enum class Reason { FAILED, SIGNED_OUT, UNCERTAIN, LOCKED }

    // OneSignal gathers notifications without a group into one of its own.
    private const val GROUP = "push_failures"

    // A push got here, so there is permission; without it nothing shows.
    @SuppressLint("MissingPermission")
    fun show(context: Context, tap: PushTap, reason: Reason) {
        val id = "${tap.notificationId}:${tap.action.id}:${tap.tappedAt}".hashCode()
        val isCertain = reason != Reason.UNCERTAIN
        val next = context.getString(
            when (reason) {
                Reason.SIGNED_OUT -> R.string.push_log_in
                Reason.LOCKED -> R.string.push_unlock
                else -> R.string.push_check
            },
        )
        val title = when (tap.action) {
            PushAction.REPLY ->
                context.getString(if (isCertain) R.string.push_reply_failed else R.string.push_reply_uncertain)
            PushAction.COMMENT ->
                context.getString(if (isCertain) R.string.push_comment_failed else R.string.push_comment_uncertain)
            else -> context.getString(R.string.push_action_failed, context.getString(PushNotification.label(tap.action)))
        }
        val body = if (tap.action.takesText) "\"${tap.text.orEmpty()}\"\n$next" else next
        val page = Intent(context, LinkActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(PushNotification.page(tap.details) ?: Links.home)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        NotificationManagerCompat.from(context).notify(
            id,
            NotificationCompat.Builder(context, (PushChannel.of(tap.details) ?: PushChannel.OTHER).id)
                .setSmallIcon(R.drawable.ic_stat_onesignal_default)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(
                    PendingIntentCompat.getActivity(context, id, page, PendingIntent.FLAG_UPDATE_CURRENT, false),
                )
                .setAutoCancel(true)
                // It quotes the member.
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setGroup(GROUP)
                .build(),
        )
    }
}
