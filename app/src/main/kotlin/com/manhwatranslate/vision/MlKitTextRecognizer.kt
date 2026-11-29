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
import com.manhwatranslate.core.scan.QuarterTurn
import com.manhwatranslate.core.scan.RegionSplitter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.math.roundToInt

/**
 * ML Kit on-device OCR. One recognizer per writing system; in auto mode every model runs and
 * the results are merged, keeping whichever model read a given bubble most plausibly.
 *
 * Two things decide which reading wins and whether a block is read again. ML Kit scores every line
 * it returns, and that score is the only signal that tells a confident reading of printed lettering
 * from a guess at a drawing; and every block names the language it was read as, which says whether
 * the model that produced it was the right model for the page. A small block that comes back weak
 * is cropped out of the page and read again several times larger, which is what reads the lettering
 * webtoon sites compress into a strip.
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

    /** One reading of a block, with the score that decides whether another reading beats it. */
    private data class Reading(val region: TextRegion, val score: Float)

    /**
     * Maps a box found in a bitmap back onto the tile it was cropped from. The tile is already
     * upscaled by [tileScale] before any model sees it, and a re-read crops the bitmap again, so
     * the mapping has to undo every step between the model's pixels and the page.
     */
    private open class Mapper(val tileScale: Float) {
        open fun pointX(px: Float, py: Float): Float = px / tileScale
        open fun pointY(px: Float, py: Float): Float = py / tileScale

        fun rect(left: Float, top: Float, right: Float, bottom: Float): RectI {
            val xs = floatArrayOf(pointX(left, top), pointX(right, top), pointX(left, bottom), pointX(right, bottom))
            val ys = floatArrayOf(pointY(left, top), pointY(right, top), pointY(left, bottom), pointY(right, bottom))
            val l = xs.min().roundToInt()
            val t = ys.min().roundToInt()
            val r = xs.max().roundToInt()
            val b = ys.max().roundToInt()
            return RectI(l, t, maxOf(r, l + 1), maxOf(b, t + 1))
        }
    }

    /** A crop taken from the bitmap at [originX]/[originY] and scaled by [upscale]. */
    private class LinearMapper(
        private val originX: Int,
        private val originY: Int,
        private val upscale: Float,
        tileScale: Float,
    ) : Mapper(tileScale) {
        override fun pointX(px: Float, py: Float): Float = (originX + px / upscale) / tileScale
        override fun pointY(px: Float, py: Float): Float = (originY + py / upscale) / tileScale

        /** The bitmap column a tile column lands on, undoing both upscales. */
        fun bitmapX(tileX: Int): Float = (tileX * tileScale - originX) * upscale
        fun bitmapY(tileY: Int): Float = (tileY * tileScale - originY) * upscale
    }

    /**
     * A crop turned a quarter turn before it was read. [clockwise] says which way it was turned and
     * [cropWidth]/[cropHeight] are the crop's size before the turn, so a box found in the turned
     * copy lands back on the page the right way up.
     */
    private class QuarterTurnMapper(
        private val offsetX: Int,
        private val offsetY: Int,
        private val clockwise: Boolean,
        private val cropWidth: Int,
        private val cropHeight: Int,
        tileScale: Float,
    ) : Mapper(tileScale) {
        override fun pointX(px: Float, py: Float): Float =
            (offsetX + QuarterTurn.sourceX(px, py, clockwise, cropWidth)) / tileScale

        override fun pointY(px: Float, py: Float): Float =
            (offsetY + QuarterTurn.sourceY(px, py, clockwise, cropHeight)) / tileScale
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
        val mapper = LinearMapper(0, 0, 1f, scale)
        return try {
            val models = if (script.isAuto) {
                listOf(SourceScript.LATIN, SourceScript.KOREAN, SourceScript.CHINESE, SourceScript.JAPANESE)
            } else {
                listOf(script)
            }
            val perModel = coroutineScope {
                models.map { model ->
                    async(Dispatchers.Default) {
                        runCatching { recognizeWith(model, bitmap, mapper, tile) }
                            .getOrDefault(emptyList<Reading>())
                    }
                }.awaitAll()
            }
            val mapped = perModel.map { readings ->
                readings.map { reading -> reading.copy(region = reading.region.translatedToPage(tile)) }
            }
            val merged = if (models.size == 1) mapped.first() else merge(mapped)
            merged.map { it.region }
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

    private fun TextRegion.translatedToPage(tile: ImageTile): TextRegion =
        translated(tile.rect.left, tile.rect.top)

    private suspend fun recognizeWith(
        script: SourceScript,
        bitmap: Bitmap,
        mapper: Mapper,
        tile: ImageTile,
        allowReread: Boolean = true,
    ): List<Reading> {
        val client = recognizerFor(script)
        val result = client.process(InputImage.fromBitmap(bitmap, 0)).awaitTask()
        val readings = ArrayList<Reading>()
        var rereads = 0
        var quarterTurns = 0
        for ((index, block) in result.textBlocks.withIndex()) {
            if (block.text.isBlank()) continue
            val lines = block.lines.flatMap { splitLineByElements(it, tile, mapper) }
                .filter { it.text.isNotBlank() }
            if (lines.isEmpty()) continue
            // Convert lines directly into tile-local pixels so RegionSplitter can split any
            // ML Kit block that merged inner bubble dialogue with adjacent outer handwriting.
            val tileLines = lines.map { line ->
                line.copy(box = mapper.rect(line.box.left.toFloat(), line.box.top.toFloat(), line.box.right.toFloat(), line.box.bottom.toFloat()))
            }
            val tileBox = tileLines.map { it.box }.reduce { acc, rect -> acc.union(rect) }
            val confidence = blockConfidence(block)
            val language = block.recognizedLanguageOrNull()
            val rawRegion = TextRegion(
                id = index,
                box = tileBox,
                lines = tileLines,
                text = tileLines.joinToString(" ") { it.text },
                script = script,
                confidence = null,
            )
            var blockReadings = RegionSplitter.split(tile.image, listOf(rawRegion))
                .map { region -> Reading(region, score(region.text, confidence, language, script)) }

            // A weak, small block is the one a strip's compressed lettering turns into: the page
            // pass had too few pixels per glyph. Read it again from its own crop, several times
            // larger, and keep that reading when it is better.
            val weak = blockReadings.maxOfOrNull { it.score } ?: 0f
            val linear = mapper as? LinearMapper
            if (allowReread && linear != null && weak < REREAD_SCORE &&
                rereads < MAX_REREADS_PER_TILE && isSmallBlock(tileBox, tile)
            ) {
                val better = rereadBlock(script, bitmap, linear, tile, tileBox, weak)
                if (better.isNotEmpty()) {
                    blockReadings = better
                    rereads++
                }
            }

            // A column of lettering reads as nothing to a reader that expects a level line: a
            // vertical run of manga dialogue, or a shout turned on its side. Both quarter turns are
            // tried and the better reading wins, because the page alone cannot say which way the
            // lettering runs — the turn that produces a reading is the answer.
            if (allowReread && linear != null && quarterTurns < MAX_QUARTER_TURNS_PER_TILE &&
                isColumn(tileBox)
            ) {
                val current = blockReadings.maxOfOrNull { it.score } ?: 0f
                val turned = rereadQuarterTurn(script, bitmap, linear, tile, tileBox, current)
                if (turned.isNotEmpty()) {
                    blockReadings = turned
                    quarterTurns++
                }
            }
            readings += blockReadings
        }
        return readings.mapIndexed { index, reading -> reading.copy(region = reading.region.copy(id = index)) }
    }

    private fun isSmallBlock(box: RectI, tile: ImageTile): Boolean =
        box.height < tile.image.height * 0.25f && box.width < tile.image.width * 0.6f &&
            box.height >= 6 && box.width >= 6

    /** True when a block runs down the page far enough that a level read may find nothing. */
    private fun isColumn(box: RectI): Boolean =
        box.width >= 6 && box.height >= 40 && box.height >= box.width * COLUMN_ASPECT

    /**
     * Reads [box] again turned a quarter turn each way. Lettering that runs down the page — a
     * vertical line of manga dialogue, a shout drawn on its side — is invisible to a reader that
     * expects a level line, and which of the two turns levels it is not knowable from the box, so
     * both are read and the one that comes back with the better reading wins.
     */
    private suspend fun rereadQuarterTurn(
        script: SourceScript,
        bitmap: Bitmap,
        mapper: LinearMapper,
        tile: ImageTile,
        box: RectI,
        currentScore: Float,
    ): List<Reading> {
        val pad = maxOf(4, minOf(box.width, box.height) / 3)
        val left = mapper.bitmapX(box.left - pad).roundToInt().coerceIn(0, bitmap.width - 1)
        val top = mapper.bitmapY(box.top - pad).roundToInt().coerceIn(0, bitmap.height - 1)
        val right = mapper.bitmapX(box.right + pad).roundToInt().coerceIn(left + 1, bitmap.width)
        val bottom = mapper.bitmapY(box.bottom + pad).roundToInt().coerceIn(top + 1, bitmap.height)
        val width = right - left
        val height = bottom - top
        if (width < 8 || height < 8) return emptyList()
        val crop = runCatching { Bitmap.createBitmap(bitmap, left, top, width, height) }.getOrNull()
            ?: return emptyList()

        var best: List<Reading> = emptyList()
        var bestScore = currentScore * REREAD_GAIN
        for (clockwise in booleanArrayOf(true, false)) {
            val matrix = android.graphics.Matrix().apply { postRotate(if (clockwise) 90f else -90f) }
            val turned = runCatching {
                Bitmap.createBitmap(crop, 0, 0, width, height, matrix, true)
            }.getOrNull() ?: continue
            val readings = try {
                recognizeWith(
                    script = script,
                    bitmap = turned,
                    mapper = QuarterTurnMapper(left, top, clockwise, width, height, mapper.tileScale),
                    tile = tile,
                    allowReread = false,
                )
            } catch (error: Throwable) {
                if (error is kotlinx.coroutines.CancellationException) throw error
                emptyList()
            } finally {
                runCatching { turned.recycle() }
            }
            val score = readings.maxOfOrNull { it.score } ?: 0f
            if (readings.isNotEmpty() && score > bestScore) {
                // The turn that levelled the line is the clockwise angle it was drawn at, and a
                // quarter turn swaps the box's own width and height.
                val angle = if (clockwise) -90f else 90f
                best = readings.map { reading ->
                    reading.copy(
                        region = reading.region.copy(
                            rotationDegrees = angle,
                            uprightWidthPx = reading.region.box.height,
                            uprightHeightPx = reading.region.box.width,
                        ),
                    )
                }
                bestScore = score
            }
        }
        runCatching { crop.recycle() }
        return best
    }

    /**
     * Reads [box] again from its own crop of [bitmap], upscaled until a glyph has enough pixels to
     * be recognised. Returns an empty list when the second look is not clearly better, so the
     * caller keeps the page reading it already had.
     */
    private suspend fun rereadBlock(
        script: SourceScript,
        bitmap: Bitmap,
        mapper: LinearMapper,
        tile: ImageTile,
        box: RectI,
        currentScore: Float,
    ): List<Reading> {
        val pad = maxOf(4, box.height / 3)
        val left = mapper.bitmapX(box.left - pad).roundToInt().coerceIn(0, bitmap.width - 1)
        val top = mapper.bitmapY(box.top - pad).roundToInt().coerceIn(0, bitmap.height - 1)
        val right = mapper.bitmapX(box.right + pad).roundToInt().coerceIn(left + 1, bitmap.width)
        val bottom = mapper.bitmapY(box.bottom + pad).roundToInt().coerceIn(top + 1, bitmap.height)
        val width = right - left
        val height = bottom - top
        if (width < 8 || height < 8) return emptyList()

        val upscale = (REREAD_TARGET_HEIGHT / height.toFloat()).coerceIn(1f, REREAD_MAX_UPSCALE)
        if (upscale <= 1.05f) return emptyList()
        val crop = runCatching { Bitmap.createBitmap(bitmap, left, top, width, height) }.getOrNull()
            ?: return emptyList()
        val scaled = runCatching {
            Bitmap.createScaledBitmap(crop, (width * upscale).toInt(), (height * upscale).toInt(), true)
        }.getOrNull() ?: return emptyList()

        val readings = try {
            recognizeWith(
                script,
                scaled,
                LinearMapper(left, top, upscale, mapper.tileScale),
                tile,
                allowReread = false,
            )
        } catch (error: Throwable) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            emptyList()
        } finally {
            runCatching { scaled.recycle() }
            runCatching { crop.recycle() }
        }
        val best = readings.maxOfOrNull { it.score } ?: return emptyList()
        return if (best > currentScore * REREAD_GAIN) readings else emptyList()
    }

    /**
     * Splits a single ML Kit [Text.Line] at word (`element`) boundaries when an adjacent outer note
     * sitting near the same Y baseline was fused into the line across a bubble border, wide gap,
     * or sudden height/style discontinuity.
     */
    private fun splitLineByElements(
        line: Text.Line,
        tile: ImageTile,
        mapper: Mapper,
    ): List<TextLine> {
        val fallbackBox = line.boundingBox ?: return emptyList()
        val elements = line.elements.filter { it.text.isNotBlank() && it.boundingBox != null }
        if (elements.size < 2) {
            return listOf(
                TextLine(
                    mapper.rect(
                        fallbackBox.left.toFloat(),
                        fallbackBox.top.toFloat(),
                        fallbackBox.right.toFloat(),
                        fallbackBox.bottom.toFloat(),
                    ),
                    line.text,
                ),
            )
        }
        val chunks = ArrayList<MutableList<Text.Element>>()
        var current = arrayListOf(elements.first())
        for (i in 1 until elements.size) {
            val prev = elements[i - 1]
            val curr = elements[i]
            val prevRect = prev.boundingBox!!
            val currRect = curr.boundingBox!!
            val prevTile = mapper.rect(prevRect.left.toFloat(), prevRect.top.toFloat(), prevRect.right.toFloat(), prevRect.bottom.toFloat())
            val currTile = mapper.rect(currRect.left.toFloat(), currRect.top.toFloat(), currRect.right.toFloat(), currRect.bottom.toFloat())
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
            return listOf(
                TextLine(
                    mapper.rect(
                        fallbackBox.left.toFloat(),
                        fallbackBox.top.toFloat(),
                        fallbackBox.right.toFloat(),
                        fallbackBox.bottom.toFloat(),
                    ),
                    line.text,
                ),
            )
        }
        return chunks.map { chunk ->
            val box = chunk.map { el ->
                val r = el.boundingBox!!
                mapper.rect(r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat())
            }.reduce { acc, rect -> acc.union(rect) }
            TextLine(box = box, text = chunk.joinToString(" ") { it.text })
        }
    }

    /** Letter-weighted confidence ML Kit reports for a block, or 0 when it reports none. */
    private fun blockConfidence(block: Text.TextBlock): Float {
        var weighted = 0f
        var letters = 0
        for (line in block.lines) {
            val count = line.text.count { it.isLetterOrDigit() }
            if (count == 0) continue
            weighted += safeConfidence(line.confidence) * count
            letters += count
        }
        return if (letters == 0) 0f else weighted / letters
    }

    /**
     * A model that does not score its own answer reports zero, and a score that arrives as NaN
     * would poison every comparison downstream; both read as "no opinion" here.
     */
    private fun safeConfidence(value: Float): Float =
        if (value.isNaN() || value <= 0f) 0f else value.coerceAtMost(1f)

    private fun Text.TextBlock.recognizedLanguageOrNull(): String? =
        runCatching { recognizedLanguage }.getOrNull()?.takeIf { it.isNotBlank() }

    /**
     * How much a reading is worth: what the model said about it, whether the letters it returned
     * belong to the writing system the model was asked for, and whether the model's own language
     * answer agrees. A Korean model reading Latin squiggles is confident and wrong, and only the
     * last two terms notice.
     */
    private fun score(text: String, confidence: Float, language: String?, script: SourceScript): Float {
        val letters = text.count { it.isLetterOrDigit() }
        if (letters == 0) {
            if (text.none { !it.isWhitespace() }) return 0f
            return if (script == SourceScript.LATIN || script == SourceScript.AUTO) 0.35f else 0.28f
        }
        val agreement = plausibility(text, script)
        if (agreement < 0.15f) return 0f
        val engine = 0.4f + 0.6f * confidence.coerceIn(0f, 1f)
        val languageMatch = if (language == null || matchesScript(language, script)) 1f else 0.7f
        val length = 1f + minOf(letters, 24) / 48f
        return agreement * engine * languageMatch * length
    }

    private fun matchesScript(language: String, script: SourceScript): Boolean {
        val code = language.substringBefore('-').lowercase()
        return when (script) {
            SourceScript.KOREAN -> code == "ko"
            SourceScript.CHINESE -> code == "zh"
            SourceScript.JAPANESE -> code == "ja"
            SourceScript.LATIN -> code !in CJK_LANGUAGE_CODES
            SourceScript.AUTO -> true
        }
    }

    /** Keeps the most plausible reading for each bubble across the four OCR models. */
    private fun merge(perModel: List<List<Reading>>): List<Reading> {
        val scored = perModel.flatten()
            .filter { it.score > 0f }
            .sortedByDescending { it.score }

        val accepted = ArrayList<Reading>()
        for (reading in scored) {
            val region = reading.region
            val overlaps = accepted.any { existing ->
                existing.region.box.iou(region.box) > 0.35f ||
                    existing.region.box.coverageBy(region.box) > 0.7f ||
                    region.box.coverageBy(existing.region.box) > 0.7f
            }
            if (!overlaps) accepted += reading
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

    private companion object {
        /**
         * Upscaling helps small lettering, but recognition time follows the pixel count and a
         * narrow webtoon tile was being blown up to four megapixels before every model saw it.
         * 3.4 MP lifts a 720 px page by 1.6x and an 800 px strip by 1.5x, which reads the small
         * lettering webtoon sites compress into their strips without paying the full cost of a
         * four-megapixel tile on every model.
         */
        const val RECOGNIZE_PIXEL_BUDGET = 3_400_000f

        /** A block scoring below this is worth a second, larger look. */
        const val REREAD_SCORE = 1.0f

        /** Height a re-read crop is lifted to, in pixels. */
        const val REREAD_TARGET_HEIGHT = 260f

        /** Beyond this the crop is blur rather than lettering. */
        const val REREAD_MAX_UPSCALE = 3.5f

        /** How much better a second look has to be before it replaces the page reading. */
        const val REREAD_GAIN = 1.12f

        /** Bound on extra reads per tile, so a busy page cannot turn into a re-read loop. */
        const val MAX_REREADS_PER_TILE = 6

        /** Bound on quarter-turn reads per tile; each one costs two model runs. */
        const val MAX_QUARTER_TURNS_PER_TILE = 4

        /** How much taller than wide a block must be before it counts as a column. */
        const val COLUMN_ASPECT = 1.8f

        val CJK_LANGUAGE_CODES = setOf("ko", "zh", "ja")
    }
}

fun com.manhwatranslate.core.image.ArgbImage.toBitmap(): Bitmap {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    return bitmap
}
