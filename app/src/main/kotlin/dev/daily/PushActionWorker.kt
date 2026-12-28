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
        .build()

    private fun json() = JSONObject()
        .put("category", details.category?.id)
        .put("type", details.type)
        .put("targetId", details.targetId)
        .put("recipientId", details.recipientId)
        .put("link", details.link)
        .toString()

    companion object {
        private const val ACTION = "action"
        private const val PUSH = "push"
        private const val NOTIFICATION_ID = "notificationId"
        private const val TEXT = "text"
        private const val TAPPED_AT = "tappedAt"

        fun from(intent: Intent, now: Long): PushTap? {
            return PushTap(
                action = PushAction.of(intent.action) ?: return null,
                details = details(intent.getStringExtra(PUSH)) ?: return null,
                notificationId = intent.getIntExtra(NOTIFICATION_ID, 0),
                text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(PushNotification.TEXT)?.toString(),
                tappedAt = now,
            )
        }

        fun from(data: Data): PushTap? {
            return PushTap(
                action = PushAction.of(data.getString(ACTION)) ?: return null,
                details = details(data.getString(PUSH)) ?: return null,
                notificationId = data.getInt(NOTIFICATION_ID, 0),
                text = data.getString(TEXT),
                tappedAt = data.getLong(TAPPED_AT, 0),
            )
        }

        private fun details(json: String?): PushDetails? =
            json?.let(::JSONObject)?.let { PushDetails(it, it.text("link")) }
    }
}

// Has a few seconds and may not go online, so the work goes to WorkManager.
class PushActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val tap = PushTap.from(intent, System.currentTimeMillis()) ?: return
        // The system asks to unlock first, but before Android 12 only for text.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S &&
            context.getSystemService<KeyguardManager>()?.isDeviceLocked == true
        ) {
            return
        }
        val enqueued = PushActionWorker.enqueue(context, tap) ?: return
        // Until it is written down the text exists only here.
        val receiver = goAsync()
        enqueued.result.addListener({ receiver?.finish() }, Runnable::run)
    }
}

class PushActionWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val tap = PushTap.from(inputData) ?: return Result.success()
        // WorkManager starts work over when the process died under it, and no
        // one can tell how far it got. Text must not go out twice; the other
        // buttons end up the same however often they are done.
        if (tap.action.takesText && runAttemptCount > 0) {
            giveUp(tap, PushFailure.Reason.UNCERTAIN)
            return Result.success()
        }
        val followUp = try {
            PushActionRunner(Prefs(applicationContext).memberId).run(tap)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.i(TAG, "${tap.action.id}: ${error.message}")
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
        val isLast = dismiss(tap)
        try {
            followUp?.invoke(isLast)
        } catch (error: ReaderApi.Failure) {
            Log.i(TAG, "After ${tap.action.id}: ${error.message}")
        }
        return Result.success()
    }

    // The failure takes the push's place: a push with text in it would show a
    // spinner forever.
    private suspend fun giveUp(tap: PushTap, reason: PushFailure.Reason) {
        PushFailure.show(applicationContext, tap, reason)
        dismiss(tap)
    }

    // False when a newer push has taken the place of the one that was tapped,
    // as the next message of a conversation does: that one stays.
    private suspend fun dismiss(tap: PushTap): Boolean {
        if (Push.isReplaced(applicationContext, tap.notificationId, tap.tappedAt)) {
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
            return WorkManager.getInstance(context).enqueue(
                OneTimeWorkRequestBuilder<PushActionWorker>()
                    .setInputData(data)
                    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                    .build(),
            )
        }
    }
}

// Says that a button did not do its work, and brings the member's text back.
object PushFailure {
    enum class Reason { FAILED, SIGNED_OUT, UNCERTAIN }

    // OneSignal gathers notifications without a group into one of its own.
    private const val GROUP = "push_failures"

    // A push got here, so there is permission; without it nothing shows.
    @SuppressLint("MissingPermission")
    fun show(context: Context, tap: PushTap, reason: Reason) {
        val id = "${tap.notificationId}:${tap.action.id}:${tap.tappedAt}".hashCode()
        val isCertain = reason != Reason.UNCERTAIN
        val next = context.getString(
            if (reason == Reason.SIGNED_OUT) R.string.push_log_in else R.string.push_check,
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
                .setGroup(GROUP)
                .build(),
        )
    }
}
