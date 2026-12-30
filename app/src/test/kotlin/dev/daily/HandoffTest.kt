package dev.daily

import android.net.Uri
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = android.app.Application::class, sdk = [34])
class HandoffTest {
    private var now = 1_000L
    private lateinit var prefs: Prefs
    private lateinit var handoff: Handoff

    @Before
    fun setUp() {
        prefs = Prefs(ApplicationProvider.getApplicationContext())
        prefs.pendingHandoff = null
        handoff = Handoff(prefs) { now }
    }

    private fun back(fragment: String): Uri =
        "https://daily.dev/android/session#$fragment".toUri()

    @Test
    fun `what is pending is known by its label until it ends`() {
        assertNull(handoff.pendingPurpose)

        handoff.begin(Handoff.Purpose.Migration)
        assertEquals("update", handoff.pendingPurpose?.label)

        handoff.begin(Handoff.Purpose.SignIn("github"))
        assertEquals("github", handoff.pendingPurpose?.label)

        handoff.cancel()
        assertNull(handoff.pendingPurpose)
    }

    @Test
    fun `the browser learns the challenge and never the verifier`() {
        val start = handoff.begin(Handoff.Purpose.Migration)
        val result = handoff.finish(back("code=abc&push=1"))!!

        assertEquals(Handoff.challengeOf(result.verifier), start.getQueryParameter("challenge"))
        assertFalse(start.toString().contains(result.verifier))
        assertEquals(Handoff.Purpose.Migration, result.purpose)
        assertEquals("abc", result.code)
        assertTrue(result.hadPush)
    }

    @Test
    fun `the challenge is the one the API computes`() {
        // RFC 7636, appendix B.
        assertEquals(
            "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
            Handoff.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"),
        )
    }

    @Test
    fun `a link the app did not ask for is ignored`() {
        assertNull(handoff.finish(back("code=abc")))
    }

    @Test
    fun `an answer counts once`() {
        handoff.begin(Handoff.Purpose.Migration)
        handoff.finish(back("code=abc"))

        assertNull(handoff.finish(back("code=abc")))
    }

    @Test
    fun `an old or canceled request is over`() {
        handoff.begin(Handoff.Purpose.Migration)
        now += 16 * 60 * 1000
        assertNull(handoff.finish(back("code=abc")))

        handoff.begin(Handoff.Purpose.Migration)
        handoff.cancel()
        assertNull(handoff.finish(back("code=abc")))
    }

    @Test
    fun `coming back signed out carries no code`() {
        handoff.begin(Handoff.Purpose.Migration)
        val result = handoff.finish(back("error=signed-out"))!!

        assertNull(result.code)
        assertTrue(result.isSignedOut)
        assertFalse(result.hadPush)
    }

    @Test
    fun `a failure is not a signed-out member`() {
        handoff.begin(Handoff.Purpose.Migration)
        val result = handoff.finish(back("error=failed"))!!

        assertNull(result.code)
        assertFalse(result.isSignedOut)
    }

    @Test
    fun `a sign-in survives the app being closed meanwhile`() {
        val start = handoff.begin(Handoff.Purpose.SignIn("github"), "company")
        assertEquals("github", start.getQueryParameter("provider"))
        assertEquals("company", start.getQueryParameter("intent"))

        val result = Handoff(prefs) { now }.finish(back("code=abc"))!!
        assertEquals(Handoff.Purpose.SignIn("github"), result.purpose)
    }

    @Test
    fun `a page that strayed into the app goes back to the browser once`() {
        val start = handoff.begin(Handoff.Purpose.SignIn("github"), "company")
        val strayed = Handoff.returning(start).buildUpon().appendQueryParameter("done", "1").build()

        val again = handoff.resume(strayed)!!
        assertEquals("$start&done=1", again.toString())
        assertNull(handoff.resume(strayed))

        assertEquals("abc", handoff.finish(back("code=abc"))!!.code)
    }

    @Test
    fun `a page of another request does not go back to the browser`() {
        val old = handoff.begin(Handoff.Purpose.SignIn("github"))
        handoff.begin(Handoff.Purpose.SignIn("github"))
        assertNull(handoff.resume(old))

        val current = handoff.begin(Handoff.Purpose.SignIn("github"))
        assertNull(handoff.resume(current.buildUpon().authority("evil.com").build()))
        handoff.cancel()
        assertNull(handoff.resume(current))
    }

    @Test
    fun `every request has a verifier of its own`() {
        handoff.begin(Handoff.Purpose.Migration)
        val first = handoff.finish(back("code=a"))!!.verifier
        handoff.begin(Handoff.Purpose.Migration)

        assertNotEquals(first, handoff.finish(back("code=a"))!!.verifier)
    }

    @Test
    fun `only the return page of our hosts is a return`() {
        assertTrue(handoff.isReturn(back("code=a")))
        assertFalse(handoff.isReturn("https://evil.com/android/session#code=a".toUri()))
        assertFalse(handoff.isReturn("https://daily.dev/android/sessions".toUri()))
    }
}
