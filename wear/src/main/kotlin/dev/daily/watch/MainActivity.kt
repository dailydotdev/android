package dev.daily.watch

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import dev.daily.shared.WatchLink

class MainActivity : ComponentActivity() {
    // Where something outside the app wants it to go, until it is there.
    private var request by mutableStateOf<Request?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // The system brings the app back to where it was, with an old intent.
        if (savedInstanceState == null) {
            request = requestIn(intent)
        }
        setContent {
            DailyTheme {
                App(daily.model, daily.speaker, request) { request = null }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request = requestIn(intent) ?: return
    }

    override fun onResume() {
        super.onResume()
        daily.model.open()
        daily.speaker.resume()
    }

    override fun onPause() {
        daily.speaker.leave()
        super.onPause()
    }

    private fun requestIn(intent: Intent): Request? {
        if (intent.getBooleanExtra(PLAYER, false)) {
            return Request.Player
        }
        // A tile can give an extra, but no data.
        val link = WatchLink.of(intent.data ?: intent.getStringExtra(LINK)?.toUri())
        return link?.let(Request::Link)
    }

    companion object {
        const val LINK = "link"
        const val PLAYER = "player"
    }
}

sealed interface Request {
    // Not a data class: the same link twice is two requests.
    class Link(val link: WatchLink) : Request

    data object Player : Request
}
