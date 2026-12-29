package dev.daily

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.core.content.getSystemService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID

// Turns text into sound files, on the main thread as far as others can tell.
interface Speech {
    enum class Problem(@param:StringRes val message: Int) {
        NO_ENGINE(R.string.speech_no_engine),
        NO_VOICE(R.string.speech_no_voice),
        FAILED(R.string.speech_failed),
    }

    interface Listener {
        // In the order of the text. One that can't be read is left out.
        fun onPassage(file: File)

        // Nothing follows. With a problem, nothing came before it either.
        fun onDone(problem: Problem?)
    }

    // Answers after it returns, until it is closed. Closing deletes the files.
    fun read(passages: List<String>, listener: Listener): AutoCloseable
}

// The phone's own voice. It writes files rather than speak, as Android's
// speech can't be paused.
class SystemSpeech(private val context: Context) : Speech {
    override fun read(passages: List<String>, listener: Speech.Listener): AutoCloseable =
        Work(passages, listener)

    private inner class Work(passages: List<String>, listener: Speech.Listener) : AutoCloseable {
        private val scope = MainScope()
        private val folder = File(folder(context), UUID.randomUUID().toString())
        private var engine: TextToSpeech? = null

        init {
            scope.launch {
                val problem = speak(passages, listener)
                // Holds on to the engine's process for as long as it is open.
                disconnect()
                listener.onDone(problem)
            }
        }

        private suspend fun speak(passages: List<String>, listener: Speech.Listener): Speech.Problem? {
            val engine = connect() ?: return Speech.Problem.NO_ENGINE
            // The engine and the classifier are other processes, and slow ones.
            val hasVoice = withContext(Dispatchers.IO) {
                folder.mkdirs()
                setVoice(engine, passages.joinToString("\n").take(SAMPLE_LENGTH))
            }
            if (!hasVoice) {
                return Speech.Problem.NO_VOICE
            }

            // The engine turns down a text that reaches its limit.
            val texts = passages.flatMap { split(it, TextToSpeech.getMaxSpeechInputLength() - 1) }
            val results = Channel<File?>(Channel.UNLIMITED)
            engine.setOnUtteranceProgressListener(Results(results))
            scope.launch(Dispatchers.IO) {
                texts.forEachIndexed { index, text ->
                    ensureActive()
                    val queued = engine.synthesizeToFile(text, Bundle(), fileOf("$index"), "$index")
                    if (queued != TextToSpeech.SUCCESS) {
                        results.trySend(null)
                    }
                }
            }
            var count = 0
            repeat(texts.size) {
                results.receive()?.let { file ->
                    count += 1
                    listener.onPassage(file)
                }
            }
            return if (count == 0) Speech.Problem.FAILED else null
        }

        private suspend fun connect(): TextToSpeech? {
            val isReady = CompletableDeferred<Boolean>()
            val engine = TextToSpeech(context) { isReady.complete(it == TextToSpeech.SUCCESS) }
            this.engine = engine
            return engine.takeIf { withTimeoutOrNull(CONNECT_LIMIT_MS) { isReady.await() } == true }
        }

        private fun disconnect() {
            engine?.shutdown()
            engine = null
        }

        private fun fileOf(id: String) = File(folder, "$id.wav")

        override fun close() {
            scope.cancel()
            disconnect()
            folder.deleteRecursively()
        }

        // Called from the engine's threads.
        private inner class Results(private val results: Channel<File?>) : UtteranceProgressListener() {
            override fun onStart(id: String) = Unit

            override fun onDone(id: String) {
                // Some engines have nothing to say for a text of symbols only.
                results.trySend(fileOf(id).takeIf { it.length() > WAV_HEADER_LENGTH })
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String) {
                results.trySend(null)
            }

            override fun onStop(id: String, interrupted: Boolean) {
                results.trySend(null)
            }
        }
    }

    // The language is the text's, not the phone's: an English brief is not for
    // a French voice. The phone only has a say in the accent.
    private fun setVoice(engine: TextToSpeech, text: String): Boolean {
        val language = languageOf(text) ?: Locale.ENGLISH.language
        val locales = context.resources.configuration.locales
        val accent = (0 until locales.size()).map(locales::get).firstOrNull { it.language == language }
        // Below LANG_AVAILABLE are a voice the engine doesn't have, and one it
        // knows of but was never downloaded.
        return listOfNotNull(accent, Locale.forLanguageTag(language))
            .any { engine.setLanguage(it) >= TextToSpeech.LANG_AVAILABLE }
    }

    private fun languageOf(text: String): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) detectLanguage(text) else null

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun detectLanguage(text: String): String? {
        val classifier = context.getSystemService<TextClassificationManager>()?.textClassifier
        val result = classifier?.detectLanguage(TextLanguage.Request.Builder(text).build())
        if (result == null || result.localeHypothesisCount == 0) {
            return null
        }
        val locale = result.getLocale(0)
        // As a Locale, which spells some languages in its own way.
        return locale.toLocale().language
            .takeIf { it.isNotEmpty() && result.getConfidenceScore(locale) >= MIN_CONFIDENCE }
    }

    companion object {
        private const val CONNECT_LIMIT_MS = 10_000L
        private const val SAMPLE_LENGTH = 2000
        private const val MIN_CONFIDENCE = 0.5f
        private const val WAV_HEADER_LENGTH = 44L
        private val sentenceEnd = Regex("""[.!?]\s|[。！？]""")

        fun isAvailable(context: Context): Boolean = context.packageManager
            .queryIntentServices(Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE), 0)
            .isNotEmpty()

        // What was being read when the app died. False when there was nothing.
        fun deleteFiles(context: Context): Boolean =
            folder(context).let { it.exists() && it.deleteRecursively() }

        private fun folder(context: Context) = File(context.cacheDir, "briefing")

        // After a sentence if there is one, then after a word.
        fun split(text: String, limit: Int): List<String> {
            val parts = mutableListOf<String>()
            var rest = text.trim()
            while (rest.length > limit) {
                val start = rest.take(limit)
                val end = sentenceEnd.findAll(start).lastOrNull()?.range?.last?.plus(1)
                    ?: start.lastIndexOf(' ').takeIf { it > 0 }
                    // Never through the middle of an emoji.
                    ?: if (start.last().isHighSurrogate()) limit - 1 else limit
                parts += rest.take(end).trim()
                rest = rest.drop(end).trim()
            }
            return if (rest.isEmpty()) parts else parts + rest
        }
    }
}
