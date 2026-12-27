package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/**
 * The teleprompter screen's guards for "the panel is not built yet".
 *
 * The overlay is placed and the buttons are relabelled from a few methods that
 * also run while the screen is still being built - a size change or a format
 * flip can arrive before the views exist. Each of those methods starts with a
 * guard for that, and every test so far built the screen first, so the guards
 * had only ever been seen taking their true branch.
 *
 * The state is reachable: build the activity without letting it start, and the
 * views do not exist yet. That is exactly the state a callback arrives in when
 * the phone reports a size or a rotation before the screen has finished
 * building.
 *
 * Only the overlay placement is here so far. The relabelling method shares its
 * name with the property setter behind it, so the compiler mangles the
 * function's name and reflection cannot reach it by the obvious one; that arm
 * needs a different way in.
 */
@RunWith(RobolectricTestRunner::class)
class TeleprompterUnbuiltPanelTest {

    /** An activity that exists but has never been created, so its views do not. */
    private fun unbuilt(): TeleprompterActivity =
        Robolectric.buildActivity(TeleprompterActivity::class.java).get()

    private fun <T> field(activity: TeleprompterActivity, name: String): T {
        val f = TeleprompterActivity::class.java.getDeclaredField(name)
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(activity) as T
    }

    private fun call(activity: TeleprompterActivity, name: String, vararg args: Any?) {
        val types = args.map {
            when (it) {
                is Int -> Int::class.javaPrimitiveType!!
                is Boolean -> Boolean::class.javaPrimitiveType!!
                else -> it!!::class.java
            }
        }.toTypedArray()
        val m = TeleprompterActivity::class.java.getDeclaredMethod(name, *types)
        m.isAccessible = true
        m.invoke(activity, *args)
    }

    @Test
    fun placingTheOverlayBeforeThePanelExistsDoesNothing() {
        val activity = unbuilt()

        call(activity, "applyOverlayGeometry", 120)

        assertEquals("an unbuilt screen has no overlay to place", 0, field<Int>(activity, "overlayOffsetX"))
    }

    /**
     * The width button's own path, which is also the call the screen makes with
     * no panel top to hand in: a width change arrives before the views exist.
     */
    @Test
    fun aWidthChangeBeforeTheButtonsExistPlacesNothing() {
        val activity = unbuilt()

        activity.cycleWidth()

        assertEquals("an unbuilt screen has no overlay to place", 0, field<Int>(activity, "overlayOffsetX"))
    }
}
