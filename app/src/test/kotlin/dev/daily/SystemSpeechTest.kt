package dev.daily

import android.app.Application
import android.os.Looper
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Robolectric
import org.robolectric.shadows.ShadowTextToSpeech
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [26, 34])
class SystemSpeechTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val files = mutableListOf<File>()
    private val ends = mutableListOf<Speech.Problem?>()
    private val listener = object : Speech.Listener {
        override fun onPassage(file: File) {
            files += file
        }

        override fun onDone(problem: Speech.Problem?) {
            ends += problem
        }
    }
    private val engine get() = shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance())
    private val folder = File(app.cacheDir, "briefing")

    private fun settle() = repeat(20) {
        Thread.sleep(10)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun read(initial: Int, vararg passages: String): AutoCloseable {
        val reading = SystemSpeech(app).read(passages.toList(), listener)
        settle()
        engine.onInitListener.onInit(initial)
        settle()
        return reading
    }

    // The shadow engine writes no sound, so the file is made here.
    private fun say(id: String) {
        File(folder.listFiles()!!.single(), "$id.wav").writeBytes(ByteArray(100))
        engine.utteranceProgressListener.onDone(id)
        settle()
    }

    @Test
    fun `passages come one by one, without those that can't be read`() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val reading = read(TextToSpeech.SUCCESS, "One.", "…", "Three.")

        say("0")
        assertEquals(listOf("0.wav"), files.map(File::getName))
        assertEquals(0, ends.size)

        engine.utteranceProgressListener.onDone("1")
        say("2")
        assertEquals(listOf("0.wav", "2.wav"), files.map(File::getName))
        assertEquals(listOf<Speech.Problem?>(null), ends)
        assertTrue(engine.isShutdown)
        assertTrue(files.all(File::exists))

        reading.close()
        assertFalse(files.any(File::exists))
    }

    @Test
    fun `nothing is heard of it once closed`() {
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        val reading = read(TextToSpeech.SUCCESS, "One.", "Two.")
        engine.utteranceProgressListener.onDone("0")
        reading.close()
        settle()

        assertEquals(0, files.size + ends.size)
        assertTrue(engine.isShutdown)
        assertEquals(0, folder.list()?.size)
    }

    @Test
    fun `an engine that can't read says why`() {
        read(TextToSpeech.ERROR, "One.")
        assertEquals(listOf<Speech.Problem?>(Speech.Problem.NO_ENGINE), ends)
        assertTrue(engine.isShutdown)

        ends.clear()
        read(TextToSpeech.SUCCESS, "One.")
        assertEquals(listOf<Speech.Problem?>(Speech.Problem.NO_VOICE), ends)

        ends.clear()
        ShadowTextToSpeech.addLanguageAvailability(Locale.ENGLISH)
        read(TextToSpeech.SUCCESS, "One.")
        engine.utteranceProgressListener.onError("0", TextToSpeech.ERROR_SYNTHESIS)
        settle()
        assertEquals(listOf<Speech.Problem?>(Speech.Problem.FAILED), ends)
    }

    @Test
    fun `what a crash left behind goes`() {
        assertFalse(SystemSpeech.deleteFiles(app))
        File(folder, "old").mkdirs()
        assertTrue(SystemSpeech.deleteFiles(app))
        assertFalse(folder.exists())
    }
}
