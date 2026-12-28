package dev.daily

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionTest {
    @Test
    fun `either cookie of a login counts`() {
        assertTrue(Session.hasLogin("da2=x; da3=a.b"))
        // The other one is gone after 15 minutes and comes back by itself.
        assertTrue(Session.hasLogin("_ga=1; __Secure-dast=c=="))
        assertTrue(Session.hasLogin("dast=c"))
    }

    @Test
    fun `a visitor has cookies but no login`() {
        assertFalse(Session.hasLogin(null))
        assertFalse(Session.hasLogin(""))
        assertFalse(Session.hasLogin("da2=x; das=y; mydast=1"))
        assertFalse(Session.hasLogin("da3=; __Secure-dast= "))
    }
}
