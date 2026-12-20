package com.vanipy.bidik

import android.content.Context
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplay

/**
 * SystemBars: the two bands the encoder crops out when the "system bars
 * hidden" option is on. The values must be even (H.264 needs an even frame
 * height) and the bottom band must be dropped in landscape, where the
 * navigation bar moves to a side and cropping would eat real content.
 */
@RunWith(RobolectricTestRunner::class)
class SystemBarsTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun dimen(name: String): Int {
        val id = context().resources.getIdentifier(name, "dimen", "android")
        return if (id == 0) 0 else context().resources.getDimensionPixelSize(id)
    }

    private fun even(v: Int): Int = if (v < 0) 0 else v - (v % 2)

    @Test
    @Config(sdk = [34])
    fun theModernPathReportsEvenBands() {
        val bands = SystemBars.bands(context())

        assertTrue("a negative band: ${bands.topPx}", bands.topPx >= 0)
        assertTrue("a negative band: ${bands.bottomPx}", bands.bottomPx >= 0)
        assertEquals(0, bands.topPx % 2)
        assertEquals(0, bands.bottomPx % 2)
    }

    @Test
    @Config(sdk = [29])
    fun theLegacyPathUsesTheSystemDimens() {
        val bands = SystemBars.bands(context())

        assertEquals(even(dimen("status_bar_height")), bands.topPx)
        assertEquals(even(dimen("navigation_bar_height")), bands.bottomPx)
        assertEquals(0, bands.topPx % 2)
        assertEquals(0, bands.bottomPx % 2)
    }

    @Test
    @Config(sdk = [29])
    fun landscapeKeepsNoBottomBand() {
        shadowOf(ShadowDisplay.getDefaultDisplay()).setRotation(Surface.ROTATION_90)

        val bands = SystemBars.bands(context())

        assertEquals("landscape cropped a bottom band that is not there", 0, bands.bottomPx)
        assertEquals(even(dimen("status_bar_height")), bands.topPx)
    }
}
