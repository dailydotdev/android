package dev.daily.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.daily.shared.StreakSnapshot
import dev.daily.shared.WatchBrief
import dev.daily.shared.WatchHeadline
import dev.daily.shared.WatchPost
import dev.daily.shared.WatchPublicFeed
import dev.daily.shared.WatchSnapshot
import java.time.Instant
import java.time.temporal.ChronoUnit

// Stands in for a phone, for an emulator without one:
// adb shell am broadcast -n dev.daily/dev.daily.watch.SampleReceiver --es state signed_in
// The other states are `due`, `streak_off` and `signed_out`. `headlines` puts
// made-up ones in the store, for a picture of the tile once the app is restarted.
class SampleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val now = Instant.now()
        val signedIn = WatchSnapshot(
            memberId = "sample",
            posts = titles.mapIndexed { index, (title, source) ->
                WatchPost(
                    id = "sample$index",
                    post = "sample$index",
                    title = title,
                    summary = "What the post says in a few sentences, so there is something to read. " +
                        "It goes on for a while, as a real TLDR does, and ends here.",
                    source = source,
                    readTime = index + 2,
                    publishedAt = now.minus(index * 3L, ChronoUnit.HOURS),
                )
            },
            savedIds = setOf("sample1"),
            streak = StreakSnapshot(12, now, weekStart = 1),
            brief = WatchBrief(
                id = "brief",
                title = "Your presidential briefing for today",
                passages = listOf(
                    "Must know",
                    "Node 26 is out, with a faster fetch and a new test runner.",
                    "Good to know",
                    "A new Kotlin release makes builds of large projects twice as fast.",
                ),
                createdAt = now,
            ),
        )
        if (intent.getStringExtra("state") == "headlines") {
            val headlines = signedIn.posts.map { WatchHeadline(it.id, now, it) }
            WatchStore(context).setFeed(WatchPublicFeed(headlines, signedIn.posts), System.currentTimeMillis())
            return
        }
        val snapshot = when (intent.getStringExtra("state")) {
            "signed_out" -> WatchSnapshot.signedOut
            "due" -> signedIn.copy(streak = StreakSnapshot(12, now.minus(1, ChronoUnit.DAYS), weekStart = 1))
            "streak_off" -> signedIn.copy(streak = null, brief = null)
            else -> signedIn
        }
        // The same way as from the phone.
        context.daily.model.receive(WatchSnapshot.unpack(snapshot.pack()))
    }

    private companion object {
        val titles = listOf(
            "The boring way to scale Postgres to a billion rows" to "Pragmatic Dev",
            "Kotlin coroutines, explained with a coffee shop" to "Android Weekly",
            "Why we moved off microservices, two years later" to "The New Stack",
            "CSS anchor positioning is finally everywhere" to "web.dev",
            "A tour of io_uring for people in a hurry" to "Systems Corner",
        )
    }
}
