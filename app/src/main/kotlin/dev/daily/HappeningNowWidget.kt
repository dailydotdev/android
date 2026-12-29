package dev.daily

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.util.Log
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.getSystemService
import dev.daily.shared.HappeningNow
import dev.daily.shared.Headline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.time.Duration
import java.time.Instant

class HappeningNowWidget : DailyWidget() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        super.onUpdate(context, manager, ids)
        val load = refreshIfStale(context) ?: return
        // Null when the system did not send this itself, as in a test.
        val pending = goAsync() ?: return
        scope.launch {
            // Waits for the load instead of running it: a blocked socket does
            // not notice that it was cancelled, and the system kills the app
            // for a receiver that takes more than 10 seconds.
            withTimeoutOrNull(TIMEOUT_MS) { load.join() }
            pending.finish()
        }
    }

    override fun layouts(context: Context, now: Instant): Map<SizeF, RemoteViews> {
        val headlines = WidgetStore(context).headlines
        // A narrow widget has room for few words in a line, so it shows one
        // headline in full before it shows a second. Without the time is for
        // very large text, which leaves no room for it.
        val narrow = listOf(Rows(1, 1, hasTime = false)) +
            (1..NARROW_LINES).map { Rows(1, it) } +
            (2..ROWS).map { Rows(it, NARROW_LINES) }
        val wide = (1..ROWS).map { Rows(it, WIDE_LINES) }
        return narrow.associate { size(context, NARROW, it) to views(context, headlines, it, now) } +
            wide.associate { size(context, WIDE, it) to views(context, headlines, it, now) }
    }

    private data class Rows(val count: Int, val lines: Int, val hasTime: Boolean = true)

    private fun size(context: Context, width: Float, rows: Rows): SizeF {
        val gap = dp(context, R.dimen.widget_gap)
        val title = maxOf(dp(context, R.dimen.widget_icon), line(context, R.dimen.widget_text_title))
        val time = if (rows.hasTime) 2 + line(context, R.dimen.widget_text_note) else 0f
        val row = 2 * gap + rows.lines * line(context, R.dimen.widget_text_body) + time
        // The last row's own padding may go into the widget's.
        return SizeF(width, 2 * dp(context, R.dimen.widget_padding) + title + rows.count * row - gap)
    }

    private fun views(context: Context, headlines: List<Headline>, rows: Rows, now: Instant): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_happening_now)
        // The title, and all around the rows.
        views.setOnClickPendingIntent(
            android.R.id.background,
            Links.pending(context, Links.happeningNow, CAMPAIGN),
        )
        // The launcher may draw over the views of the last time.
        views.removeAllViews(R.id.headlines)
        if (headlines.isEmpty()) {
            views.addView(R.id.headlines, message(context, rows.lines))
        }
        headlines.take(rows.count).forEach {
            views.addView(R.id.headlines, row(context, it, rows, now))
        }
        return views
    }

    private fun row(context: Context, headline: Headline, rows: Rows, now: Instant) =
        RemoteViews(context.packageName, R.layout.widget_headline).apply {
            setTextViewText(R.id.title, headline.title)
            setInt(R.id.title, "setMaxLines", rows.lines)
            setTextViewText(R.id.time, time(context, headline.publishedAt, now))
            setViewVisibility(R.id.time, if (rows.hasTime) View.VISIBLE else View.GONE)
            setOnClickPendingIntent(
                R.id.headline,
                Links.pending(context, Links.post(headline.post), CAMPAIGN),
            )
        }

    private fun message(context: Context, lines: Int) =
        RemoteViews(context.packageName, R.layout.widget_headline).apply {
            setTextViewText(R.id.title, context.getString(R.string.widget_happening_now_empty))
            setInt(R.id.title, "setMaxLines", lines + 1)
            setViewVisibility(R.id.time, View.GONE)
        }

    internal companion object {
        private const val TAG = "DailyWidget"
        private const val CAMPAIGN = "widget_happening_now"
        private const val ROWS = 5
        private const val NARROW_LINES = 5
        private const val WIDE_LINES = 2
        private const val NARROW = 80f
        private const val WIDE = 220f
        private const val TIMEOUT_MS = 8_000L

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        // Receivers run on the main thread, one after the other.
        private var loading: Job? = null

        // The system asks for an update at other times too: OneSignal's
        // WorkManager enables and disables a component when it has work, and
        // that updates every widget. Without a limit, a load in a process that
        // OneSignal then gives work would lead to the next load.
        private val fresh: Duration = Duration.ofMinutes(10)

        // The same goes for a load that fails.
        private val retry: Duration = Duration.ofMinutes(1)

        // A load in the future is of a clock that was wrong.
        fun isStale(loadedAt: Instant, now: Instant, life: Duration = fresh): Boolean =
            loadedAt > now || Duration.between(loadedAt, now) >= life

        // For the app: whoever opens it has a connection now, which the widget
        // may not have had just before. On the main thread, as the receivers are.
        fun refreshIfPlaced(context: Context) {
            val ids = context.getSystemService<AppWidgetManager>()
                ?.getAppWidgetIds(ComponentName(context, HappeningNowWidget::class.java))
            if (ids != null && ids.isNotEmpty()) refreshIfStale(context, retry = Duration.ZERO)
        }

        // The load under way, or null when there is no need for one.
        private fun refreshIfStale(context: Context, retry: Duration = this.retry): Job? {
            loading?.takeIf(Job::isActive)?.let { return it }
            val store = WidgetStore(context)
            val now = Instant.now()
            if (!isStale(store.headlinesLoadedAt, now) || !isStale(store.headlinesTriedAt, now, retry)) {
                return null
            }
            store.headlinesTriedAt = now
            return scope.launch { refresh(context.applicationContext) }.also { loading = it }
        }

        private suspend fun refresh(context: Context) {
            val headlines = try {
                HappeningNow.load(ROWS, BuildConfig.API_URL)
            } catch (error: IOException) {
                // What the widget has still stands.
                Log.i(TAG, "No headlines: ${error.message}")
                return
            }
            val store = WidgetStore(context)
            store.headlinesLoadedAt = Instant.now()
            if (store.headlines != headlines) {
                store.headlines = headlines
                HappeningNowWidget().redraw(context)
            }
        }
    }
}
