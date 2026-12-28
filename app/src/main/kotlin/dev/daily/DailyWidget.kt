package dev.daily

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.util.SizeF
import android.widget.RemoteViews
import androidx.annotation.DimenRes
import androidx.core.content.getSystemService
import java.time.Instant
import java.time.ZoneId

// A widget that draws what WidgetStore has. Its process may be gone a second
// later, so nothing is kept here.
abstract class DailyWidget : AppWidgetProvider() {
    // A layout for each size worth its own, by the least room it needs. The
    // system takes up to 16.
    internal abstract fun layouts(context: Context, now: Instant = Instant.now()): Map<SizeF, RemoteViews>

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        // Another day, zone or clock: the same data reads differently.
        if (intent.action in clockChanges) {
            redraw(context)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        draw(context, manager, ids)

    // Resized, or the launcher changed.
    override fun onAppWidgetOptionsChanged(
        context: Context,
        manager: AppWidgetManager,
        id: Int,
        options: Bundle,
    ) = draw(context, manager, intArrayOf(id))

    fun redraw(context: Context) {
        // Some devices have no widgets at all.
        val manager = context.getSystemService<AppWidgetManager>() ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, javaClass))
        if (ids.isNotEmpty()) {
            draw(context, manager, ids)
        }
    }

    protected open fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val layouts = layouts(context)
        ids.forEach { id ->
            val views = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                RemoteViews(layouts)
            } else {
                // The launcher gives the size of each orientation.
                val options = manager.getAppWidgetOptions(id)
                fun layout(width: String, height: String) = layouts.getValue(
                    fit(layouts.keys, options.getInt(width).toFloat(), options.getInt(height).toFloat()),
                )
                RemoteViews(
                    layout(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
                    layout(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                )
            }
            manager.updateAppWidget(id, views)
        }
    }

    internal companion object {
        const val ACTION_NEW_DAY = "dev.daily.NEW_DAY"
        private val clockChanges =
            setOf(ACTION_NEW_DAY, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED)

        // The choice Android 12 and later make by themselves: the closest of
        // those that fit, or else the smallest.
        fun fit(sizes: Set<SizeF>, width: Float, height: Float): SizeF =
            sizes.filter { it.width <= width && it.height <= height }
                .minByOrNull { (width - it.width).let { x -> x * x } + (height - it.height).let { y -> y * y } }
                ?: sizes.minBy { it.width * it.height }

        fun dp(context: Context, @DimenRes id: Int): Float =
            context.resources.getDimension(id) / context.resources.displayMetrics.density

        // The height of a line, at the text size the member set.
        fun line(context: Context, @DimenRes textSize: Int): Float = dp(context, textSize) * LINE

        // A little more than the 1.17 of Roboto.
        private const val LINE = 1.22f

        // The clock time for today and the date for any other day. A widget
        // does not redraw by the minute, so "5 min ago" would soon be wrong.
        fun time(context: Context, at: Instant, now: Instant): String {
            val zone = ZoneId.systemDefault()
            return if (at.atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()) {
                DateUtils.formatDateTime(context, at.toEpochMilli(), DateUtils.FORMAT_SHOW_TIME)
            } else {
                date(context, at)
            }
        }

        fun date(context: Context, at: Instant): String = DateUtils.formatDateTime(
            context,
            at.toEpochMilli(),
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH,
        )
    }
}
