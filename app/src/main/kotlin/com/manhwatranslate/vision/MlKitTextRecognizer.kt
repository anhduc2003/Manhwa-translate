package com.manhwatranslate.vision

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.scan.BubbleBoundary
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.OcrGeometry
import com.manhwatranslate.core.scan.RegionSplitter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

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

    override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
        val scale = recognizeScale(tile.image.width, tile.image.height)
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
                        runCatching { recognizeWith(model, bitmap, tile, scale) }
                            .getOrDefault(emptyList<TextRegion>())
                    }
                }.awaitAll()
            }
            val mapped = perModel.map { model -> model.map { it.translatedToPage(tile) } }
            if (models.size == 1) mapped.first() else merge(mapped)
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * Narrow webtoon pages carry lettering that ML Kit reads better a little larger, so tiles are
     * upscaled before recognition and the boxes are scaled back afterwards.
     */
    private fun recognizeScale(tileWidth: Int, tileHeight: Int): Float {
        val byWidth = if (tileWidth >= 1400) 1f else (1400f / tileWidth.toFloat()).coerceIn(1f, 2f)
        val pixels = (tileWidth.toFloat() * tileHeight.toFloat()).coerceAtLeast(1f)
        val byMemory = kotlin.math.sqrt(RECOGNIZE_PIXEL_BUDGET / pixels).coerceIn(1f, 2f)
        return minOf(byWidth, byMemory)
    }

    private companion object {
        /**
         * Upscaling helps small lettering, but recognition time follows the pixel count and a
         * narrow webtoon tile was being blown up to four megapixels before every model saw it.
         * 3.4 MP lifts a 720 px page by 1.6x and an 800 px strip by 1.5x, which reads the small
         * lettering webtoon sites compress into their strips without paying the full cost of a
         * four-megapixel tile on every model.
         */
        const val RECOGNIZE_PIXEL_BUDGET = 3_400_000f
    }

    private fun TextRegion.translatedToPage(tile: ImageTile): TextRegion =
        translated(tile.rect.left, tile.rect.top)

    private suspend fun recognizeWith(
        script: SourceScript,
        bitmap: Bitmap,
        tile: ImageTile,
        scale: Float,
    ): List<TextRegion> {
        val client = recognizerFor(script)
        val result = client.process(InputImage.fromBitmap(bitmap, 0)).awaitTask()
        val regions = ArrayList<TextRegion>()
        for ((index, block) in result.textBlocks.withIndex()) {
            if (block.text.isBlank()) continue
            val lines = block.lines.flatMap { splitLineByElements(it, tile, scale) }
                .filter { it.text.isNotBlank() }
            if (lines.isEmpty()) continue
            // Convert lines directly into tile-local pixels so RegionSplitter can split any
            // ML Kit block that merged inner bubble dialogue with adjacent outer handwriting.
            val tileLines = lines.map { line ->
                line.copy(box = OcrGeometry.toPage(line.box, scale, 0, 0))
            }
            val tileBox = tileLines.map { it.box }.reduce { acc, rect -> acc.union(rect) }
            val rawRegion = TextRegion(
                id = index,
                box = tileBox,
                lines = tileLines,
                text = tileLines.joinToString(" ") { it.text },
                script = script,
                confidence = null,
            )
            regions += RegionSplitter.split(tile.image, listOf(rawRegion))
        }
        return regions.mapIndexed { idx, region -> region.copy(id = idx) }
    }

    /**
     * Splits a single ML Kit [Text.Line] at word (`element`) boundaries when an adjacent outer note
     * sitting near the same Y baseline was fused into the line across a bubble border, wide gap,
     * or sudden height/style discontinuity.
     */
    private fun splitLineByElements(
        line: Text.Line,
        tile: ImageTile,
        scale: Float,
    ): List<TextLine> {
        val fallbackBox = line.boundingBox ?: return emptyList()
        val elements = line.elements.filter { it.text.isNotBlank() && it.boundingBox != null }
        if (elements.size < 2) {
            return listOf(TextLine(RectI(fallbackBox.left, fallbackBox.top, fallbackBox.right, fallbackBox.bottom), line.text))
        }
        val chunks = ArrayList<MutableList<Text.Element>>()
        var current = arrayListOf(elements.first())
        for (i in 1 until elements.size) {
            val prev = elements[i - 1]
            val curr = elements[i]
            val prevRect = prev.boundingBox!!
            val currRect = curr.boundingBox!!
            val prevTile = OcrGeometry.toPage(RectI(prevRect.left, prevRect.top, prevRect.right, prevRect.bottom), scale, 0, 0)
            val currTile = OcrGeometry.toPage(RectI(currRect.left, currRect.top, currRect.right, currRect.bottom), scale, 0, 0)
            val lh = maxOf(prevTile.height, currTile.height, 10)
            val minH = minOf(prevTile.height, currTile.height).coerceAtLeast(1)
            val gapX = currTile.left - prevTile.right
            val shiftedY = kotlin.math.abs(currTile.centerY - prevTile.centerY) > lh * 0.75f
            val wideGap = gapX > maxOf((lh * 1.35f).toInt(), 18)
            val styleJump = minH <= lh * 0.62f && gapX >= lh * 0.45f
            val wallBetween = BubbleBoundary.separated(tile.image, prevTile, currTile, lh)
            if (wideGap || shiftedY || styleJump || wallBetween) {
                chunks += current
                current = arrayListOf(curr)
            } else {
                current += curr
            }
        }
        chunks += current
        if (chunks.size == 1) {
            return listOf(TextLine(RectI(fallbackBox.left, fallbackBox.top, fallbackBox.right, fallbackBox.bottom), line.text))
        }
        return chunks.map { chunk ->
            val box = chunk.map { el ->
                val r = el.boundingBox!!
                RectI(r.left, r.top, r.right, r.bottom)
            }.reduce { acc, rect -> acc.union(rect) }
            TextLine(box = box, text = chunk.joinToString(" ") { it.text })
        }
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
        if (letters == 0) {
            // Punctuation or numeric bubbles ("?!", "...", "100%") have no letters but are real regions.
            if (text.none { !it.isWhitespace() }) return 0f
            return if (script == SourceScript.LATIN || script == SourceScript.AUTO) 0.45f else 0.30f
        }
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
