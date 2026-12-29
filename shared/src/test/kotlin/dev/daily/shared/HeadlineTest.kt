package dev.daily.shared

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HeadlineTest {
    private val data = JSONObject(
        """{"majorHeadlines":{"edges":[
            {"node":{"id":"1","headline":"First","highlightedAt":"2026-12-28T10:00:00.000Z","post":{"id":"p1","slug":"first-p1"}}},
            {"node":{"id":"2","headline":"No slug","highlightedAt":"2026-12-28T09:00:00Z","post":{"id":"p2","slug":null}}},
            {"node":{"id":"3","headline":"No date","highlightedAt":"soon","post":{"id":"p3","slug":null}}}
        ]}}""",
    )

    @Test
    fun `an answer becomes headlines, and one it cannot read is left out`() {
        assertEquals(
            listOf(
                Headline("1", "First", Instant.parse("2026-12-28T10:00:00Z"), "first-p1"),
                Headline("2", "No slug", Instant.parse("2026-12-28T09:00:00Z"), "p2"),
            ),
            HappeningNow.fromData(data),
        )
    }

    @Test
    fun `they survive being written down`() {
        val headlines = HappeningNow.fromData(data)
        assertEquals(headlines, HappeningNow.fromJson(HappeningNow.toJson(headlines)))
    }
}
