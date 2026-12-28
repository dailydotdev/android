package dev.daily

import dev.daily.shared.PushCategory
import dev.daily.shared.PushDetails
import dev.daily.shared.StreakSnapshot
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
    fun `a phone without Google Play services goes on without a watch`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val push = PushDetails(PushCategory.POST, null, "p1", null, "dailydev://posts/p1")
        withContext(Dispatchers.Default) {
            withTimeout(20_000) {
                WatchSync(context).run()
                openOnWatch(context, push, listening = false)
            }
        }
    }

    @Test
    fun `a member can have streaks off`() {
        val on = JSONObject(
            """{"whoami":{"id":"u1"},"userStreak":{"current":3,"lastViewAt":"2026-12-28T09:00:00Z","weekStart":0}}""",
        )
        assertEquals(
            WatchSync.Member("u1", StreakSnapshot(3, Instant.parse("2026-12-28T09:00:00Z"), 0)),
            WatchSync.memberFrom(on),
        )
        assertEquals(
            WatchSync.Member("u1", null),
            WatchSync.memberFrom(JSONObject("""{"whoami":{"id":"u1"},"userStreak":null}""")),
        )
        assertNull(WatchSync.memberFrom(JSONObject("""{"whoami":null}""")))
    }
}
