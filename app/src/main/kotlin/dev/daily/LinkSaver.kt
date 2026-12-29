package dev.daily

import dev.daily.shared.text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Bookmarks a link, if it is on daily.dev.
class LinkSaver(
    private val findPost: suspend (link: String) -> String?,
    private val isBookmarked: suspend (postId: String) -> Boolean,
    private val bookmark: suspend (postId: String) -> Unit,
) {
    enum class Outcome { SAVED, NOT_ON_DAILY, SIGNED_OUT, UNREACHABLE }

    suspend fun save(link: String): Outcome = try {
        val post = findPost(link)
        if (post == null) {
            Outcome.NOT_ON_DAILY
        } else {
            // Bookmarking it again would move it to the last used folder.
            if (!isBookmarked(post)) bookmark(post)
            Outcome.SAVED
        }
    } catch (_: ReaderApi.Failure.SignedOut) {
        Outcome.SIGNED_OUT
    } catch (_: ReaderApi.Failure.Rejected) {
        Outcome.NOT_ON_DAILY
    } catch (_: ReaderApi.Failure.Temporary) {
        Outcome.UNREACHABLE
    }

    companion object {
        // A mutation by name only: it looks the link up and changes nothing.
        private const val FIND = """
            mutation SharedLinkPost(${'$'}url: String!) { checkLinkPreview(url: ${'$'}url) { id } }
        """
        private const val IS_BOOKMARKED = """
            query SharedLinkSaved(${'$'}id: ID!) { post(id: ${'$'}id) { bookmarked } }
        """
        private const val BOOKMARK = """
            mutation SaveSharedLink(${'$'}data: AddBookmarkInput!) {
              addBookmarks(data: ${'$'}data) { createdAt }
            }
        """

        fun asMember() = LinkSaver(
            findPost = { link ->
                ask(FIND, JSONObject().put("url", link)).optJSONObject("checkLinkPreview")?.text("id")
            },
            isBookmarked = { post ->
                ask(IS_BOOKMARKED, JSONObject().put("id", post)).optJSONObject("post")
                    ?.optBoolean("bookmarked") == true
            },
            bookmark = { post ->
                ask(BOOKMARK, JSONObject().put("data", JSONObject().put("postIds", JSONArray().put(post))))
            },
        )

        // The first look at the cookies loads the web view's library, which
        // would hold up the sheet.
        private suspend fun ask(query: String, variables: JSONObject) =
            withContext(Dispatchers.Default) { ReaderApi.request(query, variables) }
    }
}
