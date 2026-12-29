package dev.daily

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechTest {
    @Test
    fun `a text within the limit is left alone`() {
        assertEquals(listOf("One. Two."), SystemSpeech.split(" One. Two. ", 9))
        assertEquals(emptyList<String>(), SystemSpeech.split("  ", 9))
    }

    @Test
    fun `a long text is cut after a sentence, or else after a word`() {
        assertEquals(
            listOf("One two. Three.", "Four five six", "seven"),
            SystemSpeech.split("One two. Three. Four five six seven", 16),
        )
        assertEquals(listOf("一二。", "三四五"), SystemSpeech.split("一二。三四五", 4))
    }

    @Test
    fun `a text without either is cut, but never through an emoji`() {
        val parts = SystemSpeech.split("abc😀def", 4)

        assertEquals("abc😀def", parts.joinToString(""))
        assertEquals("abc", parts.first())
        assertTrue(parts.all { it.length <= 4 })
    }
}
