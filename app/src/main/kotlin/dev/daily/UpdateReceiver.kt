package dev.daily

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.getSystemService

// The old app was a Chrome window in this app's task, and outlives the update:
// the launcher icon would keep returning to it. Closed here, once the member
// is not looking at it.
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val isOurs = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            intent.action == ACTION_CHECK_AGAIN
        // From the first opening on, a browser window in our task is one the
        // new app opened.
        if (!isOurs || Prefs(context).hasOpened) {
            return
        }
        val old = context.getSystemService<ActivityManager>()?.appTasks.orEmpty()
            .filter { it.taskInfo.topActivity?.packageName != context.packageName }
        val (seen, unseen) = old.partition { isSeen(context, it) }
        unseen.forEach { it.finishAndRemoveTask() }
        if (seen.isNotEmpty()) {
            checkAgain(context)
        }
    }

    // Before Android 12L only the screen can tell.
    private fun isSeen(context: Context, task: ActivityManager.AppTask): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
            task.taskInfo.isVisible
        } else {
            context.getSystemService<PowerManager>()?.isInteractive != false
        }

    private fun checkAgain(context: Context) {
        val again = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, UpdateReceiver::class.java).setAction(ACTION_CHECK_AGAIN),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        context.getSystemService<AlarmManager>()?.setWindow(
            AlarmManager.ELAPSED_REALTIME_WAKEUP,
            SystemClock.elapsedRealtime() + CHECK_AGAIN_MS,
            CHECK_AGAIN_MS,
            again,
        )
    }

    private companion object {
        const val ACTION_CHECK_AGAIN = "dev.daily.CHECK_OLD_APP"
        const val CHECK_AGAIN_MS = 10 * 60 * 1000L
    }
}
