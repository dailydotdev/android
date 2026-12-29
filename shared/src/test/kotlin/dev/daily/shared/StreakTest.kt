package dev.daily.shared

import dev.daily.shared.StreakSnapshot.State
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

// December 2026: the 4th is a Friday, the 6th a Sunday, the 7th a Monday.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreakTest {
    private fun day(day: Int, hour: Int = 12) = Instant.parse("2026-12-%02dT%02d:00:00Z".format(day, hour))

    private fun state(lastRead: Instant?, now: Instant, weekStart: Int = 1, current: Int = 5) =
        StreakSnapshot(current, lastRead, weekStart).stateAt(now, ZoneOffset.UTC)

    @Test
    fun `read today is safe, yesterday is due`() {
        assertEquals(State.SAFE, state(day(9, 0), day(9, 23)))
        assertEquals(State.DUE, state(day(8, 23), day(9, 0)))
    }

    @Test
    fun `a skipped weekday is not known`() {
        assertEquals(State.UNKNOWN, state(day(7), day(9)))
    }

    @Test
    fun `a count the API gave since allows for the days before it`() {
        fun checked(on: Int, now: Int) = StreakSnapshot(5, day(7), 1, LocalDate.of(2026, 12, on)).stateAt(day(now), ZoneOffset.UTC)
        // Kept by a freeze, and the day of the check itself still needs a post.
        assertEquals(State.DUE, checked(on = 9, now = 9))
        assertEquals(State.UNKNOWN, checked(on = 9, now = 10))
        assertEquals(State.UNKNOWN, checked(on = 7, now = 9))
    }

    @Test
    fun `a streak that is known to be broken needs a post`() {
        assertEquals(State.DUE, state(day(7), day(9), current = 0))
        assertEquals(State.SAFE, state(day(7), day(12), current = 0))
    }

    @Test
    fun `weekends are free`() {
        assertEquals(State.SAFE, state(day(4), day(5)))
        assertEquals(State.SAFE, state(day(4), day(6)))
        assertEquals(State.DUE, state(day(4), day(7)))
    }

    @Test
    fun `a week that starts on Sunday rests on Friday and Saturday`() {
        assertEquals(State.SAFE, state(day(3), day(4), weekStart = 0))
        assertEquals(State.DUE, state(day(3), day(6), weekStart = 0))
        assertEquals(State.UNKNOWN, state(day(3), day(7), weekStart = 0))
    }

    @Test
    fun `never read needs a post, a count without a date is not known`() {
        assertEquals(State.DUE, state(null, day(9), current = 0))
        assertEquals(State.UNKNOWN, state(null, day(9)))
    }

    @Test
    fun `it survives being written down`() {
        val streak = StreakSnapshot(3, day(9), 0, LocalDate.of(2026, 12, 9))
        assertEquals(null, StreakSnapshot.fromJson(streak.copy(checkedOn = null).toJson()).checkedOn)
        assertEquals(streak, StreakSnapshot.fromJson(streak.toJson()))
        assertEquals(streak.copy(lastReadAt = null), StreakSnapshot.fromJson(streak.copy(lastReadAt = null).toJson()))
    }
}
