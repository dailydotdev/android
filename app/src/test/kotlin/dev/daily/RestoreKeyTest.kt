package dev.daily

import android.app.Application
import android.webkit.CookieManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class RestoreKeyTest {
    @get:Rule
    val files = TemporaryFolder()

    // A phone's one key, by what it was made from.
    private class FakeKeys(var key: String? = null) : RestoreKey.Keys {
        override var isSupported = true
        var canClear = true
        var onCreate: suspend () -> Unit = {}
        var onClear: suspend () -> Unit = {}
        val signed = mutableListOf<JSONObject>()

        override suspend fun create(options: String): String {
            onCreate()
            key = options
            return "made of $options"
        }

        override suspend fun sign(options: String): String? {
            signed += JSONObject(options)
            return key?.let { "signed by $it" }
        }

        override suspend fun clear() {
            onClear()
            if (!canClear) throw RestoreKey.Keys.Failure("busy")
            key = null
        }
    }

    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private var status = 200
    private val outcomes = mutableListOf<String>()
    private val keys = FakeKeys()
    private lateinit var marker: File
    private val url get() = server.url("/").toString()
    private val cookies get() = CookieManager.getInstance()

    @Before
    fun setUp() {
        cookies.removeAllCookies(null)
        marker = File(files.root, "restore_key")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                val path = request.url.encodedPath
                val answer = MockResponse.Builder()
                return when {
                    path.endsWith("-options") -> answer.body("{\"challenge\":\"$path\"}")
                    path.endsWith("/sign-in") && status == 200 ->
                        answer.addHeader("Set-Cookie", "dast=new; Path=/; HttpOnly").body("{}")
                    else -> answer.code(status).body("{}")
                }.build()
            }
        }
        server.start()
    }

    @After
    fun tearDown() = server.close()

    // As the app is after a restart.
    private fun app(limitMs: Long = 10_000) =
        RestoreKey(keys, marker, { outcome, _ -> outcomes += outcome }, url, limitMs, limitMs)

    private fun signIn(session: String) = cookies.setCookie(url, "dast=$session")

    private fun signOut() = cookies.removeAllCookies(null)

    private val paths get() = requests.map { it.url.encodedPath.substringAfterLast('/') }

    @Test
    fun `a member who is signed in gets one key`() = runBlocking {
        signIn("a")
        val app = app()
        app.sync()
        app.sync()
        app().sync()

        assertEquals(listOf("register-options", "register"), paths)
        assertEquals(listOf("created"), outcomes)
        requests.forEach {
            assertEquals("dast=a", it.headers["Cookie"])
            assertEquals("https://daily.dev", it.headers["Origin"])
        }
        assertEquals("made of ${keys.key}", requests.last().body?.utf8())
        assertFalse(marker.readText().contains("a="))
    }

    @Test
    fun `only the session goes out, whatever other cookies there are`() = runBlocking {
        signIn("a")
        cookies.setCookie(url, "ref=café")
        app().sync()

        assertEquals(listOf("created"), outcomes)
        requests.forEach { assertEquals("dast=a", it.headers["Cookie"]) }
    }

    @Test
    fun `another session gets a key of its own`() = runBlocking {
        val app = app()
        signIn("a")
        app.sync()
        signIn("b")
        app.sync()

        assertEquals(listOf("created", "created"), outcomes)
        assertEquals("dast=b", requests.last().headers["Cookie"])
    }

    @Test
    fun `a key that was not registered is made again after a restart`() = runBlocking {
        signIn("a")
        status = 500
        val app = app()
        app.sync()
        app.sync()
        assertEquals(listOf("not_created"), outcomes)

        status = 200
        app().sync()
        assertEquals(listOf("not_created", "created"), outcomes)
    }

    @Test
    fun `signing out takes the key along`() = runBlocking {
        val app = app()
        signIn("a")
        app.sync()
        signOut()
        app.sync()

        assertNull(keys.key)
        assertFalse(marker.exists())
        // The same session does not come back, but another one may.
        signIn("a")
        app.sync()
        assertEquals(listOf("created", "created"), outcomes)
    }

    @Test
    fun `a key that would not go never signs in and goes later`() = runBlocking {
        signIn("a")
        app().sync()
        signOut()
        keys.canClear = false
        app().sync()
        assertFalse(app().restore())
        assertEquals(2, requests.size)

        keys.canClear = true
        assertFalse(app().restore())
        assertNull(keys.key)
        assertFalse(marker.exists())
    }

    @Test
    fun `a new phone is signed in and makes a key of its own`() = runBlocking {
        keys.key = "old phone"
        val app = app()
        // The page before the key is used must not lose it.
        app.sync()

        assertTrue(app.restore())
        assertEquals("dast=new", cookies.getCookie(url))
        assertEquals("signed by old phone", requests.last().body?.utf8())
        assertNull(requests.last().headers["Cookie"])
        assertNull(requests.last().headers["Origin"])
        assertEquals("daily.dev", keys.signed.first().getString("rpId"))

        app.sync()
        assertEquals(listOf("signed_in", "created"), outcomes)
        assertFalse(keys.key == "old phone")
    }

    @Test
    fun `who has no key does not wait for the API`() = runBlocking {
        assertFalse(app().restore())
        assertTrue(requests.isEmpty())
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun `who is signed in stays who they are`() = runBlocking {
        keys.key = "someone else"
        signIn("a")

        assertFalse(app().restore())
        assertEquals("dast=a", cookies.getCookie(url))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `opening the app does not wait for a key in the making`() = runBlocking {
        signIn("a")
        val app = app()
        val isAsked = CompletableDeferred<Unit>()
        val mayGoOn = CompletableDeferred<Unit>()
        keys.onCreate = {
            isAsked.complete(Unit)
            mayGoOn.await()
        }
        val sync = launch(Dispatchers.Default) { app.sync() }
        isAsked.await()

        assertEquals(false, withTimeoutOrNull(1_000) { app.restore() })
        mayGoOn.complete(Unit)
        sync.join()
    }

    @Test
    fun `the first page does not wait for a phone that never answers`() = runBlocking {
        signIn("a")
        app().sync()
        signOut()
        keys.onClear = { awaitCancellation() }

        assertEquals(false, withTimeoutOrNull(5_000) { app(limitMs = 50).restore() })
        assertEquals(listOf("created", "failed"), outcomes)
        // Still to be cleared.
        assertTrue(marker.exists())
    }

    @Test
    fun `a key that never gets made does not hold up the rest`() = runBlocking {
        signIn("a")
        keys.onCreate = { awaitCancellation() }
        val app = app(limitMs = 500)

        assertEquals(Unit, withTimeoutOrNull(5_000) { app.sync() })
        assertEquals(listOf("not_synced"), outcomes)
        // Nor is what comes after: signing out clears whatever there may be.
        signOut()
        app.sync()
        assertFalse(marker.exists())
    }

    @Test
    fun `a key that ended is dropped, any other trouble leaves it`() = runBlocking {
        keys.key = "old phone"
        status = 500
        assertFalse(app().restore())
        assertEquals("old phone", keys.key)

        status = 400
        assertFalse(app().restore())
        assertEquals("old phone", keys.key)

        status = 401
        assertFalse(app().restore())
        assertNull(keys.key)
        assertNull(cookies.getCookie(url))
        assertEquals(listOf("failed", "failed", "refused"), outcomes)
    }

    @Test
    fun `nothing happens on a phone too old for keys`() = runBlocking {
        keys.isSupported = false
        signIn("a")
        app().sync()
        signOut()
        assertFalse(app().restore())

        assertTrue(requests.isEmpty())
        assertFalse(marker.exists())
    }
}
