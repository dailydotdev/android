package dev.daily

import android.util.Base64
import android.util.Xml
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.IOException
import java.util.UUID

// Sends one direct message and hangs up. Messages never pass through the API:
// the web app talks to the chat server itself, and so does a reply typed on a
// push. That way it lands in the thread on the member's other devices too, and
// blocks apply as they do on the web.
object ChatMessage {
    sealed class Failure(message: String) : Exception(message) {
        // The login was not accepted.
        class Login : Failure("Not let in")

        // The other side blocked the member or turned messages off.
        class Refused : Failure("Sent back")

        // The connection closed or answered with something unexpected, before
        // the message went out.
        class Connection : Failure("No connection")

        // Or after it: no one can tell whether it arrived.
        class Unanswered : Failure("No answer")
    }

    data class Login(val jid: String, val token: String) {
        val localPart get() = jid.substringBefore('@')
        val domain get() = jid.substringAfter('@', "").substringBefore('/')
    }

    private const val TIMEOUT_MS = 25_000L
    private const val NORMAL_CLOSURE = 1000

    private val client by lazy { OkHttpClient() }

    suspend fun send(body: String, to: String, login: Login, server: String) {
        val connection = Connection(server)
        try {
            withTimeoutOrNull(TIMEOUT_MS) {
                connection.logIn(login)
                connection.deliver(body, to, "dm:${UUID.randomUUID()}", login.domain)
            } ?: throw Failure.Connection()
        } catch (failure: Failure.Connection) {
            throw if (connection.isMessageOut) Failure.Unanswered() else failure
        } finally {
            connection.close()
        }
    }

    fun escaped(text: String): String = text
        // XML has no way to write most control characters, escaped or not.
        .filter { it >= ' ' || it == '\n' || it == '\t' }
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    fun stanza(body: String, to: String, id: String): String =
        "<message xmlns=\"jabber:client\" to=\"${escaped(to)}\" type=\"chat\" id=\"$id\">" +
            "<body>${escaped(body)}</body>" +
            "<origin-id xmlns=\"urn:xmpp:sid:0\" id=\"$id\"/>" +
            "</message>"

    // The outermost element of a frame. The server sends one per frame.
    data class Frame(
        val name: String,
        val attributes: Map<String, String>,
        val children: Set<String>,
    ) {
        companion object {
            // Null when it is not a whole, plain element.
            fun parse(text: String): Frame? = try {
                read(text)
            } catch (_: XmlPullParserException) {
                null
            } catch (_: IOException) {
                null
            }

            private fun read(text: String): Frame? {
                val parser = Xml.newPullParser()
                // Prefixes are cut off below: a frame may lean on one that
                // another frame declared.
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                parser.setInput(text.reader())
                var frame: Frame? = null
                val children = mutableSetOf<String>()
                while (true) {
                    // Unlike `next`, says when there is a document type, which
                    // XMPP forbids and which could define entities.
                    when (parser.nextToken()) {
                        XmlPullParser.DOCDECL -> return null
                        XmlPullParser.END_DOCUMENT -> return frame?.copy(children = children)
                        XmlPullParser.START_TAG -> {
                            val name = parser.name.substringAfterLast(':')
                            if (frame == null) {
                                val attributes = (0 until parser.attributeCount)
                                    .associate { parser.getAttributeName(it) to parser.getAttributeValue(it) }
                                frame = Frame(name, attributes, emptySet())
                            } else {
                                children += name
                            }
                        }
                    }
                }
            }
        }
    }

    private class Connection(server: String) : WebSocketListener() {
        private val frames = Channel<String>(Channel.UNLIMITED)
        private val socket = client.newWebSocket(
            Request.Builder().url(server).header("Sec-WebSocket-Protocol", "xmpp").build(),
            this,
        )

        suspend fun logIn(login: Login) {
            val open = "<open xmlns=\"urn:ietf:params:xml:ns:xmpp-framing\"" +
                " to=\"${escaped(login.domain)}\" version=\"1.0\"/>"
            write(open)
            waitFor { it.name == "features" }

            val credentials = Base64.encodeToString(
                "\u0000${login.localPart}\u0000${login.token}".toByteArray(),
                Base64.NO_WRAP,
            )
            write("<auth xmlns=\"urn:ietf:params:xml:ns:xmpp-sasl\" mechanism=\"X-OAUTH2\">$credentials</auth>")
            if (waitFor { it.name == "success" || it.name == "failure" }.name != "success") {
                throw Failure.Login()
            }

            write(open)
            waitFor { it.name == "features" }
            write(
                "<iq xmlns=\"jabber:client\" type=\"set\" id=\"bind\">" +
                    "<bind xmlns=\"urn:ietf:params:xml:ns:xmpp-bind\"/></iq>",
            )
            val bound = waitFor { it.name == "iq" && it.attributes["id"] == "bind" }
            if (bound.attributes["type"] != "result") {
                throw Failure.Login()
            }
        }

        var isMessageOut = false
            private set

        suspend fun deliver(body: String, to: String, id: String, domain: String) {
            write(stanza(body, to, id))
            isMessageOut = true
            // The server takes one connection's stanzas in order, so its answer
            // to this says the message is through, or was sent back before it.
            write(
                "<iq xmlns=\"jabber:client\" type=\"get\" id=\"sent\" to=\"${escaped(domain)}\">" +
                    "<ping xmlns=\"urn:xmpp:ping\"/></iq>",
            )
            val answer = waitFor {
                (it.name == "iq" && it.attributes["id"] == "sent") ||
                    (it.name == "message" && it.attributes["id"] == id && it.attributes["type"] == "error")
            }
            if (answer.name == "message") {
                throw Failure.Refused()
            }
            socket.send("<close xmlns=\"urn:ietf:params:xml:ns:xmpp-framing\"/>")
        }

        // Lets what was written go out first.
        fun close() {
            if (!socket.close(NORMAL_CLOSURE, null)) {
                socket.cancel()
            }
        }

        private fun write(text: String) {
            if (!socket.send(text)) {
                throw Failure.Connection()
            }
        }

        private suspend fun waitFor(isMatch: (Frame) -> Boolean): Frame {
            while (true) {
                val frame = frames.receiveCatching().getOrNull()?.let(Frame::parse)
                    ?: throw Failure.Connection()
                if (isMatch(frame)) {
                    return frame
                }
                if (frame.name == "close" || frame.name == "error") {
                    throw Failure.Connection()
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            frames.trySend(text)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            frames.close()
            webSocket.close(NORMAL_CLOSURE, null)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            frames.close()
        }
    }
}
