package dev.daily.shared

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PushActionsTest {
    @Test
    fun `tomorrow is nine in the morning, also when the clock changes`() {
        val now = ZonedDateTime.parse("2027-03-13T22:30:00-05:00[America/New_York]")
        assertEquals(
            ZonedDateTime.parse("2027-03-14T09:00:00-04:00[America/New_York]"),
            PushAction.REMIND_TOMORROW.remindAt(now),
        )
        assertEquals(now.plusHours(1), PushAction.REMIND_IN_AN_HOUR.remindAt(now))
        assertNull(PushAction.UPVOTE.remindAt(now))
    }

    @Test
    fun `a push says what it is about, and one without data says nothing`() {
        val data = JSONObject("""{"category":"daily.message","type":"direct_message","targetId":"u1","recipientId":null}""")
        assertEquals(
            PushDetails(PushCategory.MESSAGE, "direct_message", "u1", null, "dailydev://messages/u1"),
            PushDetails(data, "dailydev://messages/u1"),
        )
        assertEquals(PushDetails(null, null, null, null, null), PushDetails(null, ""))
        assertNull(PushCategory.of("daily.something_new"))
    }
}
