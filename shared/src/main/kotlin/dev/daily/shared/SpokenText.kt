package dev.daily.shared

// Turns a briefing's Markdown into passages to show and to read out loud.
object SpokenText {
    private val rules = listOf(
        Regex("""!\[[^\]]*]\([^)]*\)""") to "", // images
        Regex("""\[Read more]\([^)]*\)""") to "", // ends every briefing item
        Regex("""\[([^\]]*)]\([^)]*\)""") to "$1", // links keep their words
        Regex("""</?[A-Za-z][^>]*>""") to "", // tags, not "<5 ms and >3x"
        Regex("""^\s*(#{1,6}|[-*+]|>|\d+\.)\s+""") to "",
        Regex("""(\*\*|__|`)""") to "",
        Regex("""(?<!\w)[*_](\S[^*_]*)[*_](?!\w)""") to "$1",
    )

    fun passages(markdown: String): List<String> =
        markdown.lines().map(::plain).filter { it.any(Char::isLetterOrDigit) }

    private fun plain(line: String): String =
        rules.fold(line) { text, (pattern, replacement) -> text.replace(pattern, replacement) }.trim()

    // Where to cut a text the speech engine takes only so much of, as the
    // start of each part: after a sentence if there is one, or else a word.
    fun parts(text: String, limit: Int): List<IntRange> {
        val parts = mutableListOf<IntRange>()
        var start = 0
        while (text.length - start > limit) {
            val window = text.substring(start, start + limit)
            val cut = listOf(window.lastIndexOf(". ") + 1, window.lastIndexOf(' '))
                .firstOrNull { it > limit / 2 } ?: limit
            parts += start until start + cut
            start += cut
        }
        parts += start until text.length
        return parts
    }
}
