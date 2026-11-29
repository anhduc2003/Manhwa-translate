package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import kotlin.math.roundToInt

/**
 * Pure-JVM packing and post-processing for the optional comic-text-detector graph
 * (`comic-text-detector.onnx`, the dmMaze detector behind BallonsTranslator and mokuro).
 *
 * The graph answers twice per run: a YOLO head names text blocks at line level (`blk`), and a
 * segmentation branch paints the lettering pixels (`seg`). The block head is what gives clean line
 * boxes, including for lettering drawn straight onto the artwork; the mask is what measures the
 * angle a stylised sound effect is drawn at, which no box head can express.
 */
object ComicTextDetectorCodec {

    const val INPUT = 1024

    /** One row of the block head: centre x, centre y, width, height, objectness, two classes. */
    const val BLOCK_STRIDE = 7

    /** The graph answers at page scale, so a page is fed whole rather than windowed. */
    const val MAX_ASPECT = 1.8f

    data class PackedInput(
        val data: FloatArray,
        val scale: Float,
        val contentWidth: Int,
        val contentHeight: Int,
    )

    /**
     * Places [image] in a `1024 x 1024` white frame with its aspect kept, so the graph sees a page
     * the shape it was trained on rather than a stretched one. [PackedInput.scale] maps input
     * pixels back to the page.
     */
    fun packInput(image: ArgbImage, side: Int = INPUT): PackedInput {
        val out = FloatArray(3 * side * side)
        java.util.Arrays.fill(out, 1f)
        if (image.width <= 0 || image.height <= 0) {
            return PackedInput(out, 1f, 0, 0)
        }
        val scale = minOf(side.toFloat() / image.width, side.toFloat() / image.height)
        val contentWidth = (image.width * scale).roundToInt().coerceIn(1, side)
        val contentHeight = (image.height * scale).roundToInt().coerceIn(1, side)
        val plane = side * side
        val stepX = image.width.toFloat() / contentWidth.toFloat()
        val stepY = image.height.toFloat() / contentHeight.toFloat()

        for (y in 0 until contentHeight) {
            val fy = ((y + 0.5f) * stepY - 0.5f).coerceIn(0f, (image.height - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = (y0 + 1).coerceAtMost(image.height - 1)
            val wy = fy - y0
            val row0 = y0 * image.width
            val row1 = y1 * image.width
            val dstRow = y * side
            for (x in 0 until contentWidth) {
                val fx = ((x + 0.5f) * stepX - 0.5f).coerceIn(0f, (image.width - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = (x0 + 1).coerceAtMost(image.width - 1)
                val wx = fx - x0
                val p00 = image.pixels[row0 + x0]
                val p10 = image.pixels[row0 + x1]
                val p01 = image.pixels[row1 + x0]
                val p11 = image.pixels[row1 + x1]
                val index = dstRow + x
                out[index] = bilerp(p00, p10, p01, p11, wx, wy, 16) / 255f
                out[plane + index] = bilerp(p00, p10, p01, p11, wx, wy, 8) / 255f
                out[2 * plane + index] = bilerp(p00, p10, p01, p11, wx, wy, 0) / 255f
            }
        }
        return PackedInput(out, scale, contentWidth, contentHeight)
    }

    /**
     * Decodes the block head into line proposals. The head answers with a cluster of near-identical
     * boxes per line, so overlapping answers are suppressed by IoU and by their own centre distance.
     */
    fun extractBlocks(
        blocks: FloatArray,
        count: Int,
        packed: PackedInput,
        sourceWidth: Int,
        sourceHeight: Int,
        threshold: Float = 0.3f,
        iouThreshold: Float = 0.45f,
    ): List<TextProposal> {
        if (sourceWidth <= 0 || sourceHeight <= 0 || packed.scale <= 0f) return emptyList()
        val rows = minOf(count, blocks.size / BLOCK_STRIDE)
        val candidates = ArrayList<Pair<RectI, Float>>(rows)
        for (i in 0 until rows) {
            val base = i * BLOCK_STRIDE
            val objectness = blocks[base + 4]
            val score = objectness * maxOf(blocks[base + 5], blocks[base + 6])
            if (score < threshold) continue
            val centerX = blocks[base] / packed.scale
            val centerY = blocks[base + 1] / packed.scale
            val halfWidth = blocks[base + 2] / packed.scale / 2f
            val halfHeight = blocks[base + 3] / packed.scale / 2f
            val rect = RectI(
                (centerX - halfWidth).roundToInt().coerceIn(0, sourceWidth - 1),
                (centerY - halfHeight).roundToInt().coerceIn(0, sourceHeight - 1),
                (centerX + halfWidth).roundToInt().coerceIn(1, sourceWidth),
                (centerY + halfHeight).roundToInt().coerceIn(1, sourceHeight),
            )
            if (rect.width < 6 || rect.height < 6) continue
            candidates += rect to score
        }
        return suppress(candidates, iouThreshold).map { TextProposal(it) }
    }

    /** Regroups the segmentation branch's mask into lines, with the angle each is drawn at. */
    fun extractLines(
        segProb: FloatArray,
        width: Int,
        height: Int,
        packed: PackedInput,
        sourceWidth: Int,
        sourceHeight: Int,
        options: LineProposals.Options = LineProposals.Options(),
    ): List<TextProposal> = LineProposals.fromMask(
        probability = segProb,
        width = width,
        height = height,
        scaleX = packed.scale,
        scaleY = packed.scale,
        sourceWidth = sourceWidth,
        sourceHeight = sourceHeight,
        options = options,
    )

    /**
     * Segments to feed the graph, in page pixels. It answers at page scale, so a page goes in whole
     * whenever its shape is page-like; a webtoon strip is cut into page-shaped pieces instead of
     * being squashed into one square, which would shrink its lettering past recognition.
     */
    fun segments(width: Int, height: Int): List<RectI> {
        if (width <= 0 || height <= 0) return emptyList()
        val segmentHeight = (width * MAX_ASPECT).toInt().coerceAtLeast(width)
        if (height <= segmentHeight) return listOf(RectI(0, 0, width, height))
        val overlap = (segmentHeight * 0.15f).toInt()
        val stride = (segmentHeight - overlap).coerceAtLeast(1)
        val segments = ArrayList<RectI>()
        var top = 0
        while (top + segmentHeight < height) {
            segments += RectI(0, top, width, top + segmentHeight)
            top += stride
        }
        segments += RectI(0, (height - segmentHeight).coerceAtLeast(0), width, height)
        return segments
    }

    private fun suppress(candidates: List<Pair<RectI, Float>>, iouThreshold: Float): List<RectI> {
        if (candidates.isEmpty()) return emptyList()
        val sorted = candidates.sortedByDescending { it.second }
        val kept = ArrayList<RectI>(sorted.size)
        for ((rect, _) in sorted) {
            val suppressed = kept.any { existing ->
                iou(existing, rect) >= iouThreshold || nearSameBox(existing, rect)
            }
            if (!suppressed) kept += rect
        }
        return kept
    }

    /** A box whose edges sit within a glyph of another is the same line answered twice. */
    private fun nearSameBox(a: RectI, b: RectI): Boolean {
        val slack = (minOf(a.width, a.height, b.width, b.height) / 4).coerceIn(2, 12)
        return kotlin.math.abs(a.left - b.left) <= slack &&
            kotlin.math.abs(a.top - b.top) <= slack &&
            kotlin.math.abs(a.right - b.right) <= slack &&
            kotlin.math.abs(a.bottom - b.bottom) <= slack
    }

    private fun iou(a: RectI, b: RectI): Float {
        val inter = a.intersection(b)?.area?.toFloat() ?: return 0f
        val union = a.area.toFloat() + b.area.toFloat() - inter
        return if (union <= 0f) 0f else inter / union
    }

    private fun bilerp(p00: Int, p10: Int, p01: Int, p11: Int, wx: Float, wy: Float, shift: Int): Float {
        val c00 = ((p00 shr shift) and 0xFF).toFloat()
        val c10 = ((p10 shr shift) and 0xFF).toFloat()
        val c01 = ((p01 shr shift) and 0xFF).toFloat()
        val c11 = ((p11 shr shift) and 0xFF).toFloat()
        val top = c00 + (c10 - c00) * wx
        val bottom = c01 + (c11 - c01) * wx
        return top + (bottom - top) * wy
    }
}
