package com.manhwatranslate.vision

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextPart
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.OcrGeometry
import com.manhwatranslate.core.scan.OcrReadings
import com.manhwatranslate.core.scan.OcrResolution
import com.manhwatranslate.core.scan.OcrTileEnhancer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * ML Kit on-device OCR. One recognizer per writing system; in auto mode every model runs and the
 * results are merged by [OcrReadings], which weighs each model's own confidence against how much
 * of its text belongs to the script it was asked to read.
 *
 * The engine reports a confidence per recognised element, and this backend is where it becomes
 * useful: the pipeline re-reads a bubble it was unsure of from that bubble's own padded crop, and
 * merges four models' answers with something better than "which text looked plausible". A tile
 * whose lettering lost its contrast to re-encoding is repaired by [OcrTileEnhancer] first, and the
 * upscale itself is sized by [OcrResolution], the same arithmetic the pipeline cuts tiles with.
 */
class MlKitTextRecognizer : TileRecognizer {

    private val latin: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private val korean: TextRecognizer by lazy {
        TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    }

    private val chinese: TextRecognizer by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    private val japanese: TextRecognizer by lazy {
        TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
    }

    override fun warmUp() {
        // Touching the lazy clients loads ML Kit's native library and each script's model before
        // the first strip needs them. A failure here is not fatal: recognize() will try again.
        runCatching { listOf(latin, korean, chinese, japanese) }
    }

    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> =
        recognize(tile, script, RECOGNIZE_PIXEL_BUDGET)

    override suspend fun recognize(
        tile: ImageTile,
        script: SourceScript,
        maxPixels: Int,
    ): List<TextRegion> {
        val scale = OcrResolution.scale(tile.image.width, tile.image.height, maxPixels)
        // A page that has been re-encoded a few times comes back with its lettering a few levels
        // off its paper, and the detector then reads one flat tone. The enhancer measures that
        // distance and puts it back for the tiles that lost it; a tile that already spans the range
        // is handed over unchanged. It runs before the upscale so the enlarged bitmap carries the
        // separation instead of an interpolation of a hundred shades of grey.
        val prepared = OcrTileEnhancer.enhance(tile.image).image
        val source = prepared.toBitmap()
        val bitmap = if (scale <= 1.01f) {
            source
        } else {
            Bitmap.createScaledBitmap(
                source,
                OcrResolution.scaledWidth(source.width, scale),
                OcrResolution.scaledHeight(source.height, scale),
                true,
            ).also { scaled -> if (scaled !== source) source.recycle() }
        }
        return try {
            val models = if (script.isAuto) listOf(SourceScript.LATIN, SourceScript.KOREAN, SourceScript.CHINESE, SourceScript.JAPANESE)
            else listOf(script)
            val perModel = coroutineScope {
                models.map { model ->
                    async(Dispatchers.Default) {
                        runCatching { recognizeWith(model, bitmap, tile) }
                            .getOrDefault(emptyList<TextRegion>())
                    }
                }.awaitAll()
            }
            val mapped = perModel.map { model -> model.map { it.movedToPage(scale, tile) } }
            if (models.size == 1) mapped.first() else OcrReadings.merge(mapped)
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val RECOGNIZE_PIXEL_BUDGET = 2_200_000
    }

    private fun TextRegion.movedToPage(scale: Float, tile: ImageTile): TextRegion {
        fun toPage(box: RectI) = OcrGeometry.toPage(box, scale, tile.rect.left, tile.rect.top)
        return copy(
            box = toPage(box),
            lines = lines.map { line ->
                line.copy(
                    box = toPage(line.box),
                    parts = line.parts.map { part -> part.copy(box = toPage(part.box)) },
                )
            },
        )
    }

    private suspend fun recognizeWith(
        script: SourceScript,
        bitmap: Bitmap,
        tile: ImageTile,
    ): List<TextRegion> {
        val client = recognizerFor(script)
        val result = client.process(InputImage.fromBitmap(bitmap, 0)).awaitTask()
        val regions = ArrayList<TextRegion>()
        for ((index, block) in result.textBlocks.withIndex()) {
            if (block.text.isBlank()) continue
            val lineShapes = block.lines.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                val parts = line.elements.mapNotNull { element ->
                    val partBox = element.boundingBox ?: return@mapNotNull null
                    TextPart(
                        box = RectI(partBox.left, partBox.top, partBox.right, partBox.bottom),
                        text = element.text,
                    )
                }
                TextLine(
                    box = RectI(box.left, box.top, box.right, box.bottom),
                    text = line.text,
                    parts = parts,
                ) to lineShape(line)
            }.filter { it.first.text.isNotBlank() }
            val lines = lineShapes.map { it.first }
            if (lines.isEmpty()) continue
            val box = block.boundingBox?.let {
                RectI(it.left, it.top, it.right, it.bottom)
            } ?: lines.map { it.box }.reduce { acc, rect -> acc.union(rect) }
            // ML Kit reports the baseline angle of every line. Carrying it into the region is
            // what lets a tilted phone screen or a slanted caption be erased along the actual
            // glyphs instead of an axis-aligned box that clips their ends and catches the row
            // behind them. A block whose lines disagree is left level; that is not one baseline.
            val shapes = lineShapes.mapNotNull { it.second }
            val angles = shapes.map { it.angle }.filter { abs(it) >= 1.5f && abs(it) <= 45f }
            val rotation = if (shapes.size == lines.size && angles.size == lines.size) {
                angles.sorted()[angles.size / 2]
            } else {
                0f
            }
            val upright = if (rotation != 0f) uprightGeometry(box, rotation, shapes) else null
            regions += TextRegion(
                id = index,
                box = box,
                lines = lines,
                text = block.text,
                script = script,
                confidence = readingConfidence(block),
                rotationDegrees = rotation,
                uprightWidthPx = upright?.first ?: 0,
                uprightHeightPx = upright?.second ?: 0,
            )
        }
        return regions
    }

