package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EasyOcrCodecTest {

    @Test
    fun `parses a gen2 charset with a leading blank class`() {
        val charset = EasyOcrCodec.parseCharset("0Aảạ\n")
        assertEquals(listOf("[blank]", "0", "A", "ả", "ạ"), charset)
    }

    @Test
    fun `packs a batch to height 64 with edge padding and normalized grayscale`() {
        val white = ArgbImage.filled(100, 20, 0xFFFFFFFF.toInt())
        val black = ArgbImage.filled(40, 20, 0xFF000000.toInt())
        val packed = EasyOcrCodec.packBatch(listOf(white, black))
        assertEquals(2, packed.batchSize)
        assertEquals(64, packed.height)
        assertEquals(320, packed.width)
        // White normalizes to +1, black to -1.
        assertEquals(1f, packed.data[0], 1e-4f)
        val second = 64 * packed.width
        assertEquals(-1f, packed.data[second], 1e-4f)
        // The narrower crop is padded by repeating its last column.
        assertEquals(packed.data[second + 63], packed.data[second + packed.width - 1], 1e-4f)
    }

    @Test
    fun `greedy ctc collapses repeats and skips the blank`() {
        val charset = listOf("[blank]", "A", "B")
        val logits = floatArrayOf(
            5f, 0f, 0f, // blank
            0f, 5f, 0f, // A
            0f, 4f, 0f, // A (repeat)
            0f, 0f, 5f, // B
            5f, 0f, 0f, // blank
        )
        val decoded = EasyOcrCodec.decode(logits, 5, 3, charset)
        assertEquals("AB", decoded.text)
        assertTrue(decoded.confidence > 0.9f)
    }

    @Test
    fun `all blank logits decode to empty text with zero confidence`() {
        val charset = listOf("[blank]", "A")
        val logits = floatArrayOf(5f, 0f, 5f, 0f)
        val decoded = EasyOcrCodec.decode(logits, 2, 2, charset)
        assertEquals("", decoded.text)
        assertEquals(0f, decoded.confidence)
    }

    @Test
    fun `low contrast crop is stretched while a clear crop is left alone`() {
        val low = ArgbImage(4, 1, intArrayOf(
            0xFF707070.toInt(),
            0xFF808080.toInt(),
            0xFF909090.toInt(),
            0xFFA0A0A0.toInt(),
        ))
        val adjusted = EasyOcrCodec.adjustContrast(low)
        assertTrue(adjusted.pixels[0] != low.pixels[0])
        val clear = ArgbImage(4, 1, intArrayOf(
            0xFF000000.toInt(),
            0xFF000000.toInt(),
            0xFFFFFFFF.toInt(),
            0xFFFFFFFF.toInt(),
        ))
        val unchanged = EasyOcrCodec.adjustContrast(clear)
        assertEquals(clear.pixels.toList(), unchanged.pixels.toList())
    }

    @Test
    fun `contrast adjustment preserves alpha`() {
        val low = ArgbImage(2, 1, intArrayOf(0x80707070.toInt(), 0x80909090.toInt()))
        val adjusted = EasyOcrCodec.adjustContrast(low)
        assertEquals(0x80, adjusted.pixels[0] ushr 24 and 0xFF)
    }

    @Test
    fun `grayscale normalization stays within minus one and one`() {
        val image = ArgbImage(1, 1, intArrayOf(0xFF808080.toInt()))
        val packed = EasyOcrCodec.packBatch(listOf(image))
        assertTrue(abs(packed.data[0]) < 0.02f)
    }

    @Test
    fun `cleaned crop keeps the offset of the trimmed ink`() {
        val width = 20
        val height = 12
        val pixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        for (y in 4..6) {
            for (x in 6..9) pixels[y * width + x] = 0xFF000000.toInt()
        }
        val cleaned = EasyOcrCodec.cleanOutlinedTextCrop(ArgbImage(width, height, pixels), threshold = 80)
        assertNotNull(cleaned)
        cleaned!!
        assertEquals(4, cleaned.left)
        assertEquals(2, cleaned.top)
        assertEquals(8, cleaned.image.width)
        assertEquals(7, cleaned.image.height)
        assertEquals(0xFF000000.toInt(), cleaned.image.get(2, 2))
        assertEquals(0xFFFFFFFF.toInt(), cleaned.image.get(1, 2))
    }

    @Test
    fun `light fill isolates white lettering on a dark panel`() {
        val width = 16
        val height = 12
        val pixels = IntArray(width * height) { 0xFF101010.toInt() }
        for (y in 4..6) {
            for (x in 5..8) pixels[y * width + x] = 0xFFFFFFFF.toInt()
        }
        val cleaned = EasyOcrCodec.cleanOutlinedTextCrop(
            ArgbImage(width, height, pixels),
            threshold = 200,
            lightFill = true,
        )
        assertNotNull(cleaned)
        cleaned!!
        assertEquals(3, cleaned.left)
        assertEquals(2, cleaned.top)
        assertEquals(0xFF000000.toInt(), cleaned.image.get(2, 2))
        assertEquals(0xFFFFFFFF.toInt(), cleaned.image.get(0, 0))
    }

    @Test
    fun `large bubble outline is dropped while letters remain`() {
        val width = 24
        val height = 16
        val pixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        for (x in 3..20) {
            pixels[2 * width + x] = 0xFF000000.toInt()
            pixels[13 * width + x] = 0xFF000000.toInt()
        }
        for (y in 2..13) {
            pixels[y * width + 3] = 0xFF000000.toInt()
            pixels[y * width + 20] = 0xFF000000.toInt()
        }
        for (y in 6..8) {
            for (x in 8..11) pixels[y * width + x] = 0xFF000000.toInt()
        }
        val crop = ArgbImage(width, height, pixels)
        val cleaned = EasyOcrCodec.cleanOutlinedTextCrop(crop, threshold = 80, maxComponentBoxShare = 0.5f)
        assertNotNull(cleaned)
        cleaned!!
        assertEquals(6, cleaned.left)
        assertEquals(4, cleaned.top)
        assertEquals(8, cleaned.image.width)
        assertEquals(7, cleaned.image.height)
        assertEquals(1, cleaned.componentCount)
        assertEquals(0xFF000000.toInt(), cleaned.image.get(2, 2))

        val whole = EasyOcrCodec.cleanOutlinedTextCrop(crop, threshold = 80)
        assertNotNull(whole)
        whole!!
        assertEquals(1, whole.left)
        assertEquals(0, whole.top)
        assertEquals(22, whole.image.width)
        assertEquals(16, whole.image.height)
    }

    @Test
    fun `thin spikes around a bubble are dropped while letters and punctuation stay`() {
        val width = 40
        val height = 24
        val pixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        // A solid glyph block in the middle.
        for (y in 7..16) {
            for (x in 15..24) pixels[y * width + x] = 0xFF000000.toInt()
        }
        // A thin diagonal spike outside the glyph cluster.
        for (i in 0..8) pixels[(2 + i) * width + (2 + i)] = 0xFF000000.toInt()
        // A small punctuation dot inside the cluster.
        for (y in 14..15) {
            for (x in 26..27) pixels[y * width + x] = 0xFF000000.toInt()
        }
        val crop = ArgbImage(width, height, pixels)
        val cleaned = EasyOcrCodec.cleanOutlinedTextCrop(
            crop,
            threshold = 80,
            dropThinComponents = true,
        )
        assertNotNull(cleaned)
        cleaned!!
        assertEquals(13, cleaned.left)
        assertEquals(5, cleaned.top)
        assertEquals(17, cleaned.image.width)
        assertEquals(14, cleaned.image.height)
        assertEquals(2, cleaned.componentCount)

        val whole = EasyOcrCodec.cleanOutlinedTextCrop(crop, threshold = 80)
        assertNotNull(whole)
        whole!!
        assertEquals(0, whole.left)
        assertEquals(0, whole.top)
    }

    @Test
    fun `edge-connected artwork is dropped before trimming`() {
        val width = 20
        val height = 12
        val pixels = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        for (x in 0 until width) {
            pixels[x] = 0xFF000000.toInt()
            pixels[(height - 1) * width + x] = 0xFF000000.toInt()
        }
        for (y in 0 until height) {
            pixels[y * width] = 0xFF000000.toInt()
            pixels[y * width + width - 1] = 0xFF000000.toInt()
        }
        for (y in 4..6) {
            for (x in 6..9) pixels[y * width + x] = 0xFF000000.toInt()
        }
        val cleaned = EasyOcrCodec.cleanOutlinedTextCrop(ArgbImage(width, height, pixels), threshold = 80)
        assertNotNull(cleaned)
        cleaned!!
        assertEquals(4, cleaned.left)
        assertEquals(2, cleaned.top)
        assertEquals(8, cleaned.image.width)
        assertEquals(7, cleaned.image.height)
    }
}
