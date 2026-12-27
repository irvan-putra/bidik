package com.vanipy.bidik

import android.view.View
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The meter note before the panel exists.
 *
 * The render tests read the meter's words, and that reading has to answer
 * something even on a screen that has never been built - which is the state a
 * render helper reaches when it is asked about a screen that failed to come up.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterMeterNoteTest {

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun screen(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()

    @Test
    fun theMeterNoteAnswersBeforeThePanelExists() {
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).get()

        assertEquals("an unbuilt screen has no meter note", "", activity.meterNoteForTest())
        assertEquals(
            "an unbuilt screen has no meter running",
            false, activity.isMeterRunningForTest
        )
    }
}
