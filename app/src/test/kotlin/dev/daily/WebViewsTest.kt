package dev.daily

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewsTest {
    private fun agent(chrome: String) = "Mozilla/5.0 (Linux; Android 11; Pixel 5; wv) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Version/4.0 $chrome Mobile Safari/537.36"

    @Test
    fun `the site starts from Chrome 94 on`() {
        assertTrue(WebViews.isTooOld(agent("Chrome/61.0.3163.98")))
        assertTrue(WebViews.isTooOld(agent("Chrome/93.0.4577.82")))
        assertFalse(WebViews.isTooOld(agent("Chrome/94.0.4606.50")))
        assertFalse(WebViews.isTooOld(agent("Chrome/143.0.0.0")))
    }

    @Test
    fun `one that does not say its version is let through`() {
        assertFalse(WebViews.isTooOld(""))
        assertFalse(WebViews.isTooOld(agent("Chrome/")))
        assertFalse(WebViews.isTooOld("DailyAndroid/29"))
    }
}
