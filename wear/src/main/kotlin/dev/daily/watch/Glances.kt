package dev.daily.watch

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.annotation.DrawableRes
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImage
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import androidx.wear.watchface.complications.data.SmallImageType
import androidx.wear.watchface.complications.datasource.ComplicationDataTimeline
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.SuspendingTimelineComplicationDataSourceService
import androidx.wear.watchface.complications.datasource.TimeInterval
import androidx.wear.watchface.complications.datasource.TimelineEntry
import dev.daily.shared.StreakSnapshot
import dev.daily.shared.WatchLink
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// The headline developers are talking about.
class HeadlineComplication : SuspendingComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val model = daily.model
        withTimeoutOrNull(WatchModel.GLANCE_TIMEOUT_MS) { model.refresh(WatchModel.GLANCE_LIFETIME_MS) }
        val headline = model.headlines.firstOrNull()
        return data(
            request.complicationType,
            headline?.title ?: getString(R.string.headline_none),
            link(headline?.let { WatchLink.Post(it.post.post) }),
        )
    }

    override fun getPreviewData(type: ComplicationType) = data(type, getString(R.string.headline_sample), null)

    // Our own mark: on a face full of other apps, only that says whose it is.
    private fun data(type: ComplicationType, title: String, tap: PendingIntent?): ComplicationData? {
        val name = getString(R.string.happening_now)
        val description = text("$name. $title")
        // A face that draws everything in one color would lose the glow.
        val logo = MonochromaticImage.Builder(icon(R.drawable.ic_logo_square)).build()
        val badge = SmallImage.Builder(icon(R.drawable.ic_badge), SmallImageType.PHOTO)
            .setAmbientImage(icon(R.drawable.ic_logo_square))
            .build()
        return when (type) {
            ComplicationType.SHORT_TEXT ->
                ShortTextComplicationData.Builder(text(getString(R.string.now_short)), description)
                    .setMonochromaticImage(logo).setSmallImage(badge).setTapAction(tap).build()
            ComplicationType.LONG_TEXT ->
                LongTextComplicationData.Builder(text(title), description).setTitle(text(name))
                    .setMonochromaticImage(logo).setSmallImage(badge).setTapAction(tap).build()
            ComplicationType.SMALL_IMAGE ->
                SmallImageComplicationData.Builder(badge, description).setTapAction(tap).build()
            ComplicationType.MONOCHROMATIC_IMAGE ->
                MonochromaticImageComplicationData.Builder(logo, description).setTapAction(tap).build()
            else -> null
        }
    }
}

// The member's streak, and whether today still needs a post. Between two
// snapshots from the phone only the clock moves, so the coming days are known.
class StreakComplication : SuspendingTimelineComplicationDataSourceService() {
    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationDataTimeline? {
        val type = request.complicationType
        val snapshot = daily.model.snapshot
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val days = (1L..DAYS).mapNotNull { day ->
            val start = today.plusDays(day).atStartOfDay(zone).toInstant()
            val end = today.plusDays(day + 1).atStartOfDay(zone).toInstant()
            TimelineEntry(
                TimeInterval(start, end),
                data(type, snapshot?.streak, snapshot?.isSignedIn == true, start) ?: return@mapNotNull null,
            )
        }
        val now = data(type, snapshot?.streak, snapshot?.isSignedIn == true, Instant.now()) ?: return null
        return ComplicationDataTimeline(now, days)
    }

    override fun getPreviewData(type: ComplicationType) =
        data(type, StreakSnapshot(12, Instant.now(), weekStart = 1), isSignedIn = true, Instant.now())

    private fun data(
        type: ComplicationType,
        streak: StreakSnapshot?,
        isSignedIn: Boolean,
        at: Instant,
    ): ComplicationData? {
        val state = streak?.stateAt(at) ?: StreakSnapshot.State.UNKNOWN
        val isKnown = state != StreakSnapshot.State.UNKNOWN
        val days = streak?.days(this, state) ?: getString(R.string.unknown_count)
        val message = getString(
            when {
                // The member turned streaks off, so there is nothing to update.
                isSignedIn && streak == null -> R.string.streak_off
                state == StreakSnapshot.State.SAFE -> R.string.streak_safe
                state == StreakSnapshot.State.DUE -> R.string.streak_due_short
                else -> R.string.streak_unknown_short
            },
        )
        val name = getString(R.string.reading_streak)
        val description = text(listOfNotNull(name, days.takeIf { isKnown }, message).joinToString(". "))
        val flame = MonochromaticImage.Builder(icon(streakIcon(state))).build()
        val tap = link(WatchLink.Today)
        return when (type) {
            ComplicationType.SHORT_TEXT -> {
                val count = if (isKnown) "${streak?.current}" else getString(R.string.unknown_count)
                ShortTextComplicationData.Builder(text(count), description)
                    .setMonochromaticImage(flame).setTapAction(tap).build()
            }
            ComplicationType.LONG_TEXT ->
                LongTextComplicationData.Builder(text(message), description)
                    .setTitle(text(if (isKnown) days else name))
                    .setMonochromaticImage(flame).setTapAction(tap).build()
            else -> null
        }
    }

    private companion object {
        const val DAYS = 7L
    }
}

fun StreakSnapshot.days(context: Context, state: StreakSnapshot.State): String =
    if (state == StreakSnapshot.State.UNKNOWN) {
        context.getString(R.string.unknown_count)
    } else {
        context.resources.getQuantityString(R.plurals.days, current, current)
    }

@DrawableRes
fun streakIcon(state: StreakSnapshot.State) =
    if (state == StreakSnapshot.State.SAFE) R.drawable.ic_streak_read else R.drawable.ic_streak_due

private fun text(text: String) = PlainComplicationText.Builder(text).build()

private fun Context.icon(@DrawableRes id: Int) = Icon.createWithResource(this, id)

// Without a link it opens the app where it was.
private fun Context.link(link: WatchLink?): PendingIntent = PendingIntent.getActivity(
    this,
    0,
    Intent(this, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(link?.uri),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)
