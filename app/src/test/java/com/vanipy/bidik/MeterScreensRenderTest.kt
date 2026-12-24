package com.vanipy.bidik

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowMediaPlayer
import java.io.File
import java.io.FileOutputStream

/**
 * The two recording screens and the clip dialog at his phone's size and his
 * font scale.
 *
 * 1080x2340 at 420 dpi is 411x891 dp. The font scale matters as much as the
 * width: his screenshots show labels breaking into columns on a screen that
 * looked correct in a render at the default scale, because the labels are
 * drawn in capitals at his larger text size. These renders use scale 1.3 and
 * check that every label in a row is on one line, that no cell overflows the
 * row, and that every label keeps visible space inside its own cell.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-420dpi")
class MeterScreensRenderTest {

    /** His phone's text is larger than the default this host uses. */
    private val hisFontScale = 1.3f

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1f)
    }

    private fun app(): Application = ApplicationProvider.getApplicationContext()

    private fun render(activity: android.app.Activity, name: String): View {
        val root = activity.window.decorView
        val dm = activity.resources.displayMetrics
        root.measure(
            View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, dm.widthPixels, dm.heightPixels)
        val bmp = Bitmap.createBitmap(dm.widthPixels, dm.heightPixels, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/$name").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)
        return root
    }

    /**
     * Every visible label in [row] is one line, the row fits its width, and
     * each label keeps at least three dp inside its own cell.
     */
    private fun checkRow(row: ViewGroup, density: Float, name: String) {
        var total = 0
        var tightest = 999f
        var tightestLabel = ""
        for (i in 0 until row.childCount) {
            val cell = row.getChildAt(i) as? TextView ?: continue
            if (!cell.isShown) continue
            total += cell.width
            assertEquals(
                "'${cell.text}' in $name must be on one line, it has ${cell.lineCount}",
                1, cell.lineCount
            )
            val paint = android.graphics.Paint(cell.paint)
            paint.textSize = cell.textSize
            val textDp = paint.measureText(cell.text.toString()) / density
            val gap = (cell.width / density - textDp) / 2f
            println("  $name '${cell.text}': cell ${cell.width / density} dp, " +
                "text ${"%.1f".format(textDp)} dp, gap ${"%.1f".format(gap)} dp, " +
                "${"%.1f".format(cell.textSize / density)} sp")
            if (gap < tightest) {
                tightest = gap
                tightestLabel = cell.text.toString()
            }
        }
        assertTrue("$name must fit its width: cells total $total px", total <= row.width + 2)
        assertTrue(
            "$name: '$tightestLabel' has only ${"%.1f".format(tightest)} dp inside its cell",
            tightest >= 3f
        )
    }

    @Test
    fun theDubScreenAtHisFontScale() {
        RuntimeEnvironment.setFontScale(hisFontScale)
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261216-202222-trim.mp4").apply { writeBytes(ByteArray(2048) { 1 }) }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        // The state he sees on opening: the meter says it is still checking
        // while the sweep runs behind the screen, and the bar has no reading
        // yet. The camera render below shows a level once there is one.
        activity.showCheckingForTest()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val root = render(activity, "bidik-dub-meter.png")

        val density = activity.resources.displayMetrics.density
        val scriptRow = findRowHolding(root, "Script")
        assertTrue("the script row must be there", scriptRow != null)
        checkRow(scriptRow!!, density, "dub script row")
        val playRow = findRowHolding(root, "Play")
        assertTrue("the play row must be there", playRow != null)
        checkRow(playRow!!, density, "dub play row")

        // The header must be one line: "Dub" and the file name on the same row.
        val title = findTextViewStarting(root, "Dub ")
        assertTrue("the header title must be there", title != null)
        assertEquals("the header must hold on one line", 1, title!!.lineCount)
        mp4.delete()
    }

    /**
     * The picture is fitted inside its box, and the player's reports are what
     * the screen acts on.
     *
     * The fit itself is [DubVideoFit]'s, checked without a phone; what is
     * checked here is that the screen hands the player's numbers to it and
     * draws the result, and that a player that reports nothing changes nothing.
     */
    @Test
    fun theDubPictureIsFittedInsideItsBox() {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261216-202311-fit.mp4").apply {
            writeBytes(ByteArray(2_048) { 1 })
        }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val activity = Robolectric.buildActivity(
            DubActivity::class.java,
            Intent(app(), DubActivity::class.java).putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        ).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        render(activity, "bidik-dub-fit.png")

        activity.videoSizeReported(1_920, 1_080)
        val fit = activity.lastFitForTest
        assertTrue("a reported size must be fitted", fit != null)
        assertTrue(
            "exactly one axis is at full scale: $fit",
            (fit!!.scaleX == 1f) != (fit.scaleY == 1f)
        )
        val shrunk = if (fit.scaleX == 1f) fit.scaleY else fit.scaleX
        assertTrue("the picture must fit inside the box, not overflow it: $fit", shrunk in 0.01f..1f)

        activity.videoSizeReported(0, 0)
        assertEquals("a size of nothing must not be fitted", fit, activity.lastFitForTest)
        mp4.delete()
    }

    /**
     * A player that fails says the recording could not be played.
     *
     * This is the arm that turns a broken file into words instead of a screen
     * that sits on 0:00 with a Play button that does nothing.
     */
    @Test
    fun aPlayerFailureSaysTheRecordingCouldNotBePlayed() {
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261216-202312-failed.mp4").apply {
            writeBytes(ByteArray(2_048) { 1 })
        }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val activity = Robolectric.buildActivity(
            DubActivity::class.java,
            Intent(app(), DubActivity::class.java).putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        ).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()

        activity.playerFailed(-1004)
        assertTrue(
            "a failed player must say so, said: '${activity.statusTextForTest()}'",
            activity.statusTextForTest().contains("could not be played for dubbing")
        )
        val log = File(app().filesDir, "logs/events.log")
        val lines = if (log.exists()) log.readText() else ""
        assertTrue("the failure must be logged with its code: $lines", lines.contains("play-failed"))
        mp4.delete()
    }

    @Test
    fun theCameraScreenAtHisFontScale() {
        RuntimeEnvironment.setFontScale(hisFontScale)
        shadowOf(app()).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        activity.applyFormat(false, save = false)
        activity.showMeterForTest(8_000)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val root = render(activity, "bidik-camera-meter.png")
        val density = activity.resources.displayMetrics.density
        val row = findRowHolding(root, "Test mic")
        assertTrue("the options row must be there", row != null)
        checkRow(row!!, density, "camera options row")
        val bottom = findRowHolding(root, "Record")
        assertTrue("the bottom row must be there", bottom != null)
        checkRow(bottom!!, density, "camera bottom row")
    }

    @Test
    fun theDubCountdownAtHisFontScale() {
        RuntimeEnvironment.setFontScale(hisFontScale)
        val dir = RecordingStore.dir(app())
        dir.mkdirs()
        val mp4 = File(dir, "bidik-20261218-114038-count.mp4").apply {
            writeBytes(ByteArray(2_048) { 1 })
        }
        shadowOf(app()).grantPermissions(Manifest.permission.RECORD_AUDIO)
        ShadowMediaPlayer.addMediaInfo(
            org.robolectric.shadows.util.DataSource.toDataSource(mp4.absolutePath),
            ShadowMediaPlayer.MediaInfo(20_000, 0)
        )
        val intent = Intent(app(), DubActivity::class.java)
            .putExtra(DubActivity.EXTRA_SOURCE, mp4.name)
        val activity = Robolectric.buildActivity(DubActivity::class.java, intent).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        activity.showCountdownForTest(DubActivity.COUNT_STEPS)
        val root = render(activity, "bidik-dub-countdown.png")
        val count = findTextViewStarting(root, "3")
        assertTrue("the count must be on the picture", count != null)
        assertEquals("the count must be one line", 1, count!!.lineCount)
        assertTrue(
            "the count must be big: ${count.textSize} px",
            count.textSize / activity.resources.displayMetrics.density > 60f
        )
        mp4.delete()
    }

    @Test
    fun theClipLengthDialogAtHisFontScale() {
        RuntimeEnvironment.setFontScale(hisFontScale)
        shadowOf(app()).grantPermissions(
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO
        )
        val activity = Robolectric.buildActivity(TeleprompterActivity::class.java).setup().get()
        activity.applyFormat(false, save = false)
        activity.showClipLengthDialog()
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue("the dialog must open", dialog != null)
        val dialogRoot = dialog!!.window!!.decorView
        val dm = activity.resources.displayMetrics
        dialogRoot.measure(
            View.MeasureSpec.makeMeasureSpec(dm.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels, View.MeasureSpec.AT_MOST)
        )
        dialogRoot.layout(0, 0, dialogRoot.measuredWidth, dialogRoot.measuredHeight)
        val bmp = Bitmap.createBitmap(
            dialogRoot.measuredWidth, dialogRoot.measuredHeight, Bitmap.Config.ARGB_8888
        )
        dialogRoot.draw(Canvas(bmp))
        val out = File("build/reports/bidik-clip-dialog.png").apply { parentFile?.mkdirs() }
        FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        assertTrue("render missing: $out", out.exists() && out.length() > 5_000)

        val presets = findRowHolding(dialogRoot, "10S") ?: findRowHolding(dialogRoot, "10s")
        assertTrue("the preset row must be in the dialog", presets != null)
        checkRow(presets!!, dm.density, "clip presets")

        // The presets are checked by measurement, not by the capture: this
        // dialog draws its tiles without their words in an offscreen bitmap,
        // however the capture is taken. The measurement rules out the wrapping
        // he cares about, and the words are printed beside the numbers.
        for (i in 0 until presets.childCount) {
            val b = presets.getChildAt(i) as? TextView ?: continue
            println(
                "== dialog preset '${b.text}': colour=0x" +
                    java.lang.Integer.toHexString(b.currentTextColor) +
                    " textSize=${b.textSize} lines=${b.lineCount} w=${b.width} h=${b.height}"
            )
        }
    }

    private fun findRowHolding(v: View, label: String): ViewGroup? {
        if (v is TextView && v.text.toString() == label) return v.parent as? ViewGroup
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findRowHolding(v.getChildAt(i), label)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findTextViewStarting(v: View, prefix: String): TextView? {
        if (v is TextView && v.text.toString().startsWith(prefix)) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findTextViewStarting(v.getChildAt(i), prefix)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findMeter(v: View): LevelMeterView? {
        if (v is LevelMeterView) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val found = findMeter(v.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
