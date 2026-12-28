package dev.daily.shared

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

data class Headline(
    val id: String,
    val title: String,
    val publishedAt: Instant,
    // Post slug or id, what `/posts/` takes.
    val post: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("publishedAt", publishedAt.toString()).put("post", post)

    companion object {
        fun fromJson(json: JSONObject): Headline? {
            return Headline(
                id = json.text("id") ?: return null,
                title = json.text("title") ?: return null,
                publishedAt = json.date("publishedAt") ?: return null,
                post = json.text("post") ?: return null,
            )
        }
    }
}

// Happening Now needs no session, so widgets ask the API by themselves.
object HappeningNow {
    private const val QUERY = """
        query WidgetHappeningNow(${'$'}first: Int) {
          majorHeadlines(first: ${'$'}first) {
            edges { node { id headline highlightedAt post { id slug } } }
          }
        }
    """

    suspend fun load(first: Int, url: String = PublicApi.URL): List<Headline> =
        fromData(PublicApi.request(QUERY, JSONObject().put("first", first), url))

    fun fromData(data: JSONObject): List<Headline> = data.nodes("majorHeadlines").mapNotNull { node ->
        val post = node.optJSONObject("post") ?: return@mapNotNull null
        Headline(
            id = node.text("id") ?: return@mapNotNull null,
            title = node.text("headline") ?: return@mapNotNull null,
            publishedAt = node.date("highlightedAt") ?: return@mapNotNull null,
            post = post.text("slug") ?: post.text("id") ?: return@mapNotNull null,
        )
    }

    fun toJson(headlines: List<Headline>): String =
        JSONArray(headlines.map(Headline::toJson)).toString()

    fun fromJson(json: String): List<Headline> = JSONArray(json).objects().mapNotNull(Headline::fromJson)
}
