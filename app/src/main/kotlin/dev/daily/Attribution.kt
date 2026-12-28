package dev.daily

import android.app.Activity
import android.content.Intent
import android.net.Uri
import com.facebook.appevents.AppEventsLogger
import com.facebook.applinks.AppLinkData
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

// What the old app told the page about itself on every launch.
class Attribution(private val activity: Activity) {
    private val params = linkedMapOf("android" to "true")

    suspend fun load(intent: Intent) {
        params["fb_anon_id"] = AppEventsLogger.getAnonymousAppDeviceGUID(activity.applicationContext)
        val firebase = FirebaseAnalytics.getInstance(activity)
        firebase.logEvent("boot", null)
        withTimeoutOrNull(INSTANCE_ID_LIMIT_MS) {
            suspendCancellableCoroutine<String?> { next ->
                firebase.appInstanceId.addOnCompleteListener {
                    if (next.isActive) next.resume(if (it.isSuccessful) it.result else null)
                }
            }
        }?.let { params["aiid"] = it }
        AppLinkData.createFromAlApplinkData(intent)?.targetUri?.getQueryParameter("fbclid")
            ?.let { params["fbclid"] = it }
    }

    fun addTo(uri: Uri): Uri {
        val builder = uri.buildUpon()
        params.filterKeys { uri.getQueryParameter(it) == null }
            .forEach { (key, value) -> builder.appendQueryParameter(key, value) }
        return builder.build()
    }

    private companion object {
        const val INSTANCE_ID_LIMIT_MS = 1_000L
    }
}
