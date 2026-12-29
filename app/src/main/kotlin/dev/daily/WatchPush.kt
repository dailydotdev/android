package dev.daily

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.concurrent.futures.await
import androidx.core.app.NotificationCompat
import androidx.core.app.PendingIntentCompat
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import dev.daily.shared.PushAction
import dev.daily.shared.PushDetails
import dev.daily.shared.WatchLayer
import dev.daily.shared.WatchLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

// The system shows the phone's pushes on the watch, with their buttons. Those
// run here, so to open one there the phone sends the watch a link.
object WatchPush {
    // The watch's own buttons for a push: the phone's, but it listens there,
    // and one that opens the watch app. Null when there is no watch app, or it
    // has no screen for this push.
    fun extender(
        context: Context,
        details: PushDetails,
        buttons: Map<PushAction, NotificationCompat.Action>,
    ): NotificationCompat.WearableExtender? {
        if (!WatchSync.hasReached(context)) {
            return null
        }
        val page = WatchLink.of(details, null) ?: return null
        val extender = NotificationCompat.WearableExtender()
        buttons.forEach { (action, button) ->
            val link = if (action.opensApp) WatchLink.of(details, action) else null
            extender.addAction(if (link == null) button else button(context, button.icon, button.title, link))
        }
        return extender.addAction(
            button(context, R.drawable.ic_stat_onesignal_default, context.getString(R.string.push_open_on_watch), page),
        )
    }

    private fun button(context: Context, icon: Int, title: CharSequence?, link: WatchLink) =
        NotificationCompat.Action.Builder(
            icon,
            title,
            // The link keeps the intents of two buttons apart.
            PendingIntentCompat.getBroadcast(
                context,
                0,
                Intent(context, WatchOpenReceiver::class.java).setData(link.uri),
                PendingIntent.FLAG_UPDATE_CURRENT,
                false,
            ),
        ).build()

    // A watch out of reach is left alone.
    suspend fun open(context: Context, link: WatchLink) {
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
}

class WatchOpenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val link = WatchLink.of(intent.data) ?: return
        // Null when the system did not send this itself, as in a test.
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            withTimeoutOrNull(TIMEOUT_MS) { WatchPush.open(context.applicationContext, link) }
            pending?.finish()
        }
    }

    private companion object {
        // The system gives a receiver ten seconds.
        const val TIMEOUT_MS = 8_000L
    }
}
