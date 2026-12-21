package com.manhwatranslate.core.scan

import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ComicOnnxCodecsTest {

    @Test
    fun `parseDictionary parses bundled json charDict format`() {
        val raw = """{"charDict":["!","A","中"," "]}"""
        val dict = PaddleOnnxCodec.parseDictionary(raw)
        assertEquals(listOf("!", "A", "中", " "), dict)
    }

    @Test
    fun `ComicDetectorCodec packs 640x640 RGB tensor and filters inner bubbles`() {
        val image = ArgbImage(200, 100, IntArray(200 * 100) { Colors.opaque(255, 128, 0) })
        val tensor = ComicDetectorCodec.packInput(image)
        assertEquals(3 * 640 * 640, tensor.size)
        assertEquals(1f, tensor[0], 0.01f)
        assertEquals(128f / 255f, tensor[640 * 640], 0.01f)
        assertEquals(0f, tensor[2 * 640 * 640], 0.01f)

        val sizes = ComicDetectorCodec.origTargetSizes(image)
        assertEquals(200L, sizes[0])
        assertEquals(100L, sizes[1])

        // Label 0 (bubble) wraps Label 1 (text_bubble) -> only text_bubble kept; second bubble has no text -> inset added.
        val labels = longArrayOf(0L, 1L, 0L)
        val boxes = floatArrayOf(
            10f, 10f, 90f, 90f,
            20f, 20f, 80f, 80f,
            110f, 10f, 190f, 90f,
        )
        val scores = floatArrayOf(0.9f, 0.85f, 0.8f)
        val extracted = ComicDetectorCodec.extractBoxes(labels, boxes, scores, 200, 100, scoreThreshold = 0.4f)
        assertEquals(2, extracted.size)
        assertEquals(RectI(20, 20, 80, 80), extracted[0])
        assertTrue(extracted[1].left >= 110 && extracted[1].right <= 190)
    }

    @Test
    fun `CtdSegCodec packs multiple-of-64 input and extracts segmented text boxes`() {
        // 160 is an odd multiple of 32 (5 x 32) and used to make the CTD-1024 graph fail on its
        // skip connection; the packer rounds it to 192 (3 x 64) instead.
        val image = ArgbImage(320, 160, IntArray(320 * 160) { Colors.opaque(200, 100, 50) })
        val packed = CtdSegCodec.packInput(image)
        assertEquals(320, packed.inputWidth)
        assertEquals(192, packed.inputHeight)
        assertEquals(0, packed.inputWidth % 64)
        assertEquals(0, packed.inputHeight % 64)
        assertEquals(200f / 255f, packed.data[0], 0.01f)

        val prob = FloatArray(320 * 192)
        for (y in 20 until 50) {
            for (x in 40 until 120) {
                prob[y * 320 + x] = 0.9f
            }
        }
        val boxes = CtdSegCodec.extractBoxes(prob, 320, 192, packed.scaleX, packed.scaleY, 320, 160)
        assertEquals(1, boxes.size)
        assertTrue(boxes[0].left <= 40 && boxes[0].right >= 120)
        assertTrue(boxes[0].top <= 20 && boxes[0].bottom >= 40)
    }

    @Test
    fun `MiganCodec packs known mask as +0_5 and zeroed hole, unpacks only masked pixels`() {
        val w = 64
        val h = 32
        val crop = ArgbImage(w, h, IntArray(w * h) { Colors.opaque(255, 0, 0) })
        val maskData = ByteArray(w * h)
        for (y in 10 until 20) {
            for (x in 20 until 40) {
                maskData[y * w + x] = 1
            }
        }
        val mask = TextMask(
            left = 0,
            top = 0,
            width = w,
            height = h,
            data = maskData,
            backgroundArgb = Colors.opaque(255, 255, 255),
            backgroundContrast = 0f,
            inkArgb = Colors.opaque(0, 0, 0),
        )
        val input = MiganCodec.packInput(crop, mask)
        val plane = MiganCodec.MODEL_WIDTH * MiganCodec.MODEL_HEIGHT
        assertEquals(4 * plane, input.size)
        // Corner (0, 0) is known background -> mask channel +0.5f, red channel +1.0f
        assertEquals(0.5f, input[0], 0.01f)
        assertEquals(1.0f, input[plane], 0.02f)

        // Output fills everything with pure green (-1, +1, -1) -> only masked region becomes green
        val output = FloatArray(3 * plane) { idx ->
            when (idx / plane) {
                1 -> 1f
                else -> -1f
            }
        }
        val rebuilt = MiganCodec.unpackOutput(output, crop, mask)
        assertEquals(Colors.opaque(255, 0, 0), rebuilt.get(2, 2))
        assertEquals(Colors.opaque(0, 255, 0), rebuilt.get(30, 15))
    }
}
