package dev.daily

import android.app.Application
import android.os.Looper
import androidx.media3.common.Player
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Robolectric
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration

// With the real player, on what the fake one in BriefPlayerTest takes for
// granted.
@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [26, 34])
class BriefSessionTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val session = BriefSession(app)
    private var ended = 0
    private var failed = 0
    private val player: Player get() = session.session!!.player

    @Before
    fun setUp() {
        session.listener = object : BriefAudio.Listener {
            override fun onChanged() = Unit

            override fun onEnded() {
                ended += 1
            }

            override fun onFailed() {
                failed += 1
            }
        }
        assertTrue(session.open(BriefPlayer.Brief("a", "Briefing, a")))
    }

    @After
    fun tearDown() = session.close()

    // The player works on a thread of its own, which has to keep up.
    private fun settle(ms: Long = 200) = repeat((ms / STEP_MS).toInt()) {
        // Longer where only a few steps are left to catch up in.
        Thread.sleep(if (ms > 1_000) 5 else 50)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(STEP_MS))
    }

    // However busy the machine is.
    private fun settleUntil(isDone: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!isDone() && System.currentTimeMillis() < end) settle(STEP_MS)
    }

    private fun passage(name: String): File {
        val samples = 16_000
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(16_000).putInt(32_000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(samples * 2)
        return folder.newFile(name).apply { writeBytes(header.array() + ByteArray(samples * 2)) }
    }

    @Test
    fun `it plays, rather than ends, before the first passage`() {
        settle()

        assertTrue(session.isPlaying)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertEquals("Briefing, a", player.mediaMetadata.title)
        assertEquals("daily.dev", player.mediaMetadata.artist)
        assertEquals(0, ended + failed)
        assertEquals(BriefService::class.java.name, shadowOf(app).nextStartedService.component?.className)
    }

    @Test
    fun `next goes to a passage that is still to come, and plays it once it is there`() {
        session.add(passage("1.wav"))
        settle()
        assertEquals(0, player.currentMediaItemIndex)
        assertEquals(1_000L, player.duration)

        player.seekToNext()
        settle()
        assertEquals(1, player.currentMediaItemIndex)
        assertTrue(session.isPlaying)
        assertEquals(0, ended)

        session.add(passage("2.wav"))
        settle()
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(1_000L, player.duration)
        assertEquals(3, player.mediaItemCount)

        session.complete()
        settle()
        assertEquals(2, player.mediaItemCount)
        assertFalse(player.hasNextMediaItem())
        assertEquals(0, ended + failed)
    }

    @Test
    fun `it ends when nothing more comes`() {
        session.add(passage("1.wav"))
        player.seekToNext()
        session.complete()
        settleUntil { ended > 0 }

        assertEquals(1, ended)
        assertEquals(0, failed)
    }

    @Test
    fun `it waits at the end of a passage for the next one`() {
        session.add(passage("1.wav"))
        settleUntil { player.currentMediaItemIndex == 1 && player.playbackState == Player.STATE_BUFFERING }
        assertEquals(Player.STATE_BUFFERING, player.playbackState)
        assertEquals(0, ended)

        session.add(passage("2.wav"))
        settleUntil { player.playbackState == Player.STATE_READY }
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(Player.STATE_READY, player.playbackState)

        session.complete()
        settle(3_000)
        assertEquals(1, ended)
        assertEquals(0, failed)
    }

    @Test
    fun `it is patient with a slow voice, up to a point`() {
        settle(30_000)
        assertTrue(session.isPlaying)
        assertEquals(0, ended + failed)

        settle(40_000)
        // Once is enough for BriefPlayer, which then closes it.
        assertTrue(failed > 0)
    }

    @Test
    fun `a file that is not sound fails`() {
        session.add(folder.newFile("1.wav").apply { writeText("not sound") })
        settle()

        assertEquals(1, failed)
        assertEquals(0, ended)
    }

    @Test
    fun `a stop from outside ends it`() {
        player.stop()
        settle()

        assertEquals(1, ended)
    }

    @Test
    fun `a passage can be paused, and goes on from there`() {
        session.add(passage("1.wav"))
        settle(500)
        session.pause()
        settle()
        val position = player.currentPosition
        assertTrue(position in 1..999)
        assertFalse(session.isPlaying)
        settle(2_000)
        assertEquals(position, player.currentPosition)

        session.play()
        settle(100)
        assertTrue(session.isPlaying)
        assertTrue(player.currentPosition > position)
    }

    @Test
    fun `an end does not reach the brief that came after it`() {
        player.stop()
        session.open(BriefPlayer.Brief("b", "Briefing, b"))
        settle()

        assertEquals(0, ended)
        assertTrue(session.isPlaying)
    }

    @Test
    fun `a paused brief stays when Android stops the service`() {
        session.onServiceStarted()
        shadowOf(app).clearStartedServices()
        session.pause()
        session.onServiceGone()
        assertNotNull(session.session)
        assertNull(shadowOf(app).nextStartedService)

        session.play()
        assertTrue(session.isPlaying)
        assertNotNull(shadowOf(app).nextStartedService)
    }

    private companion object {
        const val STEP_MS = 50L
    }
}
