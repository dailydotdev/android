package dev.daily

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import com.onesignal.OneSignal

class DailyApplication : Application() {
    val prefs: Prefs by lazy { Prefs(this) }
    val report: Report by lazy { Report(this) }
    val memberSync by lazy { MemberSync(this) { Handler(Looper.getMainLooper()).post(::forgetMember) } }
    val briefSession by lazy { BriefSession(this) }
    val brief by lazy {
        BriefPlayer(SystemSpeech(this), briefSession) { problem ->
            Toast.makeText(this, problem.message, Toast.LENGTH_LONG).show()
        }
    }
    val watchSync by lazy { WatchSync(this) }
    val restoreKey by lazy { RestoreKey.of(this, report) }

    override fun onCreate() {
        super.onCreate()
        Report.start()
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        Push.start(this, prefs)
        if (SystemSpeech.deleteFiles(this)) {
            // The app died in the middle of a brief.
            BriefSession.removeNotification(this)
        }
        if (!prefs.hasLaunched) {
            // Updated rather than installed: the member's session may still
            // be in the browser the old app ran in.
            val info = packageManager.getPackageInfo(packageName, 0)
            if (info.firstInstallTime != info.lastUpdateTime) {
                prefs.migrationAttemptsLeft = MIGRATION_ATTEMPTS
            }
            prefs.hasLaunched = true
        }
    }

    // The member signed out, or someone else signed in. A push still on the
    // screen would act as whoever is there now.
    fun forgetMember() {
        Conversations.clear(this)
        // No one was signed in, or not since the app keeps track of it.
        if (prefs.memberId == null) {
            return
        }
        prefs.memberId = null
        // OneSignal would show its own again after a restart. It does not know of
        // ours, which can have the member's text in them.
        OneSignal.Notifications.clearAllNotifications()
        NotificationManagerCompat.from(this).cancelAll()
        brief.finish()
    }

    private companion object {
        const val MIGRATION_ATTEMPTS = 3
    }
}
