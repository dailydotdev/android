package dev.daily

import android.content.Intent
import androidx.core.net.toUri

// Finds the link in what another app shared. Any app can send anything here,
// so nothing in it is trusted.
object SharedLink {
    // No real address is longer, and the system refuses to pass on one that is
    // much longer.
    private const val MAX_LENGTH = 8_192

    private const val WRAPPING = "<>\"'“”‘’,;"

    fun from(intent: Intent): String? =
        text(intent, Intent.EXTRA_TEXT)?.let(::firstLink)
            ?: text(intent, Intent.EXTRA_SUBJECT)?.let(::firstLink)

    // Some apps send a sentence with the link in it rather than a link.
    fun firstLink(text: String): String? = text.splitToSequence(Regex("""[\s\p{Z}]+"""))
        .map { word -> word.trim { it in WRAPPING } }
        .firstOrNull(::isWebLink)

    fun isWebLink(value: String): Boolean {
        if (value.length > MAX_LENGTH) {
            return false
        }
        val uri = value.toUri()
        return Config.isWeb(uri) && uri.host.orEmpty().contains('.')
    }

    // Extras of a class this app does not have throw when they are read.
    private fun text(intent: Intent, name: String): String? = try {
        intent.getCharSequenceExtra(name)?.toString()
    } catch (_: RuntimeException) {
        null
    }
}
