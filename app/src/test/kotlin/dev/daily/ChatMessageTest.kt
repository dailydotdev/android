package dev.daily

import android.app.Application
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class ChatMessageTest {
    private val login = ChatMessage.Login("a_b1@chat.daily.dev/phone", "secret")

    // A chat server as far as one message needs it.
    private inner class ChatServer(
        private val token: String = "secret",
        private val onMessage: (WebSocket, ChatMessage.Frame) -> Unit = { _, _ -> },
    ) : WebSocketListener() {
        val received = CopyOnWriteArrayList<String>()
        private var isLoggedIn = false

        override fun onMessage(webSocket: WebSocket, text: String) {
            received += text
            val frame = ChatMessage.Frame.parse(text)!!
            when (frame.name) {
                "open" -> {
                    webSocket.send("<open xmlns='urn:ietf:params:xml:ns:xmpp-framing' version='1.0'/>")
                    webSocket.send("<stream:features><${if (isLoggedIn) "bind" else "mechanisms"}/></stream:features>")
                }
                "auth" -> {
                    val sent = String(Base64.getDecoder().decode(text.substringAfter('>').substringBefore('<')))
                    isLoggedIn = sent == "\u0000a_b1\u0000$token"
                    webSocket.send(if (isLoggedIn) "<success/>" else "<failure><not-authorized/></failure>")
                }
                "iq" -> {
                    // News of others comes in between.
                    webSocket.send("<presence from='x@y'/>")
                    webSocket.send("<iq type='result' id='${frame.attributes["id"]}'/>")
                }
                "message" -> onMessage(webSocket, frame)
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }
    }

    private fun send(chat: ChatServer): MockWebServer = MockWebServer().also { server ->
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(chat).addHeader("Sec-WebSocket-Protocol", "xmpp").build(),
        )
        server.start()
        server.use {
            runBlocking { ChatMessage.send("Hi <b> & 👋", "t1@chat.daily.dev", login, it.url("/ws").toString()) }
        }
    }

    @Test
    fun `logs in, sends the message once and waits for the server to have it`() {
        val chat = ChatServer()
        val server = send(chat)

        assertEquals("xmpp", server.takeRequest().headers["Sec-WebSocket-Protocol"])
        assertEquals(
            listOf("open", "auth", "open", "iq", "message", "iq"),
            chat.received.map { ChatMessage.Frame.parse(it)!!.name }.filter { it != "close" },
        )
        val message = chat.received.single { it.startsWith("<message") }
        assertTrue(message, "to=\"t1@chat.daily.dev\" type=\"chat\" id=\"dm:" in message)
        assertTrue(message, "<body>Hi &lt;b&gt; &amp; 👋</body>" in message)
    }

    @Test
    fun `a wrong token is a login failure and nothing is sent`() {
        val chat = ChatServer(token = "other")
        assertThrows(ChatMessage.Failure.Login::class.java) { send(chat) }
        assertTrue(chat.received.none { it.startsWith("<message") })
    }

    @Test
    fun `a message sent back is refused`() {
        val chat = ChatServer { socket, frame ->
            socket.send("<message type='error' id='${frame.attributes["id"]}'><error/></message>")
        }
        assertThrows(ChatMessage.Failure.Refused::class.java) { send(chat) }
    }

    @Test
    fun `a connection that drops, or a server that hangs up, is not success`() {
        // The message was out by then, and may have arrived.
        assertThrows(ChatMessage.Failure.Unanswered::class.java) { send(ChatServer { socket, _ -> socket.cancel() }) }
        assertThrows(ChatMessage.Failure.Unanswered::class.java) {
            send(ChatServer { socket, _ -> socket.send("<close/>") })
        }
        assertThrows(ChatMessage.Failure.Connection::class.java) {
            runBlocking { ChatMessage.send("x", "y", login, "ws://127.0.0.1:1/ws") }
        }
    }

    @Test
    fun `the login is read from the address`() {
        assertEquals("a_b1", login.localPart)
        assertEquals("chat.daily.dev", login.domain)
    }

    @Test
    fun `text cannot break out of the message`() {
        val stanza = ChatMessage.stanza("</body><x/> & \"hi\"\u0000\n👋", "a@b", "dm:1")
        assertTrue(stanza, "<body>&lt;/body&gt;&lt;x/&gt; &amp; &quot;hi&quot;\n👋</body>" in stanza)
        val frame = ChatMessage.Frame.parse(stanza)!!
        assertEquals("message", frame.name)
        assertEquals(setOf("body", "origin-id"), frame.children)
    }

    @Test
    fun `reads a prefixed frame, and nothing that is broken or defines entities`() {
        assertEquals("features", ChatMessage.Frame.parse("<stream:features><mechanisms/></stream:features>")?.name)
        assertNull(ChatMessage.Frame.parse("<open"))
        assertNull(ChatMessage.Frame.parse(""))
        assertNull(ChatMessage.Frame.parse("<!DOCTYPE a [<!ENTITY b \"c\">]><a>&b;</a>"))
    }
}
