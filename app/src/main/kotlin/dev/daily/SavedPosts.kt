package dev.daily

import android.content.Context
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.daily.shared.nodes
import dev.daily.shared.text
import org.json.JSONArray
import org.json.JSONObject

// The latest bookmarks as shortcuts of the app, which launchers find by name
// when the member searches the phone. They stay on the device and go when the
// member signs out.
object SavedPosts {
    data class Post(val id: String, val title: String)

    private const val PREFIX = "bookmark:"
    private const val CAMPAIGN = "saved_search"
    private const val LIMIT = 8

    // Launchers cut a longer one, and the system keeps all of it in memory.
    private const val TITLE_LENGTH = 100

    private const val QUERY = """
        query SavedPosts(${'$'}first: Int, ${'$'}supportedTypes: [String!]) {
          bookmarksFeed(first: ${'$'}first, supportedTypes: ${'$'}supportedTypes) {
            edges { node { id title sharedPost { title } } }
          }
        }
    """
    private val types = listOf(
        "article", "share", "freeform", "video:youtube", "collection", "poll", "social:twitter",
    )

    suspend fun load(): List<Post> = fromData(
        ReaderApi.request(
            QUERY,
            JSONObject().put("first", LIMIT).put("supportedTypes", JSONArray(types)),
        ),
    )

    fun fromData(data: JSONObject): List<Post> = data.nodes("bookmarksFeed").mapNotNull { node ->
        // A share without a comment is known by the post it shares.
        val title = node.text("title") ?: node.optJSONObject("sharedPost")?.text("title")
        Post(node.text("id") ?: return@mapNotNull null, title ?: return@mapNotNull null)
    }

    fun publish(context: Context, posts: List<Post>) {
        val published = ShortcutManagerCompat.getDynamicShortcuts(context)
            .filter { it.id.startsWith(PREFIX) }
        val room = ShortcutManagerCompat.getMaxShortcutCountPerActivity(context) - RESERVED
        val wanted = posts.take(room.coerceAtLeast(0))
        // The system limits how often an app may change them.
        if (published.sortedBy { it.rank }.map { it.id to it.shortLabel.toString() } ==
            wanted.map { PREFIX + it.id to it.title.take(TITLE_LENGTH) }
        ) {
            return
        }
        val gone = published.map { it.id } - wanted.map { PREFIX + it.id }.toSet()
        ShortcutManagerCompat.removeDynamicShortcuts(context, gone)
        ShortcutManagerCompat.addDynamicShortcuts(
            context,
            wanted.mapIndexed { rank, post ->
                ShortcutInfoCompat.Builder(context, PREFIX + post.id)
                    .setShortLabel(post.title.take(TITLE_LENGTH))
                    .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_bookmarks))
                    .setIntent(Links.intent(context, Links.post(post.id), CAMPAIGN))
                    .setRank(rank)
                    .build()
            },
        )
    }

    // Room for the app's own four and the latest conversations.
    private const val RESERVED = 7
}
