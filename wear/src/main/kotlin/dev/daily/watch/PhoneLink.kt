package dev.daily.watch

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.concurrent.futures.await
import androidx.wear.remote.interactions.RemoteActivityHelper
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import dev.daily.shared.WatchLayer
import dev.daily.shared.WatchSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.json.JSONException
import java.io.IOException

// The watch's end of WatchSync in the phone app.
class PhoneLink(private val context: Context) {
    // Kept by the system until the phone is around to take it.
    suspend fun save(memberId: String, postId: String): Boolean = orNull {
        val request = PutDataMapRequest.create("${WatchLayer.SAVES_PATH}/$postId").apply {
            dataMap.putString(WatchLayer.POST_ID, postId)
            dataMap.putString(WatchLayer.MEMBER_ID, memberId)
        }
        Wearable.getDataClient(context).putDataItem(request.asPutDataRequest().setUrgent()).await()
    } != null

    // What the phone sent last, for a watch that missed it.
    suspend fun snapshot(): WatchSnapshot? = orNull {
        val uri = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(WatchLayer.SNAPSHOT_PATH).build()
        val items = Wearable.getDataClient(context).getDataItems(uri).await()
        try {
            items.maxByOrNull { DataMapItem.fromDataItem(it).dataMap.getLong(WatchLayer.SENT_AT) }
                ?.let(::snapshotOf)
        } finally {
            items.release()
        }
    }

    // The answer comes by itself, through PhoneUpdates. False when the phone
    // is out of reach.
    suspend fun ask(request: Byte): Boolean = orNull {
        val nodes = Wearable.getCapabilityClient(context)
            .getCapability(WatchLayer.PHONE_CAPABILITY, CapabilityClient.FILTER_REACHABLE)
            .await().nodes
        nodes.forEach {
            Wearable.getMessageClient(context)
                .sendMessage(it.id, WatchLayer.REFRESH_PATH, byteArrayOf(request))
                .await()
        }
        nodes.isNotEmpty()
    } ?: false

    suspend fun open(uri: Uri): Boolean = try {
        val intent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
        RemoteActivityHelper(context, Dispatchers.IO.asExecutor()).startRemoteActivity(intent).await()
        true
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        // Not an Exception: Wear OS 6 has a bare Throwable for "no phone".
        Log.i(TAG, "Not opened on the phone: $error")
        false
    }

    private suspend fun <T> orNull(work: suspend () -> T): T? = try {
        work()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.i(TAG, "No phone: ${error.message}")
        null
    }

    companion object {
        private const val TAG = "DailyPhoneLink"

        fun snapshotOf(item: DataItem): WatchSnapshot? = try {
            DataMapItem.fromDataItem(item).dataMap.getByteArray(WatchLayer.SNAPSHOT)?.let(WatchSnapshot::unpack)
        } catch (error: IOException) {
            unreadable(error)
        } catch (error: JSONException) {
            unreadable(error)
        }

        private fun unreadable(error: Exception): WatchSnapshot? {
            Log.w(TAG, "Unreadable snapshot", error)
            return null
        }
    }
}

// The system starts the app for this when the phone sends something, so the
// streak complication does not wait for the app to be opened.
class PhoneUpdates : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        val last = events.lastOrNull { it.dataItem.uri.path == WatchLayer.SNAPSHOT_PATH } ?: return
        // The phone never deletes it. The system does, with the phone app.
        val isGone = last.type == DataEvent.TYPE_DELETED
        val snapshot = if (isGone) null else PhoneLink.snapshotOf(last.dataItem) ?: return
        // Not on the main thread, and the process may end once this returns.
        runBlocking(Dispatchers.Main) {
            if (snapshot == null) daily.model.forgetMember() else daily.model.receive(snapshot)
        }
    }
}
