package com.vanipy.bidik

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ForegroundGateTest {
    @After fun reset() { ForegroundGate.foreground = true }

    @Test
    fun workerMakesNoProgressInTheBackgroundAndResumesInTheForeground() {
        val done = AtomicInteger()
        ForegroundGate.foreground = false
        val t = Thread {
            repeat(50) { ForegroundGate.await(sleepMs = 10); done.incrementAndGet() }
        }
        t.start()
        Thread.sleep(400)
        assertEquals("work must pause in the background", 0, done.get())
        ForegroundGate.foreground = true
        t.join(5000)
        assertEquals(50, done.get())
    }

    @Test
    fun foregroundCostsNothing() {
        val start = System.nanoTime()
        repeat(10_000) { ForegroundGate.await() }
        assertTrue((System.nanoTime() - start) < 1_000_000_000L)
    }
}
