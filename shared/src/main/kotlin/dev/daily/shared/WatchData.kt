package dev.daily.shared

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

// A post as the watch shows it: a title and its TLDR.
data class WatchPost(
    val id: String,
    // Post slug or id, what `/posts/` takes.
    val post: String,
    val title: String,
    val summary: String,
    val source: String,
    val readTime: Int?,
    val publishedAt: Instant?,
) {
    // What "Read on phone" opens there: the phone app takes daily.dev links.
    val url: Uri
        get() = url(post)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("post", post).put("title", title).put("summary", summary)
        .put("source", source).put("readTime", readTime).put("publishedAt", publishedAt?.toString())

    companion object {
        // The post fields both sides ask for.
        const val FIELDS =
            "id slug title summary readTime createdAt source { name } sharedPost { title summary readTime }"

        // A headline names its post better than the post does: for one that
        // came from social media, the title is the whole text.
        fun fromNode(node: JSONObject, headline: String? = null): WatchPost? {
            val id = node.text("id") ?: return null
            val shared = node.optJSONObject("sharedPost")
            return WatchPost(
                id = id,
                post = node.text("slug") ?: id,
                title = headline ?: node.text("title") ?: shared?.text("title") ?: return null,
                summary = node.text("summary") ?: shared?.text("summary") ?: "",
                source = node.optJSONObject("source")?.text("name") ?: "daily.dev",
                readTime = node.int("readTime") ?: shared?.int("readTime"),
                publishedAt = node.date("createdAt"),
            )
        }

        fun fromJson(json: JSONObject): WatchPost? {
            return WatchPost(
                id = json.text("id") ?: return null,
                post = json.text("post") ?: return null,
                title = json.text("title") ?: return null,
                summary = json.text("summary") ?: "",
                source = json.text("source") ?: "daily.dev",
                readTime = json.int("readTime"),
                publishedAt = json.date("publishedAt"),
            )
        }

        // `post` is a slug or an id.
        fun url(post: String): Uri =
            Uri.Builder().scheme("https").authority("daily.dev").path("posts").appendPath(post)
                .appendQueryParameter("utm_source", "android")
                .appendQueryParameter("utm_campaign", "watch")
                .build()

        // One post by slug or id. A private one is not found.
        suspend fun load(post: String, url: String = PublicApi.URL): WatchPost? = fromData(
            PublicApi.request(
                "query WatchPost(${'$'}id: ID!) { post(id: ${'$'}id) { $FIELDS } }",
                JSONObject().put("id", post),
                url,
            ),
        )

        fun fromData(data: JSONObject): WatchPost? = data.optJSONObject("post")?.let { fromNode(it) }
    }
}

data class WatchHeadline(val id: String, val publishedAt: Instant, val post: WatchPost) {
    val title: String get() = post.title

    fun toJson(): JSONObject =
        JSONObject().put("id", id).put("publishedAt", publishedAt.toString()).put("post", post.toJson())

    companion object {
        fun fromJson(json: JSONObject): WatchHeadline? {
            return WatchHeadline(
                id = json.text("id") ?: return null,
                publishedAt = json.date("publishedAt") ?: return null,
                post = json.optJSONObject("post")?.let(WatchPost::fromJson) ?: return null,
            )
        }
    }
}

// What needs no session, so the watch asks for it by itself.
data class WatchPublicFeed(val headlines: List<WatchHeadline>, val popular: List<WatchPost>) {
    fun toJson(): JSONObject = JSONObject()
        .put("headlines", JSONArray(headlines.map(WatchHeadline::toJson)))
        .put("popular", JSONArray(popular.map(WatchPost::toJson)))

    companion object {
        // The week's most upvoted: anonymousFeed answers with old posts unless
        // it is given the feed version the webapp happens to run.
        private const val QUERY = """
            query WatchPublicFeed {
              majorHeadlines(first: 15) {
                edges { node { id headline highlightedAt post { ${WatchPost.FIELDS} } } }
              }
              popular: mostUpvotedFeed(first: 20, period: 7, supportedTypes: ["article", "collection", "video:youtube"]) {
                edges { node { ${WatchPost.FIELDS} } }
              }
            }
        """

        suspend fun load(url: String = PublicApi.URL): WatchPublicFeed =
            fromData(PublicApi.request(QUERY, url = url))

        fun fromData(data: JSONObject) = WatchPublicFeed(
            headlines = data.nodes("majorHeadlines").mapNotNull { node ->
                WatchHeadline(
                    id = node.text("id") ?: return@mapNotNull null,
                    publishedAt = node.date("highlightedAt") ?: return@mapNotNull null,
                    post = node.optJSONObject("post")
                        ?.let { WatchPost.fromNode(it, node.text("headline")) }
                        ?: return@mapNotNull null,
                )
            }.distinctBy(WatchHeadline::id),
            // A row without a TLDR has nothing to open on a watch.
            popular = data.nodes("popular").mapNotNull { WatchPost.fromNode(it) }
                .filter { it.summary.isNotEmpty() }.distinctBy(WatchPost::id),
        )

        fun fromJson(json: JSONObject) = WatchPublicFeed(
            headlines = json.optJSONArray("headlines").objects().mapNotNull(WatchHeadline::fromJson),
            popular = json.optJSONArray("popular").objects().mapNotNull(WatchPost::fromJson),
        )
    }
}

