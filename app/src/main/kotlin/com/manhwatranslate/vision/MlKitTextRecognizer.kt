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
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextPart
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.scan.EasyOcrCodec
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.OcrGeometry
import com.manhwatranslate.core.scan.OcrReadings
import com.manhwatranslate.core.scan.OcrResolution
import com.manhwatranslate.core.scan.OcrTileEnhancer
import com.manhwatranslate.core.scan.RegionMerger
import kotlinx.coroutines.CancellationException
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
        // ML Kit's detector works on a fixed input size, so a tall strip makes every line of
        // dialogue small on it. Cut the strip into shorter slices before reading, the same way
        // the pipeline does for its deep preset, and merge the overlapping slice readings back
        // into one page. A tile that is already short enough is read unchanged.
        val slices = OcrResolution.slices(
            tile = tile,
            maxPixels = maxPixels,
            maxAspect = MLKIT_MAX_TILE_ASPECT,
            overlap = MLKIT_SLICE_OVERLAP,
            maxSlices = MLKIT_MAX_SLICES,
        )
        if (slices.size <= 1) return recognizeTile(tile, script, maxPixels)
        val perSlice = slices.map { slice -> recognizeTile(slice, script, maxPixels) }
        return RegionMerger.refine(perSlice.flatten())
    }

    private suspend fun recognizeTile(
        tile: ImageTile,
        script: SourceScript,
        maxPixels: Int,
    ): List<TextRegion> {
        val pixels = tile.image.width.toLong() * tile.image.height.toLong()
        val isSmall = pixels <= SMALL_TILE_PIXELS
        val scale = OcrResolution.scale(
            tile.image.width,
            tile.image.height,
            maxPixels,
            maxScale = if (isSmall) SMALL_TILE_UPSCALE else OcrResolution.MAX_UPSCALE,
        )
        // A page that has been re-encoded a few times comes back with its lettering a few levels
        // off its paper, and the detector then reads one flat tone. The enhancer measures that
        // distance and puts it back for the tiles that lost it; a tile that already spans the range
        // is handed over unchanged. It runs before the upscale so the enlarged bitmap carries the
        // separation instead of an interpolation of a hundred shades of grey.
        val prepared = OcrTileEnhancer.enhance(tile.image).image
        val bitmap = scaledBitmap(prepared, scale)
        return try {
            val models = modelsFor(script)
            val first = readModels(models, bitmap, tile, scale, 0, 0)
            val isCrop = pixels <= CROP_RETRY_PIXELS
            val retry = when {
                // A crop is already a second look at one bubble. Its first pass can be confidently
                // wrong when a burst balloon's spikes look like strokes, so always give the cleaned
                // crop a chance instead of trusting a high-confidence misread.
                isCrop -> readPreprocessed(models, prepared, tile, maxPixels)
                needsRetry(tile, first) -> readPreprocessed(models, prepared, tile, maxPixels)
                else -> readMissedCluster(models, prepared, tile, maxPixels, first)
            }
            mergeRetry(first, retry)
        } finally {
            bitmap.recycle()
        }
    }

    private fun modelsFor(script: SourceScript): List<SourceScript> =
        if (script.isAuto) {
            listOf(SourceScript.LATIN, SourceScript.KOREAN, SourceScript.CHINESE, SourceScript.JAPANESE)
        } else {
            listOf(script)
        }

    private fun scaledBitmap(image: ArgbImage, scale: Float): Bitmap {
        val source = image.toBitmap()
        if (scale <= 1.01f) return source
        val scaled = Bitmap.createScaledBitmap(
            source,
            OcrResolution.scaledWidth(source.width, scale),
            OcrResolution.scaledHeight(source.height, scale),
            true,
        )
        if (scaled !== source) source.recycle()
        return scaled
    }

    private suspend fun readModels(
        models: List<SourceScript>,
        bitmap: Bitmap,
        tile: ImageTile,
        scale: Float,
        offsetX: Int,
        offsetY: Int,
    ): List<TextRegion> {
        val perModel = coroutineScope {
            models.map { model ->
                async(Dispatchers.Default) {
                    try {
                        recognizeWith(model, bitmap)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll()
        }
        val mapped = perModel.map { model ->
            model.map { it.movedToPage(scale, tile, offsetX, offsetY) }
        }
        return if (models.size == 1) mapped.first() else OcrReadings.merge(mapped)
    }

    private fun needsRetry(tile: ImageTile, first: List<TextRegion>): Boolean {
        val pixels = tile.image.width.toLong() * tile.image.height.toLong()
        val isCrop = pixels <= CROP_RETRY_PIXELS
        if (first.isEmpty()) return true
        val knownConfidence = first.mapNotNull { it.confidence }
        if (knownConfidence.isNotEmpty() && knownConfidence.all { it < RETRY_CONFIDENCE }) return true
        if (isCrop && first.any { it.confidence == null }) return true
        return first.sumOf { it.letterCount } < CROP_RETRY_LETTERS
    }

    /**
     * A second look at the tile after isolating the lettering from its paper or halo. ML Kit's
     * detector drops stylised bubble text, white-on-dark lettering and dark glyphs inside a thick
     * outline; thresholding the fill and trimming to the ink gives it a clean black-on-white line
     * to read. Each variant is mapped back through the trimmed crop's offset, and only readings
     * that do not lose words from the first pass are kept.
     */
    private suspend fun readPreprocessed(
        models: List<SourceScript>,
        prepared: ArgbImage,
        tile: ImageTile,
        maxPixels: Int,
    ): List<TextRegion> {
        val pixels = tile.image.width.toLong() * tile.image.height.toLong()
        val isCrop = pixels <= CROP_RETRY_PIXELS
        val variants = if (isCrop) RETRY_VARIANTS else RETRY_VARIANTS_FULL
        val maxComponentBoxShare = if (isCrop) CROP_MAX_COMPONENT_BOX_SHARE else TILE_MAX_COMPONENT_BOX_SHARE
        val found = ArrayList<TextRegion>()
        for ((lightFill, threshold) in variants) {
            val cleaned = EasyOcrCodec.cleanOutlinedTextCrop(
                prepared,
                threshold,
                lightFill,
                maxComponentBoxShare,
                dropThinComponents = true,
            ) ?: continue
            if (!isCrop) {
                // A whole tile with no first-pass text is usually artwork. Only spend a cleaned
                // ML Kit pass when the cleanup isolated a compact, multi-glyph block: a spiky
                // bubble outline is dropped as one large component, leaving its letters behind.
                val bboxArea = cleaned.image.width.toLong() * cleaned.image.height.toLong()
                if (cleaned.componentCount < TILE_RETRY_MIN_COMPONENTS || bboxArea * 10 > pixels * 7) continue
            }
            val regions = readCleanedVariant(models, cleaned, tile, maxPixels)
            found += regions
            if (regions.any { region ->
                    val confidence = region.confidence
                    region.letterCount >= GOOD_RETRY_LETTERS &&
                        (confidence == null || confidence >= GOOD_RETRY_CONFIDENCE)
                }
            ) {
                break
            }
        }
        return found
    }

    /**
     * A whole tile can already contain one high-confidence bubble while another bubble on the
     * same tile was missed. Clean the tile, check whether any cleaned ink sits outside the boxes
     * the first pass already explained, and only then spend another ML Kit pass on the cleaned
     * image. This recovers a burst balloon even when the missed-text detector is off or missed it.
     */
    private suspend fun readMissedCluster(
        models: List<SourceScript>,
        prepared: ArgbImage,
        tile: ImageTile,
        maxPixels: Int,
        first: List<TextRegion>,
    ): List<TextRegion> {
        val pixels = tile.image.width.toLong() * tile.image.height.toLong()
        val localBoxes = first.map { it.box.translated(-tile.rect.left, -tile.rect.top) }
        val found = ArrayList<TextRegion>()
        for ((lightFill, threshold) in RETRY_VARIANTS_FULL) {
            val cleaned = EasyOcrCodec.cleanOutlinedTextCrop(
                prepared,
                threshold,
                lightFill,
                TILE_MAX_COMPONENT_BOX_SHARE,
                dropThinComponents = true,
            ) ?: continue
            val bboxArea = cleaned.image.width.toLong() * cleaned.image.height.toLong()
            if (cleaned.componentCount < TILE_RETRY_MIN_COMPONENTS || bboxArea * 10 > pixels * 7) continue
            if (!hasUncoveredInk(cleaned, localBoxes)) continue
            val regions = readCleanedVariant(models, cleaned, tile, maxPixels)
            found += regions
            if (regions.any { region ->
                    val confidence = region.confidence
                    region.letterCount >= GOOD_RETRY_LETTERS &&
                        (confidence == null || confidence >= GOOD_RETRY_CONFIDENCE)
                }
            ) {
                break
            }
        }
        return found
    }

    private fun hasUncoveredInk(cleaned: EasyOcrCodec.CleanedCrop, boxes: List<RectI>): Boolean {
        val image = cleaned.image
        var total = 0
        var uncovered = 0
        for (y in 0 until image.height) {
            val tileY = cleaned.top + y
            for (x in 0 until image.width) {
                val pixel = image.pixels[y * image.width + x]
                if ((pixel and 0xFF) >= 128) continue
                total++
                val tileX = cleaned.left + x
                if (boxes.none { it.contains(tileX, tileY) }) uncovered++
            }
        }
        return total > 0 && uncovered * 100 >= total * 15
    }

    private suspend fun readCleanedVariant(
        models: List<SourceScript>,
        cleaned: EasyOcrCodec.CleanedCrop,
        tile: ImageTile,
        maxPixels: Int,
    ): List<TextRegion> {
        // ML Kit's detector wants paper around a line; a tight CRNN crop with two pixels of
        // margin can be missed even when the glyphs are clean. Pad the cleaned image with
        // white and carry the padding into the offset so boxes still land on the page.
        val padded = padForMlKit(cleaned.image, MLKIT_CROP_PADDING)
        val offsetX = cleaned.left - MLKIT_CROP_PADDING
        val offsetY = cleaned.top - MLKIT_CROP_PADDING
        val variantScale = OcrResolution.scale(
            padded.width,
            padded.height,
            maxPixels,
            maxScale = RETRY_MAX_UPSCALE,
        )
        val bitmap = scaledBitmap(padded, variantScale)
        return try {
            readModels(models, bitmap, tile, variantScale, offsetX, offsetY)
        } finally {
            bitmap.recycle()
        }
    }

    private fun padForMlKit(image: ArgbImage, padding: Int): ArgbImage {
        if (padding <= 0) return image
        val width = image.width + padding * 2
        val height = image.height + padding * 2
        val out = IntArray(width * height) { 0xFFFFFFFF.toInt() }
        for (y in 0 until image.height) {
            System.arraycopy(
                image.pixels,
                y * image.width,
                out,
                (y + padding) * width + padding,
                image.width,
            )
        }
        return ArgbImage(width, height, out)
    }

    private fun mergeRetry(first: List<TextRegion>, retry: List<TextRegion>): List<TextRegion> {
        if (retry.isEmpty()) return first
        val accepted = retry.filter { candidate ->
            val overlapping = first.filter { OcrReadings.sameBubble(it, candidate) }
            if (overlapping.isEmpty()) return@filter true
            // A retry that swallowed several first-pass bubbles is a merge, not a better reading.
            if (overlapping.count { it.letterCount > 2 } > 1) return@filter false
            val existing = overlapping.maxByOrNull { it.letterCount } ?: return@filter true
            // A second look may fix letters, not lose words from a reading that already had them.
            if (existing.letterCount >= 4 && candidate.letterCount * 2 < existing.letterCount) return@filter false
            true
        }
        if (accepted.isEmpty()) return first
        val merged = ArrayList(first)
        for (candidate in accepted) {
            val overlapping = merged.filter { OcrReadings.sameBubble(it, candidate) }
            if (overlapping.isEmpty()) {
                merged += candidate
                continue
            }
            if (overlapping.count { it.letterCount > 2 } > 1) continue
            val existing = overlapping.maxByOrNull { it.letterCount } ?: continue
            val candidateConfidence = candidate.confidence ?: 0f
            val existingConfidence = existing.confidence ?: 0f
            // A cleaned reading that explains more of the bubble beats a confident misread of
            // the spikes; at equal length the more confident reading wins.
            val better = candidate.letterCount > existing.letterCount ||
                (candidate.letterCount == existing.letterCount && candidateConfidence >= existingConfidence)
            if (better) {
                merged.remove(existing)
                merged += candidate
            }
        }
        return OcrReadings.merge(listOf(merged))
    }

    private companion object {
        const val RECOGNIZE_PIXEL_BUDGET = 2_200_000

        /** Tallest tile aspect ML Kit reads whole before cutting it into shorter slices. */
        const val MLKIT_MAX_TILE_ASPECT = 1.5f

        /** Overlap between ML Kit slices so a line on a seam is whole in one of them. */
        const val MLKIT_SLICE_OVERLAP = 192

        /** Most slices one tile may be cut into, so a very tall strip cannot multiply OCR calls. */
        const val MLKIT_MAX_SLICES = 3

        /** Small crops are the pipeline's second look at one bubble; they can take a larger upscale. */
        const val SMALL_TILE_PIXELS = 400_000L
        const val SMALL_TILE_UPSCALE = 2.5f
        const val RETRY_MAX_UPSCALE = 2.5f

        /** White margin added around a cleaned crop before ML Kit's detector sees it. */
        const val MLKIT_CROP_PADDING = 16

        /** A bubble outline is one large component; drop it while keeping the letters inside. */
        const val CROP_MAX_COMPONENT_BOX_SHARE = 0.6f
        const val TILE_MAX_COMPONENT_BOX_SHARE = 0.08f

        /** A whole-tile retry needs a compact block with several glyphs, not one artwork blob. */
        const val TILE_RETRY_MIN_COMPONENTS = 3

        /** A first pass under this confidence is worth a cleaned second look. */
        const val RETRY_CONFIDENCE = 0.6f

        /** A crop is also retried when the first pass only caught a tiny fragment. */
        const val CROP_RETRY_PIXELS = 500_000L
        const val CROP_RETRY_LETTERS = 4

        /** A cleaned variant that reads this well ends the crop retry early. */
        const val GOOD_RETRY_CONFIDENCE = 0.65f
        const val GOOD_RETRY_LETTERS = 3

        /** Dark fill first for ordinary ink, then light fill for white-on-dark lettering. */
        val RETRY_VARIANTS = listOf(
            false to 80,
            false to 140,
            true to 200,
            true to 140,
        )

        /** A whole tile only gets the two broadest passes; a crop gets all four. */
        val RETRY_VARIANTS_FULL = listOf(
            false to 80,
            true to 200,
        )
    }

    private fun TextRegion.movedToPage(
        scale: Float,
        tile: ImageTile,
        offsetX: Int = 0,
        offsetY: Int = 0,
    ): TextRegion {
        fun toPage(box: RectI) = OcrGeometry.toPage(
            box,
            scale,
            tile.rect.left + offsetX,
            tile.rect.top + offsetY,
        )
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
