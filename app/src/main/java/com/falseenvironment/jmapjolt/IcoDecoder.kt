package com.falseenvironment.jmapjolt

/** One image inside a Windows ICO container. */
internal sealed interface IcoFrame {
    /** A modern ICO embeds a complete PNG; [BitmapFactory] can decode it as-is. */
    class Png(val bytes: ByteArray) : IcoFrame

    /** Legacy bitmap frame, already expanded to ARGB pixels (top-down). */
    class Pixels(val width: Int, val height: Int, val argb: IntArray) : IcoFrame
}

/**
 * Picks the largest image in an ICO and returns it ready to render. BitmapFactory has no
 * ICO support at all, so this container has to be read by hand: the directory points at
 * either a PNG or a bottom-up DIB (BITMAPINFOHEADER + palette + an optional 1-bit
 * transparency mask). Pure Kotlin on purpose: the byte layout is the part worth testing
 * without a device, and the Android side only wraps the result in a Bitmap.
 *
 * Returns null for anything malformed or unsupported (compressed DIBs), which the caller
 * treats as "no icon".
 */
internal fun parseIcoFrame(bytes: ByteArray): IcoFrame? {
    if (bytes.size < 6) return null
    if (u16(bytes, 0) != 0 || u16(bytes, 2) != 1) return null
    val count = u16(bytes, 4)
    if (count <= 0 || bytes.size < 6 + count * 16) return null

    var best: Entry? = null
    for (i in 0 until count) {
        val base = 6 + i * 16
        val width = bytes[base].toInt() and 0xFF
        val height = bytes[base + 1].toInt() and 0xFF
        val realWidth = if (width == 0) 256 else width
        val realHeight = if (height == 0) 256 else height
        val size = u32(bytes, base + 8)
        val offset = u32(bytes, base + 12)
        if (size <= 0 || offset < 0 || offset.toLong() + size > bytes.size) continue
        val score = realWidth.toLong() * realHeight
        val current = best
        if (current == null || score > current.score) {
            best = Entry(realWidth, realHeight, offset, size, score)
        }
    }
    val entry = best ?: return null
    val data = bytes.copyOfRange(entry.offset, entry.offset + entry.size)

    if (isPng(data)) return IcoFrame.Png(data)
    return decodeDib(data)
}

private class Entry(
    @Suppress("unused") val width: Int,
    @Suppress("unused") val height: Int,
    val offset: Int,
    val size: Int,
    val score: Long,
)

private fun decodeDib(data: ByteArray): IcoFrame? {
    if (data.size < 40) return null
    val headerSize = s32(data, 0)
    if (headerSize < 40 || headerSize > data.size) return null
    val width = s32(data, 4)
    // ICO height covers the colour pixels and the AND mask stacked together.
    val doubleHeight = s32(data, 8)
    val bpp = u16(data, 14)
    val compression = u32(data, 16)
    if (width <= 0 || width > 512) return null
    if (doubleHeight <= 0 || doubleHeight > 1024) return null
    val height = doubleHeight / 2
    if (height <= 0) return null
    if (compression != 0) return null // Only BI_RGB; BI_PNG was handled by the caller.
    if (bpp != 1 && bpp != 4 && bpp != 8 && bpp != 24 && bpp != 32) return null

    val paletteEntries =
        if (bpp <= 8) {
            val used = u32(data, 32)
            if (used in 1..256) used else 1 shl bpp
        } else 0
    val paletteStart = headerSize
    val xorStart = paletteStart + paletteEntries * 4
    val stride = ((width * bpp + 31) / 32) * 4
    val xorEnd = xorStart.toLong() + stride.toLong() * height
    if (xorEnd > data.size) return null
    val maskStart = xorEnd.toInt()
    val maskStride = ((width + 31) / 32) * 4
    val maskEnd = maskStart.toLong() + maskStride.toLong() * height
    val hasMask = maskEnd <= data.size

    val palette = if (paletteEntries > 0) IntArray(paletteEntries) else null
    if (palette != null) {
        for (i in 0 until paletteEntries) {
            val p = paletteStart + i * 4
            if (p + 3 >= data.size) break
            // Palette entries are BGRA quads, always opaque.
            palette[i] = 0xFF000000.toInt() or
                    ((data[p + 2].toInt() and 0xFF) shl 16) or
                    ((data[p + 1].toInt() and 0xFF) shl 8) or
                    (data[p].toInt() and 0xFF)
        }
    }

    val argb = IntArray(width * height)
    var anyAlpha = false
    val mask = (1 shl bpp) - 1

    for (y in 0 until height) {
        // DIB rows are stored bottom-up.
        val rowStart = xorStart + (height - 1 - y) * stride
        val out = y * width
        when (bpp) {
            32 -> for (x in 0 until width) {
                val p = rowStart + x * 4
                if (p + 3 >= data.size) return null
                val a = data[p + 3].toInt() and 0xFF
                if (a != 0) anyAlpha = true
                argb[out + x] = (a shl 24) or
                        ((data[p + 2].toInt() and 0xFF) shl 16) or
                        ((data[p + 1].toInt() and 0xFF) shl 8) or
                        (data[p].toInt() and 0xFF)
            }
            24 -> for (x in 0 until width) {
                val p = rowStart + x * 3
                if (p + 2 >= data.size) return null
                argb[out + x] = 0xFF000000.toInt() or
                        ((data[p + 2].toInt() and 0xFF) shl 16) or
                        ((data[p + 1].toInt() and 0xFF) shl 8) or
                        (data[p].toInt() and 0xFF)
            }
            else -> for (x in 0 until width) {
                val bit = x * bpp
                val index = (data[rowStart + bit / 8].toInt() shr (8 - bpp - bit % 8)) and mask
                argb[out + x] = palette?.getOrNull(index) ?: 0xFF000000.toInt()
            }
        }
    }

    // Old 32bpp icons often leave the alpha channel at zero and rely on the AND mask.
    if (bpp == 32 && !anyAlpha) {
        for (i in argb.indices) argb[i] = argb[i] or 0xFF000000.toInt()
    }

    if (hasMask) {
        for (y in 0 until height) {
            val rowStart = maskStart + (height - 1 - y) * maskStride
            val out = y * width
            for (x in 0 until width) {
                val transparent =
                    ((data[rowStart + x / 8].toInt() shr (7 - x % 8)) and 1) == 1
                if (transparent) argb[out + x] = argb[out + x] and 0x00FFFFFF
            }
        }
    }
    return IcoFrame.Pixels(width, height, argb)
}

private fun isPng(bytes: ByteArray): Boolean =
    bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() && bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() && bytes[7] == 0x0A.toByte()

private fun u16(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

private fun u32(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

private fun s32(bytes: ByteArray, offset: Int): Int = u32(bytes, offset)
