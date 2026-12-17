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
 * ML Kit on-device OCR. One recognizer per writing system; in auto mode every model runs and
 * the results are merged, keeping whichever model read a given bubble most plausibly.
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
        val scale = recognizeScale(tile.image.width, tile.image.height, maxPixels)
        val bitmap = tile.image.toBitmap().let { original ->
            if (scale <= 1.01f) {
                original
            } else {
                Bitmap.createScaledBitmap(
                    original,
                    (original.width * scale).toInt(),
                    (original.height * scale).toInt(),
                    true,
                ).also { original.recycle() }
            }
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
            if (models.size == 1) mapped.first() else merge(mapped)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Narrow webtoon pages carry lettering that ML Kit reads better a little larger, so tiles are
     * upscaled before recognition and the boxes are scaled back afterwards.
     */
    private fun recognizeScale(tileWidth: Int, tileHeight: Int, maxPixels: Int): Float {
        val byWidth = if (tileWidth >= 1180) 1f else (1180f / tileWidth.toFloat()).coerceIn(1f, 1.75f)
        val pixels = (tileWidth.toFloat() * tileHeight.toFloat()).coerceAtLeast(1f)
        val byMemory = kotlin.math.sqrt(maxPixels.coerceAtLeast(1) / pixels).coerceIn(1f, 1.75f)
        return minOf(byWidth, byMemory)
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
                confidence = null,
                rotationDegrees = rotation,
                uprightWidthPx = upright?.first ?: 0,
                uprightHeightPx = upright?.second ?: 0,
            )
        }
        return regions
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

    /** Keeps the most plausible reading for each bubble across the four OCR models. */
    private fun merge(perModel: List<List<TextRegion>>): List<TextRegion> {
        val scored = perModel.flatten()
            .map { region -> region to plausibility(region.text, region.script) }
            .filter { it.second > 0.15f }
            .sortedByDescending { it.second }

        val accepted = ArrayList<TextRegion>()
        for ((region, _) in scored) {
            val overlaps = accepted.any { existing ->
                existing.box.iou(region.box) > 0.35f ||
                    existing.box.coverageBy(region.box) > 0.7f ||
                    region.box.coverageBy(existing.box) > 0.7f
            }
            if (!overlaps) accepted += region
        }
        return accepted
    }

    private fun plausibility(text: String, script: SourceScript): Float {
        val letters = text.count { it.isLetter() }
        if (letters == 0) return 0f
        var matching = 0
        for (char in text) {
            if (!char.isLetter()) continue
            val code = char.code
            val matches = when (script) {
                SourceScript.KOREAN -> code in 0xAC00..0xD7AF || code in 0x1100..0x11FF
                SourceScript.CHINESE -> code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF
                SourceScript.JAPANESE -> code in 0x3040..0x30FF || code in 0x4E00..0x9FFF
                SourceScript.LATIN -> code < 0x250
                SourceScript.AUTO -> true
            }
            if (matches) matching++
        }
        return matching.toFloat() / letters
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
