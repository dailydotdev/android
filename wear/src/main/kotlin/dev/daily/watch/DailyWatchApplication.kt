package dev.daily.watch

import android.app.Application
import android.content.Context

// The app's screens, its tile, its complications and what the phone sends all
// run in this one process and share these.
class DailyWatchApplication : Application() {
    val speaker by lazy { Speaker(this) }
    val model by lazy { WatchModel(this, WatchStore(this), PhoneLink(this), speaker) }
}

val Context.daily get() = applicationContext as DailyWatchApplication
