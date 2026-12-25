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

    /**
     * A context that answers no window service and no display.
     *
     * That is the state the window-metrics read fails in, and the one the
     * null-safe fallbacks in bands() and rotation() exist for. The crop must
     * come from the system dimens and the rotation must read as upright rather
     * than guess.
     */
    private class NoWindowContext(base: Context) : android.content.ContextWrapper(base) {
        override fun getSystemService(name: String): Any? =
            if (name == Context.WINDOW_SERVICE) null else super.getSystemService(name)

        override fun getDisplay(): android.view.Display? = null
    }

    @Test
    @Config(sdk = [34])
    fun aContextWithNoWindowServiceFallsBackToTheSystemDimens() {
        val bands = SystemBars.bands(NoWindowContext(context()))

        assertEquals(even(dimen("status_bar_height")), bands.topPx)
        // No display means upright, so the portrait navigation bar applies.
        assertEquals(even(dimen("navigation_bar_height")), bands.bottomPx)
    }

    @Test
    @Config(sdk = [34])
    fun aDimensionThePlatformDoesNotHaveIsZero() {
        // No such system dimen: the crop is nothing rather than a crash.
        assertEquals(0, SystemBars.resourceDimen(context(), "bidik_no_such_dimen") { 42 })
    }

    @Test
    @Config(sdk = [34])
    fun aDimensionReadThatFailsIsZero() {
        assertEquals(
            0,
            SystemBars.resourceDimen(context(), "status_bar_height") {
                throw IllegalStateException("the platform refused the read")
            }
        )
    }

    @Test
    fun bandsAreEvenAndNeverNegative() {
        assertEquals(24, SystemBars.even(25))
        assertEquals(24, SystemBars.even(24))
        assertEquals(0, SystemBars.even(-4))
        assertEquals(0, SystemBars.even(0))
    }
}
