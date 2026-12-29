package dev.daily

import dev.daily.shared.PushAction
import dev.daily.shared.PushCategory
import dev.daily.shared.text
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// Does what a button on a push says, as the member.
class PushActionRunner(
    // Who is signed in, as the page last said.
    private val memberId: String?,
    private val request: suspend (String, JSONObject) -> JSONObject = ReaderApi::request,
    private val chat: suspend (String, String, ChatMessage.Login) -> Unit = { body, to, login ->
        ChatMessage.send(body, to, login, BuildConfig.CHAT_URL)
    },
) {
    // The text may have arrived all the same: whoever sends it again might say
    // it twice.
    class Unanswered(cause: Exception) : Exception(cause)

    // Returns what is left once the action itself is through, and can fail
    // quietly. It wants to know whether the push was the last word: a newer
    // message is still to be read.
    suspend fun run(tap: PushTap): (suspend (isLast: Boolean) -> Unit)? {
        val details = tap.details
        // A push can outlive the login it was for.
        if (details.recipientId != null && memberId != null && details.recipientId != memberId) {
            throw ReaderApi.Failure.SignedOut()
        }
        val id = details.targetId ?: throw ReaderApi.Failure.Rejected(listOf("NO_TARGET"))
        val text = tap.text?.trim().orEmpty()
        if (tap.action.takesText && text.isEmpty()) {
            throw ReaderApi.Failure.Rejected(listOf("NO_TEXT"))
        }

        when (tap.action) {
            PushAction.REPLY ->
                if (details.category == PushCategory.MESSAGE) return sendMessage(id, text) else replyToComment(id, text)
            PushAction.COMMENT -> say(
                "mutation Comment(\$id: ID!, \$content: String!) { commentOnPost(postId: \$id, content: \$content) { id } }",
                "id" to id,
                "content" to text,
            )
            PushAction.ACCEPT -> perform(
                "mutation Accept(\$id: ID!) { acceptDirectMessageRequest(userId: \$id) { id } }",
                "id" to id,
            )
            PushAction.DECLINE -> perform(
                "mutation Decline(\$id: ID!) { declineDirectMessageRequest(userId: \$id) { _ } }",
                "id" to id,
            )
            PushAction.UPVOTE -> perform(
                "mutation Upvote(\$id: ID!, \$entity: UserVoteEntity!) { vote(id: \$id, entity: \$entity, vote: 1) { _ } }",
                "id" to id,
                "entity" to if (details.category == PushCategory.COMMENT) "comment" else "post",
            )
            PushAction.BOOKMARK -> bookmark(id)
            PushAction.REMIND_IN_AN_HOUR, PushAction.REMIND_TOMORROW -> remind(id, tap)
            PushAction.FOLLOW_BACK -> perform(
                "mutation Follow(\$id: ID!) { follow(id: \$id, entity: user, status: follow) { _ } }",
                "id" to id,
            )
            PushAction.LISTEN -> Unit
        }
        return null
    }

    private suspend fun sendMessage(userId: String, text: String): suspend (Boolean) -> Unit {
        // Refused when either side blocked the other or turned messages off.
        val answer = perform(
            """
            mutation Chat(${'$'}id: ID!) {
              startDirectMessage(userId: ${'$'}id) { peerJid }
              directMessageToken { token jid }
            }
            """,
            "id" to userId,
        )
        val jid = answer.optJSONObject("startDirectMessage")?.text("peerJid")
            ?: throw ReaderApi.Failure.Rejected(listOf("NO_CONVERSATION"))
        val login = answer.getJSONObject("directMessageToken")
        try {
            chat(text, jid, ChatMessage.Login(login.getString("jid"), login.getString("token")))
        } catch (failure: ChatMessage.Failure.Unanswered) {
            throw Unanswered(failure)
        }

        return report(userId, text)
    }

    // What `run` returns, for a run that was cut off after the text went out.
    fun afterwards(tap: PushTap): (suspend (isLast: Boolean) -> Unit)? {
        val id = tap.details.targetId ?: return null
        return if (tap.details.category == PushCategory.MESSAGE) report(id, tap.text?.trim().orEmpty()) else null
    }

    // Counts and the other side's push, which the web app reports as well.
    private fun report(userId: String, text: String): suspend (Boolean) -> Unit =
        { isLast ->
            perform(
                """
                mutation Sent(${'$'}id: ID!, ${'$'}preview: String) {
                  markDirectMessageSent(userId: ${'$'}id, preview: ${'$'}preview) { _ }
                }
                """,
                "id" to userId,
                "preview" to text,
            )
            if (isLast) {
                perform(
                    "mutation Read(\$id: ID!) { markDirectMessagesRead(userId: \$id) { _ } }",
                    "id" to userId,
                )
            }
        }

    // Threads are one level deep: an answer to an answer goes under the first
    // comment and names who it is for, as on the web.
    private suspend fun replyToComment(id: String, text: String) {
        val comment = perform(
            "query Thread(\$id: ID!) { comment(id: \$id) { parent { id } author { username } } }",
            "id" to id,
        ).getJSONObject("comment")
        val mention = comment.optJSONObject("author")?.text("username")?.let { "@$it\u00A0" }.orEmpty()
        say(
            "mutation Reply(\$id: ID!, \$content: String!) { commentOnComment(commentId: \$id, content: \$content) { id } }",
            "id" to (comment.optJSONObject("parent")?.text("id") ?: id),
            "content" to mention + text,
        )
    }

    // Saving a saved post again would move it to the folder used last.
    private suspend fun bookmark(id: String) {
        val saved = perform("query Saved(\$id: ID!) { post(id: \$id) { bookmarked } }", "id" to id)
        if (saved.optJSONObject("post")?.optBoolean("bookmarked") == true) {
            return
        }
        perform(
            "mutation Bookmark(\$ids: [ID]!) { addBookmarks(data: { postIds: \$ids }) { createdAt } }",
            "ids" to JSONArray().put(id),
        )
    }

    private suspend fun remind(id: String, tap: PushTap) {
        // From when the button was tapped, not when this got to run.
        val tappedAt = Instant.ofEpochMilli(tap.tappedAt).atZone(ZoneId.systemDefault())
        val at = tap.action.remindAt(tappedAt) ?: return
        perform(
            "mutation Remind(\$id: ID!, \$at: DateTime) { setBookmarkReminder(postId: \$id, remindAt: \$at) { _ } }",
            "id" to id,
            "at" to at.toInstant().truncatedTo(ChronoUnit.SECONDS).toString(),
        )
    }

    private suspend fun say(query: String, vararg variables: Pair<String, Any>) {
        try {
            perform(query, *variables)
        } catch (failure: ReaderApi.Failure.Temporary) {
            throw if (failure.mayBeDone) Unanswered(failure) else failure
        }
    }

    private suspend fun perform(query: String, vararg variables: Pair<String, Any>): JSONObject =
        request(query, JSONObject(mapOf(*variables)))
}
