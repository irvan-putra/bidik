package com.vanipy.bidik

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.random.Random

/**
 * The edges of the GIF writer and of the picture fit: the writer's guards, the
 * header without the loop block, and a picture whose dictionary fills and is
 * reset; and a box with no size yet.
 */
class EncoderEdgeTest {

    @Test
    fun aPixelCountThatDoesNotMatchItsSizeIsRefused() {
        assertThrows { GifEncoder.mapToPalette(IntArray(10), 4, 4) }
    }

    @Test
    fun aWriterThatIsGivenNoSizeIsRefused() {
        assertThrows { GifEncoder.Writer(ByteArrayOutputStream(), 0, 8, 10) }
        assertThrows { GifEncoder.Writer(ByteArrayOutputStream(), 8, 0, 10) }
    }

    @Test
    fun aWriterThatIsGivenNoDelayIsRefused() {
        assertThrows { GifEncoder.Writer(ByteArrayOutputStream(), 8, 8, 0) }
        assertThrows { GifEncoder.Writer(ByteArrayOutputStream(), 8, 8, 65_536) }
    }

    @Test
    fun aFrameOfTheWrongSizeIsRefused() {
        val out = ByteArrayOutputStream()
        val writer = GifEncoder.Writer(out, 8, 8, 10)

        assertThrows { writer.writeFrame(ByteArray(3)) }
    }

    /** A GIF that does not loop: the header carries no NETSCAPE block. */
    @Test
    fun aGifThatDoesNotLoopHasNoLoopBlock() {
        val out = ByteArrayOutputStream()
        val writer = GifEncoder.Writer(out, 4, 4, 10, loop = false)
        writer.writeFrame(ByteArray(16))
        writer.finish()

        val bytes = out.toByteArray()
        val text = String(bytes, Charsets.ISO_8859_1)
        assertTrue("no GIF header", text.startsWith("GIF89a"))
        assertTrue("the loop block is there although the GIF should not loop",
            !text.contains("NETSCAPE2.0"))
        assertEquals("no trailer", 0x3B, bytes.last().toInt() and 0xFF)
    }

    /**
     * A picture with enough different colours to fill the code dictionary: the
     * writer has to widen its codes and then reset the dictionary, and the
     * bytes it produces must still be a whole GIF.
     */
    @Test
    fun aPictureThatFillsTheDictionaryIsStillAWholeGif() {
        val random = Random(7)
        val size = 220
        val pixels = IntArray(size * size) {
            (0xFF shl 24) or (random.nextInt(256) shl 16) or
                (random.nextInt(256) shl 8) or random.nextInt(256)
        }
        val indices = GifEncoder.mapToPalette(pixels, size, size)

        val out = ByteArrayOutputStream()
        GifEncoder.write(out, size, size, listOf(indices), delayCs = 10)

        val bytes = out.toByteArray()
        assertEquals("no GIF header", "GIF89a", String(bytes, 0, 6, Charsets.ISO_8859_1))
        assertEquals("no trailer", 0x3B, bytes.last().toInt() and 0xFF)
        assertTrue("the file is too small to carry a frame: ${bytes.size}", bytes.size > 1_000)
    }

    @Test
    fun aBoxWithNoSizeFitsNothing() {
        assertNull("a box with no width fit a picture", DubVideoFit.fit(1080, 1920, 0, 720, 0))
        assertNull("a box with no height fit a picture", DubVideoFit.fit(1080, 1920, 720, 0, 0))
        assertNull("a picture with no size fit", DubVideoFit.fit(0, 1920, 720, 1280, 0))
        assertNull("a picture with no height fit", DubVideoFit.fit(1080, 0, 720, 1280, 0))
    }

    @Test
    fun aTallerPictureIsFittedByWidthAndAWiderOneByHeight() {
        val tall = DubVideoFit.fit(1080, 1920, 720, 1280, 0)
        assertNotNull(tall)
        assertEquals("a taller picture was not fitted by its height", 1f, tall!!.scaleY)

        val wide = DubVideoFit.fit(1920, 1080, 720, 1280, 0)
        assertNotNull(wide)
        assertEquals("a wider picture was not fitted by its width", 1f, wide!!.scaleX)

        val turned = DubVideoFit.fit(1920, 1080, 720, 1280, 90)
        assertNotNull(turned)
        assertEquals("a turned picture kept its own orientation", 90, turned!!.rotationDegrees)
        // Both quarters that turn the picture are fitted the same way, and the
        // other two are not turned at all.
        assertEquals("90 and 270 do not fit the same way",
            turned.scaleX, DubVideoFit.fit(1920, 1080, 720, 1280, 270)!!.scaleX, 0.0001f)
        assertEquals("a picture at 180 was fitted as if it were turned",
            wide.scaleX, DubVideoFit.fit(1920, 1080, 720, 1280, 180)!!.scaleX, 0.0001f)
        assertArrayEquals(
            floatArrayOf(tall.scaleX, tall.scaleY),
            floatArrayOf(DubVideoFit.fit(1080, 1920, 720, 1280, 0)!!.scaleX,
                DubVideoFit.fit(1080, 1920, 720, 1280, 0)!!.scaleY),
            0.0001f
        )
    }

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
        } catch (expected: IllegalArgumentException) {
            return
        }
        throw AssertionError("the call was accepted but should have been refused")
    }
}
