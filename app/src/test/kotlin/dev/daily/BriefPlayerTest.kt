package dev.daily

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = android.app.Application::class, sdk = [34])
class BriefPlayerTest {
    private val speech = FakeSpeech()
    private val audio = FakeAudio()
    private val states = mutableListOf<BriefPlayer.State>()
    private val problems = mutableListOf<Speech.Problem>()
    private lateinit var player: BriefPlayer

    @Before
    fun setUp() {
        player = BriefPlayer(speech, audio, problems::add)
        player.onState = states::add
    }

    private fun play(id: String, vararg passages: String = arrayOf("One.", "Two.")) = player.handle(
        JSONObject().put("action", "play").put("id", id).put("title", "Briefing, $id")
            .put("passages", JSONArray(passages.toList())),
    )

    private fun send(action: String) = player.handle(JSONObject().put("action", action))

    private fun playing(id: String) = BriefPlayer.State(id, isPlaying = true)
    private fun paused(id: String) = BriefPlayer.State(id, isPlaying = false)
    private val nothing = BriefPlayer.State(null, isPlaying = false)

    @Test
    fun `playing reads the passages and says so before the first is ready`() {
        play("a", "One.", " ", "Two.")

        assertEquals(listOf("One.", "Two."), speech.readings.single().passages)
        assertEquals("Briefing, a", audio.brief?.title)
        assertEquals(listOf(playing("a")), states)
    }

    @Test
    fun `passages join the playlist as they get ready, and end it only when all are there`() {
        play("a")
        val reading = speech.readings.single()

        reading.listener.onPassage(File("1"))
        assertEquals(listOf(File("1")), audio.passages)
        assertFalse(audio.isComplete)
        assertEquals(playing("a"), player.state)

        reading.listener.onPassage(File("2"))
        reading.listener.onDone(null)
        assertEquals(listOf(File("1"), File("2")), audio.passages)
        assertTrue(audio.isComplete)
        assertFalse(reading.isClosed)
    }

    @Test
    fun `a paused brief keeps its id, and playing it again goes on`() {
        play("a")
        send("pause")
        play("a")

        assertEquals(listOf(playing("a"), paused("a"), playing("a")), states)
        assertEquals(1, speech.readings.size)
        assertEquals(1, audio.opened)
    }

    @Test
    fun `a pause from the lock screen reaches the page once`() {
        play("a")
        audio.pause()
        audio.listener?.onChanged()

        assertEquals(listOf(playing("a"), paused("a")), states)
    }

    @Test
    fun `a page that is behind is told again`() {
        play("a")
        play("a")

        assertEquals(listOf(playing("a"), playing("a")), states)
        assertEquals(1, audio.opened)
    }

    @Test
    fun `state always answers`() {
        send("state")
        play("a")
        send("state")

        assertEquals(listOf(nothing, playing("a"), playing("a")), states)
    }

    @Test
    fun `another brief takes over`() {
        play("a")
        play("b", "Three.")

        assertTrue(speech.readings.first().isClosed)
        assertEquals(listOf("Three."), speech.readings.last().passages)
        assertFalse(speech.readings.last().isClosed)
        assertEquals("b", audio.brief?.id)
        assertEquals(playing("b"), states.last())
    }

    @Test
    fun `the end leaves nothing behind`() {
        play("a")
        audio.listener?.onEnded()

        assertEquals(listOf(playing("a"), nothing), states)
        assertNull(audio.brief)
        assertTrue(speech.readings.single().isClosed)

        play("a")
        assertEquals(playing("a"), states.last())
        assertEquals(2, speech.readings.size)
    }

    @Test
    fun `text that can't be read ends with a message`() {
        play("a")
        speech.readings.single().listener.onDone(Speech.Problem.NO_VOICE)

        assertEquals(listOf(Speech.Problem.NO_VOICE), problems)
        assertEquals(nothing, states.last())
        assertTrue(speech.readings.single().isClosed)
    }

    @Test
    fun `sound that can't be played ends with a message`() {
        play("a")
        audio.listener?.onFailed()

        assertEquals(listOf(Speech.Problem.FAILED), problems)
        assertEquals(nothing, states.last())
    }

    @Test
    fun `when Android refuses, what was there stays`() {
        play("a")
        send("pause")
        audio.canOpen = false
        play("b")

        assertEquals(paused("a"), states.last())
        assertFalse(speech.readings.single().isClosed)
    }

    @Test
    fun `messages without a brief to read are ignored`() {
        play("", "One.")
        play("a", " ")
        player.handle(JSONObject().put("action", "play").put("id", "a"))
        player.handle(JSONObject().put("action", "dance"))
        send("pause")

        assertEquals(emptyList<BriefPlayer.State>(), states)
        assertEquals(0, audio.opened)
    }

    private class FakeSpeech : Speech {
        class Reading(val passages: List<String>, val listener: Speech.Listener) : AutoCloseable {
            var isClosed = false

            override fun close() {
                isClosed = true
            }
        }

        val readings = mutableListOf<Reading>()

        override fun read(passages: List<String>, listener: Speech.Listener): AutoCloseable =
            Reading(passages, listener).also(readings::add)
    }

    // Tells of every change at once, as the real player does.
    private class FakeAudio : BriefAudio {
        override var listener: BriefAudio.Listener? = null
        override var isPlaying = false
            private set(value) {
                field = value
                listener?.onChanged()
            }
        var canOpen = true
        var opened = 0
        var brief: BriefPlayer.Brief? = null
        val passages = mutableListOf<File>()
        var isComplete = false

        override fun open(brief: BriefPlayer.Brief): Boolean {
            if (!canOpen) {
                return false
            }
            opened += 1
            this.brief = brief
            passages.clear()
            isComplete = false
            isPlaying = true
            return true
        }

        override fun add(passage: File) {
            passages += passage
        }

        override fun complete() {
            isComplete = true
        }

        override fun play() {
            isPlaying = true
        }

        override fun pause() {
            isPlaying = false
        }

        override fun close() {
            brief = null
            isPlaying = false
        }
    }
}
