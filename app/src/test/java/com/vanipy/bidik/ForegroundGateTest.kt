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

    @Test
    fun anInterruptedWorkerLeavesTheWaitInsteadOfHoldingTheThread() {
        // The export workers are threads that get interrupted when the work is
        // cancelled. A gate that swallowed the interrupt and kept sleeping would
        // hold that thread alive for as long as the app was in the background.
        ForegroundGate.foreground = false
        val returned = java.util.concurrent.atomic.AtomicBoolean(false)
        val t = Thread {
            ForegroundGate.await(sleepMs = 5_000)
            returned.set(true)
        }
        t.start()
        Thread.sleep(200)
        t.interrupt()
        t.join(2_000)
        assertTrue("await must return when its worker is interrupted", returned.get())
        ForegroundGate.foreground = true
    }

    @Test
    fun anExportHoldingTheServiceKeepsTheWorkerMovingInTheBackground() {
        // Since 0.1.17 an export runs in a foreground service, so the app being
        // in the background is no reason to pause its decoder. This is the arm
        // where the gate passes without the app being on screen.
        ForegroundGate.foreground = false
        ExportService.keepAlive = true
        try {
            val start = System.nanoTime()
            ForegroundGate.await(sleepMs = 5_000)
            assertTrue(
                "an export holding the service must not make the worker wait",
                (System.nanoTime() - start) < 1_000_000_000L
            )
        } finally {
            ExportService.keepAlive = false
            ForegroundGate.foreground = true
        }
    }
}
