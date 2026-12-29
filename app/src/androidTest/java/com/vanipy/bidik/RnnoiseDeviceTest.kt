package com.vanipy.bidik

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The native remover's zero-handle guard, on a phone where its library is there.
 *
 * The JVM test proves the answers a copy without the library gives; it cannot prove this side,
 * because on a host the library is absent and the "is it available" check short-circuits before the
 * handle is ever looked at. On a phone the library loads, so a zero handle is the state that matters:
 * it is what create() answers when it fails, and it must never reach the native code.
 */
@RunWith(AndroidJUnit4::class)
class RnnoiseDeviceTest {

    @Test
    fun aZeroHandleIsRefusedOnAPhoneToo() {
        assertTrue("the remover's library is not loaded on this device", Rnnoise.available)

        val frame = ShortArray(Rnnoise.FRAME)
        assertEquals("a zero handle was processed", -1, Rnnoise.process(0L, frame))
        // And freeing zero is harmless: it is what a caller holds when create() failed.
        Rnnoise.destroy(0L)
    }
}
