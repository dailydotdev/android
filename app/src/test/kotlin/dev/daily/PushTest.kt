package dev.daily

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config as Robolectric

// OneSignal is never started here, so everything asked of it throws, as it does
// on a phone where it takes too long.
@RunWith(RobolectricTestRunner::class)
@Robolectric(application = Application::class, sdk = [34])
class PushTest {
    private val prefs = Prefs(ApplicationProvider.getApplicationContext())

    @Test
    fun `push counts as off when OneSignal is not ready`() {
        assertFalse(runBlocking { Push.isOn(prefs) })
    }

    @Test
    fun `turning push off is kept for the next start`() {
        prefs.shouldOptInToPush = true

        Push.turnOff(prefs)
        // Goes through the same queue, so the above is done by then.
        runBlocking { Push.isOn(prefs) }

        assertFalse(prefs.shouldOptInToPush)
        assertTrue(prefs.shouldOptOutOfPush)
    }

    @Test
    fun `push from the old app is still to be brought over`() {
        val report = Report(ApplicationProvider.getApplicationContext())
        prefs.shouldOptInToPush = true

        Push.identify("u1", prefs, report)
        runBlocking { Push.isOn(prefs) }

        assertTrue(prefs.shouldOptInToPush)
    }
}
