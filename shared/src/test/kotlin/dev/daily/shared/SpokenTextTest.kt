package dev.daily.shared

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenTextTest {
    @Test
    fun `Markdown becomes plain passages`() {
        val markdown = """
            ## Must know

            - **Node 26** is out, with [a faster `fetch`](https://example.com/a_b_c). [Read more](https://daily.dev/posts/x)
            1. Read *this* first
            ![chart](https://example.com/x.png)
            ---
            Keep snake_case_names and 2 * 3 * 4 alone
            Cuts p99 to <5 ms at >10k rps<br>
        """.trimIndent()

        assertEquals(
            listOf(
                "Must know",
                "Node 26 is out, with a faster fetch.",
                "Read this first",
                "Keep snake_case_names and 2 * 3 * 4 alone",
                "Cuts p99 to <5 ms at >10k rps",
            ),
            SpokenText.passages(markdown),
        )
    }

    @Test
    fun `a long text is cut after a sentence or between words, and nothing is lost`() {
        val text = "One sentence here. Another one that is longer than the first"
        val parts = SpokenText.parts(text, 30).map(text::substring)

        assertEquals("One sentence here.", parts[0])
        assertEquals(text, parts.joinToString(""))
        assertTrue(parts.all { it.length <= 30 })
        assertEquals(listOf(0 until 4), SpokenText.parts("Word", 30))
        assertEquals(listOf(0 until 3, 3 until 6, 6 until 7), SpokenText.parts("aaaaaaa", 3))
    }
}
