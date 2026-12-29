package dev.daily.watch

import android.content.Context
import androidx.core.content.edit
import dev.daily.shared.WatchPublicFeed
import dev.daily.shared.WatchSnapshot
import org.json.JSONException
import org.json.JSONObject

// What the watch keeps, so it opens with something to read when offline.
class WatchStore(context: Context) {
    private val store = context.getSharedPreferences("watch", Context.MODE_PRIVATE)

    val feed: WatchPublicFeed? get() = read(FEED, WatchPublicFeed::fromJson)
    val feedAt: Long get() = store.getLong(FEED_AT, 0)

    fun setFeed(feed: WatchPublicFeed, at: Long) =
        store.edit { putString(FEED, feed.toJson().toString()).putLong(FEED_AT, at) }

    var snapshot: WatchSnapshot?
        get() = read(SNAPSHOT, WatchSnapshot::fromJson)
        // At once: the process may end as soon as the phone has been heard.
        set(value) = store.edit(commit = true) { putString(SNAPSHOT, value?.toJson()?.toString()) }

    // Saved on the watch, whether or not the phone has passed it on yet.
    var savedIds: List<String> by ids("saved")

    var readIds: List<String> by ids("read")

    private fun <T> read(key: String, parse: (JSONObject) -> T): T? = try {
        store.getString(key, null)?.let { parse(JSONObject(it)) }
    } catch (_: JSONException) {
        null
    }

    private fun ids(key: String) = object : kotlin.properties.ReadWriteProperty<Any?, List<String>> {
        override fun getValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>) =
            store.getString(key, null).orEmpty().split(' ').filter(String::isNotEmpty)

        override fun setValue(thisRef: Any?, property: kotlin.reflect.KProperty<*>, value: List<String>) =
            store.edit { putString(key, value.takeLast(IDS).joinToString(" ")) }
    }

    private companion object {
        const val FEED = "feed"
        const val FEED_AT = "feed_at"
        const val SNAPSHOT = "snapshot"
        const val IDS = 200
    }
}
