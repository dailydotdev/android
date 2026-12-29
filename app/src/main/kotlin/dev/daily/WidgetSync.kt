package dev.daily

import android.content.Context
import dev.daily.shared.SpokenText
import dev.daily.shared.StreakSnapshot
import dev.daily.shared.date
import dev.daily.shared.int
import dev.daily.shared.nodes
import dev.daily.shared.text
import org.json.JSONObject
import java.time.LocalDate

// Copies the member's streak and latest briefing to where the widgets can
// read them.
object WidgetSync {
    data class Member(val streak: StreakSnapshot?, val briefing: Briefing?, val isStreakOff: Boolean = false)

    val signedOut = Member(streak = null, briefing = null)

    private const val QUERY = """
        query WidgetSync {
          userStreak { current lastViewAt weekStart }
          briefingPosts(first: 1) { edges { node { id slug content createdAt } } }
        }
    """

    suspend fun load(): Member = fromData(ReaderApi.request(QUERY))

    fun fromData(data: JSONObject, today: LocalDate = LocalDate.now()) = Member(
        streak = data.optJSONObject("userStreak")?.let {
            StreakSnapshot(
                current = it.int("current") ?: 0,
                lastReadAt = it.date("lastViewAt"),
                weekStart = it.int("weekStart") ?: 1,
                checkedOn = today,
            )
        },
        briefing = data.nodes("briefingPosts").firstOrNull()?.let {
            val post = it.text("slug") ?: it.text("id") ?: return@let null
            Briefing(post, it.text("content")?.let(::firstItem), it.date("createdAt"))
        },
        // The API has a streak for everyone but those who turned it off.
        isStreakOff = data.isNull("userStreak"),
    )

    // Not a heading, such as "Must know".
    private fun firstItem(markdown: String): String? = markdown.lines()
        .filterNot { it.trimStart().startsWith("#") }
        .firstNotNullOfOrNull { SpokenText.passages(it).firstOrNull() }
        ?.take(ITEM_LENGTH)

    // More than the largest widget has room for.
    private const val ITEM_LENGTH = 300

    // Runs every time the app is opened or left, mostly with nothing new.
    fun publish(context: Context, member: Member) {
        val store = WidgetStore(context)
        if (store.streak != member.streak || store.isStreakOff != member.isStreakOff) {
            store.streak = member.streak
            store.isStreakOff = member.isStreakOff
            StreakWidget().redraw(context)
        }
        if (store.briefing != member.briefing) {
            store.briefing = member.briefing
            BriefingWidget().redraw(context)
        }
    }
}
