package dev.daily.watch

import android.content.res.Resources
import androidx.wear.watchface.complications.data.ComplicationText
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.LongTextComplicationData
import androidx.wear.watchface.complications.data.MonochromaticImageComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.SmallImageComplicationData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ComplicationTest {
    private val headline = Robolectric.buildService(HeadlineComplication::class.java).create().get()
    private val streak = Robolectric.buildService(StreakComplication::class.java).create().get()
    private val resources: Resources = headline.resources

    private fun ComplicationText?.read() = this?.getTextAt(resources, Instant.now())?.toString()

    @Test
    fun `Happening Now has the headline where there is room, and our badge`() {
        val long = headline.getPreviewData(ComplicationType.LONG_TEXT) as LongTextComplicationData
        assertEquals("Happening Now", long.title.read())
        assertEquals("The story developers are talking about right now", long.text.read())
        assertEquals(R.drawable.ic_badge, long.smallImage?.image?.resId)

        val short = headline.getPreviewData(ComplicationType.SHORT_TEXT) as ShortTextComplicationData
        assertEquals("Now", short.text.read())
        assertEquals(R.drawable.ic_badge, short.smallImage?.image?.resId)

        val image = headline.getPreviewData(ComplicationType.SMALL_IMAGE) as SmallImageComplicationData
        assertEquals(
            "Happening Now. The story developers are talking about right now",
            image.contentDescription.read(),
        )
        headline.getPreviewData(ComplicationType.MONOCHROMATIC_IMAGE) as MonochromaticImageComplicationData
        assertNull(headline.getPreviewData(ComplicationType.RANGED_VALUE))
    }

    @Test
    fun `the streak says how long and what today needs`() {
        val long = streak.getPreviewData(ComplicationType.LONG_TEXT) as LongTextComplicationData
        assertEquals("12 days", long.title.read())
        assertEquals("You're set for today", long.text.read())

        val short = streak.getPreviewData(ComplicationType.SHORT_TEXT) as ShortTextComplicationData
        assertEquals("12", short.text.read())
        assertEquals("Reading streak. 12 days. You're set for today", short.contentDescription.read())
    }
}
