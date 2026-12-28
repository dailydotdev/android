package dev.daily.shared

import org.json.JSONObject
import java.time.ZonedDateTime

// The kinds of push the API names in the push's data, each with its buttons.
// The names are a contract with daily-api (src/onesignal.ts), and the iOS app
// has the same ones (PushCategory in dailydotdev/ios).
enum class PushCategory(val id: String, val actions: List<PushAction>) {
    MESSAGE("daily.message", listOf(PushAction.REPLY)),
    MESSAGE_REQUEST("daily.message_request", listOf(PushAction.ACCEPT, PushAction.DECLINE)),
    COMMENT("daily.comment", listOf(PushAction.REPLY, PushAction.UPVOTE)),
    POST_MENTION("daily.post_mention", listOf(PushAction.COMMENT, PushAction.UPVOTE)),
    POST("daily.post", listOf(PushAction.UPVOTE, PushAction.BOOKMARK, PushAction.REMIND_TOMORROW)),
    BOOKMARK_REMINDER(
        "daily.bookmark_reminder",
        listOf(PushAction.REMIND_IN_AN_HOUR, PushAction.REMIND_TOMORROW),
    ),
    FOLLOWER("daily.follower", listOf(PushAction.FOLLOW_BACK)),
    BRIEFING("daily.briefing", listOf(PushAction.LISTEN));

    companion object {
        fun of(id: String?): PushCategory? = entries.firstOrNull { it.id == id }
    }
}

enum class PushAction(val id: String) {
    REPLY("daily.reply"),
    COMMENT("daily.comment"),
    ACCEPT("daily.accept"),
    DECLINE("daily.decline"),
    UPVOTE("daily.upvote"),
    BOOKMARK("daily.bookmark"),
    REMIND_IN_AN_HOUR("daily.remind_in_an_hour"),
    REMIND_TOMORROW("daily.remind_tomorrow"),
    FOLLOW_BACK("daily.follow_back"),
    LISTEN("daily.listen");

    // Asks for text right on the push.
    val takesText get() = this == REPLY || this == COMMENT

    // Everything else is done without opening the app.
    val opensApp get() = this == LISTEN

    fun remindAt(now: ZonedDateTime): ZonedDateTime? = when (this) {
        REMIND_IN_AN_HOUR -> now.plusHours(1)
        REMIND_TOMORROW -> now.plusDays(1).toLocalDate().atTime(9, 0).atZone(now.zone)
        else -> null
    }

    companion object {
        fun of(id: String?): PushAction? = entries.firstOrNull { it.id == id }
    }
}

// What the API put in a push. An older push has no category, and so no
// buttons of ours.
data class PushDetails(
    val category: PushCategory?,
    // The API's own name for the push, such as `streak_reminder`.
    val type: String?,
    // What the buttons act on: a post, a comment or a person, by category.
    val targetId: String?,
    // Whose push it is, where acting for another account would be wrong.
    val recipientId: String?,
    // The page the push opens, as `dailydev://posts/x`.
    val link: String?,
) {
    constructor(data: JSONObject?, link: String?) : this(
        category = PushCategory.of(data?.text("category")),
        type = data?.text("type"),
        targetId = data?.text("targetId"),
        recipientId = data?.text("recipientId"),
        link = link?.takeIf(String::isNotBlank),
    )
}