data class WatchBrief(
    val id: String,
    val title: String,
    val passages: List<String>,
    val createdAt: Instant?,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title)
        .put("passages", JSONArray(passages)).put("createdAt", createdAt?.toString())

    companion object {
        fun fromNode(node: JSONObject): WatchBrief? {
            val passages = SpokenText.passages(node.text("content").orEmpty())
            return WatchBrief(
                id = node.text("id") ?: return null,
                title = node.text("title") ?: "Your briefing",
                passages = passages.ifEmpty { return null },
                createdAt = node.date("createdAt"),
            )
        }

        fun fromJson(json: JSONObject): WatchBrief? {
            return WatchBrief(
                id = json.text("id") ?: return null,
                title = json.text("title") ?: return null,
                passages = json.optJSONArray("passages").strings(),
                createdAt = json.date("createdAt"),
            )
        }
    }
}

// What only the phone can know, as the session stays there.
data class WatchSnapshot(
    // Whose it is, or null when no one is signed in. A save goes back with it,
    // so one made for this member is never done for the next.
    val memberId: String?,
    val posts: List<WatchPost> = emptyList(),
    val savedIds: Set<String> = emptySet(),
    val streak: StreakSnapshot? = null,
    val brief: WatchBrief? = null,
) {
    val isSignedIn: Boolean get() = memberId != null

    fun toJson(): JSONObject = JSONObject()
        .put("memberId", memberId)
        .put("posts", JSONArray(posts.map(WatchPost::toJson)))
        // In one order, or the same snapshot could be written in two ways.
        .put("savedIds", JSONArray(savedIds.sorted()))
        .put("streak", streak?.toJson())
        .put("brief", brief?.toJson())

    // Compressed to about a third, with the last posts left out if that is
    // still more than may be sent.
    fun pack(limit: Int = WatchLayer.MAX_BYTES): ByteArray {
        val bytes = ByteArrayOutputStream()
            .also { out -> GZIPOutputStream(out).use { it.write(toJson().toString().toByteArray()) } }
            .toByteArray()
        return when {
            bytes.size <= limit -> bytes
            posts.isNotEmpty() -> copy(posts = posts.dropLast(POSTS_PER_CUT)).pack(limit)
            brief != null -> copy(brief = null).pack(limit)
            else -> bytes
        }
    }

    companion object {
        private const val POSTS_PER_CUT = 5

        val signedOut = WatchSnapshot(memberId = null)

        fun unpack(bytes: ByteArray): WatchSnapshot = fromJson(
            JSONObject(GZIPInputStream(ByteArrayInputStream(bytes)).bufferedReader().use { it.readText() }),
        )

        fun fromJson(json: JSONObject) = WatchSnapshot(
            memberId = json.text("memberId"),
            posts = json.optJSONArray("posts").objects().mapNotNull(WatchPost::fromJson),
            savedIds = json.optJSONArray("savedIds").strings().toSet(),
            streak = json.optJSONObject("streak")?.let(StreakSnapshot::fromJson),
            brief = json.optJSONObject("brief")?.let(WatchBrief::fromJson),
        )
    }
}

// The names both ends of the Wearable Data Layer use. Changing one breaks the
// watch app of a member who has updated only one of the two.
object WatchLayer {
    // The capabilities each app declares in res/values/wear.xml.
    const val WATCH_CAPABILITY = "daily_watch"
    const val PHONE_CAPABILITY = "daily_phone"

    // A data item from the phone. The system keeps it for a watch that is away.
    const val SNAPSHOT_PATH = "/snapshot"
    const val SNAPSHOT = "snapshot"
    const val SENT_AT = "sentAt"

    // A data item from the watch for each post to save, `/saves/<post id>`,
    // which waits for a phone that is away and is deleted by it once taken.
    const val SAVES_PATH = "/saves"
    const val POST_ID = "postId"
    const val MEMBER_ID = "memberId"

    // A message from the watch, which asks for a snapshot. Its data is one of
    // these.
    const val REFRESH_PATH = "/refresh"

    // What the phone sent last is fine, unless it is old.
    const val REFRESH: Byte = 0

    // The member waits for something new, so what the phone sent a moment ago
    // will not do.
    const val REFRESH_NOW: Byte = 1

    // The watch has nothing: send it again even if nothing changed.
    const val REFRESH_ALL: Byte = 2

    // A data item may hold 100 KB, with its keys.
    const val MAX_BYTES = 90 * 1024
}
