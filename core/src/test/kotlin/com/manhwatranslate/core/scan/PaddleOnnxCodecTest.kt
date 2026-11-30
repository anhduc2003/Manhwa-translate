package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PaddleOnnxCodecTest {

    @Test
    fun `packDetInput rounds dims to multiples of 32 and caps longest side`() {
        val image = ArgbImage.filled(1400, 700, Colors.opaque(255, 255, 255))
        val packed = PaddleOnnxCodec.packDetInput(image, maxSide = 960)
        assertTrue(packed.inputWidth <= 960)
        assertEquals(0, packed.inputWidth % 32)
        assertEquals(0, packed.inputHeight % 32)
        assertEquals(3 * packed.inputWidth * packed.inputHeight, packed.data.size)
    }

    @Test
    fun `extractDetBoxes maps DBNet heatmap back to original tile space`() {
        val w = 64
        val h = 64
        val prob = FloatArray(w * h)
        for (y in 16 until 28) {
            for (x in 12 until 44) {
                prob[y * w + x] = 0.85f
            }
        }
        val boxes = PaddleOnnxCodec.extractDetBoxes(
            prob = prob,
            width = w,
            height = h,
            scaleX = 0.5f,
            scaleY = 0.5f,
            sourceWidth = 128,
            sourceHeight = 128,
        )
        assertEquals(1, boxes.size)
        val box = boxes.first()
        assertTrue(box.left <= 24 && box.right >= 88)
        assertTrue(box.top <= 32 && box.bottom >= 56)
    }

    @Test
    fun `packRecBatch scales crops to uniform height and BGR normalized range`() {
        val c1 = ArgbImage.filled(100, 25, Colors.opaque(255, 0, 0))
        val c2 = ArgbImage.filled(50, 25, Colors.opaque(0, 0, 255))
        val batch = PaddleOnnxCodec.packRecBatch(listOf(c1, c2), targetHeight = 48)
        assertEquals(2, batch.batchSize)
        assertEquals(48, batch.height)
        assertEquals(192, batch.width)
        // Sample 0 is pure red: BGR channels -> B=-1, G=-1, R=+1.
        assertEquals(-1f, batch.data[0], 0.01f)
        assertEquals(1f, batch.data[2 * 48 * 192], 0.01f)
    }

    @Test
    fun `ctcDecode collapses repeated tokens and blanks using dictionary`() {
        val dict = PaddleOnnxCodec.parseDictionary("A\nB\nC\n")
        val numClasses = 5 // 0=blank, 1=A, 2=B, 3=C, 4=space
        val steps = listOf(1, 1, 0, 2, 4, 3)
        val probs = FloatArray(steps.size * numClasses)
        steps.forEachIndexed { t, cls ->
            probs[t * numClasses + cls] = 0.9f
        }
        val decoded = PaddleOnnxCodec.ctcDecode(probs, steps.size, numClasses, dict)
        assertEquals("AB C", decoded.text)
        assertTrue(decoded.confidence > 0.85f)
    }
}
