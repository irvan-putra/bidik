package com.vanipy.bidik

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The recording store: fresh names that never collide, the listing the
 * share sheet sees, deletion that stays inside the directory and takes a
 * video's motion sidecar with it, the active marker, and the bit-rate cap.
 */
@RunWith(RobolectricTestRunner::class)
class RecordingStoreTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun at(iso: String): Date =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(iso)!!

    private fun write(file: File, bytes: Int = 4): File {
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes))
        return file
    }

    @Test
    fun aFreshRecordingGetsAStampedName() {
        val file = RecordingStore.newRecordingFile(context(), at("2026-03-04 05:06:07"))

        assertEquals("bidik-20260304-050607.mp4", file.name)
        assertEquals(RecordingStore.dir(context()), file.parentFile)
    }

    @Test
    fun aSecondRecordingInTheSameSecondGetsASuffix() {
        val context = context()
        val first = RecordingStore.newRecordingFile(context, at("2026-03-04 05:06:07"))
        write(first)

        val second = RecordingStore.newRecordingFile(context, at("2026-03-04 05:06:07"))

        assertEquals("bidik-20260304-050607-1.mp4", second.name)
    }

    @Test
    fun everyExportKindHasItsOwnNameAndNeverCollides() {
        val context = context()
        val now = at("2026-03-04 05:06:07")
        write(RecordingStore.newGifFile(context, now))

        assertEquals("bidik-20260304-050607-trim.mp4",
            RecordingStore.newTrimmedVideoFile(context, now).name)
        assertEquals("bidik-20260304-050607-clean.mp4",
            RecordingStore.newCleanedFile(context, now).name)
        assertEquals("bidik-20260304-050607-louder.mp4",
            RecordingStore.newLouderFile(context, now).name)
        assertEquals("bidik-20260304-050607-dub.mp4",
            RecordingStore.newDubFile(context, now).name)
        assertEquals("bidik-20260304-050607-1.gif",
            RecordingStore.newGifFile(context, now).name)
    }

    @Test
    fun everyExportKindGetsASuffixWhenItsFirstCandidateExists() {
        val context = context()
        val now = at("2026-03-04 05:06:07")
        val dir = RecordingStore.dir(context)

        // Each factory is asked for a name in a second that already has one.
        write(File(dir, "bidik-20260304-050607-trim.mp4"))
        assertEquals("bidik-20260304-050607-trim-1.mp4",
            RecordingStore.newTrimmedVideoFile(context, now).name)

        write(File(dir, "bidik-20260304-050607-clean.mp4"))
        assertEquals("bidik-20260304-050607-clean-1.mp4",
            RecordingStore.newCleanedFile(context, now).name)

        write(File(dir, "bidik-20260304-050607-louder.mp4"))
        assertEquals("bidik-20260304-050607-louder-1.mp4",
            RecordingStore.newLouderFile(context, now).name)

        write(File(dir, "bidik-20260304-050607-dub.mp4"))
        assertEquals("bidik-20260304-050607-dub-1.mp4",
            RecordingStore.newDubFile(context, now).name)

        write(File(dir, "bidik-20260304-050607.gif"))
        assertEquals("bidik-20260304-050607-1.gif",
            RecordingStore.newGifFile(context, now).name)
    }

    @Test
    fun theSuffixKeepsCountingWhileTheNamesAreTaken() {
        val context = context()
        val now = at("2026-03-04 05:06:07")
        val dir = RecordingStore.dir(context)
        write(File(dir, "bidik-20260304-050607.mp4"))
        write(File(dir, "bidik-20260304-050607-1.mp4"))

        assertEquals("bidik-20260304-050607-2.mp4",
            RecordingStore.newRecordingFile(context, now).name)
    }

    @Test
    fun aDirectoryThatCannotBeReadListsNothing() {
        val context = context()
        // The recordings path exists but is a plain file, so the listing call
        // has nothing to read: the app shows an empty list, not a crash.
        val dir = RecordingStore.dir(context)
        dir.parentFile?.mkdirs()
        dir.writeBytes(ByteArray(1))

        assertTrue(RecordingStore.list(context).isEmpty())
        assertTrue(RecordingStore.listSharable(context).isEmpty())
        assertEquals("empty", RecordingStore.inventory(context))
    }

    @Test
    fun theListingIsNewestFirstAndIgnoresLeftovers() {
        val context = context()
        val dir = RecordingStore.dir(context)
        val old = write(File(dir, "bidik-20260101-000000.mp4"))
        val fresh = write(File(dir, "bidik-20260102-000000.mp4"))
        write(File(dir, "notes.txt"))
        old.setLastModified(1_000L)
        fresh.setLastModified(2_000L)

        assertEquals(listOf(fresh.name, old.name), RecordingStore.list(context).map { it.name })
    }

    @Test
    fun sharableFilesIncludeGifsAndMotionSidecars() {
        val context = context()
        val dir = RecordingStore.dir(context)
        write(File(dir, "a.mp4"))
        write(File(dir, "b.gif"))
        write(File(dir, "c.motion.csv"))
        write(File(dir, "d.txt"))

        assertEquals(
            listOf("a.mp4", "b.gif", "c.motion.csv"),
            RecordingStore.listSharable(context).map { it.name }.sorted(),
        )
    }

    @Test
    fun deletingAVideoTakesItsSidecarAndNothingElse() {
        val context = context()
        val dir = RecordingStore.dir(context)
        val video = write(File(dir, "bidik-20260101-000000.mp4"))
        val sidecar = write(File(dir, "bidik-20260101-000000.motion.csv"))
        val other = write(File(dir, "bidik-20260102-000000.mp4"))

        assertTrue(RecordingStore.delete(context, video.name))

        assertFalse(video.exists())
        assertFalse(sidecar.exists())
        assertTrue(other.exists())
    }

    @Test
    fun aNameThatLeavesTheDirectoryIsRefused() {
        val context = context()
        val outside = write(File(context().cacheDir, "secret.mp4"))

        assertFalse(RecordingStore.delete(context, "../cache/secret.mp4"))
        assertTrue(outside.exists())
    }

    @Test
    fun theActiveRecordingIsNeverDeleted() {
        val context = context()
        val video = write(File(RecordingStore.dir(context), "bidik-20260101-000000.mp4"))
        RecordingStore.setActive(context, video.name)

        assertEquals(video.name, RecordingStore.activeName(context))
        assertFalse(RecordingStore.delete(context, video.name))
        assertTrue(video.exists())

        RecordingStore.clearActive(context)
        assertNull(RecordingStore.activeName(context))
        assertTrue(RecordingStore.delete(context, video.name))
    }

    @Test
    fun aDeletionOfSomethingAbsentIsFalse() {
        assertFalse(RecordingStore.delete(context(), "bidik-20200101-000000.mp4"))
    }

    @Test
    fun theBitRateIsCappedAtBothEnds() {
        assertEquals(1_000_000, RecordingStore.videoBitRate(16, 16))
        assertEquals(5 * 1280 * 720, RecordingStore.videoBitRate(1280, 720))
        assertEquals(20_000_000, RecordingStore.videoBitRate(4000, 3000))
    }

    @Test
    fun theSummaryCountsFilesAndBytesWithoutContent() {
        val context = context()
        write(File(RecordingStore.dir(context), "a.mp4"), 10)
        write(File(RecordingStore.dir(context), "b.mp4"), 6)

        assertEquals("""{"count":2,"bytes":16}""", RecordingStore.summary(context))
    }

    @Test
    fun theInventorySaysEmptyOrListsNamesAndSizes() {
        val context = context()
        assertEquals("empty", RecordingStore.inventory(context))

        write(File(RecordingStore.dir(context), "a.mp4"), 3)

        assertEquals("a.mp4:3", RecordingStore.inventory(context))
    }

    @Test
    fun freeSpaceIsMeasuredAgainstTheRecordingsDirectory() {
        val context = context()
        val missing = File(context.cacheDir, "elsewhere")
        val existing = RecordingStore.dir(context).apply { mkdirs() }

        assertTrue(RecordingStore.hasFreeSpace(context, missing))
        assertTrue(RecordingStore.hasFreeSpace(context, existing))
        // No directory given: the store's own directory is the one measured.
        assertTrue(RecordingStore.hasFreeSpace(context))
    }

    @Test
    fun aPhoneWithNoRoomLeftIsRefused() {
        val context = context()
        val dir = RecordingStore.dir(context).apply { mkdirs() }

        assertFalse(
            "a full phone was allowed to start a recording",
            RecordingStore.hasFreeSpace(context, dir) { 1L }
        )
        assertTrue(
            "a phone with room was refused",
            RecordingStore.hasFreeSpace(context, dir) { RecordingStore.MIN_FREE_BYTES }
        )
    }

    @Test
    fun everyFactoryPicksItsOwnClockWhenNoneIsGiven() {
        val context = context()

        // The name comes from the device clock when the caller does not pass
        // a time; each kind keeps its own suffix.
        assertTrue(RecordingStore.newRecordingFile(context).name.startsWith("bidik-"))
        assertTrue(RecordingStore.newGifFile(context).name.endsWith(".gif"))
        assertTrue(RecordingStore.newTrimmedVideoFile(context).name.endsWith("-trim.mp4"))
        assertTrue(RecordingStore.newCleanedFile(context).name.endsWith("-clean.mp4"))
        assertTrue(RecordingStore.newLouderFile(context).name.endsWith("-louder.mp4"))
        assertTrue(RecordingStore.newDubFile(context).name.endsWith("-dub.mp4"))
    }

    @Test
    fun aStoreWithNoDirectoryListsNothing() {
        // Nothing has been recorded yet, so the directory does not exist and
        // listFiles() answers null rather than an empty array.
        assertFalse(RecordingStore.dir(context()).exists())
        assertTrue(RecordingStore.list(context()).isEmpty())
        assertTrue(RecordingStore.listSharable(context()).isEmpty())
    }

    @Test
    fun sharableListingSkipsFilesTheShareSheetCannotUse() {
        val dir = RecordingStore.dir(context())
        write(File(dir, "bidik-20260304-050607.mp4"))
        write(File(dir, "bidik-20260304-050607.gif"))
        write(File(dir, "bidik-20260304-050607.motion.csv"))
        write(File(dir, "scratch.tmp"))
        val names = RecordingStore.listSharable(context()).map { it.name }.toSet()
        assertEquals(
            setOf("bidik-20260304-050607.mp4", "bidik-20260304-050607.gif",
                "bidik-20260304-050607.motion.csv"),
            names
        )
    }

    @Test
    fun deletingAnExportLeavesNoSidecarToRemove() {
        val dir = RecordingStore.dir(context())
        write(File(dir, "bidik-20260304-050607.gif"))
        assertTrue(RecordingStore.delete(context(), "bidik-20260304-050607.gif"))
        assertFalse(File(dir, "bidik-20260304-050607.gif").exists())
    }

    @Test
    fun aDirectoryInsideTheStoreIsNotAListing() {
        val dir = RecordingStore.dir(context())
        dir.mkdirs()
        File(dir, "nested").mkdirs()
        write(File(dir, "bidik-20260304-050607.mp4"))
        write(File(dir, "bidik-20260304-050607.tmp"))
        assertEquals(listOf("bidik-20260304-050607.mp4"),
            RecordingStore.list(context()).map { it.name })
        assertEquals(listOf("bidik-20260304-050607.mp4"),
            RecordingStore.listSharable(context()).map { it.name })
    }
}
