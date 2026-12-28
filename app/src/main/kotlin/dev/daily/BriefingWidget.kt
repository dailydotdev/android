package dev.daily

import android.content.Context
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import java.time.Instant

class BriefingWidget : DailyWidget() {
    override fun layouts(context: Context, now: Instant): Map<SizeF, RemoteViews> {
        val gap = dp(context, R.dimen.widget_gap)
        val rest = 2 * dp(context, R.dimen.widget_padding) + gap +
            maxOf(dp(context, R.dimen.widget_icon), line(context, R.dimen.widget_text_title))
        val line = line(context, R.dimen.widget_text_body)
        val date = gap + line(context, R.dimen.widget_text_note)
        // Very large text leaves no room for the date.
        return mapOf(SizeF(WIDTH, rest + line) to views(context, 1, hasDate = false)) +
            (1..LINES).associate {
                SizeF(WIDTH, rest + it * line + date) to views(context, it, hasDate = true)
            }
    }

    private fun views(context: Context, lines: Int, hasDate: Boolean): RemoteViews {
        val briefing = WidgetStore(context).briefing
        val title = if (briefing == null) {
            context.getString(R.string.widget_briefing_empty)
        } else {
            briefing.firstItem ?: context.getString(R.string.widget_briefing_ready)
        }
        val createdAt = briefing?.createdAt?.takeIf { hasDate }
        return RemoteViews(context.packageName, R.layout.widget_briefing).apply {
            setTextViewText(R.id.title, title)
            setInt(R.id.title, "setMaxLines", lines)
            setViewVisibility(R.id.date, if (createdAt == null) View.GONE else View.VISIBLE)
            setTextViewText(R.id.date, createdAt?.let { date(context, it) })
            setOnClickPendingIntent(
                android.R.id.background,
                Links.pending(context, briefing?.let { Links.post(it.post) } ?: Links.briefing, CAMPAIGN),
            )
        }
    }

    private companion object {
        const val CAMPAIGN = "widget_briefing"
        const val LINES = 4
        const val WIDTH = 80f
    }
}