    /**
     * How sure ML Kit is of a block, as the letter-weighted mean of its elements' own confidence.
     *
     * The engine reports a confidence per recognised element and per line, and until now this
     * backend threw it away, so every ML Kit region looked perfectly certain to the pipeline: the
     * pass that re-reads an unsure bubble from its own padded crop never ran, and a tile read by
     * four models had nothing but a script check to choose between their answers. Weighting by the
     * elements' letters rather than averaging the lines stops a one-letter fragment from deciding
     * a twelve-letter caption, and a line with no elements falls back to the line's own number.
     * Null means the engine gave no confidence at all, which is not the same as being unsure.
     */
    private fun readingConfidence(block: Text.TextBlock): Float? {
        var weighted = 0f
        var letters = 0
        for (line in block.lines) {
            var lineWeighted = 0f
            var lineLetters = 0
            for (element in line.elements) {
                val count = element.text.count { it.isLetter() }
                if (count == 0) continue
                val confidence = element.confidence.takeIf { it.isFinite() && it > 0f } ?: continue
                lineWeighted += confidence.coerceAtMost(1f) * count
                lineLetters += count
            }
            if (lineLetters > 0) {
                weighted += lineWeighted
                letters += lineLetters
                continue
            }
            val count = line.text.count { it.isLetter() }
            if (count == 0) continue
            val confidence = line.confidence.takeIf { it.isFinite() && it > 0f } ?: continue
            weighted += confidence.coerceAtMost(1f) * count
            letters += count
        }
        if (letters == 0) return null
        return weighted / letters
    }

    private data class LineShape(
        val angle: Float,
        val width: Float,
        val height: Float,
        val centerX: Float,
        val centerY: Float,
    )

    private fun lineShape(line: Text.Line): LineShape? {
        val corners = line.cornerPoints ?: return null
        if (corners.size != 4) return null
        val fromCorners = Math.toDegrees(
            atan2(
                (corners[1].y - corners[0].y).toDouble(),
                (corners[1].x - corners[0].x).toDouble(),
            ),
        ).toFloat()
        val angle = line.angle.takeIf { abs(it) >= 1.5f && abs(it) <= 45f } ?: fromCorners
        if (abs(angle) < 1.5f || abs(angle) > 45f) return null
        val width = hypot((corners[1].x - corners[0].x).toDouble(), (corners[1].y - corners[0].y).toDouble()).toFloat()
        val height = hypot((corners[2].x - corners[1].x).toDouble(), (corners[2].y - corners[1].y).toDouble()).toFloat()
        if (width < 4f || height < 4f) return null
        val centerX = corners.sumOf { it.x.toDouble() }.toFloat() / corners.size
        val centerY = corners.sumOf { it.y.toDouble() }.toFloat() / corners.size
        return LineShape(angle, width, height, centerX, centerY)
    }

    /** The upright size of a turned block, measured from its lines rather than its inflated box. */
    private fun uprightGeometry(box: RectI, rotation: Float, shapes: List<LineShape>): Pair<Int, Int>? {
        if (box.width <= 0 || box.height <= 0 || shapes.isEmpty()) return null
        val radians = Math.toRadians(rotation.toDouble())
        val cos = cos(radians).toFloat()
        val sin = sin(radians).toFloat()
        // Measure the block from its lines, not from the axis-aligned box. A rotated box is
        // inflated by the tilt, and solving it as one solid rectangle turns a two-line message
        // into a sliver. The perpendicular distance between line centres already contains the
        // line heights, so the block height is the sum of those heights plus the real gaps.
        val order = shapes.sortedBy { -sin * it.centerX + cos * it.centerY }
        var height = order.sumOf { it.height.toDouble() }.toFloat()
        for (index in 1 until order.size) {
            val above = order[index - 1]
            val below = order[index]
            val aboveNormal = -sin * above.centerX + cos * above.centerY
            val belowNormal = -sin * below.centerX + cos * below.centerY
            val gap = (belowNormal - aboveNormal) - (above.height + below.height) / 2f
            if (gap > 0f) height += gap
        }
        val width = (shapes.maxOfOrNull { it.width } ?: 0f)
            .coerceAtLeast(1f)
            .roundToInt()
        return width.coerceAtLeast(1) to height.roundToInt().coerceAtLeast(1)
    }

    private fun recognizerFor(script: SourceScript): TextRecognizer = when (script) {
        SourceScript.KOREAN -> korean
        SourceScript.CHINESE -> chinese
        SourceScript.JAPANESE -> japanese
        else -> latin
    }

    fun close() {
        listOf(latin, korean, chinese, japanese).forEach { runCatching { it.close() } }
    }
}

fun com.manhwatranslate.core.image.ArgbImage.toBitmap(): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    return bitmap
}
