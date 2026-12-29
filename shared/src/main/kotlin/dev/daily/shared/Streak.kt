package dev.daily.shared

import org.json.JSONObject
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// What the app last saw of the member's streak.
data class StreakSnapshot(
    val current: Int,
    val lastReadAt: Instant?,
    // The API's DayOfWeek: 0 for Sunday, 1 for Monday.
    val weekStart: Int,
    // The day the API last gave the count, which then allowed for everything
    // before it: a break makes it 0, a freeze keeps it.
    val checkedOn: LocalDate? = null,
) {
    enum class State {
        // Read today, or a free weekend day.
        SAFE,

        // Today still needs a post.
        DUE,

        // A weekday passed since then without a post that the app knows of, so
        // the count may be wrong: a break, a freeze or reading elsewhere are
        // all possible.
        UNKNOWN,
    }

    fun stateAt(now: Instant, zone: ZoneId = ZoneId.systemDefault()): State {
        val today = now.atZone(zone).toLocalDate()
        val lastRead = lastReadAt?.atZone(zone)?.toLocalDate()
        if (lastRead != null && lastRead >= today) {
            return State.SAFE
        }
        // Nothing to lose: only a new post changes it.
        if (current == 0) {
            return if (isWeekend(today)) State.SAFE else State.DUE
        }
        val lastKnown = listOfNotNull(lastRead, checkedOn?.minusDays(1)).maxOrNull() ?: return State.UNKNOWN
        var day = lastKnown.plusDays(1)
        while (day < today) {
            if (!isWeekend(day)) {
                return State.UNKNOWN
            }
            day = day.plusDays(1)
        }
        return if (isWeekend(today)) State.SAFE else State.DUE
    }

    // Same rule as isWeekend in daily-api: a week that starts on Sunday rests
    // on Friday and Saturday.
    private fun isWeekend(day: LocalDate): Boolean = when (day.dayOfWeek) {
        DayOfWeek.SATURDAY -> true
        DayOfWeek.FRIDAY -> weekStart == 0
        DayOfWeek.SUNDAY -> weekStart != 0
        else -> false
    }

    fun toJson(): JSONObject = JSONObject()
        .put("current", current).put("lastReadAt", lastReadAt?.toString()).put("weekStart", weekStart)
        .put("checkedOn", checkedOn?.toString())

    companion object {
        fun fromJson(json: JSONObject) = StreakSnapshot(
            current = json.int("current") ?: 0,
            lastReadAt = json.date("lastReadAt"),
            weekStart = json.int("weekStart") ?: 1,
            checkedOn = json.text("checkedOn")?.let(LocalDate::parse),
        )
    }
}
