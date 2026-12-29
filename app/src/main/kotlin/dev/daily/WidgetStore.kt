package dev.daily

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import dev.daily.shared.HappeningNow
import dev.daily.shared.Headline
import dev.daily.shared.StreakSnapshot
import dev.daily.shared.date
import dev.daily.shared.text
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

data class Briefing(
    // Post slug or id, what `/posts/` takes.
    val post: String,
    // What it opens with. Its own title is only its date.
    val firstItem: String?,
    val createdAt: Instant?,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("post", post).put("firstItem", firstItem).put("createdAt", createdAt?.toString())

    companion object {
        fun fromJson(json: JSONObject): Briefing? {
            val post = json.text("post") ?: return null
            return Briefing(post, json.text("firstItem"), json.date("createdAt"))
        }
    }
}

// What the widgets show. They draw from here at once, in whatever process the
// system wakes them.
class WidgetStore(context: Context) {
    private val store: SharedPreferences =
        context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    var streak: StreakSnapshot?
        get() = read("streak") { StreakSnapshot.fromJson(JSONObject(it)) }
        set(value) = write("streak", value?.toJson()?.toString())

    var isStreakOff: Boolean
        get() = store.getBoolean("streak_off", false)
        set(value) = store.edit { putBoolean("streak_off", value) }

    var briefing: Briefing?
        get() = read("briefing") { Briefing.fromJson(JSONObject(it)) }
        set(value) = write("briefing", value?.toJson()?.toString())

    var headlines: List<Headline>
        get() = read("headlines", HappeningNow::fromJson).orEmpty()
        set(value) = write("headlines", HappeningNow.toJson(value))

    var headlinesLoadedAt: Instant
        get() = Instant.ofEpochMilli(store.getLong("headlines_loaded_at", 0))
        set(value) = store.edit { putLong("headlines_loaded_at", value.toEpochMilli()) }

    // Also a load that failed.
    var headlinesTriedAt: Instant
        get() = Instant.ofEpochMilli(store.getLong("headlines_tried_at", 0))
        set(value) = store.edit { putLong("headlines_tried_at", value.toEpochMilli()) }

    // What cannot be read is as good as nothing: the next answer replaces it.
    private fun <T> read(key: String, parse: (String) -> T?): T? = try {
        store.getString(key, null)?.let(parse)
    } catch (_: JSONException) {
        null
    }

    private fun write(key: String, value: String?) = store.edit { putString(key, value) }
}
