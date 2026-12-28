package dev.daily

import android.app.Application
import dev.daily.shared.PushAction
import dev.daily.shared.PushCategory
import dev.daily.shared.PushDetails
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class PushActionRunnerTest {
    private val asked = mutableListOf<Pair<String, JSONObject>>()
    private val sent = mutableListOf<Triple<String, String, ChatMessage.Login>>()

    // Answers by the name of the operation.
    private fun runner(memberId: String? = "me", vararg answers: Pair<String, String>) = PushActionRunner(
        memberId,
        request = { query, variables ->
            asked += query to variables
            val name = Regex("(?:mutation|query) (\\w+)").find(query)!!.groupValues[1]
            JSONObject(answers.toMap()[name] ?: "{}")
        },
        chat = { body, to, login -> sent += Triple(body, to, login) },
    )

    private fun tap(action: PushAction, category: PushCategory, text: String? = null, recipientId: String? = null) =
        PushTap(action, PushDetails(category, "type", "t1", recipientId, null), 1, text, TAPPED_AT)

    private fun last(name: String) = asked.last().also { assertTrue(it.first, name in it.first) }.second

    @Test
    fun `an answer to an answer goes under the first comment and names who it is for`() = runBlocking {
        val thread = """{"comment":{"parent":{"id":"top"},"author":{"username":"ido"}}}"""
        assertNull(runner(answers = arrayOf("Thread" to thread)).run(tap(PushAction.REPLY, PushCategory.COMMENT, " Yes ")))
        val variables = last("commentOnComment(commentId: \$id, content: \$content)")
        assertEquals("top", variables.getString("id"))
        assertEquals("@ido\u00A0Yes", variables.getString("content"))

        val first = """{"comment":{"parent":null,"author":{"username":null}}}"""
        runner(answers = arrayOf("Thread" to first)).run(tap(PushAction.REPLY, PushCategory.COMMENT, "Yes"))
        assertEquals("t1", last("commentOnComment").getString("id"))
        assertEquals("Yes", last("commentOnComment").getString("content"))
    }

    @Test
    fun `an upvote is for the comment or the post the push is about`() = runBlocking<Unit> {
        runner().run(tap(PushAction.UPVOTE, PushCategory.COMMENT))
        assertEquals("comment", last("vote(").getString("entity"))
        runner().run(tap(PushAction.UPVOTE, PushCategory.POST_MENTION))
        assertEquals("post", last("vote(").getString("entity"))
    }

    @Test
    fun `a saved post is not saved again`() = runBlocking {
        runner(answers = arrayOf("Saved" to """{"post":{"bookmarked":true}}""")).run(tap(PushAction.BOOKMARK, PushCategory.POST))
        assertEquals(1, asked.size)
        runner(answers = arrayOf("Saved" to """{"post":{"bookmarked":false}}""")).run(tap(PushAction.BOOKMARK, PushCategory.POST))
        assertEquals("""["t1"]""", last("addBookmarks").getJSONArray("ids").toString())
    }

    @Test
    fun `a reminder counts from the tap`() = runBlocking {
        runner().run(tap(PushAction.REMIND_IN_AN_HOUR, PushCategory.BOOKMARK_REMINDER))
        assertEquals("2026-12-28T13:00:00Z", last("setBookmarkReminder").getString("at"))
        runner().run(tap(PushAction.REMIND_TOMORROW, PushCategory.POST))
        val zone = ZoneId.systemDefault()
        val tomorrow = Instant.ofEpochMilli(TAPPED_AT).atZone(zone).toLocalDate().plusDays(1)
        assertEquals(nine(tomorrow, zone), last("setBookmarkReminder").getString("at"))
    }

    private fun nine(day: LocalDate, zone: ZoneId) = day.atTime(LocalTime.of(9, 0)).atZone(zone).toInstant().toString()

    @Test
    fun `the other buttons ask for one thing each`() = runBlocking<Unit> {
        runner().run(tap(PushAction.COMMENT, PushCategory.POST_MENTION, "Hi"))
        assertEquals("Hi", last("commentOnPost(postId: \$id").getString("content"))
        runner().run(tap(PushAction.ACCEPT, PushCategory.MESSAGE_REQUEST))
        last("acceptDirectMessageRequest(userId: \$id)")
        runner().run(tap(PushAction.DECLINE, PushCategory.MESSAGE_REQUEST))
        last("declineDirectMessageRequest(userId: \$id)")
        runner().run(tap(PushAction.FOLLOW_BACK, PushCategory.FOLLOWER))
        last("follow(id: \$id, entity: user, status: follow)")
        assertEquals(4, asked.size)
    }

    @Test
    fun `a direct message goes to the chat server and is reported after`() = runBlocking {
        val chat = """{"startDirectMessage":{"peerJid":"t1@chat"},"directMessageToken":{"token":"s","jid":"me@chat"}}"""
        val followUp = runner("me", "Chat" to chat)
            .run(tap(PushAction.REPLY, PushCategory.MESSAGE, "Hi", recipientId = "me"))
        assertEquals(listOf(Triple("Hi", "t1@chat", ChatMessage.Login("me@chat", "s"))), sent)
        assertEquals(1, asked.size)
        followUp!!(false)
        assertEquals("Hi", last("markDirectMessageSent").getString("preview"))
    }

    @Test
    fun `nothing is asked for another account, or without text`() {
        assertThrows(ReaderApi.Failure.SignedOut::class.java) {
            runBlocking { runner("other").run(tap(PushAction.REPLY, PushCategory.MESSAGE, "Hi", recipientId = "me")) }
        }
        assertThrows(ReaderApi.Failure.Rejected::class.java) {
            runBlocking { runner().run(tap(PushAction.COMMENT, PushCategory.POST_MENTION, " \n")) }
        }
        assertThrows(ReaderApi.Failure.Rejected::class.java) {
            runBlocking { runner().run(tap(PushAction.REPLY, PushCategory.MESSAGE, "Hi", recipientId = "me")) }
        }
        // The last one was refused by the API; nothing reached the chat.
        assertEquals(1, asked.size)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `text that may have arrived is not said to have failed`() {
        fun failing(name: String, mayBeDone: Boolean) = PushActionRunner(
            "me",
            request = { query, _ ->
                if (name in query) throw ReaderApi.Failure.Temporary("Lost", mayBeDone)
                JSONObject("""{"comment":{"parent":null,"author":{"username":null}}}""")
            },
            chat = { _, _, _ -> },
        )
        val reply = tap(PushAction.REPLY, PushCategory.COMMENT, "Yes")
        assertThrows(PushActionRunner.Unanswered::class.java) { runBlocking { failing("commentOnComment", true).run(reply) } }
        // Offline, or lost before anything was said.
        assertThrows(ReaderApi.Failure.Temporary::class.java) { runBlocking { failing("commentOnComment", false).run(reply) } }
        assertThrows(ReaderApi.Failure.Temporary::class.java) { runBlocking { failing("query Thread", true).run(reply) } }
    }

    @Test
    fun `a message that came in meanwhile stays unread`() = runBlocking {
        val chat = """{"startDirectMessage":{"peerJid":"a@x"},"directMessageToken":{"token":"t","jid":"me@x"}}"""
        val followUp = runner("me", "Chat" to chat).run(tap(PushAction.REPLY, PushCategory.MESSAGE, "Yes"))!!
        followUp(false)
        assertTrue(asked.none { "markDirectMessagesRead" in it.first })
        followUp(true)
        assertTrue("markDirectMessagesRead" in asked.last().first)
    }

    private companion object {
        const val TAPPED_AT = 1798459200123L // 2026-12-28T12:00:00.123Z
    }
}