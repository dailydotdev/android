package dev.daily.shared

import android.content.Context
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SaveQueueTest {
    private val store = RuntimeEnvironment.getApplication().getSharedPreferences("saves", Context.MODE_PRIVATE)

    // A new one each time, as after the process ended.
    private val queue get() = SaveQueue(store)

    private fun drain(memberId: String = "u1"): List<List<String>> = runBlocking {
        val sent = mutableListOf<List<String>>()
        queue.drain(memberId) { sent += it }
        sent
    }

    @Test
    fun `saves wait for the API and are sent once`() {
        queue.add("u1", "p1")
        queue.add("u1", "p2")
        queue.add("u1", "p1")

        assertThrows(IOException::class.java) {
            runBlocking { queue.drain("u1") { throw IOException("Offline") } }
        }
        assertEquals(listOf(listOf("p1", "p2")), drain())
        assertEquals(emptyList<List<String>>(), drain())
    }

    @Test
    fun `many go in batches`() {
        (1..23).forEach { queue.add("u1", "p$it") }
        assertEquals(listOf(10, 10, 3), drain().map { it.size })
    }

    @Test
    fun `one that comes in during a request is not lost`() = runBlocking {
        queue.add("u1", "p1")
        val sent = mutableListOf<String>()
        val drained = queue.drain("u1") {
            if (sent.isEmpty()) queue.add("u1", "p2")
            sent += it
        }
        assertEquals(listOf("p1", "p2"), sent)
        assertEquals(sent, drained)
        assertEquals(emptyList<String>(), queue.drain("u1") { })
        assertTrue(queue.isEmpty)
    }

    @Test
    fun `the next member does not get them`() {
        queue.add("u1", "p1")
        queue.add("u2", "p2")
        assertEquals(listOf(listOf("p2")), drain("u2"))
        assertEquals(emptyList<List<String>>(), drain("u1"))

        queue.add("u2", "p3")
        queue.clear()
        assertEquals(emptyList<List<String>>(), drain("u2"))
    }
}
