package dev.daily

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.edit
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.PutDataRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import dev.daily.shared.SaveQueue
import dev.daily.shared.StreakSnapshot
import dev.daily.shared.WatchBrief
import dev.daily.shared.WatchLayer
import dev.daily.shared.WatchPost
import dev.daily.shared.WatchSnapshot
import dev.daily.shared.date
import dev.daily.shared.int
import dev.daily.shared.nodes
import dev.daily.shared.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs

// Gives the watch app what only a session can get, and saves the posts it asks
// to save. The session itself stays here: see ReaderApi.
class WatchSync(private val context: Context) {
    data class Member(val id: String, val streak: StreakSnapshot?)

    data class Feed(val posts: List<WatchPost>, val savedIds: Set<String>, val brief: WatchBrief?)

    private val store = context.getSharedPreferences("watch", Context.MODE_PRIVATE)
    private val saves = SaveQueue(store)
    private val turn = Mutex()

    // `request` is what the watch asked for, one of WatchLayer's.
    suspend fun run(request: Byte = WatchLayer.REFRESH) = turn.withLock {
        if (hasWatch()) {
            sync(request)
        } else {
            // Nothing of the member stays here for a watch that is gone, and
            // one that comes later has never been sent anything.
            store.edit { remove(SENT) }
        }
    }

    private suspend fun sync(request: Byte) {
        val client = Wearable.getDataClient(context)
        takeSaves(client)
        if (request == WatchLayer.REFRESH_ALL) {
            // Before the API is asked, which may be out of reach.
            sent()?.let { send(client, it) }
        }
        try {
            // The member may have changed since the last time, so this is asked
            // even when the feed is recent.
            val member = memberFrom(ReaderApi.request(MEMBER_QUERY)) ?: return
            val hasSaved = saves.drain(member.id, ::save)
            val sent = sent()?.takeIf { it.memberId == member.id }
            val isRecent = abs(System.currentTimeMillis() - store.getLong(FEED_AT, 0)) < FEED_LIFETIME_MS
            val snapshot = if (sent != null && isRecent && !hasSaved && request != WatchLayer.REFRESH_NOW) {
                sent
            } else {
                val feed = feedFrom(ReaderApi.request(FEED_QUERY))
                store.edit { putLong(FEED_AT, System.currentTimeMillis()) }
                WatchSnapshot(member.id, feed.posts, feed.savedIds, brief = feed.brief)
            }
            sendIfNew(client, snapshot.copy(streak = member.streak))
        } catch (_: ReaderApi.Failure.SignedOut) {
            // The next member to sign in must not get this one's saves.
            saves.clear()
            sendIfNew(client, WatchSnapshot.signedOut)
        }
    }

