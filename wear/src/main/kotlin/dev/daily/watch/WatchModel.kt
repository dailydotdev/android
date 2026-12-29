package dev.daily.watch

import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import dev.daily.shared.WatchBrief
import dev.daily.shared.WatchLayer
import dev.daily.shared.WatchPost
import dev.daily.shared.WatchPublicFeed
import dev.daily.shared.WatchSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.math.abs

// What the app shows and does. On the main thread only.
class WatchModel(
    private val context: Context,
    private val store: WatchStore,
    private val phone: PhoneLink,
    private val speaker: Speaker,
) {
    var feed by mutableStateOf(store.feed)
        private set
    var feedAt by mutableStateOf(store.feedAt)
        private set
    var snapshot by mutableStateOf(store.snapshot)
        private set
    var isLoading by mutableStateOf(false)
        private set

    // The last refresh failed, so what is on screen may be old.
    var isOffline by mutableStateOf(false)
        private set
    private var savedIds by mutableStateOf(store.savedIds)
    private var readIds by mutableStateOf(store.readIds.toSet())

    // Outlives a screen: what the member asked for must reach the phone.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val turn = Mutex()
    private var refreshedAt = 0L
    private var askedAt = 0L

    val headlines get() = feed?.headlines.orEmpty()
    val isSignedIn get() = snapshot?.isSignedIn == true

    // The member's own feed once the phone has sent it, the week's most
    // upvoted posts until then.
    val isPersonal get() = isSignedIn && snapshot?.posts?.isNotEmpty() == true
    val posts: List<WatchPost> get() = if (isPersonal) snapshot!!.posts else feed?.popular.orEmpty()

    // The app was opened.
    fun open() {
        scope.launch { askPhone() }
        scope.launch { refresh(FEED_LIFETIME_MS) }
    }

    fun refresh() {
        scope.launch { askPhone(isWaiting = true) }
        scope.launch { refresh(0) }
    }

    // For the tile and the complication, which have to answer in time. The
    // refresh goes on after that: a blocked socket does not notice that it was
    // cancelled, and would hold up the answer.
    suspend fun refreshForGlance() {
        withTimeoutOrNull(GLANCE_TIMEOUT_MS) { scope.launch { refresh(GLANCE_LIFETIME_MS) }.join() }
    }

    // Whoever asks during a refresh waits for that one, and has its result.
    suspend fun refresh(maxAgeMs: Long) {
        val wantedAt = now()
        turn.withLock {
            val age = abs(now() - feedAt)
            if (refreshedAt >= wantedAt || (feed != null && age < maxAgeMs && !isOffline)) {
                return
            }
            isLoading = true
            try {
                receive(WatchPublicFeed.load())
                isOffline = false
            } catch (error: IOException) {
                Log.i(TAG, "Not refreshed: ${error.message}")
                isOffline = true
            } finally {
                isLoading = false
            }
            refreshedAt = now()
        }
    }

    private fun receive(feed: WatchPublicFeed) {
        val isNew = feed.headlines != this.feed?.headlines
        this.feed = feed
        feedAt = now()
        store.setFeed(feed, feedAt)
        if (isNew) {
            // Each asks again within the feed's life and gets this one.
            update(HeadlineComplication::class.java)
            TileService.getUpdater(context).requestUpdate(HeadlinesTile::class.java)
        }
    }

    // `isWaiting` is a member who asked for something new.
    private suspend fun askPhone(isWaiting: Boolean = false) {
        if (snapshot == null) {
            phone.snapshot()?.let(::receive)
        }
        // Raising the wrist opens the app again, over and over.
        if (!isWaiting && abs(now() - askedAt) < ASK_LIFETIME_MS && snapshot != null) {
            return
        }
        val request = when {
            snapshot == null -> WatchLayer.REFRESH_ALL
            isWaiting -> WatchLayer.REFRESH_NOW
            else -> WatchLayer.REFRESH
        }
        if (phone.ask(request)) askedAt = now()
    }

    fun receive(new: WatchSnapshot) {
        val old = snapshot
        if (new == old) {
            return
        }
        snapshot = new
        store.snapshot = new
        // Once the phone knows of a save, its answer counts: the bookmark may
        // be removed there.
        savedIds = savedIds - new.savedIds
        if (old?.isSignedIn == true && new.memberId != old.memberId) {
            savedIds = emptyList()
            speaker.stopPersonal()
        }
        store.savedIds = savedIds
        if (new.streak != old?.streak || new.isSignedIn != old?.isSignedIn) {
            update(StreakComplication::class.java)
        }
    }

    // The phone app is gone, and what it sent with it. The next time the watch
    // app opens it asks for everything, in case there is one again.
    fun forgetMember() {
        snapshot = null
        store.snapshot = null
        keepSaved(emptyList())
        speaker.stopPersonal()
        update(StreakComplication::class.java)
    }

    private fun update(complication: Class<*>) = ComplicationDataSourceUpdateRequester
        .create(context, ComponentName(context, complication)).requestUpdateAll()

    fun isSaved(post: WatchPost) = post.id in savedIds || snapshot?.savedIds?.contains(post.id) == true

    fun save(post: WatchPost) {
        val memberId = snapshot?.memberId ?: return
        if (isSaved(post)) {
            return
        }
        keepSaved(savedIds + post.id)
        scope.launch {
            if (!phone.save(memberId, post.id)) keepSaved(savedIds - post.id)
        }
    }

    private fun keepSaved(ids: List<String>) {
        savedIds = ids
        store.savedIds = ids
    }

    fun isRead(post: WatchPost) = post.id in readIds

    fun markRead(post: WatchPost) {
        if (post.id in readIds) {
            return
        }
        readIds = readIds + post.id
        store.readIds = store.readIds + post.id
    }

    // `key` is a slug or an id.
    suspend fun openOnPhone(key: String): Boolean = phone.open(WatchPost.url(key))

    // `key` is a slug or an id. A headline knows its post by a better title.
    fun knownPost(key: String): WatchPost? =
        (headlines.map { it.post } + posts).firstOrNull { it.post == key || it.id == key }

    suspend fun loadPost(key: String): WatchPost? = try {
        WatchPost.load(key)
    } catch (error: IOException) {
        Log.i(TAG, "No post: ${error.message}")
        null
    }

    fun knownBrief(id: String): WatchBrief? = snapshot?.brief?.takeIf { it.id == id }

    // The push can be here before the briefing: the phone then has to get it.
    suspend fun awaitBrief(id: String): WatchBrief? = withTimeoutOrNull(BRIEF_TIMEOUT_MS) {
        val asking = launch {
            // Not until the phone is in reach, which takes a moment.
            while (knownBrief(id) == null && !phone.ask(WatchLayer.REFRESH_NOW)) delay(ASK_PAUSE_MS)
        }
        snapshotFlow { knownBrief(id) }.filterNotNull().first().also { asking.cancel() }
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        private const val TAG = "DailyWatch"
        private const val FEED_LIFETIME_MS = 5 * 60 * 1000L
        private const val ASK_LIFETIME_MS = 60 * 1000L

        private const val BRIEF_TIMEOUT_MS = 20_000L
        private const val ASK_PAUSE_MS = 500L

        // The tile and the complication ask every half hour, on their own.
        private const val GLANCE_LIFETIME_MS = 20 * 60 * 1000L
        private const val GLANCE_TIMEOUT_MS = 8_000L
    }
}
