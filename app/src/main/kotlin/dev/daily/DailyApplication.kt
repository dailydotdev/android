package dev.daily

import android.app.Application
import android.webkit.WebView
import android.widget.Toast

class DailyApplication : Application() {
    val prefs: Prefs by lazy { Prefs(this) }
    val report: Report by lazy { Report(this) }
    val memberSync by lazy { MemberSync(this) }
    val briefSession by lazy { BriefSession(this) }
    val brief by lazy {
        BriefPlayer(SystemSpeech(this), briefSession) { problem ->
            Toast.makeText(this, problem.message, Toast.LENGTH_LONG).show()
        }
    }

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

    private companion object {
        const val MIGRATION_ATTEMPTS = 3
    }
}