    // Also false on a phone without Google Play services, or without its part
    // for watches: both answer with an error.
    private suspend fun hasWatch(): Boolean = withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
        orNull {
            // A watch that is out of reach gets it once it is back.
            Wearable.getCapabilityClient(context)
                .getCapability(WatchLayer.WATCH_CAPABILITY, CapabilityClient.FILTER_ALL)
                .await().nodes.isNotEmpty()
        }
    } ?: false

    // Written down here before the watch is told that they are.
    private suspend fun takeSaves(client: DataClient) = orNull {
        val all = Uri.Builder().scheme(PutDataRequest.WEAR_URI_SCHEME).path(WatchLayer.SAVES_PATH).build()
        val items = client.getDataItems(all, DataClient.FILTER_PREFIX).await()
        val taken = try {
            items.map { item ->
                val data = DataMapItem.fromDataItem(item).dataMap
                val memberId = data.getString(WatchLayer.MEMBER_ID)
                val postId = data.getString(WatchLayer.POST_ID)
                if (memberId != null && postId != null) saves.add(memberId, postId)
                item.uri
            }
        } finally {
            items.release()
        }
        taken.forEach { client.deleteDataItems(it).await() }
    }

    private suspend fun save(postIds: List<String>) {
        try {
            ReaderApi.request(
                SAVE_MUTATION,
                JSONObject().put("data", JSONObject().put("postIds", JSONArray(postIds))),
            )
        } catch (error: ReaderApi.Failure.Rejected) {
            // Asking again would get the same answer, but one post that is
            // gone must not take the others with it.
            Log.i(TAG, "Not saved: ${error.message}")
            if (postIds.size > 1) postIds.forEach { save(listOf(it)) }
        }
    }

    private suspend fun sendIfNew(client: DataClient, snapshot: WatchSnapshot) {
        if (snapshot != sent()) send(client, snapshot)
    }

    private suspend fun send(client: DataClient, snapshot: WatchSnapshot) {
        orNull {
            val request = PutDataMapRequest.create(WatchLayer.SNAPSHOT_PATH).apply {
                dataMap.putByteArray(WatchLayer.SNAPSHOT, snapshot.pack())
                // The system drops an item that is the same as the last one.
                dataMap.putLong(WatchLayer.SENT_AT, System.currentTimeMillis())
            }
            client.putDataItem(request.asPutDataRequest().setUrgent()).await()
            store.edit { putString(SENT, snapshot.toJson().toString()) }
        }
    }

    private fun sent(): WatchSnapshot? = try {
        store.getString(SENT, null)?.let { WatchSnapshot.fromJson(JSONObject(it)) }
    } catch (_: JSONException) {
        null
    }

    // Google Play services answers with errors of many kinds, and none of them
    // is worth the app.
    private suspend fun <T> orNull(work: suspend () -> T): T? = try {
        work()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Log.i(TAG, "No watch: ${error.message}")
        null
    }

    companion object {
        private const val TAG = "DailyWatchSync"
        private const val SENT = "sent"

        // Whether there is a watch with our app, as of the last sync.
        fun hasReached(context: Context): Boolean =
            context.getSharedPreferences("watch", Context.MODE_PRIVATE).contains(SENT)
        private const val FEED_AT = "feed_at"
        private const val CONNECT_TIMEOUT_MS = 5_000L

        // Coming and going from the app must not ask for a new feed every time.
        private const val FEED_LIFETIME_MS = 10 * 60 * 1000L

        private const val MEMBER_QUERY = """
            query WatchMember {
              whoami { id }
              userStreak { current lastViewAt weekStart }
            }
        """

        // 15 is the webapp's own default feed version; the API's is an old one.
        private const val FEED_QUERY = """
            query WatchSync {
              feed(first: 25, ranking: POPULARITY, version: 15, supportedTypes: ["article", "collection", "video:youtube"]) {
                edges { node { ${WatchPost.FIELDS} bookmarked } }
              }
              majorHeadlines(first: 15) { edges { node { post { id bookmarked } } } }
              briefingPosts(first: 1) { edges { node { id title createdAt content } } }
            }
        """
        private const val SAVE_MUTATION = """
            mutation WatchSave(${'$'}data: AddBookmarkInput!) { addBookmarks(data: ${'$'}data) { postId } }
        """

        fun memberFrom(data: JSONObject): Member? {
            return Member(
                id = data.optJSONObject("whoami")?.text("id") ?: return null,
                // None for a member who turned streaks off.
                streak = data.optJSONObject("userStreak")?.let {
                    StreakSnapshot(
                        current = it.int("current") ?: 0,
                        lastReadAt = it.date("lastViewAt"),
                        weekStart = it.int("weekStart") ?: 1,
                    )
                },
            )
        }

        fun feedFrom(data: JSONObject): Feed {
            val nodes = data.nodes("feed")
            val headlines = data.nodes("majorHeadlines").mapNotNull { it.optJSONObject("post") }
            return Feed(
                posts = nodes.mapNotNull { WatchPost.fromNode(it) }.filter { it.summary.isNotEmpty() },
                savedIds = (nodes + headlines).filter { it.optBoolean("bookmarked") }
                    .mapNotNull { it.text("id") }.toSet(),
                brief = data.nodes("briefingPosts").firstOrNull()?.let(WatchBrief::fromNode),
            )
        }
    }
}

// The system starts the app for these when the watch asks, and keeps it until
// they return.
class WatchRequests : WearableListenerService() {
    // Posts to save, which `run` looks for by itself. It deletes them once it
    // has them, and that comes in here too.
    override fun onDataChanged(events: DataEventBuffer) {
        if (events.any { it.type == DataEvent.TYPE_CHANGED }) answer(WatchLayer.REFRESH)
    }

    override fun onMessageReceived(message: MessageEvent) {
        if (message.path == WatchLayer.REFRESH_PATH) {
            answer(message.data.firstOrNull() ?: WatchLayer.REFRESH)
        }
    }

    // Not on the main thread.
    private fun answer(request: Byte) = runBlocking {
        try {
            withTimeoutOrNull(TIMEOUT_MS) { (application as DailyApplication).watchSync.run(request) }
        } catch (error: ReaderApi.Failure) {
            Log.i("DailyWatchSync", "Not synced: ${error.message}")
        }
        Unit
    }

    private companion object {
        const val TIMEOUT_MS = 25_000L
    }
}
