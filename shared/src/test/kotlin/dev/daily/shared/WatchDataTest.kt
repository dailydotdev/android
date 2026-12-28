package dev.daily.shared

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import kotlin.random.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchDataTest {
    private val data = JSONObject(
        """{
          "majorHeadlines":{"edges":[
            {"node":{"id":"h1","headline":"Big news","highlightedAt":"2026-12-28T09:26:55.702Z",
              "post":{"id":"p1","slug":"big-news-p1","title":"Big news, in full","summary":" What happened. ","readTime":2,
                "createdAt":"2026-12-28T09:00:00.000Z","source":{"name":"Collections"},"sharedPost":null}}},
            {"node":{"id":"h2","headline":"No date","highlightedAt":"soon",
              "post":{"id":"p2","slug":null,"title":"x","summary":null,"readTime":null,"createdAt":null,"source":null,"sharedPost":null}}}
          ]},
          "popular":{"edges":[
            {"node":{"id":"p3","slug":null,"title":null,"summary":null,"readTime":null,"createdAt":null,"source":{"name":"Squad"},
              "sharedPost":{"title":"Shared title","summary":"Shared TLDR","readTime":4}}},
            {"node":{"id":"p4","slug":null,"title":"Nothing to read","summary":"","readTime":null,"createdAt":null,"source":null,"sharedPost":null}}
          ]}
        }""",
    )

    @Test
    fun `an answer becomes headlines with their posts`() {
        val headlines = WatchPublicFeed.fromData(data).headlines

        assertEquals(listOf("Big news"), headlines.map { it.title })
        assertEquals("Big news", headlines[0].post.title)
        assertEquals("What happened.", headlines[0].post.summary)
        assertEquals(
            "https://daily.dev/posts/big-news-p1?utm_source=android&utm_campaign=watch",
            headlines[0].post.url.toString(),
        )
    }

    @Test
    fun `a shared post falls back to what it shares, and one without a TLDR is left out`() {
        val popular = WatchPublicFeed.fromData(data).popular

        assertEquals(listOf("Shared title"), popular.map { it.title })
        assertEquals("Shared TLDR", popular[0].summary)
        assertEquals(4, popular[0].readTime)
        assertEquals("p3", popular[0].post)
    }

    @Test
    fun `one post becomes itself`() {
        val post = JSONObject(
            """{"post":{"id":"p1","slug":null,"title":"A post","summary":"Its TLDR","readTime":3,"createdAt":null,
              "source":{"name":"Squad"},"sharedPost":null}}""",
        )
        assertEquals("A post", WatchPost.fromData(post)?.title)
        assertEquals(null, WatchPost.fromData(JSONObject("""{"post":null}""")))
    }

    @Test
    fun `the feed survives being written down`() {
        val feed = WatchPublicFeed.fromData(data)
        assertEquals(feed, WatchPublicFeed.fromJson(JSONObject(feed.toJson().toString())))
    }

    @Test
    fun `a snapshot survives the way to the watch`() {
        val snapshot = WatchSnapshot(
            memberId = "u1",
            posts = WatchPublicFeed.fromData(data).popular,
            savedIds = setOf("p3", "p1"),
            streak = StreakSnapshot(12, Instant.parse("2026-12-28T09:00:00Z"), weekStart = 0),
            brief = WatchBrief("b1", "Dec 28", listOf("One", "Two"), Instant.parse("2026-12-28T05:00:00Z")),
        )
        assertEquals(snapshot, WatchSnapshot.unpack(snapshot.pack()))
        assertEquals(WatchSnapshot.signedOut, WatchSnapshot.unpack(WatchSnapshot.signedOut.pack()))
        assertTrue(!WatchSnapshot.signedOut.isSignedIn)
    }

    @Test
    fun `a snapshot that is too big loses its last posts, not the briefing`() {
        val random = Random(1)
        val posts = (1..25).map { id ->
            // Random letters, as anything else compresses away.
            val summary = (1..4000).map { 'a' + random.nextInt(26) }.joinToString("")
            WatchPost("p$id", "p$id", "Post $id", summary, "daily.dev", null, null)
        }
        val brief = WatchBrief("b1", "Dec 28", listOf("One"), null)
        val packed = WatchSnapshot("u1", posts, brief = brief).pack(limit = 30_000)

        assertTrue(packed.size <= 30_000)
        val kept = WatchSnapshot.unpack(packed)
        assertEquals(posts.take(kept.posts.size), kept.posts)
        assertTrue(kept.posts.size in 5..15)
        assertEquals(brief, kept.brief)
    }

    @Test
    fun `a briefing without text is none`() {
        fun brief(content: String) =
            WatchBrief.fromNode(JSONObject().put("id", "b1").put("content", content))
        assertEquals(null, brief("---\n"))
        assertEquals(WatchBrief("b1", "Your briefing", listOf("Must know"), null), brief("## Must know"))
    }
}
