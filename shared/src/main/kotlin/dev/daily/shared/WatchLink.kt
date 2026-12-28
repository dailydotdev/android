package dev.daily.shared

import android.net.Uri

// Where something outside the watch app opens it: a complication, the tile, or
// the phone for a push that is tapped on the watch.
sealed interface WatchLink {
    // Post slug or id.
    data class Post(val post: String) : WatchLink

    data class Brief(val id: String, val isListening: Boolean) : WatchLink

    data object Today : WatchLink

    val uri: Uri
        get() {
            val builder = Uri.Builder().scheme(SCHEME)
            when (this) {
                is Post -> builder.authority(POST).appendPath(post)
                is Brief -> {
                    builder.authority(BRIEF).appendPath(id)
                    if (isListening) builder.appendQueryParameter(LISTEN, "1")
                }
                Today -> builder.authority(TODAY)
            }
            return builder.build()
        }

    companion object {
        private const val SCHEME = "dailywatch"
        private const val POST = "post"
        private const val BRIEF = "brief"
        private const val TODAY = "today"
        private const val LISTEN = "listen"

        fun of(uri: Uri?): WatchLink? {
            if (uri?.scheme != SCHEME) {
                return null
            }
            return when (uri.host) {
                POST -> uri.lastPathSegment?.let(::Post)
                BRIEF -> uri.lastPathSegment?.let { Brief(it, uri.getQueryParameter(LISTEN) == "1") }
                TODAY -> Today
                else -> null
            }
        }

        // What a push opens on the watch. `action` is null for a tap on the
        // push itself; the other buttons don't open an app.
        fun of(push: PushDetails, action: PushAction?): WatchLink? {
            if (action != null && !action.opensApp) {
                return null
            }
            val target = push.targetId
            if (push.category == PushCategory.BRIEFING && target != null) {
                return Brief(target, isListening = action == PushAction.LISTEN)
            }
            // `dailydev://posts/<slug>` has the first segment where a host goes.
            val link = push.link?.let(Uri::parse)?.takeIf(Uri::isHierarchical) ?: return null
            val segments = listOfNotNull(link.host.takeIf { link.scheme == "dailydev" }) + link.pathSegments
            return segments.takeIf { it.size == 2 && it[0] == "posts" }?.let { Post(it[1]) }
        }
    }
}
