package dev.daily

import dev.daily.LinkSaver.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkSaverTest {
    private val calls = mutableListOf<String>()

    private fun save(
        post: String? = "p1",
        isBookmarked: Boolean = false,
        failure: ReaderApi.Failure? = null,
        failsAt: String = "find",
    ): Outcome {
        fun call(name: String, about: String) {
            calls += "$name $about"
            if (failure != null && name == failsAt) throw failure
        }
        val saver = LinkSaver(
            findPost = { call("find", it); post },
            isBookmarked = { call("check", it); isBookmarked },
            bookmark = { call("bookmark", it) },
        )
        return runBlocking { saver.save("https://a.dev") }
    }

    @Test
    fun `a known link is bookmarked`() {
        assertEquals(Outcome.SAVED, save())
        assertEquals(listOf("find https://a.dev", "check p1", "bookmark p1"), calls)
    }

    @Test
    fun `a bookmark stays in the folder it is in`() {
        assertEquals(Outcome.SAVED, save(isBookmarked = true))
        assertEquals(listOf("find https://a.dev", "check p1"), calls)
    }

    @Test
    fun `an unknown link is not bookmarked`() {
        assertEquals(Outcome.NOT_ON_DAILY, save(post = null))
        assertEquals(listOf("find https://a.dev"), calls)
    }

    @Test
    fun `every failure has its own answer, wherever it happens`() {
        listOf("find", "check", "bookmark").forEach { step ->
            assertEquals(
                Outcome.NOT_ON_DAILY,
                save(failure = ReaderApi.Failure.Rejected(listOf("FORBIDDEN")), failsAt = step),
            )
            assertEquals(Outcome.SIGNED_OUT, save(failure = ReaderApi.Failure.SignedOut(), failsAt = step))
            assertEquals(
                Outcome.UNREACHABLE,
                save(failure = ReaderApi.Failure.Temporary("No connection", mayBeDone = false), failsAt = step),
            )
        }
    }
}
