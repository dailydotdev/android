package dev.daily

import android.content.Intent
import androidx.core.net.toUri

// Finds the link in what another app shared. Any app can send anything here,
// so nothing in it is trusted.
object SharedLink {
    // No real address is longer, and the system refuses to pass on one that is
    // much longer.
    private const val MAX_LENGTH = 8_192

    private val start = Regex("https?://", RegexOption.IGNORE_CASE)

    private const val WRAPPING = "<>\"'“”‘’,;"

    // Ends a sentence rather than a link that is a part of one.
    private const val TRAILING = "$WRAPPING.:!?*。，、！？"
    private val brackets = mapOf(')' to '(', ']' to '[', '}' to '{')

    fun from(intent: Intent): String? =
        text(intent, Intent.EXTRA_TEXT)?.let(::firstLink)
            ?: text(intent, Intent.EXTRA_SUBJECT)?.let(::firstLink)

    // Some apps send a sentence with the link in it rather than a link.
    fun firstLink(text: String): String? {
        val words = text.split(Regex("""[\s\p{Z}]+""")).filter(String::isNotEmpty)
        // A link by itself is right as it is, whatever it ends in.
        words.singleOrNull()?.trim { it in WRAPPING }
            ?.takeIf { start.matchesAt(it, 0) && "](" !in it && isWebLink(it) }
            ?.let { return it }
        // It can come right after a bracket, or a title and a colon.
        return words
            .mapNotNull { word -> start.find(word)?.let { word.substring(it.range.first) } }
            .filter { it.length <= MAX_LENGTH }
            // The two halves of a Markdown link.
            .map { word -> withoutTail(word.substringBefore("](")) }
            .firstOrNull(::isWebLink)
    }

    // A bracket that was opened in the link is a part of it.
    private fun withoutTail(link: String): String {
        var end = link.length
        while (end > 0) {
            val last = link[end - 1]
            val open = brackets[last]
            val rest = link.substring(0, end)
            val isExtra = last in TRAILING || (open != null && rest.count { it == last } > rest.count { it == open })
            if (!isExtra) break
            end -= 1
        }
        return link.substring(0, end)
    }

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
