package dev.daily

import android.app.AlarmManager
import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import dev.daily.shared.Headline
import dev.daily.shared.StreakSnapshot
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSettings
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TimeZone
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class WidgetTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = WidgetStore(context)
    private val zone = TimeZone.getDefault()

    // A Wednesday.
    private val now = Instant.parse("2026-12-30T18:00:00Z")
    private val headlines = (1..5).map {
        Headline("$it", "Headline $it", now.minusSeconds(it * 3600L), "post-$it")
    }
    private val streak = StreakSnapshot(12, now, weekStart = 1)
    private val member = WidgetSync.Member(streak, Briefing("b1", "Rust 2 is out.", now))

    @Before
    fun setUp() = TimeZone.setDefault(TimeZone.getTimeZone("UTC"))

    @After
    fun tearDown() = TimeZone.setDefault(zone)

    @Test
    fun `an answer becomes a streak and a briefing`() {
        val answer = JSONObject(
            """{"userStreak":{"current":12,"lastViewAt":"2026-12-30T18:00:00.000Z","weekStart":1},
                "briefingPosts":{"edges":[
                    {"node":{"id":"b1","slug":null,"content":"## Must know\n\n- **Rust 2** is out. [Read more](https://x.y)\n- Second","createdAt":"2026-12-30T18:00:00.000Z"}}]}}""",
        )
        val today = LocalDate.of(2026, 12, 30)
        assertEquals(member.copy(streak = streak.copy(checkedOn = today)), WidgetSync.fromData(answer, today))

        val streakOff = JSONObject("""{"userStreak":null,"briefingPosts":{"edges":[]}}""")
        assertEquals(WidgetSync.signedOut.copy(isStreakOff = true), WidgetSync.fromData(streakOff))
    }

    @Test
    fun `what is saved is there for the next process, and signing out clears it`() {
        store.headlines = headlines
        WidgetSync.publish(context, member)
        with(WidgetStore(context)) {
            assertEquals(member, WidgetSync.Member(streak, briefing))
            assertEquals(this@WidgetTest.headlines, headlines)
        }

        WidgetSync.publish(context, WidgetSync.signedOut)
        assertNull(store.streak)
        assertNull(store.briefing)
        // Everyone may see these.
        assertEquals(headlines, store.headlines)
    }

    @Test
    fun `a briefing without content or a date is still a briefing`() {
        store.briefing = Briefing("b1", null, null)

        assertEquals(Briefing("b1", null, null), store.briefing)
        val view = show(BriefingWidget(), 180f, 180f)
        assertEquals("Your briefing is ready", view.text(R.id.title))
        assertEquals(View.GONE, view.findViewById<View>(R.id.date).visibility)
    }

    @Test
    fun `what cannot be read counts as nothing`() {
        context.getSharedPreferences("widgets", Context.MODE_PRIVATE).edit()
            .putString("streak", "{").putString("briefing", "{}").putString("headlines", "?").commit()

        assertNull(store.streak)
        assertNull(store.briefing)
        assertEquals(emptyList<Headline>(), store.headlines)
    }

    @Test
    fun `a taller widget shows more headlines, up to five`() {
        store.headlines = headlines

        assertEquals(listOf(1, 2, 3, 5), listOf(110f, 200f, 260f, 420f).map { rows(320f, it) })
        // Narrow: one in full before a second.
        assertEquals(listOf(1, 1, 2), listOf(110f, 180f, 280f).map { rows(150f, it) })
    }

    @Test
    fun `larger text means fewer headlines`() {
        store.headlines = headlines
        RuntimeEnvironment.setFontScale(1.5f)

        assertEquals(1, rows(320f, 200f))
    }

    @Test
    fun `very large text in the smallest widget leaves the time out`() {
        store.headlines = headlines
        fun time() = show(HappeningNowWidget(), 110f, 110f).findViewById<View>(R.id.time).visibility

        assertEquals(View.VISIBLE, time())
        RuntimeEnvironment.setFontScale(2f)
        assertEquals(View.GONE, time())
    }

    @Test
    fun `without headlines the widget asks to open the app`() {
        val view = show(HappeningNowWidget(), 320f, 200f)
        assertEquals("Open daily.dev for the latest headlines", view.text(R.id.title))
    }

    @Test
    fun `each headline opens its own post`() {
        store.headlines = headlines
        val rows = show(HappeningNowWidget(), 320f, 260f).findViewById<ViewGroup>(R.id.headlines)

        listOf(0, 1).forEach {
            rows.getChildAt(it).performClick()
            assertEquals(
                "https://daily.dev/posts/post-${it + 1}?utm_source=android&utm_campaign=widget_happening_now",
                shadowOf(context as Application).nextStartedActivity.dataString,
            )
        }
    }

    @Test
    fun `today reads as a clock time and any other day as a date`() {
        ShadowSettings.set24HourTimeFormat(true)
        assertEquals("17:05", DailyWidget.time(context, Instant.parse("2026-12-30T17:05:00Z"), now))
        ShadowSettings.set24HourTimeFormat(false)
        assertEquals(
            "5:05 PM",
            // Newer locale data puts a narrow space there.
            DailyWidget.time(context, Instant.parse("2026-12-30T17:05:00Z"), now).replace('\u202f', ' '),
        )
        assertTrue(
            DailyWidget.time(context, Instant.parse("2026-12-29T23:59:00Z"), now).startsWith("Dec 29"),
        )
    }

    @Test
    fun `a member without streaks is not sent to the app for one`() {
        WidgetSync.publish(context, WidgetSync.signedOut.copy(isStreakOff = true))
        assertEquals("Reading streaks are off", show(StreakWidget(), 160f, 160f).text(R.id.message))
        WidgetSync.publish(context, WidgetSync.signedOut)
        assertEquals("Open daily.dev to see your streak", show(StreakWidget(), 160f, 160f).text(R.id.message))
    }

    @Test
    fun `the streak says what today needs`() {
        fun spoken(streak: StreakSnapshot?): String {
            store.streak = streak
            return show(StreakWidget(), 160f, 160f)
                .findViewById<View>(android.R.id.background).contentDescription.toString()
        }

        val yesterday = now.minusSeconds(86_400)
        assertEquals("Reading streak, 12 days. You're set for today", spoken(streak))
        assertEquals("Reading streak, 1 day. Read a post today", spoken(StreakSnapshot(1, yesterday, 1)))
        assertEquals(
            "Reading streak. Open daily.dev to update",
            spoken(StreakSnapshot(12, now.minusSeconds(3 * 86_400), 1)),
        )
        assertEquals("Reading streak. Open daily.dev to see your streak", spoken(null))
    }

    @Test
    fun `a widget on the home screen follows the member`() {
        val manager = shadowOf(AppWidgetManager.getInstance(context))
        val id = manager.createWidget(StreakWidget::class.java, R.layout.widget_loading)
        assertEquals("–", manager.getViewFor(id).text(R.id.count))

        WidgetSync.publish(context, WidgetSync.Member(StreakSnapshot(7, Instant.now(), 1), null))

        assertEquals("7", manager.getViewFor(id).text(R.id.count))
    }

    @Test
    fun `the streak is drawn again at midnight, as long as there is a widget`() {
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        shadowOf(AppWidgetManager.getInstance(context))
            .createWidget(StreakWidget::class.java, R.layout.widget_loading)

        val midnight = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant()
        assertEquals(listOf(midnight.toEpochMilli()), alarms.scheduledAlarms.map { it.triggerAtMs })

        StreakWidget().onDisabled(context)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun `headlines are asked for again only after a while`() {
        assertTrue(HappeningNowWidget.isStale(Instant.EPOCH, now))
        assertFalse(HappeningNowWidget.isStale(now.minusSeconds(60), now))
        assertTrue(HappeningNowWidget.isStale(now.minusSeconds(1800), now))
        // The clock was wrong then.
        assertTrue(HappeningNowWidget.isStale(now.plusSeconds(86_400), now))
        // Opening the app does not wait after a load that failed.
        assertTrue(HappeningNowWidget.isStale(now, now, Duration.ZERO))
    }

    private fun rows(width: Float, height: Float): Int =
        show(HappeningNowWidget(), width, height).findViewById<ViewGroup>(R.id.headlines).childCount

    private fun show(widget: DailyWidget, width: Float, height: Float): View {
        val layouts = widget.layouts(context, now)
        return layouts.getValue(DailyWidget.fit(layouts.keys, width, height))
            .apply(context, FrameLayout(context))
    }

    private fun View.text(id: Int) = findViewById<TextView>(id).text.toString()
}
