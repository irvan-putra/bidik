package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The duration reading's pure half. A retriever that refuses a file hands
 * back nothing at all (run 51529889832: setDataSource failed on a still
 * image), and one that opens a container without a duration hands back no
 * value either. Both are the same answer to the caller: no clip to sample.
 */
@RunWith(RobolectricTestRunner::class)
class LoopSamplerDurationTest {

    @Test
    fun aDurationTheRetrieverWillNotGiveIsNull() {
        assertNull(LoopSampler.parseDurationMs(null))
    }

    @Test
    fun aDurationThatIsNotANumberIsNull() {
        // A container can carry a duration field the platform cannot parse.
        assertNull(LoopSampler.parseDurationMs(""))
        assertNull(LoopSampler.parseDurationMs("unknown"))
    }

    @Test
    fun aDurationInMillisecondsComesBackAsAWholeNumber() {
        assertEquals(4_250L, LoopSampler.parseDurationMs("4250"))
        assertEquals(0L, LoopSampler.parseDurationMs("0"))
    }
}
