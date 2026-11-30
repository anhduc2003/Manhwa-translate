package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.colorize.ColorizeEngine
import com.manhwatranslate.core.colorize.PaletteStability
import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.erase.EraseOptions
import com.manhwatranslate.core.erase.InkColorEstimator
import com.manhwatranslate.core.erase.TextEraser
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.erase.TextMaskBuilder
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.BubbleLayoutAnalyzer
import com.manhwatranslate.core.layout.FaceCoverage
import com.manhwatranslate.core.layout.FontEstimator
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.layout.FontTracking
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.layout.LayoutStyle
import com.manhwatranslate.core.layout.LetteringStyle
import com.manhwatranslate.core.layout.LetteringStyler
import com.manhwatranslate.core.layout.ManhwaFonts
import com.manhwatranslate.core.layout.SourceLetteringEstimator
import com.manhwatranslate.core.layout.TextLayoutEngine
import com.manhwatranslate.core.layout.TextMeasurer
import com.manhwatranslate.core.model.PageProcessingResult
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.model.PipelineStage
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.render.RenderStyle
import com.manhwatranslate.core.render.SourceLineColorMapper
import com.manhwatranslate.core.image.ImageRotation
import com.manhwatranslate.core.image.rotated
import com.manhwatranslate.core.scan.HeatmapRegions
import com.manhwatranslate.core.scan.ImageTiler
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.RegionGrouper
import com.manhwatranslate.core.scan.RegionMerger
import com.manhwatranslate.core.scan.RegionSplitter
import com.manhwatranslate.core.scan.CreditFilter
import com.manhwatranslate.core.scan.SfxFilter
import com.manhwatranslate.core.scan.SfxSensitivity
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.scan.TextProposal
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.CancellationException

/** OCR backend operating on one tile of the page. */
interface TileRecognizer {
    suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion>
}

/** One area read again by [TranslationPipeline.readArea]; translation ids follow the region order. */
data class AreaReading(
    val rect: RectI,
    val cleaned: ArgbImage,
    val regions: List<TextRegion>,
    val translations: List<RegionTranslation>,
)

data class PipelineOptions(
    val script: SourceScript = SourceScript.AUTO,
    val target: TranslationLanguage = TranslationLanguage.VIETNAMESE,
    val eraseMode: EraseMode = EraseMode.AUTO,
    val render: RenderStyle = RenderStyle(),
    val minLetterCount: Int = 1,
    /**
     * Angles, in degrees, that the page is turned by to read lettering drawn along a slant.
     * Each extra angle costs one more OCR pass over every tile; an empty list turns the retry off.
     */
    val rotationAngles: List<Float> = emptyList(),
    val maxTileHeight: Int = ImageTiler.DEFAULT_MAX_TILE_HEIGHT,
    val tileOverlap: Int = ImageTiler.DEFAULT_OVERLAP,
    val keepOriginalWhenFailed: Boolean = true,
    /** Lets translated text use a slightly larger box than the original letters occupied. */
    val boxExpansion: Float = 1.0f,
    val sfxSensitivity: SfxSensitivity = SfxSensitivity.MEDIUM,
    val matchBackgroundColor: Boolean = true,
    /**
     * Tallest slice processed at once. Webtoon strips reach tens of thousands of pixels, more than
     * a phone can hold as one bitmap; the pipeline works through [maxBandHeight] slices instead and
     * cuts them at blank rows so no letter is sliced in half. 0 disables slicing.
     */
    val maxBandHeight: Int = 6000,
    /** How far around the ideal cut the search for a blank row may wander. */
    val bandSearchPx: Int = 320,
    /** Context kept on each side of a slice so a block near the seam is read whole. */
    val bandMarginPx: Int = 320,
    /** Run the bundled on-device U-Net detector to recover missed small/artwork text. */
    val detectMissedText: Boolean = false,
)

/**
 * How much larger than the measured original a translation may be drawn. A little room keeps a
 * short translation from looking squeezed, while still letting a whisper stay a whisper.
 */
private const val ORIGINAL_SIZE_ALLOWANCE = 1.15f

private const val LOW_CONFIDENCE = 0.7f
private const val REREAD_MIN_PADDING = 8

/**
 * How far a bubble's size may be pulled toward the page's typical size. Bubbles of similar
 * lettering end up the same size, but a whisper or a shout keeps its own scale.
 */
private const val PAGE_SIZE_PULL_MIN = 0.9f
private const val PAGE_SIZE_PULL_MAX = 1.1f

/**
 * How much taller than the original lettering's band a block may be before it counts as leaving
 * the band. Vietnamese diacritics reach above the caps and below the baseline, so the band gets
 * this much room on both sides before the layout falls back to the whole bubble.
 */
private const val BAND_ALLOWANCE = 0.30f

/**
 * A read this unsure is not a reading of the page: the recogniser guessed at something it could
 * not spell out, most often a sound effect drawn by hand.
 */
private const val LOW_READ_CONFIDENCE = 0.85f

/**
 * Letters a low-confidence read needs before it is taken for dialogue anyway. A sentence that the
 * recogniser was unsure of still reads as a sentence; a scrap of five letters under the same
 * confidence is a mark it spelled out of a drawing.
 */
private const val SHORT_READ_LETTERS = 6

/** Size difference below which two blocks in one bubble already read as the same size. */
private const val SIZE_MATCH_TOLERANCE_PX = 0.5f

/** Share of the smaller interior two containers must overlap to count as one bubble. */
private const val SHARED_BUBBLE_SHARE = 0.6f

/**
 * Vertical gap two interiors may leave and still be one bubble cut into regions: the fitted
 * interior of each region tiles the bubble, while two separate bubbles always pay their shared
 * wall plus the clearance kept on both sides.
 */
private const val TILED_GAP_PX = 4f

/**
 * The whole manhwa page flow: scan for text, drop sound effects, erase the lettering, translate
 * it, draw the translation back into the same bubbles with a font matched to the original.
 */
