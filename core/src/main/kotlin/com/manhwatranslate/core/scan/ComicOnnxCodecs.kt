package com.manhwatranslate.core.scan

import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.roundToInt

/**
 * Pure-JVM tensor packing and post-processing for the bundled on-device comic ONNX models:
 * - [ComicDetectorCodec]: `assets/onnx/comic-detector.onnx` (D-FINE bubble & text detector)
 * - [CtdSegCodec]: `assets/onnx/ctd-seg-1024.onnx` (Comic Text Detector segmentation mask)
 * - [MiganCodec]: `assets/inpaint/migan-core-fp16.onnx` (Picsart MI-GAN neural inpainter)
 */
object ComicDetectorCodec {
    const val INPUT_SIZE = 640
    const val LABEL_BUBBLE = 0L
    const val LABEL_TEXT_BUBBLE = 1L
    const val LABEL_TEXT_FREE = 2L

    /**
     * Bilinearly resizes [image] into `[1, 3, 640, 640]` RGB NCHW normalized to `[0, 1]`.
     */
    fun packInput(image: ArgbImage): FloatArray {
        val w = INPUT_SIZE
        val h = INPUT_SIZE
        val plane = w * h
        val out = FloatArray(3 * plane)
        if (image.width <= 0 || image.height <= 0) return out

        val scaleX = image.width.toFloat() / w.toFloat()
        val scaleY = image.height.toFloat() / h.toFloat()

        for (y in 0 until h) {
            val fy = ((y + 0.5f) * scaleY - 0.5f).coerceIn(0f, (image.height - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = (y0 + 1).coerceAtMost(image.height - 1)
            val wy = fy - y0
            val row0 = y0 * image.width
            val row1 = y1 * image.width
            val dstRow = y * w
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * scaleX - 0.5f).coerceIn(0f, (image.width - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = (x0 + 1).coerceAtMost(image.width - 1)
                val wx = fx - x0

                val p00 = image.pixels[row0 + x0]
                val p10 = image.pixels[row0 + x1]
                val p01 = image.pixels[row1 + x0]
                val p11 = image.pixels[row1 + x1]

                val idx = dstRow + x
                out[idx] = bilerpChannel(p00, p10, p01, p11, wx, wy, 16) / 255f
                out[plane + idx] = bilerpChannel(p00, p10, p01, p11, wx, wy, 8) / 255f
                out[2 * plane + idx] = bilerpChannel(p00, p10, p01, p11, wx, wy, 0) / 255f
            }
        }
        return out
    }

    fun origTargetSizes(image: ArgbImage): LongArray =
        longArrayOf(image.width.toLong(), image.height.toLong())

    /** What the bubble detector answered: the text it found, and the bubbles those texts sit in. */
    data class Boxes(
        val text: List<RectI>,
        val bubbles: List<RectI>,
    )

    /**
     * Extracts text-bearing regions from `comic-detector.onnx` outputs (`labels`, `boxes`, `scores`).
     * Direct text predictions (`text_bubble`, `text_free`) are kept verbatim; an outer `bubble` box
     * is added (shrunk slightly inward) only when no inner text prediction falls inside it.
     *
     * The bubbles themselves come back too: a line of lettering inside a bubble is read as part of
     * that bubble, and only the bubble's own box can hold the translation.
     */
    fun extractBoxes(
        labels: LongArray,
        boxes: FloatArray,
        scores: FloatArray,
        imageWidth: Int,
        imageHeight: Int,
        scoreThreshold: Float = 0.40f,
    ): Boxes {
        if (imageWidth <= 0 || imageHeight <= 0) return Boxes(emptyList(), emptyList())
        val count = minOf(labels.size, scores.size, boxes.size / 4)
        val textCandidates = ArrayList<Pair<RectI, Float>>()
        val bubbleCandidates = ArrayList<Pair<RectI, Float>>()

        for (i in 0 until count) {
            val score = scores[i]
            if (score < scoreThreshold) continue
            val base = i * 4
            val x1 = boxes[base].roundToInt().coerceIn(0, imageWidth - 1)
            val y1 = boxes[base + 1].roundToInt().coerceIn(0, imageHeight - 1)
            val x2 = boxes[base + 2].roundToInt().coerceIn(x1 + 1, imageWidth)
            val y2 = boxes[base + 3].roundToInt().coerceIn(y1 + 1, imageHeight)
            val rect = RectI(x1, y1, x2, y2)
            if (rect.width < 8 || rect.height < 8) continue

            when (labels[i]) {
                LABEL_TEXT_BUBBLE, LABEL_TEXT_FREE -> textCandidates += rect to score
                LABEL_BUBBLE -> bubbleCandidates += rect to score
            }
        }

        val keptText = nms(textCandidates, iouThreshold = 0.65f)
        val keptBubbles = nms(bubbleCandidates, iouThreshold = 0.65f)
        val result = ArrayList<RectI>(keptText.size + keptBubbles.size)
        result += keptText

        for (bubble in keptBubbles) {
            val hasInnerText = keptText.any { text ->
                val inter = bubble.intersection(text)?.area ?: 0L
                val textArea = text.area.coerceAtLeast(1L)
                inter.toFloat() / textArea.toFloat() >= 0.45f
            }
            if (!hasInnerText) {
                val insetX = (bubble.width * 0.08f).roundToInt()
                val insetY = (bubble.height * 0.08f).roundToInt()
                val inner = RectI(
                    left = (bubble.left + insetX).coerceIn(0, imageWidth - 1),
                    top = (bubble.top + insetY).coerceIn(0, imageHeight - 1),
                    right = (bubble.right - insetX).coerceIn(1, imageWidth),
                    bottom = (bubble.bottom - insetY).coerceIn(1, imageHeight),
                )
                if (inner.width >= 10 && inner.height >= 10) result += inner
            }
        }
        return Boxes(text = result, bubbles = keptBubbles)
    }

    private fun nms(candidates: List<Pair<RectI, Float>>, iouThreshold: Float): List<RectI> {
        if (candidates.isEmpty()) return emptyList()
        val sorted = candidates.sortedByDescending { it.second }
        val kept = ArrayList<RectI>(sorted.size)
        for ((rect, _) in sorted) {
            val suppressed = kept.any { existing -> iou(existing, rect) >= iouThreshold }
            if (!suppressed) kept += rect
        }
        return kept
    }

    private fun iou(a: RectI, b: RectI): Float {
        val inter = a.intersection(b)?.area?.toFloat() ?: return 0f
        val union = a.area.toFloat() + b.area.toFloat() - inter
        return if (union <= 0f) 0f else inter / union
    }
}

object CtdSegCodec {
    const val MAX_SIDE = 1024

    /**
     * Both sides are rounded up to this. The U-Net halves its grid four times and concatenates the
     * skip connections, so an odd grid count at the deepest level does not fit and the whole run
     * fails — 672 and 544 pixels wide threw, while 640 and 704 were fine. Rounding to 32 left half
     * the page widths in that broken set.
     */
    const val ALIGN = 64

    data class PackedInput(
        val data: FloatArray,
        val inputWidth: Int,
        val inputHeight: Int,
        val scaleX: Float,
        val scaleY: Float,
    )

    /**
     * Scales [image] so its longest side is at most [maxSide] and rounds both dimensions up to a
     * multiple of [ALIGN], packing NCHW RGB floats in `[0, 1]`.
     */
    fun packInput(image: ArgbImage, maxSide: Int = MAX_SIDE): PackedInput {
        val ratio = minOf(1f, maxSide.toFloat() / maxOf(image.width, image.height).toFloat())
        val rawW = (image.width * ratio).roundToInt().coerceAtLeast(ALIGN)
        val rawH = (image.height * ratio).roundToInt().coerceAtLeast(ALIGN)
        val targetW = alignUp(rawW)
        val targetH = alignUp(rawH)

        val plane = targetW * targetH
        val out = FloatArray(3 * plane)
        val scaleX = targetW.toFloat() / image.width.toFloat()
        val scaleY = targetH.toFloat() / image.height.toFloat()

        for (y in 0 until targetH) {
            val sy = ((y + 0.5f) / scaleY - 0.5f).roundToInt().coerceIn(0, image.height - 1)
            val srcRow = sy * image.width
            val dstRow = y * targetW
            for (x in 0 until targetW) {
                val sx = ((x + 0.5f) / scaleX - 0.5f).roundToInt().coerceIn(0, image.width - 1)
                val pixel = image.pixels[srcRow + sx]
                val idx = dstRow + x
                out[idx] = Colors.red(pixel) / 255f
                out[plane + idx] = Colors.green(pixel) / 255f
                out[2 * plane + idx] = Colors.blue(pixel) / 255f
            }
        }
        return PackedInput(out, targetW, targetH, scaleX, scaleY)
    }

    private fun alignUp(value: Int): Int =
        ((value + ALIGN - 1) / ALIGN * ALIGN).coerceAtLeast(ALIGN)

    /**
     * Regroups `ctd-seg-1024.onnx`'s post-sigmoid `seg` mask `[1, 1, H, W]` into line proposals:
     * the mask answers with lettering pixels, and [LineProposals] joins them into the lines and
     * sound effects a reader can take on, with the angle each is drawn at.
     */
    fun extractProposals(
        segProb: FloatArray,
        width: Int,
        height: Int,
        scaleX: Float,
        scaleY: Float,
        sourceWidth: Int,
        sourceHeight: Int,
        options: LineProposals.Options = LineProposals.Options(),
    ): List<TextProposal> = LineProposals.fromMask(
        probability = segProb,
        width = width,
        height = height,
        scaleX = scaleX,
        scaleY = scaleY,
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        options = options,
    )
}

object MiganCodec {
    const val MODEL_WIDTH = 256
    const val MODEL_HEIGHT = 128

    /**
     * Packs `(crop, mask)` into MI-GAN's `[1, 4, 128, 256]` input tensor:
     * - Channel 0: `knownMask - 0.5f` (`+0.5f` known background, `-0.5f` masked hole)
     * - Channels 1..3 (RGB): `(pixel / 127.5f - 1f) * knownMask` (zeroed inside hole)
     *
     * When [rotate90] is true (tall vertical speech bubbles), the source crop is transposed 90°
     * clockwise into the `256x128` landscape frame so aspect ratio is preserved cleanly.
     */
    fun packInput(crop: ArgbImage, mask: TextMask, rotate90: Boolean = false): FloatArray {
        val out = FloatArray(4 * MODEL_WIDTH * MODEL_HEIGHT)
        packInputInto(crop, mask, rotate90, out)
        return out
    }

    /**
     * Packs one window into a caller-owned buffer, so tiled inference reuses one allocation per
     * session instead of one 512 KB tensor per tile.
     */
    fun packInputInto(crop: ArgbImage, mask: TextMask, rotate90: Boolean, out: FloatArray) {
        java.util.Arrays.fill(out, 0f)
        val w = MODEL_WIDTH
        val h = MODEL_HEIGHT
        val plane = w * h
        if (crop.width <= 0 || crop.height <= 0) return

        val logicalW = if (rotate90) crop.height else crop.width
        val logicalH = if (rotate90) crop.width else crop.height
        val scaleX = logicalW.toFloat() / w.toFloat()
        val scaleY = logicalH.toFloat() / h.toFloat()

        for (my in 0 until h) {
            val fy = ((my + 0.5f) * scaleY - 0.5f).coerceIn(0f, (logicalH - 1).toFloat())
            val yStart = (my * scaleY).toInt().coerceIn(0, logicalH - 1)
            val yEnd = (((my + 1) * scaleY).toInt()).coerceIn(yStart, logicalH - 1)
            val dstRow = my * w
            for (mx in 0 until w) {
                val fx = ((mx + 0.5f) * scaleX - 0.5f).coerceIn(0f, (logicalW - 1).toFloat())
                val xStart = (mx * scaleX).toInt().coerceIn(0, logicalW - 1)
                val xEnd = (((mx + 1) * scaleX).toInt()).coerceIn(xStart, logicalW - 1)

                var hole = false
                loop@ for (ly in yStart..yEnd) {
                    for (lx in xStart..xEnd) {
                        val sx = if (rotate90) ly else lx
                        val sy = if (rotate90) (crop.height - 1 - lx) else ly
                        if (sx >= mask.left && sy >= mask.top && sx < mask.right && sy < mask.bottom &&
                            mask.at(sx - mask.left, sy - mask.top)
                        ) {
                            hole = true
                            break@loop
                        }
                    }
                }
                val known = if (hole) 0f else 1f
                val idx = dstRow + mx
                out[idx] = known - 0.5f
                if (known > 0f) {
                    val sx = if (rotate90) fy else fx
                    val sy = if (rotate90) ((crop.height - 1).toFloat() - fx) else fy
                    val x0 = sx.toInt().coerceIn(0, crop.width - 1)
                    val x1 = (x0 + 1).coerceAtMost(crop.width - 1)
                    val y0 = sy.toInt().coerceIn(0, crop.height - 1)
                    val y1 = (y0 + 1).coerceAtMost(crop.height - 1)
                    val wx = (sx - x0).coerceIn(0f, 1f)
                    val wy = (sy - y0).coerceIn(0f, 1f)
                    val p00 = crop.pixels[y0 * crop.width + x0]
                    val p10 = crop.pixels[y0 * crop.width + x1]
                    val p01 = crop.pixels[y1 * crop.width + x0]
                    val p11 = crop.pixels[y1 * crop.width + x1]
                    out[plane + idx] = (bilerpChannel(p00, p10, p01, p11, wx, wy, 16) / 127.5f) - 1f
                    out[2 * plane + idx] = (bilerpChannel(p00, p10, p01, p11, wx, wy, 8) / 127.5f) - 1f
                    out[3 * plane + idx] = (bilerpChannel(p00, p10, p01, p11, wx, wy, 0) / 127.5f) - 1f
                }
            }
        }
    }

    /**
     * Maps MI-GAN's `[1, 3, 128, 256]` RGB output in `[-1, 1]` back into [crop] coordinates,
     * replacing only pixels inside [mask].
     */
    fun unpackOutput(
        output: FloatArray,
        crop: ArgbImage,
        mask: TextMask,
        rotate90: Boolean = false,
    ): ArgbImage {
        val rebuilt = crop.copy()
        unpackMasked(output, rebuilt, mask, rotate90)
        return rebuilt
    }

    /**
     * Writes the network's reconstruction of the masked pixels straight into [target], which must
     * already hold the window's source pixels. Non-masked pixels are never touched.
     */
    fun unpackMasked(
        output: FloatArray,
        target: ArgbImage,
        mask: TextMask,
        rotate90: Boolean = false,
    ) {
        val plane = MODEL_WIDTH * MODEL_HEIGHT
        if (output.size < 3 * plane) return
        val crop = target
        val logicalW = if (rotate90) crop.height else crop.width
        val logicalH = if (rotate90) crop.width else crop.height

        for (y in 0 until mask.height) {
            val dstY = mask.top + y
            if (dstY < 0 || dstY >= crop.height) continue
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val dstX = mask.left + x
                if (dstX < 0 || dstX >= crop.width) continue

                val lx = if (rotate90) (crop.height - 1 - dstY) else dstX
                val ly = if (rotate90) dstX else dstY
                val fx = ((lx + 0.5f) * MODEL_WIDTH.toFloat() / logicalW.toFloat() - 0.5f)
                    .coerceIn(0f, (MODEL_WIDTH - 1).toFloat())
                val fy = ((ly + 0.5f) * MODEL_HEIGHT.toFloat() / logicalH.toFloat() - 0.5f)
                    .coerceIn(0f, (MODEL_HEIGHT - 1).toFloat())

                val r = sampleNormChannel(output, 0, fx, fy)
                val g = sampleNormChannel(output, plane, fx, fy)
                val b = sampleNormChannel(output, 2 * plane, fx, fy)
                target.set(dstX, dstY, Colors.opaque(r, g, b))
            }
        }
    }

    private fun sampleNormChannel(buf: FloatArray, planeOffset: Int, fx: Float, fy: Float): Int {
        val x0 = fx.toInt()
        val x1 = (x0 + 1).coerceAtMost(MODEL_WIDTH - 1)
        val y0 = fy.toInt()
        val y1 = (y0 + 1).coerceAtMost(MODEL_HEIGHT - 1)
        val wx = fx - x0
        val wy = fy - y0

        val v00 = buf[planeOffset + y0 * MODEL_WIDTH + x0]
        val v10 = buf[planeOffset + y0 * MODEL_WIDTH + x1]
        val v01 = buf[planeOffset + y1 * MODEL_WIDTH + x0]
        val v11 = buf[planeOffset + y1 * MODEL_WIDTH + x1]

        val top = v00 + (v10 - v00) * wx
        val bot = v01 + (v11 - v01) * wx
        val value = top + (bot - top) * wy
        return ((value + 1f) * 127.5f).roundToInt().coerceIn(0, 255)
    }
}

private fun bilerpChannel(
    p00: Int,
    p10: Int,
    p01: Int,
    p11: Int,
    wx: Float,
    wy: Float,
    shift: Int,
): Float {
    val c00 = ((p00 shr shift) and 0xFF).toFloat()
    val c10 = ((p10 shr shift) and 0xFF).toFloat()
    val c01 = ((p01 shr shift) and 0xFF).toFloat()
    val c11 = ((p11 shr shift) and 0xFF).toFloat()
    val top = c00 + (c10 - c00) * wx
    val bot = c01 + (c11 - c01) * wx
    return top + (bot - top) * wy
}
