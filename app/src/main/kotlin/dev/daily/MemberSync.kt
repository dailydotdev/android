package dev.daily

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

// Copies what the member's session can see to where the system shows it
// outside the app: when a page opens and again when the app is left, after
// reading. Signing out clears it.
class MemberSync(private val context: Context, private val onSignedOut: () -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val isWanted = AtomicBoolean()
    private val isRunning = AtomicBoolean()

    fun run() {
        // Asked again mid-run: the member may have just changed.
        isWanted.set(true)
        if (!isRunning.compareAndSet(false, true)) {
            return
        }
        scope.launch {
            try {
                while (isWanted.getAndSet(false)) {
                    sync()
                }
            } finally {
                isRunning.set(false)
            }
            // Asked between the last look and the line above.
            if (isWanted.get()) run()
        }
    }

    private suspend fun sync() {
        step { WidgetSync.publish(context, orEmpty(WidgetSync.signedOut) { WidgetSync.load() }) }
        step { (context as DailyApplication).watchSync.run() }
        (context as DailyApplication).restoreKey.sync()
    }

    // Signed out is an answer: there is nothing to show.
    private suspend fun <T> orEmpty(empty: T, load: suspend () -> T): T = try {
        load()
    } catch (_: ReaderApi.Failure.SignedOut) {
        onSignedOut()
        empty
    }

    // Offline or refused: what is there still stands, and the rest goes on.
    private suspend fun step(work: suspend () -> Unit) = try {
        work()
    } catch (error: ReaderApi.Failure) {
        Log.i(TAG, "Not synced: ${error.message}")
    }

    private companion object {
        const val TAG = "DailySync"
    }
}
