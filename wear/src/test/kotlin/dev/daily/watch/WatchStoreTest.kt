package dev.daily.watch

import dev.daily.shared.WatchHeadline
import dev.daily.shared.WatchPost
import dev.daily.shared.WatchPublicFeed
import dev.daily.shared.WatchSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WatchStoreTest {
    // A new one each time, as after the process ended.
    private val store get() = WatchStore(RuntimeEnvironment.getApplication())

    @Test
    fun `it keeps what the watch needs offline`() {
        assertNull(store.feed)
        assertNull(store.snapshot)
        assertEquals(emptyList<String>(), store.savedIds)

        val post = WatchPost("p1", "p-1", "Title", "TLDR", "Squad", 3, null)
        val feed = WatchPublicFeed(listOf(WatchHeadline("h1", Instant.EPOCH, post)), listOf(post))
        store.setFeed(feed, at = 1_800_000_000_000)
        store.snapshot = WatchSnapshot.signedOut
        store.savedIds = (1..250).map(Int::toString)

        assertEquals(feed, store.feed)
        assertEquals(1_800_000_000_000, store.feedAt)
        assertEquals(WatchSnapshot.signedOut, store.snapshot)
        assertEquals(200, store.savedIds.size)
        assertEquals("250", store.savedIds.last())
    }
}
