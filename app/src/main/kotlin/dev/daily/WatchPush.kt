package dev.daily

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.concurrent.futures.await
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import dev.daily.shared.PushAction
import dev.daily.shared.PushDetails
import dev.daily.shared.WatchLayer
import dev.daily.shared.WatchLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.tasks.await

// Opens what a push is about in the watch app, for a tap on the watch. A push
// the watch has no screen for, or a watch out of reach, is left alone.
suspend fun openOnWatch(context: Context, details: PushDetails, listening: Boolean) {
    val link = WatchLink.of(details, PushAction.LISTEN.takeIf { listening }) ?: return
    val intent = Intent(Intent.ACTION_VIEW, link.uri).addCategory(Intent.CATEGORY_BROWSABLE)
    try {
        val nodes = Wearable.getCapabilityClient(context)
            .getCapability(WatchLayer.WATCH_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
            .await().nodes
        val helper = RemoteActivityHelper(context, Dispatchers.IO.asExecutor())
        nodes.forEach { helper.startRemoteActivity(intent, it.id).await() }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        // Also a phone without Google Play services.
        Log.i("DailyWatchPush", "Not opened on the watch: ${error.message}")
    }
}
