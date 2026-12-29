package dev.daily

import android.util.Log
import org.json.JSONObject
import java.io.File

// What a brief is heard through: a playlist of its passages.
interface BriefAudio {
    interface Listener {
        // It may have started or paused: the member, a headset, a phone call.
        fun onChanged()

        fun onEnded()

        fun onFailed()
    }

    var listener: Listener?

    // Also while it waits for a passage.
    val isPlaying: Boolean

    // Starts to play, and waits for passages. False, with nothing changed,
    // when Android does not let the app play now.
    fun open(brief: BriefPlayer.Brief): Boolean

    fun add(passage: File)

    // No passage follows: only now can it end.
    fun complete()

    fun play()

    fun pause()

    fun close()
}

// Reads a briefing out loud. The page sends the passages; from there the lock
// screen, headphones and the page all drive the same player, and the page is
// told of every change. Main thread only.
class BriefPlayer(
    private val speech: Speech,
    private val audio: BriefAudio,
    private val onProblem: (Speech.Problem) -> Unit,
) : BriefAudio.Listener, Speech.Listener {
    data class Brief(val id: String, val title: String)

    // A paused brief keeps its id; with none there is nothing to go on with.
    data class State(val id: String?, val isPlaying: Boolean)

    var onState: ((State) -> Unit)? = null
    val state: State get() = State(brief?.id, brief != null && audio.isPlaying)

    private var brief: Brief? = null
    private var reading: AutoCloseable? = null
    private var reported = state

    init {
        audio.listener = this
    }

    fun handle(message: JSONObject) {
        when (message.optString("action")) {
            "play" -> play(message)
            "pause" -> audio.pause()
            "state" -> report()
        }
    }

    private fun play(message: JSONObject) {
        val id = message.optString("id")
        if (id.isEmpty()) {
            return
        }
        if (id == brief?.id) {
            // Already playing, so the page asking is behind.
            if (audio.isPlaying) report() else audio.play()
            return
        }
        val texts = message.optJSONArray("passages")
        val passages = (0 until (texts?.length() ?: 0)).map { texts?.optString(it).orEmpty() }
            .filter(String::isNotBlank)
        if (passages.isEmpty()) {
            return
        }

        // Set first, as opening already tells of changes.
        val previous = brief
        val next = Brief(id, message.optString("title").ifEmpty { "Your briefing" })
        brief = next
        if (!audio.open(next)) {
            brief = previous
            report()
            return
        }
        reading?.close()
        reading = speech.read(passages, this)
        onChanged()
    }

    fun finish() {
        if (brief == null) {
            return
        }
        brief = null
        audio.close()
        reading?.close()
        reading = null
        onChanged()
    }

    override fun onPassage(file: File) = audio.add(file)

    override fun onDone(problem: Speech.Problem?) {
        if (problem == null) audio.complete() else fail(problem)
    }

    override fun onChanged() {
        if (state != reported) report()
    }

    override fun onEnded() = finish()

    override fun onFailed() = fail(Speech.Problem.FAILED)

    private fun fail(problem: Speech.Problem) {
        finish()
        onProblem(problem)
    }

    private fun report() {
        reported = state
        if (BuildConfig.DEBUG) {
            Log.i(TAG, reported.toString())
        }
        onState?.invoke(reported)
    }

    companion object {
        const val TAG = "DailyBrief"
    }
}
