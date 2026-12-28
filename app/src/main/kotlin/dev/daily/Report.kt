package dev.daily

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.crashlytics.FirebaseCrashlytics

// What went wrong in the app, or how a step of it ended. Through Firebase and
// not the page's own events, because it matters most when the page is what
// failed. Never an address or who the member is.
class Report(context: Context) {
    private val analytics = FirebaseAnalytics.getInstance(context)

    fun event(name: String, vararg params: Pair<String, Any?>) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, "$name ${params.toMap()}")
            return
        }
        analytics.logEvent(name, bundleOf(params))
        // The steps that led to a crash, next to it.
        FirebaseCrashlytics.getInstance().log("$name ${params.toMap()}")
    }

    companion object {
        private const val TAG = "DailyReport"

        // Firebase drops a longer value altogether.
        private const val MAX_LENGTH = 100

        fun start() {
            FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = !BuildConfig.DEBUG
        }

        fun bundleOf(params: Array<out Pair<String, Any?>>) = Bundle().apply {
            params.forEach { (key, value) ->
                when (value) {
                    null -> Unit
                    is Number -> putLong(key, value.toLong())
                    else -> putString(key, value.toString().take(MAX_LENGTH))
                }
            }
        }
    }
}
