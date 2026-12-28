package dev.daily

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

// Plays a sample brief from adb, with the app open:
// `adb shell am broadcast -n dev.daily/.BriefReceiver -a play`, or `pause`,
// `resume`, `state`. Every change is logged to DailyBrief.
class BriefReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as DailyApplication
        val passages = if (intent.getBooleanExtra("german", false)) german else english
        app.brief.handle(
            JSONObject()
                .put("action", if (intent.action == "resume") "play" else intent.action)
                .put("id", intent.getStringExtra("id") ?: "sample")
                .put("title", "Briefing, sample")
                .put("passages", JSONArray(passages)),
        )
        val player = app.briefSession.session?.player
        Log.i(
            BriefPlayer.TAG,
            "${intent.action}: " + if (player == null) "no player" else {
                "passage ${player.currentMediaItemIndex + 1} of ${player.mediaItemCount} " +
                    "at ${player.currentPosition} ms, playback state ${player.playbackState}"
            },
        )
    }

    private companion object {
        val english = listOf(
            "Good morning. This is a sample briefing.",
            "First, a new version of Kotlin is out, with faster builds.",
            "Second, a popular package was found to steal tokens. Check your lock files.",
            "Third, a database moved to a new license, and the community made a fork.",
            "Also worth a look: how one team cut its cloud bill in half.",
            "That is all for today. Happy coding.",
        )
        val german = listOf(
            "Guten Morgen. Das ist ein Beispiel für ein Briefing.",
            "Zuerst: Eine neue Version von Kotlin ist da, und sie baut Projekte schneller.",
            "Das war alles für heute. Viel Spaß beim Programmieren.",
        )
    }
}
