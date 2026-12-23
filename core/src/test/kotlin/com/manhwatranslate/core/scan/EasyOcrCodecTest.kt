package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import kotlin.math.abs
import org.junit.jupiter.api.Assertions.assertEquals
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
}
