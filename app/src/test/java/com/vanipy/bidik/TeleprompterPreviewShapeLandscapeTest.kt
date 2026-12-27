package com.vanipy.bidik

import android.view.Gravity
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The preview's shape on a screen that is wider than it is tall.
 *
 * The screen sizes the preview from the camera's own frame so what he sees is
 * what is recorded. The portrait arm is covered; the landscape one - where the
 * sensor frame and the screen agree, so the preview fills the height and keeps
 * the frame's own shape - had never run, because every test so far came up in
 * portrait.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "land")
class TeleprompterPreviewShapeLandscapeTest {

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    @Test
    fun aLandscapeScreenFillsTheHeightAndKeepsTheFramesShape() {
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        val dm = activity.resources.displayMetrics
        assertEquals(
            "this test needs a landscape screen",
            true, dm.widthPixels >= dm.heightPixels
        )

        val apply = TeleprompterActivity::class.java
            .getDeclaredMethod("applyPreviewShape", CameraSizes.Size::class.java)
        apply.isAccessible = true
        apply.invoke(activity, CameraSizes.Size(1920, 1080))

        val preview: android.view.View = field(activity, "previewView")
        val params = preview.layoutParams
        assertNotNull("the preview was given no shape", params)
        val lp = params as FrameLayout.LayoutParams
        assertEquals(
            "a landscape preview must be as wide as the frame's shape makes it",
            (dm.heightPixels.toLong() * 1920 / 1080).toInt(), lp.width
        )
        assertEquals(
            "a landscape preview must fill the height",
            FrameLayout.LayoutParams.MATCH_PARENT, lp.height
        )
        assertEquals("the preview must sit centred", Gravity.CENTER, lp.gravity)
    }
}
