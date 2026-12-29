package dev.daily

import android.app.Application
import android.webkit.CookieManager
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class ReaderApiTest {
    private val server = MockWebServer()
    private val store = CookieManager.getInstance()
    private val asked = mutableListOf<String>()

    // What the page does while the API is thinking.
    private var meanwhile: () -> Unit = {}
    private var renewed = "da3=new"
    private val loginTakenAway = "dast="

    @Before
    fun setUp() {
        store.removeAllCookies(null)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val cookies = request.headers["Cookie"].orEmpty()
                asked += request.url.encodedPath
                meanwhile()
                return when {
                    request.url.encodedPath == "/boot" ->
                        MockResponse.Builder().addHeader("Set-Cookie", "$renewed; Path=/").body("{}").build()
                    "da3=new" in cookies -> MockResponse(body = """{"data":{"ok":true}}""")
                    else -> MockResponse(body = """{"errors":[{"extensions":{"code":"UNAUTHENTICATED"}}]}""")
                }
            }
        }
        server.start()
        ReaderApi.url = server.url("/").toString()
    }

    @After
    fun tearDown() {
        ReaderApi.url = BuildConfig.API_URL
        store.removeAllCookies(null)
        server.close()
    }

    private fun set(cookie: String) = store.setCookie(ReaderApi.url, cookie)

    private fun ask() = runBlocking { ReaderApi.request("{ ok }") }

    @Test
    fun `only the session's own cookies tell who is signed in`() {
        assertEquals(setOf("da3=a.b=", "__Secure-dast=c"), ReaderApi.session("_ga=1; da3=a.b=; da2=x; __Secure-dast=c"))
        assertEquals(emptySet<String>(), ReaderApi.session("_ga=1; mydast=2"))
    }

    @Test
    fun `there is a session only with one of its cookies`() {
        assertFalse(ReaderApi.hasSession())
        set("_ga=1")
        set("dast=")
        assertFalse(ReaderApi.hasSession())
        set("da3=old")
        assertTrue(ReaderApi.hasSession())
    }

    @Test
    fun `an expired session is renewed, whatever the page's analytics do meanwhile`() {
        set("da3=old")
        var visits = 0
        meanwhile = { set("_ga=${visits++}") }

        assertTrue(ask().getBoolean("ok"))
        assertEquals(listOf("/graphql", "/boot", "/graphql"), asked)
    }

    @Test
    fun `a session that cannot be renewed is asked about once`() {
        set("dast=gone")
        renewed = loginTakenAway
        assertThrows(ReaderApi.Failure.SignedOut::class.java) { ask() }
        assertTrue(ReaderApi.isSignedOut())
        val count = asked.size
        assertThrows(ReaderApi.Failure.SignedOut::class.java) { ask() }
        assertEquals(count, asked.size)

        set("da3=new")
        assertFalse(ReaderApi.isSignedOut())
        assertTrue(ask().getBoolean("ok"))
    }

    @Test
    fun `a renewal that fails at the API does not sign the member out`() {
        set("dast=good")
        renewed = "other=1"
        assertThrows(ReaderApi.Failure.Temporary::class.java) { ask() }
        assertFalse(ReaderApi.isSignedOut())

        renewed = "da3=new"
        assertTrue(ask().getBoolean("ok"))
    }

    @Test
    fun `someone who signs in meanwhile is not signed out by the old answer`() {
        set("dast=gone")
        renewed = loginTakenAway
        // During the last question, after the renewal.
        meanwhile = { if (asked.size == 3) set("da3=new") }

        assertThrows(ReaderApi.Failure.Temporary::class.java) { ask() }
        assertFalse(ReaderApi.isSignedOut())
        assertTrue(ask().getBoolean("ok"))
    }
}
