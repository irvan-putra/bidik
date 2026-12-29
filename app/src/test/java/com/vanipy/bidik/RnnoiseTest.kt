package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The native remover's Kotlin half, on a host where the library is not there.
 *
 * rnnoise itself is native code for Android ABIs, so it can only run on a phone - but the object
 * that wraps it is plain Kotlin, and the paths that matter when the library is missing are exactly
 * the ones a phone never takes: the whole class of bug where a copy built without the library
 * crashes instead of saying so. On this host System.loadLibrary fails, so these tests prove the
 * answers a copy without the library gives; on a phone the same test proves the opposite side.
 */
class RnnoiseTest {

    @Test
    fun everyEntryPointAgreesWithWhetherTheLibraryIsThere() {
        val frame = ShortArray(Rnnoise.FRAME)

        if (Rnnoise.available) {
            // A phone: a real handle comes back and can be freed again.
            val handle = Rnnoise.create()
            assertTrue("the remover handed out no handle though its library loaded", handle != 0L)
            Rnnoise.destroy(handle)
        } else {
            // A host: no library, so every entry point answers instead of crashing.
            assertEquals("create() invented a handle with no library", 0L, Rnnoise.create())
            assertEquals("process() did not refuse with no library", -1, Rnnoise.process(0L, frame))
            assertFalse("the library is reported as available on a host", Rnnoise.available)
        }
    }

    @Test
    fun aZeroHandleIsRefusedInsteadOfReachingTheNativeCode() {
        val frame = ShortArray(Rnnoise.FRAME)

        // Zero is what create() answers when it failed, and what a caller gets when the feature
        // could not start: it must never be passed to the native side.
        assertEquals("a zero handle was processed", -1, Rnnoise.process(0L, frame))
        Rnnoise.destroy(0L)
    }
}
