package com.falseenvironment.jmapjolt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The favicon proxy answers with real ICO files for many domains, and BitmapFactory
 * cannot read that container. These tests pin the byte layout the decoder relies on:
 * frame selection, bottom-up DIB rows, palette indices, the AND mask and PNG frames.
 */
class IcoDecoderTest {

    // --- builders ----------------------------------------------------------

    private fun putShort(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    private fun putInt(target: ByteArray, offset: Int, value: Int) {
        target[offset] = (value and 0xFF).toByte()
        target[offset + 1] = ((value shr 8) and 0xFF).toByte()
        target[offset + 2] = ((value shr 16) and 0xFF).toByte()
        target[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun dibHeader(width: Int, height: Int, bpp: Int, paletteEntries: Int): ByteArray {
        val header = ByteArray(40)
        putInt(header, 0, 40)
        putInt(header, 4, width)
        putInt(header, 8, height * 2)
        putShort(header, 12, 1)
        putShort(header, 14, bpp)
        putInt(header, 16, 0)
        if (paletteEntries > 0) putInt(header, 32, paletteEntries)
        return header
    }

    private fun bgra(b: Int, g: Int, r: Int, a: Int) =
        byteArrayOf(b.toByte(), g.toByte(), r.toByte(), a.toByte())

    private class Image(val width: Int, val height: Int, val data: ByteArray)

    private fun ico(vararg images: Image): ByteArray {
        var offset = 6 + images.size * 16
        val out = ArrayList<Byte>(6 + images.size * 16 + images.sumOf { it.data.size })
        fun byte(v: Int) = out.add(v.toByte())
        repeat(2) { byte(0) }
        byte(1) // type = icon
        byte(0)
        byte(images.size)
        byte(0)
        images.forEach { image ->
            byte(image.width and 0xFF)
            byte(image.height and 0xFF)
            repeat(4) { byte(0) }
            byte(0); byte(0)
            val size = image.data.size
            byte(size); byte(size shr 8); byte(size shr 16); byte(size shr 24)
            byte(offset); byte(offset shr 8); byte(offset shr 16); byte(offset shr 24)
            offset += size
        }
        images.forEach { image -> image.data.forEach { byte(it.toInt()) } }
        return out.toByteArray()
    }

    private fun pixels(frame: IcoFrame?): IcoFrame.Pixels {
        assertTrue("expected a decoded pixel frame, got $frame", frame is IcoFrame.Pixels)
        return frame as IcoFrame.Pixels
    }

    // --- tests -------------------------------------------------------------

    @Test
    fun `32bpp dib decodes bottom-up rows with alpha`() {
        val xor = ByteArray(16)
        // Bottom row (stored first): blue, white.
        bgra(0xFF, 0x00, 0x00, 0xFF).copyInto(xor, 0)
        bgra(0xFF, 0xFF, 0xFF, 0xFF).copyInto(xor, 4)
        // Top row: red, green.
        bgra(0x00, 0x00, 0xFF, 0xFF).copyInto(xor, 8)
        bgra(0x00, 0xFF, 0x00, 0xFF).copyInto(xor, 12)
        val data = dibHeader(2, 2, 32, 0) + xor

        val frame = pixels(parseIcoFrame(ico(Image(2, 2, data))))
        assertEquals(2, frame.width)
        assertEquals(2, frame.height)
        assertArrayEquals(
            intArrayOf(
                0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
                0xFF0000FF.toInt(), 0xFFFFFFFF.toInt(),
            ),
            frame.argb
        )
    }

    @Test
    fun `32bpp with empty alpha falls back to the AND mask`() {
        val xor = ByteArray(16)
        // Mask rows are also bottom-up; only the top-left pixel is transparent.
        val mask = byteArrayOf(0, 0, 0, 0, 0x80.toByte(), 0, 0, 0)
        val data = dibHeader(2, 2, 32, 0) + xor + mask

        val frame = pixels(parseIcoFrame(ico(Image(2, 2, data))))
        assertEquals(0, frame.argb[0])
        assertEquals(0xFF000000.toInt(), frame.argb[1])
        assertEquals(0xFF000000.toInt(), frame.argb[2])
        assertEquals(0xFF000000.toInt(), frame.argb[3])
    }

    @Test
    fun `24bpp dib decodes opaque pixels`() {
        val stride = 8
        val xor = ByteArray(stride * 2)
        // Bottom row: blue, white (BGR, two padding bytes).
        byteArrayOf(0xFF.toByte(), 0, 0, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
            .copyInto(xor, 0)
        // Top row: red, green.
        byteArrayOf(0, 0, 0xFF.toByte(), 0, 0xFF.toByte(), 0)
            .copyInto(xor, stride)
        val data = dibHeader(2, 2, 24, 0) + xor

        val frame = pixels(parseIcoFrame(ico(Image(2, 2, data))))
        assertArrayEquals(
            intArrayOf(
                0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
                0xFF0000FF.toInt(), 0xFFFFFFFF.toInt(),
            ),
            frame.argb
        )
    }

    @Test
    fun `palettised dib maps indices through the palette`() {
        val palette = bgra(0, 0, 0xFF, 0xFF) + bgra(0, 0xFF, 0, 0xFF) // red, green
        val xor = byteArrayOf(0, 1, 0, 0, 1, 0, 0, 0) // bottom: red, green; top: green, red
        val data = dibHeader(2, 2, 8, 2) + palette + xor

        val frame = pixels(parseIcoFrame(ico(Image(2, 2, data))))
        assertArrayEquals(
            intArrayOf(
                0xFF00FF00.toInt(), 0xFFFF0000.toInt(),
                0xFFFF0000.toInt(), 0xFF00FF00.toInt(),
            ),
            frame.argb
        )
    }

    @Test
    fun `embedded png frame is handed to the platform decoder`() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
        val frame = parseIcoFrame(ico(Image(48, 48, png)))
        assertTrue(frame is IcoFrame.Png)
        assertArrayEquals(png, (frame as IcoFrame.Png).bytes)
    }

    @Test
    fun `the largest frame in the container wins`() {
        val small = dibHeader(16, 16, 32, 0) + ByteArray(16 * 4 * 16)
        val large = dibHeader(32, 32, 32, 0) + ByteArray(32 * 4 * 32)
        val frame = pixels(parseIcoFrame(ico(Image(16, 16, small), Image(32, 32, large))))
        assertEquals(32, frame.width)
        assertEquals(32, frame.height)
    }

    @Test
    fun `malformed containers are rejected`() {
        assertNull(parseIcoFrame(ByteArray(0)))
        assertNull(parseIcoFrame(ByteArray(5)))
        // A cursor container (type 2) is not an icon.
        val cursor = ico(Image(2, 2, ByteArray(40)))
        cursor[2] = 2
        assertNull(parseIcoFrame(cursor))
        // Truncated DIB payload.
        val truncated = dibHeader(2, 2, 32, 0) + ByteArray(4)
        assertNull(parseIcoFrame(ico(Image(2, 2, truncated))))
    }
}