class TranslationPipeline(
    private val recognizer: TileRecognizer,
    private val translationService: TranslationService,
    private val measurer: TextMeasurer,
    private val compositor: PageCompositor,
    private val maskBuilder: TextMaskBuilder = TextMaskBuilder(),
    private val mergerOptions: RegionMerger.Options = RegionMerger.Options(),
    private val grouperOptions: RegionGrouper.Options = RegionGrouper.Options(),
    private val splitterOptions: RegionSplitter.Options = RegionSplitter.Options(),
    /**
     * Reader used when [recognizer] throws. A self-hosted OCR server that is down or speaks a
     * different protocol would otherwise turn every page into "no dialogue found".
     */
    private val backupRecognizer: TileRecognizer? = null,
    private val textDetector: TextDetector? = null,
    private val backgroundFiller: BackgroundFiller? = null,
    /**
     * What each lettering face can draw. A translation can carry a character the matched face has
     * no glyph for; the bundled faces are known without any file access, and a caller that can also
     * draw from the font library or a user's own file passes a loader for those.
     */
    private val faceCoverage: FaceCoverage = FaceCoverage.Bundled,
    /**
     * Colors a greyscale page after cleaning and before lettering. The stage decides for itself
     * whether a page needs it; null keeps every page exactly as cleaned.
     */
    private val colorizer: ColorizeEngine? = null,
) {
    /** What the last page's colorize stage measured, for a page report. */
    var lastColorize: ColorizeEngine.Stats? = null
        private set

    /** Whether the last page's lettering palette survived colorization, box by box. */
    var lastPaletteStability: PaletteStability.Result? = null
        private set

    private val layoutEngine = TextLayoutEngine(measurer)
    private var activeRecognizer: TileRecognizer = recognizer
    private var pageScript: SourceScript? = null
    private val aggressiveMaskOptions = TextMaskBuilder.Options(
        linePadding = 5,
        globalTolerance = 26f,
        inkAffinity = 1.15f,
        closingRadius = 2,
        dilation = 4,
        inkResidualLimit = 76f,
    )

    private data class PreparedPage(
        val regions: List<TextRegion>,
        val skipped: List<TextRegion>,
        val cleaned: ArgbImage,
        val pagePixelsInMask: Map<Int, Int> = emptyMap(),
    )

    /**
     * [onTranslating] runs once the page is read and erased and only the translation round trip is
     * left, so a caller can release what the reading held while the network answers.
     */
    suspend fun process(
        page: ArgbImage,
        options: PipelineOptions,
        onTranslating: suspend () -> Unit = {},
        onProgress: (PipelineProgress) -> Unit = {},
    ): PageProcessingResult {
        pageScript = null
        val bands = planBands(page, options)
        if (bands.size > 1) return processBands(page, bands, options, onTranslating, onProgress)
        return processBand(
            page = page,
            bandTop = 0,
            bandBottom = page.height,
            contextTop = 0,
            contextBottom = page.height,
            options = options,
            onTranslating = onTranslating,
            onProgress = onProgress,
            progressBase = 0f,
            progressSpan = 1f,
        )
    }

    /**
     * Cuts the strip into slices at the quietest rows around the ideal boundary: a row of flat
     * page (a gutter between panels) never holds lettering, so nothing is split across a seam.
     */
    private fun planBands(page: ArgbImage, options: PipelineOptions): List<IntRange> {
        val limit = options.maxBandHeight
        if (limit <= 0 || page.height <= limit) return listOf(0 until page.height)
        val count = (page.height + limit - 1) / limit
        val bounds = ArrayList<Int>()
        bounds += 0
        for (index in 1 until count) {
            val ideal = (page.height.toLong() * index / count).toInt()
            bounds += quietestRow(page, ideal, options.bandSearchPx.coerceAtLeast(0))
        }
        bounds += page.height
        val result = ArrayList<IntRange>()
        for (index in 0 until bounds.size - 1) {
            val top = bounds[index]
            val bottom = bounds[index + 1]
            if (bottom > top) result += top until bottom
        }
        return result.ifEmpty { listOf(0 until page.height) }
    }

    private fun quietestRow(page: ArgbImage, ideal: Int, search: Int): Int {
        val from = (ideal - search).coerceAtLeast(1)
        val to = (ideal + search).coerceAtMost(page.height - 1)
        if (to <= from) return ideal.coerceIn(1, page.height - 1)
        var bestRow = ideal
        var bestSpread = Float.MAX_VALUE
        for (y in from until to) {
            var sum = 0.0
            var sumSquares = 0.0
            var count = 0
            var x = 0
            while (x < page.width) {
                val value = Colors.luminance(page.get(x, y)).toDouble()
                sum += value
                sumSquares += value * value
                count++
                x += 4
            }
            if (count == 0) continue
            val mean = sum / count
            val variance = (sumSquares / count - mean * mean).toDouble()
            val spread = (kotlin.math.sqrt(if (variance > 0) variance else 0.0) + (255.0 - mean) * 0.6).toFloat()
            if (spread < bestSpread) {
                bestSpread = spread
                bestRow = y
            }
        }
        return bestRow.coerceIn(1, page.height - 1)
    }

    /**
     * One band's work, kept in the slice's own coordinates so the render can paste straight back
     * onto the page. [regions] carry page-wide ids so the single translation call can address
     * every band's regions at once.
     */
    private data class BandWork(
        val band: IntRange,
        val contextTop: Int,
        val contextBottom: Int,
        val regions: List<TextRegion>,
        val skipped: List<TextRegion>,
    )

    /**
     * Detects and erases band by band, then translates the whole page in one call and renders the
     * bands back. Translating per band would cost one backend round trip per band on a long
     * webtoon strip, which dominates the page's time when the translation runs on a cloud API.
     */
    private suspend fun processBands(
        page: ArgbImage,
        bands: List<IntRange>,
        options: PipelineOptions,
        onTranslating: suspend () -> Unit,
        onProgress: (PipelineProgress) -> Unit,
    ): PageProcessingResult {
        val started = System.currentTimeMillis()
        val cleaned = ArgbImage(page.width, page.height, IntArray(page.width * page.height))
        val rendered = ArgbImage(page.width, page.height, IntArray(page.width * page.height))
        val regions = ArrayList<TextRegion>()
        val skipped = ArrayList<TextRegion>()
        val warnings = ArrayList<String>()
        val works = ArrayList<BandWork>()
        val pagePixelsInMask = LinkedHashMap<Int, Int>()
        var nextId = 0

        bands.forEachIndexed { index, band ->
            val base = index.toFloat() / bands.size
            val span = 1f / bands.size
            val margin = options.bandMarginPx.coerceAtLeast(0)
            val contextTop = (band.first - margin).coerceAtLeast(0)
            val contextBottom = (band.last + 1 + margin).coerceAtMost(page.height)
            val coreTop = band.first - contextTop
            val coreBottom = band.last + 1 - contextTop
            val slice = page.crop(RectI(0, contextTop, page.width, contextBottom))
            val scoped: (PipelineProgress) -> Unit = { progress ->
                onProgress(
                    PipelineProgress(
                        stage = progress.stage,
                        fraction = base + progress.fraction * span,
                        message = progress.message,
                    ),
                )
            }
            scoped(PipelineProgress.of(PipelineStage.PREPARING, 0.02f, "Chuẩn bị trang"))
            val detected = detect(slice, options, warnings, scoped, coreTop, coreBottom, contextTop)
            scoped(PipelineProgress.of(PipelineStage.ERASING, 0.5f, "Xoá chữ gốc"))
            val prepared = prepare(slice, detected, options, warnings)
            cleaned.blit(prepared.cleaned.crop(RectI(0, coreTop, page.width, coreBottom)), 0, band.first)
            val numbered = prepared.regions.map { it.copy(id = nextId++) }
            // Bands renumber their regions, so the page-level report carries the ids the caller sees.
            val renumbered = prepared.regions.mapIndexed { index, region -> region.id to numbered[index].id }.toMap()
            for ((oldId, count) in prepared.pagePixelsInMask) {
                renumbered[oldId]?.let { pagePixelsInMask[it] = count }
            }
            works += BandWork(band, contextTop, contextBottom, numbered, prepared.skipped)
            regions += numbered.map { it.translated(0, contextTop) }
            skipped += prepared.skipped.map { it.translated(0, contextTop) }
        }

        if (regions.isEmpty()) {
            val recognizerFailed = warnings.any { it.startsWith("Nhận diện chữ thất bại") }
            when {
                recognizerFailed && skipped.isEmpty() -> Unit
                skipped.isEmpty() -> warnings += "Không tìm thấy vùng chữ nào trên trang này"
                else -> warnings += "Chỉ tìm thấy hiệu ứng âm thanh trên trang này"
            }
            onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, "Hoàn tất"))
            return PageProcessingResult(
                image = cleaned,
                cleanedImage = cleaned,
                regions = emptyList(),
                translations = emptyList(),
                skipped = skipped,
                warnings = warnings.distinct(),
                elapsedMillis = System.currentTimeMillis() - started,
                pagePixelsInMask = pagePixelsInMask,
            )
        }

        onProgress(
            PipelineProgress.of(
                PipelineStage.TRANSLATING,
                0.62f,
                "Đang dịch ${regions.size} vùng chữ",
            ),
        )
        onTranslating()
        val batch = translationService.translate(
            regions = regions,
            script = options.script,
            target = options.target,
            minLetterCount = options.minLetterCount,
            onProgress = { fraction ->
                onProgress(
                    PipelineProgress.of(
                        PipelineStage.TRANSLATING,
                        0.62f + 0.18f * fraction,
                        "Đang dịch ${regions.size} vùng chữ",
                    ),
                )
            },
        )
        warnings += batch.warnings
        val byId = batch.translations.associateBy { it.regionId }

        onProgress(PipelineProgress.of(PipelineStage.RENDERING, 0.84f, "Vẽ bản dịch"))
        var drawn = 0
        for (work in works) {
            val coreTop = work.band.first - work.contextTop
            val coreBottom = work.band.last + 1 - work.contextTop
            val coreBox = RectI(0, coreTop, page.width, coreBottom)
            if (work.regions.isEmpty()) {
                rendered.blit(cleaned.crop(coreBox), 0, work.band.first)
                continue
            }
            val bandCleaned = cleaned.crop(RectI(0, work.contextTop, page.width, work.contextBottom))
            val bandTranslations = work.regions.mapNotNull { byId[it.id] }
            val bandImage = compose(bandCleaned, work.regions, bandTranslations, options) { drawn += it }
            rendered.blit(bandImage.crop(coreBox), 0, work.band.first)
        }
        onProgress(PipelineProgress.of(PipelineStage.RENDERING, 0.92f, "Vẽ $drawn khối chữ"))
        onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, "Hoàn tất"))

        return PageProcessingResult(
            image = rendered,
            cleanedImage = cleaned,
            regions = regions,
            translations = batch.translations,
            skipped = skipped,
            warnings = warnings.distinct(),
            elapsedMillis = System.currentTimeMillis() - started,
            pagePixelsInMask = pagePixelsInMask,
        )
    }

    private suspend fun processBand(
        page: ArgbImage,
        bandTop: Int,
        bandBottom: Int,
        contextTop: Int,
        contextBottom: Int,
        options: PipelineOptions,
        onTranslating: suspend () -> Unit,
        onProgress: (PipelineProgress) -> Unit,
        progressBase: Float,
        progressSpan: Float,
    ): PageProcessingResult {
        val slice = if (contextTop == 0 && contextBottom == page.height) {
            page
        } else {
            page.crop(com.manhwatranslate.core.geometry.RectI(0, contextTop, page.width, contextBottom))
        }
        val coreTop = bandTop - contextTop
        val coreBottom = bandBottom - contextTop
        val scoped: (PipelineProgress) -> Unit = { progress ->
            onProgress(
                PipelineProgress(
                    stage = progress.stage,
                    fraction = progressBase + progress.fraction * progressSpan,
                    message = progress.message,
                ),
            )
        }
        scoped(PipelineProgress.of(PipelineStage.PREPARING, 0.02f, "Chuẩn bị trang"))
        return processSlice(slice, options, onTranslating, scoped, coreTop, coreBottom, contextTop)
    }

    private suspend fun processSlice(
        page: ArgbImage,
        options: PipelineOptions,
        onTranslating: suspend () -> Unit,
        onProgress: (PipelineProgress) -> Unit,
        coreTop: Int = 0,
        coreBottom: Int = Int.MAX_VALUE,
        pageOffsetY: Int = 0,
    ): PageProcessingResult {
        val started = System.currentTimeMillis()
        val warnings = ArrayList<String>()
        onProgress(PipelineProgress.of(PipelineStage.PREPARING, 0.02f, "Chuẩn bị trang"))

        val detected = detect(page, options, warnings, onProgress, coreTop, coreBottom, pageOffsetY)
        onProgress(PipelineProgress.of(PipelineStage.ERASING, 0.5f, "Xoá chữ gốc"))
        val prepared = prepare(page, detected, options, warnings)

        if (prepared.regions.isEmpty()) {
            val recognizerFailed = warnings.any { it.startsWith("Nhận diện chữ thất bại") }
            when {
                recognizerFailed && prepared.skipped.isEmpty() -> Unit
                prepared.skipped.isEmpty() -> warnings += "Không tìm thấy vùng chữ nào trên trang này"
                else -> warnings += "Chỉ tìm thấy hiệu ứng âm thanh, không có lời thoại để dịch"
            }
            onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, "Hoàn tất"))
            return PageProcessingResult(
                image = prepared.cleaned,
                cleanedImage = prepared.cleaned,
                regions = emptyList(),
                translations = emptyList(),
                skipped = prepared.skipped,
                warnings = warnings,
                elapsedMillis = System.currentTimeMillis() - started,
            )
        }

        onProgress(
            PipelineProgress.of(
                PipelineStage.TRANSLATING,
                0.62f,
                "Đang dịch ${prepared.regions.size} vùng chữ",
            ),
        )
        onTranslating()
        val batch = translationService.translate(
            regions = prepared.regions,
            script = options.script,
            target = options.target,
            minLetterCount = options.minLetterCount,
            onProgress = { fraction ->
                onProgress(
                    PipelineProgress.of(
                        PipelineStage.TRANSLATING,
                        0.62f + 0.18f * fraction,
                        "Đang dịch ${prepared.regions.size} vùng chữ",
                    ),
                )
            },
        )
        warnings += batch.warnings

        onProgress(PipelineProgress.of(PipelineStage.RENDERING, 0.84f, "Vẽ bản dịch"))
        val rendered = compose(prepared.cleaned, prepared.regions, batch.translations, options) { count ->
            onProgress(PipelineProgress.of(PipelineStage.RENDERING, 0.92f, "Vẽ $count khối chữ"))
        }
        onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, "Hoàn tất"))

        return PageProcessingResult(
            image = rendered,
            cleanedImage = prepared.cleaned,
            regions = prepared.regions,
            translations = batch.translations,
            skipped = prepared.skipped,
            warnings = warnings,
            elapsedMillis = System.currentTimeMillis() - started,
            pagePixelsInMask = prepared.pagePixelsInMask,
        )
    }

    /**
     * Reads, erases and translates one area of a page the pipeline missed. Regions come back in
     * page coordinates, and [cleaned] is the erased crop to paste back over the same area.
     */
    suspend fun readArea(page: ArgbImage, area: RectI, options: PipelineOptions): AreaReading {
        val rect = requireNotNull(area.clamped(page.width, page.height)) { "area lies outside the page" }
        val result = process(page.crop(rect), options)
        return AreaReading(
            rect = rect,
            cleaned = result.cleanedImage,
            regions = result.regions.map { it.translated(rect.left, rect.top) },
            translations = result.translations,
        )
    }

    /** Re-draws every region's current translation onto the already-erased page. */
    fun recompose(
        cleaned: ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        options: PipelineOptions,
    ): ArgbImage = render(cleaned, regions, translations, options).image

    /**
     * The drawn page and the face every block on it was set in, from one layout pass.
     *
     * The image is what [recompose] returns; the faces are the same decision the compositor drew
     * with, keyed by region id, so a report can say which face a page came out in without
     * re-deriving the layout or guessing from the settings.
     */
    fun render(
        cleaned: ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        options: PipelineOptions,
    ): PageRender {
        val faces = LinkedHashMap<Int, String?>()
        val items = planItems(cleaned, regions, translations, options, faces)
        return PageRender(image = compositor.compose(cleaned.copy(), items), faces = faces)
    }

    fun layoutFor(
        region: TextRegion,
        text: String,
        options: PipelineOptions,
    ): com.manhwatranslate.core.layout.TextLayout = layoutFor(region, text, options, cleaned = null)

    fun layoutFor(
        region: TextRegion,
        text: String,
        options: PipelineOptions,
        cleaned: ArgbImage?,
        pageLetteringPx: Float? = null,
        avoid: List<RectI> = emptyList(),
        pinnedSizePx: Float? = null,
    ): com.manhwatranslate.core.layout.TextLayout {
        val style = options.render
        val baseBox = region.uprightBox()
        val expanded = expandedBox(baseBox, options.boxExpansion)
        val container = if (cleaned != null) {
            BubbleLayoutAnalyzer.interior(cleaned, baseBox, expanded, region.rotationDegrees)
        } else {
            null
        }
        val targetBox = container?.bounds ?: expanded
        val font = fontFor(region, style)
        // A translator can return a character the face it was matched to has no glyph for — an
        // ellipsis in a shout line, an em dash in a caption. Settle the text on what the face can
        // draw before it is measured, so the width the layout works out is the width it draws.
        val face = ManhwaFonts.assetFor(font.family, font.weight, font.italic) ?: style.facePath
        val drawable = faceCoverage.fit(face, text)
        // The size the original lettering was measured at, not the size that fills the bubble. A page
        // reference (the typical measured size) keeps every bubble on one size; a bubble only shrinks
        // when its own text does not fit.
        val ownSize = region.originalTextSizePx.takeIf { it > 0f }
        val measuredSize = if (pageLetteringPx != null && ownSize != null) {
            pageLetteringPx.coerceIn(ownSize * PAGE_SIZE_PULL_MIN, ownSize * PAGE_SIZE_PULL_MAX)
        } else {
            pageLetteringPx ?: ownSize
        }
        val scale = style.textSizeScale.coerceAtLeast(0.2f)
        val originalSize = if (options.render.autoSizeFromOriginal) {
            (measuredSize ?: (baseBox.height.toFloat() / region.lines.size.coerceAtLeast(1)) * 0.78f) *
                ORIGINAL_SIZE_ALLOWANCE
        } else {
            Float.MAX_VALUE
        }
        val maxSize = minOf(
            style.maxTextSizePx * maxOf(1f, scale),
            maxOf(style.minTextSizePx, minOf(targetBox.height.toFloat(), originalSize)) * scale,
        )
        val minSize = style.minTextSizePx * scale
        // A block sharing its bubble with another is set at the size they agreed on, inside the
        // readable range this block's own lettering allows.
        val pinned = pinnedSizePx?.coerceIn(minSize, maxSize)
        val preferredSize = when {
            pinned != null -> pinned
            options.render.autoSizeFromOriginal && measuredSize != null ->
                (measuredSize * scale * ORIGINAL_SIZE_ALLOWANCE).coerceAtMost(maxSize)
            else -> 0f
        }
        val layoutStyle = LayoutStyle(
            minTextSizePx = minSize,
            maxTextSizePx = pinned ?: maxSize,
            lineSpacing = style.lineSpacing,
            maxLines = style.maxLines,
            font = font,
            strokeWidthFactor = maxOf(region.strokeWidthFactor, style.strokeWidthFactor),
            preferredLines = region.lines.size,
            alignment = BubbleLayoutAnalyzer.inferAlignment(region),
            sourceLinePitchPx = sourceLinePitch(region),
            sourceTextSizePx = ownSize ?: 0f,
            preferredSizePx = preferredSize,
            capBandCenterYPx = capBandCenterY(region),
        )
        val layout = when {
            container == null -> layoutEngine.layout(drawable, expanded, layoutStyle, avoid)
            else -> {
                // First try to keep the whole block inside the band the original lettering
                // occupied, so a translation needing one more line does not grow past the region
                // the reader saw. A translation the band cannot hold uses the bubble as before.
                val banded = bandContainer(container, region)
                    ?.let { layoutEngine.layout(drawable, it, layoutStyle, avoid) }
                if (banded != null && banded.fits) banded else layoutEngine.layout(drawable, container, layoutStyle, avoid)
            }
        }
        return layout.copy(facePath = face)
    }

    /**
     * The interior cut down to the original lettering's vertical band: the band's own height plus
     * [BAND_ALLOWANCE] on both sides, centred on the cap band. Horizontal extent keeps the
     * container's row spans, so the bubble's width is used exactly as before. Null when the
     * region has no measurable band.
     */
    private fun bandContainer(
        container: com.manhwatranslate.core.layout.TextContainer,
        region: TextRegion,
    ): com.manhwatranslate.core.layout.TextContainer? {
        val center = capBandCenterY(region) ?: return null
        val height = region.uprightBox().height.toFloat()
        if (height <= 0f) return null
        val half = height * (1f + BAND_ALLOWANCE) / 2f
        return container.rowsBetween(center - half, center + half)
    }

    /**
     * Baseline-to-baseline distance of the original lettering, from the recognised line boxes.
     * Zero when there is only one line or the boxes do not describe a plausible pitch.
     */
    private fun sourceLinePitch(region: TextRegion): Float {
        if (region.lines.size < 2) return 0f
        val centers = region.lines.map { it.box.centerY }.sorted()
        val deltas = centers.zipWithNext { first, second -> (second - first).toFloat() }.filter { it > 0f }
        if (deltas.isEmpty()) return 0f
        val median = deltas.sorted()[deltas.size / 2]
        val average = region.box.height.toFloat() / region.lines.size
        return if (median > average * 2.4f) 0f else median
    }

    /**
     * Vertical centre of the lettering the region replaces. The block is centred on it so a
     * translation drawn into an off-centre interior still sits where the original words were.
     */
    private fun capBandCenterY(region: TextRegion): Float? {
        if (region.rotationDegrees != 0f || region.lines.isEmpty()) return null
        val top = region.lines.minOf { it.box.top }
        val bottom = region.lines.maxOf { it.box.bottom }
        val box = region.uprightBox()
        val center = (top + bottom) / 2f
        return if (center > box.top && center < box.bottom) center else null
    }

    private fun fontFor(region: TextRegion, style: RenderStyle): FontSpec {
        val estimated = region.font
        val family = when (style.fontMode) {
            FontMode.AUTO -> estimated.family
            FontMode.SANS -> FontFamilyKind.SANS
            FontMode.SERIF -> FontFamilyKind.SERIF
            FontMode.CONDENSED -> FontFamilyKind.CONDENSED
            FontMode.MONOSPACE -> FontFamilyKind.MONOSPACE
            FontMode.CUSTOM -> FontFamilyKind.CUSTOM
        }
        val font = FontSpec(
            family = family,
            weight = style.fontWeightOverride ?: estimated.weight,
            italic = estimated.italic,
        )
        return font.copy(tracking = FontTracking.em(measurer, font))
    }

    private fun expandedBox(
        box: com.manhwatranslate.core.geometry.RectI,
        factor: Float,
    ): com.manhwatranslate.core.geometry.RectI {
        if (factor <= 1.001f) return box
        val newWidth = (box.width * factor).toInt().coerceAtLeast(box.width)
        val newHeight = (box.height * factor).toInt().coerceAtLeast(box.height)
        val left = box.centerX - newWidth / 2
        val top = box.centerY - newHeight / 2
        return com.manhwatranslate.core.geometry.RectI(left, top, left + newWidth, top + newHeight)
    }

    /**
     * Runs the recognizer over the page in tiles. A second pass with shorter tiles gives the
     * recognizer more pixels per letter, which is what reads the small lettering a first pass
     * misses; it only runs when the first pass found nothing at all.
     */
    private suspend fun scanTiles(
        page: ArgbImage,
        tileHeight: Int,
        options: PipelineOptions,
        warnings: MutableList<String>,
        onProgress: (PipelineProgress) -> Unit,
        pageOffsetY: Int,
        lettering: List<TextProposal>?,
    ): List<TextRegion> {
        val tiles = ImageTiler.split(page, tileHeight, options.tileOverlap)
        val raw = ArrayList<TextRegion>()
        tiles.forEachIndexed { index, tile ->
            onProgress(
                PipelineProgress.of(
                    PipelineStage.DETECTING,
                    0.05f + 0.42f * (index.toFloat() / tiles.size.toFloat()),
                    "Nhận diện chữ (${index + 1}/${tiles.size})",
                ),
            )
            if (isFlat(tile.image)) return@forEachIndexed
            val turned = if (pageOffsetY == 0) {
                tile
            } else {
                ImageTile(tile.index, tile.rect.translated(0, pageOffsetY), tile.image)
            }
            val found = try {
                activeRecognizer.recognize(turned, scriptFor(options))
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                retryWithBackup(error, turned, scriptFor(options), warnings, index)
            }
            lockPageScript(options, found)
            raw += if (pageOffsetY == 0) found else found.map { it.translated(0, -pageOffsetY) }
            // The tilted passes exist to catch lettering drawn along a slant, which the level
            // pass cannot see. A tile that already yields a full box of lettering at level is
            // upright text, so the tilted passes would only duplicate work. A tile the detector
            // finds no lettering in has no slanted line to recover, so it is skipped too.
            val mayBeSlanted = lettering == null || lettering.any { it.box.intersects(tile.rect) }
            if (found.size < TILTED_PASS_MIN_LEVEL_BOXES && mayBeSlanted) {
                raw += readTilted(tile, options)
            }
        }
        return dedupe(raw)
    }

    /**
     * Reads the tile again turned by each configured angle, and maps what comes back onto the
     * page with the angle it was found at. A slanted bubble produces nothing at zero degrees, so
     * without this pass it is neither erased nor translated.
     */
    private suspend fun readTilted(
        tile: ImageTile,
        options: PipelineOptions,
    ): List<TextRegion> {
        if (options.rotationAngles.isEmpty()) return emptyList()
        val found = ArrayList<TextRegion>()
        for (angle in options.rotationAngles) {
            val rotation = ImageRotation.of(tile.image, angle)
            // The recognizer adds a tile's own offset to every box it returns, and a turned copy
            // is not laid out at the tile's offset. Handing it a tile anchored at zero keeps that
            // arithmetic honest: the boxes stay in turned-image coordinates until they are mapped.
            val turned = ImageTile(
                tile.index,
                com.manhwatranslate.core.geometry.RectI(0, 0, rotation.width, rotation.height),
                tile.image.rotated(rotation),
            )
            val regions = try {
                activeRecognizer.recognize(turned, scriptFor(options))
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                emptyList()
            }
            for (region in regions) {
                val box = rotation.toSource(region.box)
                if (box.width < 8 || box.height < 8) continue
                val lines = region.lines.map { it.copy(box = rotation.toSource(it.box)) }
                val mapped = region.copy(
                    box = box,
                    lines = lines,
                    // The turn that levelled the line is the clockwise angle it was drawn at, so
                    // rotating by the same angle aligns the translation with the original baseline.
                    rotationDegrees = angle,
                    uprightWidthPx = region.box.width,
                    uprightHeightPx = region.box.height,
                )
                    .translated(tile.rect.left, tile.rect.top)
                found += mapped
            }
        }
        return found
    }

    /**
     * Drops duplicate detections in the same place. A level (`0°`) pass always takes priority over
     * a tilted pass unless the level pass only caught a tiny 1-2 character fragment of a slanted
     * line; this prevents a tilted pass from merging level UI boxes or tilting upright bubbles.
     */
    private fun dedupe(regions: List<TextRegion>): List<TextRegion> {
        val kept = ArrayList<TextRegion>(regions.size)
        for (region in regions) {
            var duplicate = false
            val isTilted = region.rotationDegrees != 0f
            for (index in kept.indices) {
                val other = kept[index]
                val overlap = overlaps(other.box, region.box)
                val threshold = if (isTilted && other.rotationDegrees == 0f) 0.25f else 0.45f
                if (overlap <= threshold) continue
                duplicate = true
                val replaceLevelFragment = isTilted &&
                    other.rotationDegrees == 0f &&
                    other.letterCount <= 2 &&
                    region.letterCount >= maxOf(4, other.letterCount * 3)
                val fullerSameOrientation = (isTilted == (other.rotationDegrees != 0f)) &&
                    region.letterCount > other.letterCount
                if (replaceLevelFragment || fullerSameOrientation) {
                    kept[index] = region
                }
                break
            }
            if (!duplicate) kept += region
        }
        return kept
    }

    private fun overlaps(a: com.manhwatranslate.core.geometry.RectI, b: com.manhwatranslate.core.geometry.RectI): Float {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.right, b.right)
        val bottom = minOf(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val intersection = (right - left).toFloat() * (bottom - top).toFloat()
        val smallest = minOf(a.width.toFloat() * a.height.toFloat(), b.width.toFloat() * b.height.toFloat())
        return if (smallest <= 0f) 0f else intersection / smallest
    }

    private fun scriptFor(options: PipelineOptions): SourceScript =
        if (options.script.isAuto) pageScript ?: options.script else options.script

    private fun lockPageScript(options: PipelineOptions, found: List<TextRegion>) {
        if (!options.script.isAuto || pageScript != null) return
        val lettersByScript = found
            .filter { !it.script.isAuto }
            .groupingBy { it.script }
            .fold(0) { total, region -> total + region.letterCount }
        val (script, letters) = lettersByScript.maxByOrNull { it.value } ?: return
        if (letters >= MIN_LETTERS_TO_LOCK_SCRIPT) pageScript = script
    }

    private suspend fun retryWithBackup(
        error: Throwable,
        tile: ImageTile,
        script: SourceScript,
        warnings: MutableList<String>,
        index: Int,
    ): List<TextRegion> {
        val reason = error.message ?: error.javaClass.simpleName
        val backup = backupRecognizer
        if (backup == null || activeRecognizer === backup) {
            warnings += "Nhận diện chữ thất bại ở khối ${index + 1}: $reason"
            return emptyList()
        }
        activeRecognizer = backup
        warnings += "Máy đọc chữ bên ngoài lỗi ($reason), đã chuyển sang đọc chữ trên máy"
        return try {
            backup.recognize(tile, script)
        } catch (fallbackError: Throwable) {
            if (fallbackError is CancellationException) throw fallbackError
            warnings += "Nhận diện chữ thất bại ở khối ${index + 1}: " +
                (fallbackError.message ?: fallbackError.javaClass.simpleName)
            emptyList()
        }
    }

    private suspend fun detect(
        page: ArgbImage,
        options: PipelineOptions,
        warnings: MutableList<String>,
        onProgress: (PipelineProgress) -> Unit,
        coreTop: Int = 0,
        coreBottom: Int = Int.MAX_VALUE,
        pageOffsetY: Int = 0,
    ): List<TextRegion> {
        val proposals = if (options.detectMissedText) detectProposals(page, warnings) else null
        var raw = scanTiles(page, options.maxTileHeight, options, warnings, onProgress, pageOffsetY, proposals)
        if (raw.isEmpty() && options.maxTileHeight > MIN_RETRY_TILE_HEIGHT) {
            onProgress(
                PipelineProgress.of(PipelineStage.DETECTING, 0.3f, "Thử lại với khung nhỏ hơn"),
            )
            raw = scanTiles(
                page = page,
                tileHeight = maxOf(MIN_RETRY_TILE_HEIGHT, options.maxTileHeight / 2),
                options = options,
                warnings = warnings,
                onProgress = onProgress,
                pageOffsetY = pageOffsetY,
                lettering = proposals,
            )
        }
        val refined = RegionMerger.refine(raw, mergerOptions, image = page)
        val withMissed = if (proposals != null) {
            val extra = recognizeMissed(page, refined, proposals, options, onProgress, pageOffsetY)
            if (extra.isEmpty()) refined else RegionMerger.refine(refined + extra, mergerOptions, image = page)
        } else {
            refined
        }
        val reread = rereadLowConfidence(page, withMissed, options)
        val split = RegionSplitter.split(page, RegionGrouper.group(page, reread, grouperOptions), splitterOptions)
            .filter { region ->
                val center = (region.box.top + region.box.bottom) / 2
                center >= coreTop && center < coreBottom
            }
        val grouped = BubbleLayoutAnalyzer.sortPanelReadingOrder(page, split)
        onProgress(
            PipelineProgress.of(
                PipelineStage.DETECTING,
                0.47f,
                "Tìm thấy ${grouped.size} vùng chữ",
            ),
        )
        return grouped
    }

    /**
     * Reads again, from a padded crop of its own box, every region the first pass was unsure of.
     * Read on the whole tile, small italic notes come back as garbage; on their own crop the same
     * lettering reads correctly. The re-read replaces the region only when it is more confident.
     */
    private suspend fun rereadLowConfidence(
        page: ArgbImage,
        regions: List<TextRegion>,
        options: PipelineOptions,
    ): List<TextRegion> = regions.map { region ->
        val confidence = region.confidence ?: return@map region
        if (confidence >= LOW_CONFIDENCE) return@map region
        val padding = maxOf(REREAD_MIN_PADDING, region.box.height / 2)
        val rect = region.box.expanded(padding).clamped(page.width, page.height) ?: return@map region
        val tile = ImageTile(index = 0, rect = rect, image = page.crop(rect))
        val reread = try {
            activeRecognizer.recognize(tile, scriptFor(options))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@map region
        }
        val best = reread.filter { it.letterCount > 0 }.maxByOrNull { it.confidence ?: 0f }
            ?: return@map region
        if ((best.confidence ?: 0f) <= confidence) return@map region
        best.translated(rect.left, rect.top).copy(id = region.id)
    }

    private fun detectProposals(page: ArgbImage, warnings: MutableList<String>): List<TextProposal>? {
        val detector = textDetector ?: return null
        return try {
            detector.detect(page)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            warnings += "Dò chữ bổ sung lỗi: ${error.message ?: error.javaClass.simpleName}"
            null
        }
    }

    private suspend fun recognizeMissed(
        page: ArgbImage,
        known: List<TextRegion>,
        lettering: List<TextProposal>,
        options: PipelineOptions,
        onProgress: (PipelineProgress) -> Unit,
        pageOffsetY: Int,
    ): List<TextRegion> {
        val proposals = HeatmapRegions.uncovered(lettering, known.map { it.box })
        if (proposals.isEmpty()) return emptyList()
        onProgress(
            PipelineProgress.of(
                PipelineStage.DETECTING,
                0.45f,
                "Đọc thêm ${proposals.size} vùng chữ bỏ sót",
            ),
        )
        val found = ArrayList<TextRegion>()
        proposals.forEachIndexed { index, proposal ->
            // Lettering this small cannot be a line worth translating; the mask lights up on
            // hair, rain and panel texture too, and reading every speck costs a model run each
            // and turns into a page full of one-letter translations.
            if (proposal.box.width < MIN_MISSED_SIDE || proposal.box.height < MIN_MISSED_SIDE) {
                return@forEachIndexed
            }
            if (proposal.box.area < MIN_MISSED_AREA) return@forEachIndexed
            // A line inside a bubble is read from the bubble, so the translation has a box that
            // can hold it rather than a strip one line tall.
            val target = proposal.bubble ?: proposal.box
            val crop = target.expanded(EXTRA_PADDING).clamped(page.width, page.height)
                ?: return@forEachIndexed
            if (crop.width < MIN_EXTRA_SIDE || crop.height < MIN_EXTRA_SIDE) return@forEachIndexed
            val cropImage = page.crop(crop)
            val mapped = try {
                readProposal(crop, cropImage, options, index, proposal, pageOffsetY)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                emptyList()
            }
            val usable = mapped
                .filter { it.letterCount >= maxOf(options.minLetterCount, MIN_MISSED_LETTERS) }
                .filter { fillsTarget(it, target) }
            if (usable.isNotEmpty()) {
                found += usable
            } else if (!proposal.isTurned && options.rotationAngles.isNotEmpty()) {
                val tilted = readTilted(ImageTile(index, crop, cropImage), options)
                    .filter { it.letterCount >= options.minLetterCount.coerceAtLeast(1) }
                if (tilted.isNotEmpty()) {
                    found += tilted.maxBy { it.letterCount }
                }
            }
        }
        return found
    }

    /**
     * True when the letters just read take up enough of the box they were proposed in. A speck of
     * texture that the recogniser spelled into two characters covers almost none of its proposal,
     * while a real line of lettering covers a good share of its own box.
     */
    private fun fillsTarget(region: TextRegion, target: RectI): Boolean {
        val area = target.area.coerceAtLeast(1L)
        val covered = region.lines
            .map { it.box.intersection(target)?.area ?: 0L }
            .sum()
            .coerceAtMost(area)
        return covered.toFloat() / area.toFloat() >= MIN_MISSED_FILL
    }

    /**
     * Reads one proposal. A turned proposal is levelled first: lettering drawn along a slant is
     * invisible to a reader that expects a level line, and its axis-aligned crop carries enough
     * artwork around the letters to confuse the reader even when it does see them. What comes back
     * from the levelled crop is turned back onto the page, and the angle travels with it so the
     * translation is laid out along the same line.
     */
    private suspend fun readProposal(
        crop: RectI,
        cropImage: ArgbImage,
        options: PipelineOptions,
        index: Int,
        proposal: TextProposal,
        pageOffsetY: Int,
    ): List<TextRegion> {
        if (!proposal.isTurned) {
            val tile = ImageTile(index, crop.translated(0, pageOffsetY), cropImage)
            val regions = activeRecognizer.recognize(tile, scriptFor(options))
            return if (pageOffsetY == 0) regions else regions.map { it.translated(0, -pageOffsetY) }
        }
        val rotation = ImageRotation.of(cropImage, proposal.angleDegrees)
        val turned = cropImage.rotated(rotation)
        // The reader adds the tile's own offset to every box, and the levelled copy is not laid
        // out at the crop's offset, so it is anchored at zero and mapped back by hand.
        val tile = ImageTile(index, RectI(0, 0, turned.width, turned.height), turned)
        val regions = activeRecognizer.recognize(tile, scriptFor(options))
        return regions.map { region ->
            val box = rotation.toSource(region.box).translated(crop.left, crop.top)
            region.copy(
                box = box,
                lines = region.lines.map {
                    it.copy(box = rotation.toSource(it.box).translated(crop.left, crop.top))
                },
                rotationDegrees = proposal.angleDegrees,
                uprightWidthPx = region.box.width,
                uprightHeightPx = region.box.height,
            )
        }
    }

    /**
     * A tile of one flat colour is a gutter or an empty margin between panels, and running four
     * OCR models over it finds nothing. Sampled at a stride small enough that a glyph stroke
     * still lands on a sample, so a tile with lettering on it is never mistaken for flat.
     */
    private companion object {
        /** Luminance spread under which a tile holds one flat colour rather than artwork. */
        const val FLAT_SHADE_SPAN = 20

        /**
         * A level pass that already finds this many boxes in a tile means the tile holds upright
         * lettering; the two tilted OCR passes would only repeat it, so they are skipped. A tile
         * below this count might hold a slanted line the level pass cannot see and still gets them.
         */
        const val TILTED_PASS_MIN_LEVEL_BOXES = 2

        /**
         * A tile with only a few letters can be a sound effect written in another alphabet, so the
         * page's script waits until enough text has been read to tell which language the page is in.
         */
        const val MIN_LETTERS_TO_LOCK_SCRIPT = 12

        /** Shortest tile the retry pass may use, so the recognizer always gains resolution. */
        const val MIN_RETRY_TILE_HEIGHT = 400

        const val EXTRA_PADDING = 12
        const val MIN_EXTRA_SIDE = 16

        /** Shortest side a proposal may have and still be worth a read. */
        const val MIN_MISSED_SIDE = 24

        /** Smallest proposal area worth a read, in page pixels. */
        const val MIN_MISSED_AREA = 900L

        /** Letters a missed read needs before it is taken for lettering rather than texture. */
        const val MIN_MISSED_LETTERS = 3

        /** Share of its proposal a missed read's letters must cover. */
        const val MIN_MISSED_FILL = 0.12f
    }

    private fun isFlat(image: ArgbImage): Boolean {
        var low = 255
        var high = 0
        var y = 0
        while (y < image.height) {
            var x = 0
            while (x < image.width) {
                val shade = Colors.luminance(image.get(x, y)).toInt()
                if (shade < low) low = shade
                if (shade > high) high = shade
                if (high - low > FLAT_SHADE_SPAN) return false
                x += 3
            }
            y += 3
        }
        return true
    }

    /**
     * Colors a greyscale page, then checks it did not move what the lettering stage will draw.
     *
     * Both halves are recorded rather than assumed: the gate says why a page was skipped, the stats
     * carry how much colour was added and how far any pixel's lightness moved, and the palette check
     * asks [RenderPalette] the same question about every text box before and after. A box whose
     * palette moved is reported as a warning, because a recoloured bubble that flips the ink is a
     * legibility bug nothing downstream would catch.
     *
     * The measured lettering style is the same value on both sides — colorization never touches it —
     * so what the check actually compares is the auto-contrast answer on the recoloured background.
     */
    private fun applyColorize(
        working: ArgbImage,
        regions: List<TextRegion>,
        warnings: MutableList<String>,
        style: RenderStyle,
    ) {
        val engine = colorizer ?: return
        val boxes = regions.map {
            PaletteStability.Box(rect = it.box, textSizePx = it.originalTextSizePx)
        }
        val before = working.copy()
        val stats = engine.colorize(working)
        lastColorize = stats
        if (!stats.applied) {
            lastPaletteStability = null
            return
        }
        val stability = PaletteStability.measure(
            original = before,
            colorized = working,
            boxes = boxes,
            style = style,
        )
        lastPaletteStability = stability
        if (!stability.stable) {
            warnings += "Tô màu làm đổi màu chữ ở ${stability.changes.size} khung"
        }
    }

    private fun prepare(
        page: ArgbImage,
        detected: List<TextRegion>,
        options: PipelineOptions,
        warnings: MutableList<String>,
    ): PreparedPage {
        val skipped = ArrayList<TextRegion>()
        val kept = ArrayList<TextRegion>()
        val furniture = CreditFilter.pageFurniture(detected)
        for (region in detected) {
            val analysis = SfxFilter.analyze(page, region, page.width, options.sfxSensitivity)
            when {
                region.id in furniture -> skipped += region
                // A mark with no word in it — "!", "?", a lone numeral — has nothing to translate.
                // Erasing it and setting it again at a guessed size only leaves an empty bubble.
                region.text.none { it.isLetter() } -> skipped += region
                isUnsureScrap(region) -> skipped += region
                analysis.isSoundEffect -> skipped += region
                else -> kept += region
            }
        }
        if (skipped.isNotEmpty()) {
            warnings += "Bỏ qua ${skipped.size} vùng không phải lời thoại"
        }

        val working = page.copy()
        val eraser = TextEraser(
            EraseOptions(mode = options.eraseMode, matchBackground = options.matchBackgroundColor),
            filler = backgroundFiller,
        )
        val measured = ArrayList<TextRegion>(kept.size)
        val pagePixels = LinkedHashMap<Int, Int>()
        for (region in kept) {
            val mask = maskBuilder.build(page, region)
            if (mask != null && mask.pagePixelsInMask > 0) pagePixels[region.id] = mask.pagePixelsInMask
            val lettering = mask?.let { estimateLettering(page, region, it, options) }
            val oriented = lettering?.region ?: region
            val updated = oriented.copy(
                lines = if (mask != null) {
                    oriented.lines.map { line ->
                        line.copy(originalTextColorArgb = InkColorEstimator.forLine(page, mask, line))
                    }
                } else {
                    oriented.lines
                },
                font = lettering?.font ?: oriented.font,
                originalTextSizePx = lettering?.sizePx ?: oriented.originalTextSizePx,
                originalTextColorArgb = mask?.inkArgb ?: oriented.originalTextColorArgb,
                strokeWidthFactor = lettering?.strokeWidthFactor ?: 0f,
                lettering = lettering?.style,
                lineAnglesDegrees = lettering?.lineRotations ?: emptyList(),
            )
            measured += updated
            if (mask != null) {
                eraser.erase(working, mask)
                if (residualInkRatio(working, mask) > 0.06f) {
                    val retry = maskBuilder.build(page, region, aggressiveMaskOptions)
                    if (retry != null) eraser.erase(working, retry)
                }
            }
        }
        if (eraser.budgetSkips > 0) {
            warnings += "Ngân sách tô nền đã hết: ${eraser.budgetSkips} vùng dùng nền hình học"
        }
        applyColorize(working, measured, warnings, options.render)
        return PreparedPage(measured, skipped, working, pagePixels)
    }

    /**
     * A few letters the recogniser was not sure of: on a page whose dialogue reads at 0.96 and up,
     * a five-letter guess at 0.81 is a hand-drawn sound effect spelled out as Latin letters, and
     * translating it would replace the artist's mark with a word nobody wrote.
     */
    private fun isUnsureScrap(region: TextRegion): Boolean {
        val confidence = region.confidence ?: return false
        return confidence < LOW_READ_CONFIDENCE && region.text.count { it.isLetter() } < SHORT_READ_LETTERS
    }

    /**
     * Share of the text ROI still standing out along the ink colour axis after the fill. Complex
     * artwork backgrounds are skipped so non-letter details do not trigger an aggressive wipe.
     */
    private fun residualInkRatio(image: ArgbImage, mask: TextMask): Float {
        if (mask.surfaceError > 24f || mask.backgroundContrast > 28f) return 0f
        val surface = mask.surface
        val roi = mask.roiMask
        var total = 0
        var leftover = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val idx = y * mask.width + x
                if (roi != null && roi[idx].toInt() == 0) continue
                val pixel = image.get(mask.left + x, mask.top + y)
                val paper = surface?.argbAt(x, y) ?: mask.backgroundArgb
                total++
                val paperDistance = Colors.distance(pixel, paper)
                if (paperDistance <= 64f) continue
                val matchesPrimary = Colors.distance(pixel, mask.inkArgb) < paperDistance ||
                    Colors.isOnColorAxis(pixel, paper, mask.inkArgb, residualLimit = 56f, minBlend = 0.35f)
                val matchesSecondary = mask.secondaryInkArgb != 0 && (
                    Colors.distance(pixel, mask.secondaryInkArgb) < paperDistance ||
                        Colors.isOnColorAxis(pixel, paper, mask.secondaryInkArgb, residualLimit = 56f, minBlend = 0.35f)
                    )
                if (matchesPrimary || matchesSecondary) leftover++
            }
        }
        if (total == 0) return 0f
        return leftover.toFloat() / total.toFloat()
    }

    /** Lettering measured off the artwork: face, size, and how its outline and shadow were drawn. */
    private data class EstimatedLettering(
        val region: TextRegion,
        val font: FontSpec,
        val sizePx: Float,
        val strokeWidthFactor: Float,
        val style: LetteringStyle,
        val lineRotations: List<Float>,
    )

    private fun estimateLettering(
        page: ArgbImage,
        region: TextRegion,
        mask: TextMask,
        options: PipelineOptions,
    ): EstimatedLettering? {
        if (mask.metrics.inkCount == 0) return null
        val preferred = when (options.render.fontMode) {
            FontMode.AUTO -> null
            FontMode.SANS -> FontFamilyKind.SANS
            FontMode.SERIF -> FontFamilyKind.SERIF
            FontMode.CONDENSED -> FontFamilyKind.CONDENSED
            FontMode.MONOSPACE -> FontFamilyKind.MONOSPACE
            FontMode.CUSTOM -> FontFamilyKind.CUSTOM
        }
        val rawRotations = SourceLetteringEstimator.lineRotations(mask, region)
        val (oriented, lineRotations) = SourceLetteringEstimator.promoteUniformRotation(mask, region, rawRotations)
        val result = FontEstimator.estimate(
            region = oriented,
            metrics = mask.metrics,
            preferredFamily = preferred,
            maxSizePx = options.render.maxTextSizePx,
            minSizePx = options.render.minTextSizePx,
        )
        val font = result.font
            .copy(weight = options.render.fontWeightOverride ?: result.font.weight)
            .let { it.copy(tracking = FontTracking.em(measurer, it)) }
        val stroke = SourceLetteringEstimator.strokeFactor(
            metrics = mask.metrics,
            estimatedSizePx = result.estimatedTextSizePx,
            styleFactor = options.render.strokeWidthFactor,
        )
        return EstimatedLettering(
            region = oriented,
            font = font,
            sizePx = result.estimatedTextSizePx,
            strokeWidthFactor = stroke,
            // The style is measured over the text itself, not over the whole erased box: the
            // bubble's own border and tail are artwork, not lettering.
            style = LetteringStyler.measure(page, mask, oriented.lines.map { it.box }.reduceOrNull { a, b -> a.union(b) }),
            lineRotations = lineRotations,
        )
    }

    private fun compose(
        cleaned: ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        options: PipelineOptions,
        onPlanned: (Int) -> Unit,
    ): ArgbImage {
        val items = planItems(cleaned, regions, translations, options)
        onPlanned(items.size)
        return compositor.compose(cleaned.copy(), items)
    }

    /** The drawn page and the face each block was set in, keyed by region id. */
    data class PageRender(
        val image: ArgbImage,
        val faces: Map<Int, String?>,
    )

    /**
     * The blocks the pipeline draws for this page, in the same order and with the same measured
     * sizes [compose] uses. Reports and previews read this instead of re-deriving the layout.
     */
    fun layoutsFor(
        cleaned: ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        options: PipelineOptions,
    ): List<com.manhwatranslate.core.layout.TextLayout> =
        planItems(cleaned, regions, translations, options).map { it.layout }

    private fun planItems(
        cleaned: ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        options: PipelineOptions,
        faces: MutableMap<Int, String?>? = null,
    ): List<RenderItem> {
        val byId = translations.associateBy { it.regionId }
        val pageLetteringPx = medianLetteringPx(regions)
        val placed = ArrayList<RectI>()
        val blocks = ArrayList<PlannedBlock>(regions.size)
        for (region in regions) {
            val translation = byId[region.id]
            val text = when {
                translation == null -> if (options.keepOriginalWhenFailed) region.text else ""
                translation.status == com.manhwatranslate.core.model.TranslationStatus.SKIPPED &&
                    !options.keepOriginalWhenFailed -> ""
                translation.status == com.manhwatranslate.core.model.TranslationStatus.FAILED &&
                    !options.keepOriginalWhenFailed -> ""
                else -> translation.translatedText
            }
            if (text.isBlank()) continue
            // Two blocks drawn over each other read as one garbled line, so every block is laid
            // out knowing the areas the earlier blocks took. Turned lettering draws in its own
            // frame, so it neither avoids nor blocks the level blocks.
            val avoid = if (region.rotationDegrees == 0f) placed.toList() else emptyList()
            val layout = layoutFor(region, text, options, cleaned, pageLetteringPx, avoid)
            val placedIndex = if (region.rotationDegrees == 0f && layout.lines.isNotEmpty()) {
                placed += placedRectOf(layout)
                placed.lastIndex
            } else {
                null
            }
            blocks += PlannedBlock(region, text, layout, placedIndex)
        }
        harmoniseSizes(blocks, placed, cleaned, options, pageLetteringPx)
        return blocks.map { block ->
            val layout = block.layout
            faces?.put(block.region.id, layout.facePath)
            RenderItem(
                layout = layout,
                style = options.render,
                rotationDegrees = block.region.rotationDegrees,
                originalTextColorArgb = block.region.originalTextColorArgb,
                lineTextColors = sourceLineColors(block.region, layout.lines.size),
                strokeWidthFactor = block.region.strokeWidthFactor,
                lettering = block.region.lettering,
                sourceTextSizePx = block.region.originalTextSizePx,
                lineRotationsDegrees = block.region.lineAnglesDegrees,
            )
        }
    }

    /** One region's layout, kept with the text it was laid from and its place on the page. */
    private data class PlannedBlock(
        val region: TextRegion,
        val text: String,
        val layout: com.manhwatranslate.core.layout.TextLayout,
        /** Index into the page's placed rects, when this block occupies one. */
        val placedIndex: Int?,
    )

    /** The area the drawn block covers, the same measure the placed list keeps for deconfliction. */
    private fun placedRectOf(layout: com.manhwatranslate.core.layout.TextLayout): RectI =
        layout.drawnRect(layout.lines.map { measurer.measureWidth(it, layout.textSizePx, layout.font) })

    /**
     * Regions the splitter cut out of one bubble must read as one block, so every region of a
     * shared bubble is set at one size: the smallest the group chose, which each block can reach
     * inside the readable range its own lettering allows — a median or the largest would clamp
     * against the smaller block's own cap and leave the sizes visibly apart. Re-laid blocks are
     * placed against everything else on the page again, so a block that moves never lands on a
     * neighbour.
     */
    private fun harmoniseSizes(
        blocks: MutableList<PlannedBlock>,
        placed: MutableList<RectI>,
        cleaned: ArgbImage,
        options: PipelineOptions,
        pageLetteringPx: Float?,
    ) {
        val groups = ArrayList<MutableList<Int>>()
        for (index in blocks.indices) {
            val group = groups.firstOrNull { members ->
                members.any { other ->
                    containersShare(blocks[index].layout.container, blocks[other].layout.container)
                }
            } ?: mutableListOf<Int>().also { groups += it }
            group += index
        }
        for (group in groups) {
            if (group.size < 2) continue
            val common = group.minOf { blocks[it].layout.textSizePx }
            for (index in group) {
                val block = blocks[index]
                if (kotlin.math.abs(block.layout.textSizePx - common) <= SIZE_MATCH_TOLERANCE_PX) continue
                val avoid = if (block.region.rotationDegrees == 0f) {
                    placed.filterIndexed { position, _ -> position != block.placedIndex }
                } else {
                    emptyList()
                }
                val relaid = layoutFor(
                    region = block.region,
                    text = block.text,
                    options = options,
                    cleaned = cleaned,
                    pageLetteringPx = pageLetteringPx,
                    avoid = avoid,
                    pinnedSizePx = common,
                )
                if (block.placedIndex != null && relaid.lines.isNotEmpty()) {
                    placed[block.placedIndex] = placedRectOf(relaid)
                }
                blocks[index] = block.copy(layout = relaid)
            }
        }
    }

    /**
     * True when two interiors sit in one bubble: either they cover mostly the same rows, or they
     * tile it — the interior the analyzer fits is centred on each region's own lettering, so the
     * regions of one bubble come out as adjoining slices of it rather than as one shared box.
     */
    private fun containersShare(
        first: com.manhwatranslate.core.layout.TextContainer?,
        second: com.manhwatranslate.core.layout.TextContainer?,
    ): Boolean {
        if (first == null || second == null) return false
        val a = first.bounds
        val b = second.bounds
        val left = maxOf(a.left, b.left)
        val right = minOf(a.right, b.right)
        val horizontal = (right - left).toFloat()
        val narrower = minOf(a.width, b.width).toFloat()
        if (horizontal <= 0f || narrower <= 0f || horizontal / narrower < SHARED_BUBBLE_SHARE) return false
        val gap = maxOf(a.top - b.bottom, b.top - a.bottom).toFloat()
        if (gap <= TILED_GAP_PX) return true
        val top = maxOf(a.top, b.top)
        val bottom = minOf(a.bottom, b.bottom)
        if (bottom <= top) return false
        val shared = (bottom - top).toFloat() * horizontal
        val smallest = minOf(a.area, b.area).toFloat()
        return shared >= smallest * SHARED_BUBBLE_SHARE
    }

    private fun medianLetteringPx(regions: List<TextRegion>): Float? {
        val sizes = regions.map { it.originalTextSizePx }.filter { it > 0f }.sorted()
        return sizes.getOrNull(sizes.size / 2)
    }

    private fun sourceLineColors(region: TextRegion, targetLineCount: Int): List<Int> {
        val sourceColors = region.lines.map { line ->
            line.originalTextColorArgb.takeIf { it != 0 } ?: region.originalTextColorArgb
        }
        if (sourceColors.isEmpty() || sourceColors.all { it == 0 }) return emptyList()
        return SourceLineColorMapper.map(sourceColors, targetLineCount)
    }
}
