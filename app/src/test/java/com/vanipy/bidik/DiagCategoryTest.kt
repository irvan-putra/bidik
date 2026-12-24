package com.vanipy.bidik

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * The closed set of error categories, and the one detail the sanitizer lets
 * through verbatim.
 *
 * The category is what reaches the export, so every arm matters: a new failure
 * that lands in the wrong bucket sends the next reading of the log after the
 * wrong cause, and a bucket that keeps exception text would put a host name or a
 * page id in a file that is meant to carry neither.
 */
@RunWith(RobolectricTestRunner::class)
class DiagCategoryTest {

    @Test
    fun theUrlChecksAreNamedBeforeTheExceptionType() {
        assertEquals("dns_resolution_failed", DiagLog.errorCategory(RuntimeException("host does not resolve: example")))
        assertEquals("private_address_blocked", DiagLog.errorCategory(RuntimeException("host resolves to a private address: example")))
        assertEquals("cgnat_address_blocked", DiagLog.errorCategory(RuntimeException("host resolves to a cgnat address: example")))
        assertEquals("ula_address_blocked", DiagLog.errorCategory(RuntimeException("host resolves to a ula address: example")))
        assertEquals("page_load_failed_or_timed_out", DiagLog.errorCategory(RuntimeException("page load failed or timed out: example")))
        assertEquals("invalid_url_host", DiagLog.errorCategory(RuntimeException("no host: example")))
    }

    @Test
    fun theExceptionTypesEachHaveTheirOwnCategory() {
        assertEquals("out_of_memory", DiagLog.errorCategory(OutOfMemoryError("no room")))
        assertEquals("dns_resolution_failed", DiagLog.errorCategory(UnknownHostException("example")))
        assertEquals("network_timeout", DiagLog.errorCategory(SocketTimeoutException("slow")))
        assertEquals("io_error", DiagLog.errorCategory(IOException("gone")))
        assertEquals("operation_failed", DiagLog.errorCategory(RuntimeException("anything else")))
    }

    @Test
    fun anErrorWithNoMessageStillGetsACategory() {
        // getMessage() is null on plenty of real throwables; the mapping must not
        // fall over on the way to "operation_failed".
        assertEquals("operation_failed", DiagLog.errorCategory(RuntimeException()))
    }

    @Test
    fun theBusyDetailIsKeptAndAnythingElseIsOmitted() {
        assertEquals("already in progress", DiagLog.sanitize("already in progress"))
        assertEquals("[details omitted]", DiagLog.sanitize("host=example.com page=42"))
    }

    @Test
    fun aTimedLineGetsItsClockAndAnUntimedOneIsLeftAlone() {
        val raw = """{"ts":"2026-12-24T09:15:03.250+07:00","stage":"record"}"""
        val timed = DiagLog.timedLine(raw)
        // The clock is formatted in the machine's own zone, so the assertion is
        // about the shape and the rest of the line, not a fixed hour: this test
        // passed here and failed on CI because I had written the Jakarta hour
        // into it.
        assertTrue("a line with a timestamp carries a clock in front: $timed",
            Regex("""^\d\d:\d\d:\d\d\.\d\d\d  """).containsMatchIn(timed))
        assertTrue("the line itself is kept after its clock: $timed", timed.endsWith(raw))
        assertEquals("not json at all", DiagLog.timedLine("  not json at all  "))
        assertEquals("", DiagLog.timedLine("   "))
        // A timestamp that will not parse comes back as it was rather than
        // disappearing from the viewer.
        val odd = DiagLog.timedLine("""{"ts":"yesterday"}""")
        assertTrue("an unparseable timestamp is shown as-is: $odd", odd.contains("yesterday"))
    }
}
