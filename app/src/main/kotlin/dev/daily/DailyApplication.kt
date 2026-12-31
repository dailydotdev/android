package dev.daily

import android.app.Application
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat

class DailyApplication : Application() {
    val prefs: Prefs by lazy { Prefs(this) }
    val report: Report by lazy { Report(this) }
    val memberSync by lazy { MemberSync(this) { Handler(Looper.getMainLooper()).post(::onSignedOut) } }
    val briefSession by lazy { BriefSession(this) }
    val brief by lazy {
        BriefPlayer(SystemSpeech(this), briefSession) { problem ->
            Toast.makeText(this, problem.message, Toast.LENGTH_LONG).show()
        }
    }
    val watchSync by lazy { WatchSync(this) }
    val restoreKey by lazy { RestoreKey.of(this, report) }

    private var fontScale = 0f

    override fun onCreate() {
        super.onCreate()
        fontScale = resources.configuration.fontScale
        Report.start()
        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        Push.start(this, prefs, report)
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

    // Widgets lay themselves out for the text size at the time.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.fontScale != fontScale) {
            fontScale = newConfig.fontScale
            listOf(HappeningNowWidget(), StreakWidget(), BriefingWidget()).forEach { it.redraw(this) }
        }
    }

    private fun onSignedOut() {
        // Someone may have signed in since.
        if (ReaderApi.isSignedOut()) {
            forgetMember()
            Push.forget()
        }
    }

    // The member signed out, or someone else signed in. A push still on the
    // screen is not for whoever is there now.
    fun forgetMember() {
        Conversations.clear(this)
        WidgetSync.publish(this, WidgetSync.signedOut)
        // OneSignal would show its own again after a restart. It does not know of
        // ours, which can have the member's text in them.
        Push.clear()
        NotificationManagerCompat.from(this).cancelAll()
        // Null when no one was signed in, or not since the app keeps track.
        if (prefs.memberId != null) {
            prefs.memberId = null
            brief.finish()
        }
    }

    private companion object {
        const val MIGRATION_ATTEMPTS = 3
    }
}
