package dev.daily

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = android.app.Application::class, sdk = [34])
class ReportTest {
    @Test
    fun `values fit what Firebase takes`() {
        val bundle = Report.bundleOf(
            arrayOf("ms" to 12, "online" to true, "reason" to "x".repeat(300), "webview" to null),
        )

        assertEquals(12L, bundle.getLong("ms"))
        assertEquals("true", bundle.getString("online"))
        assertEquals(100, bundle.getString("reason")?.length)
        assertFalse(bundle.containsKey("webview"))
    }
}
