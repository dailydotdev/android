package dev.daily

import dev.daily.shared.StreakSnapshot
import dev.daily.shared.WatchLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WatchSyncTest {
    @Test
    fun `the member's feed, saved posts and briefing go to the watch`() {
        val feed = WatchSync.feedFrom(
            JSONObject(
                """{
                  "feed":{"edges":[
                    {"node":{"id":"p1","slug":"p-1","title":"One","summary":"TLDR","bookmarked":true}},
                    {"node":{"id":"p2","title":"Nothing to read","summary":"","bookmarked":false}}
                  ]},
                  "majorHeadlines":{"edges":[
                    {"node":{"post":{"id":"h1","bookmarked":true}}},
                    {"node":{"post":{"id":"h2","bookmarked":null}}}
                  ]},
                  "briefingPosts":{"edges":[{"node":{"id":"b1","title":null,"createdAt":null,"content":"## Must know"}}]}
                }""",
            ),
        )
        assertEquals(listOf("p-1"), feed.posts.map { it.post })
        assertEquals(setOf("p1", "h1"), feed.savedIds)
        assertEquals(listOf("Must know"), feed.brief?.passages)
        assertNull(WatchSync.feedFrom(JSONObject("""{"briefingPosts":{"edges":[]}}""")).brief)
    }

    @Test
    fun `a post that is bookmarked already is not saved again`() {
        assertEquals(
            "query WatchSaved(\$id0: ID!, \$id1: ID!) { p0: post(id: \$id0) { bookmarked } p1: post(id: \$id1) { bookmarked } }",
            WatchSync.savedQuery(2),
        )
        assertEquals("b", WatchSync.savedVariables(listOf("a", "b")).getString("id1"))
        val answer = JSONObject("""{"p0":{"bookmarked":true},"p1":{"bookmarked":false},"p2":{"bookmarked":null}}""")
        assertEquals(listOf("b", "c"), WatchSync.newPosts(listOf("a", "b", "c"), answer))
    }

    @Test
    fun `a phone without Google Play services goes on without a watch`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        withContext(Dispatchers.Default) {
            withTimeout(20_000) {
                WatchSync(context).run()
                WatchPush.open(context, WatchLink.Post("p1"))
            }
        }
    }

    @Test
    fun `a member can have streaks off`() {
        val today = LocalDate.of(2026, 12, 28)
        val on = JSONObject(
            """{"whoami":{"id":"u1"},"userStreak":{"current":3,"lastViewAt":"2026-12-28T09:00:00Z","weekStart":0}}""",
        )
        assertEquals(
            WatchSync.Member("u1", StreakSnapshot(3, Instant.parse("2026-12-28T09:00:00Z"), 0, today)),
            WatchSync.memberFrom(on, today),
        )
        assertEquals(
            WatchSync.Member("u1", null),
            WatchSync.memberFrom(JSONObject("""{"whoami":{"id":"u1"},"userStreak":null}""")),
        )
        assertNull(WatchSync.memberFrom(JSONObject("""{"whoami":null}""")))
    }
}
