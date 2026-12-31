package dev.daily

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

class Prefs(context: Context) {
    private val store: SharedPreferences =
        context.getSharedPreferences("shell", Context.MODE_PRIVATE)

    var hasLaunched: Boolean
        get() = store.getBoolean("has_launched", false)
        set(value) = store.edit { putBoolean("has_launched", value) }

    // Unlike the above, a member has seen the app, not just its process ran.
    var hasOpened: Boolean
        get() = store.getBoolean("has_opened", false)
        set(value) = store.edit { putBoolean("has_opened", value) }

    // The one-time move out of the old, Chrome-based app.
    var migrationAttemptsLeft: Int
        get() = store.getInt("migration_attempts_left", 0)
        set(value) = store.edit(commit = true) { putInt("migration_attempts_left", value) }

    // Push was on in the old app; turn it on here once we know the member.
    var shouldOptInToPush: Boolean
        get() = store.getBoolean("should_opt_in_to_push", false)
        set(value) = store.edit { putBoolean("should_opt_in_to_push", value) }

    // Who is signed in, as the page last said.
    var memberId: String?
        get() = store.getString("member_id", null)
        set(value) = store.edit { putString("member_id", value) }

    // The last work whose text went out, in case it is started over.
    var sentWork: String?
        get() = store.getString("sent_work", null)
        set(value) = store.edit(commit = true) { putString("sent_work", value) }

    // Push is to be off, and OneSignal has not been told yet.
    var shouldOptOutOfPush: Boolean
        get() = store.getBoolean("should_opt_out_of_push", false)
        set(value) = store.edit { putBoolean("should_opt_out_of_push", value) }

    // Survives the process: signing in can take a while in the browser.
    var pendingHandoff: String?
        get() = store.getString("pending_handoff", null)
        set(value) = store.edit(commit = true) { putString("pending_handoff", value) }
}
