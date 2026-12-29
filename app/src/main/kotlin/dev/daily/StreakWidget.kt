package dev.daily

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.getSystemService
import dev.daily.shared.StreakSnapshot.State
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class StreakWidget : DailyWidget() {
    override fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
        super.draw(context, manager, ids)
        // Between two syncs only the day changes what it says.
        val tomorrow = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault())
        // Does not wake the phone: no one looks at the widget while it sleeps.
        context.getSystemService<AlarmManager>()?.setWindow(
            AlarmManager.RTC,
            tomorrow.toInstant().toEpochMilli(),
            WINDOW_MS,
            newDay(context),
        )
    }

    // The last one was removed.
    override fun onDisabled(context: Context) {
        context.getSystemService<AlarmManager>()?.cancel(newDay(context))
    }

    private fun newDay(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, StreakWidget::class.java).setAction(ACTION_NEW_DAY),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    override fun layouts(context: Context, now: Instant): Map<SizeF, RemoteViews> {
        val texts = line(context, R.dimen.widget_text_title) + 2 * line(context, R.dimen.widget_text_note)
        val full = 2 * dp(context, R.dimen.widget_padding) + texts + COUNT
        return mapOf(
            // Large text on a small widget: the count and what to do about it
            // matter more than the name.
            SizeF(WIDTH, 1f) to views(context, now, hasTitle = false),
            SizeF(WIDTH, full) to views(context, now, hasTitle = true),
        )
    }

    private fun views(context: Context, now: Instant, hasTitle: Boolean): RemoteViews {
        val store = WidgetStore(context)
        val streak = store.streak
        val state = streak?.stateAt(now) ?: State.UNKNOWN
        val message = context.getString(
            when {
                streak == null && store.isStreakOff -> R.string.widget_streak_off
                streak == null -> R.string.widget_streak_empty
                state == State.SAFE -> R.string.widget_streak_safe
                state == State.DUE -> R.string.widget_streak_due
                else -> R.string.widget_streak_unknown
            },
        )
        val count = streak?.current?.takeIf { state != State.UNKNOWN }
        return RemoteViews(context.packageName, R.layout.widget_streak).apply {
            setViewVisibility(R.id.title, if (hasTitle) View.VISIBLE else View.GONE)
            setImageViewResource(
                R.id.icon,
                if (state == State.SAFE) R.drawable.ic_streak_read else R.drawable.ic_streak_due,
            )
            setTextViewText(R.id.count, count?.toString() ?: "–")
            setTextViewText(R.id.message, message)
            setContentDescription(
                android.R.id.background,
                if (count == null) {
                    context.getString(R.string.widget_streak_spoken_unknown, message)
                } else {
                    context.resources.getQuantityString(R.plurals.widget_streak_spoken, count, count, message)
                },
            )
            setOnClickPendingIntent(
                android.R.id.background,
                Links.pending(context, Links.home, CAMPAIGN),
            )
        }
    }

    private companion object {
        const val CAMPAIGN = "widget_streak"
        const val WINDOW_MS = 10 * 60 * 1000L
        const val WIDTH = 80f

        // The least height for the count to stand out.
        const val COUNT = 32f
    }
}
