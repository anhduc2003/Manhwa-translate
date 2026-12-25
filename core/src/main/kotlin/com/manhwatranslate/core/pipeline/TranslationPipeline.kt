package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.colorize.ColorizeEngine
import com.manhwatranslate.core.colorize.PaletteStability
import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.erase.EraseOptions
import com.manhwatranslate.core.erase.EraseQualityInspector
import com.manhwatranslate.core.erase.HarmonicFill
import com.manhwatranslate.core.erase.ImageQualityInspector
import com.manhwatranslate.core.erase.InkColorEstimator
import com.manhwatranslate.core.erase.StylizedLetteringMask
import com.manhwatranslate.core.erase.TextEraser
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.erase.TextMaskBuilder
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.BubbleLayoutAnalyzer
import com.manhwatranslate.core.layout.BubbleTypographyProfile
import com.manhwatranslate.core.layout.FaceCoverage
import com.manhwatranslate.core.layout.FontEstimator
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.layout.FontTracking
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.LayoutStyle
import com.manhwatranslate.core.layout.LetteringStyle
import com.manhwatranslate.core.layout.LetteringStyler
import com.manhwatranslate.core.layout.ManhwaFonts
import com.manhwatranslate.core.layout.SourceLetteringEstimator
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.core.layout.TextContainer
import com.manhwatranslate.core.layout.TextLayoutEngine
import com.manhwatranslate.core.layout.TextMeasurer
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.model.ComicPagePlan
import com.manhwatranslate.core.model.ComicProfiles
import com.manhwatranslate.core.model.LetteringOrientation
import com.manhwatranslate.core.model.PageProcessingResult
import com.manhwatranslate.core.model.RegionKind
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
import com.manhwatranslate.core.scan.BubbleContourSplitter
import com.manhwatranslate.core.scan.CaptionPlateDetector
import com.manhwatranslate.core.scan.ComicModeDetector
import com.manhwatranslate.core.scan.HeatmapRegions
import com.manhwatranslate.core.scan.ImageTiler
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.OcrResolution
import com.manhwatranslate.core.scan.OcrTextMerge
import com.manhwatranslate.core.scan.PanelGridDetector
import com.manhwatranslate.core.scan.RegionClassifier
import com.manhwatranslate.core.scan.RegionBoxExtender
import com.manhwatranslate.core.scan.RegionGrouper
import com.manhwatranslate.core.scan.RegionMerger
import com.manhwatranslate.core.scan.RegionSplitter
import com.manhwatranslate.core.scan.RubyFilter
import com.manhwatranslate.core.scan.SfxSensitivity
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.scan.TextProposalRefiner
import com.manhwatranslate.core.translate.TranslationBatchResult
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** OCR backend operating on one tile of the page. */
interface TileRecognizer {
    suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion>

    /**
     * Reads one tile with at most [maxPixels] after the recognizer's own scaling. Backends that
     * do not expose that budget keep the two-argument implementation.
     */
    suspend fun recognize(tile: ImageTile, script: SourceScript, maxPixels: Int): List<TextRegion> =
        recognize(tile, script)

    /**
     * Opens whatever the recognizer loads lazily so the first tile does not pay for it. Called on
     * a worker thread when the reader opens; a recognizer with nothing to warm keeps the default.
     */
    fun warmUp() {}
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
    /** Chooses the reading model: horizontal webtoon panels or Japanese right-to-left columns. */
    val comicMode: ComicMode = ComicMode.MANHWA,
    /**
     * Lets the page pick its own mode when the reader chose "auto". Null keeps [comicMode] fixed,
     * which is what callers that have already resolved a page use.
     */
    val comicModePreference: ComicModePreference? = null,
    /** Allows a manga page to be colorized; off by default because manga is drawn in ink. */
    val colorizeManga: Boolean = false,
    /** Translates sound effects that are inside a clean bubble; effects drawn on art stay. */
    val translateSfx: Boolean = false,
    val target: TranslationLanguage = TranslationLanguage.VIETNAMESE,
    val eraseMode: EraseMode = EraseMode.AUTO,
    /**
     * Fill parameters for this page: the patch search's resolution, the masks it may take on, and
     * the time each fill may spend. [eraseMode] and [matchBackgroundColor] still decide which fill
     * is asked for; everything else about how carefully it is done lives here.
     */
    val erase: EraseOptions = EraseOptions(),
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
    val bandSearchPx: Int = 480,
    /** Context kept on each side of a slice so a block near the seam is read whole. */
    val bandMarginPx: Int = 320,
    /** Run the bundled on-device U-Net detector to recover missed small/artwork text. */
    val detectMissedText: Boolean = false,
    /**
     * Pixels one OCR tile may be scaled to. A web chapter of tall strips can lower this to read
     * each tile faster without changing the resolution of the rendered page.
     */
    val ocrPixelBudget: Int = 2_200_000,
    /**
     * How many times taller than wide an OCR tile may be before it is read in shorter slices. A
     * recogniser works on an input of a fixed size, so a 1800-pixel-tall strip makes every letter
     * small on it while a 1000-pixel-tall slice of the same page makes the same letter a third
     * larger. Every extra slice is another recogniser call, and 0 keeps the tile as configured.
     */
    val ocrTileAspect: Float = 0f,
    /** Maximum OCR tiles processed concurrently. Lower values reduce peak RAM on mid-range phones. */
    val maxConcurrentOcrTiles: Int = 2,
    /**
     * Keeps every block inside its own region box, which is the frame the canvas editor draws.
     * The page's measured bubble or caption plate can be wider than the OCR box; in the editor
     * that reads as translated text spilling out of the frame the reader is looking at.
     */
    val forceRegionBoxContainer: Boolean = false,
) {
    /** [maxConcurrentOcrTiles] as every OCR fan-out applies it: clamped to a workable 1..4. */
    val ocrTileConcurrency: Int get() = maxConcurrentOcrTiles.coerceIn(1, 4)
}

/**
 * How much larger than the measured original a translation may be drawn. A little room keeps a
 * short translation from looking squeezed, while still letting a whisper stay a whisper.
 *
 * It is a ceiling, not a target: the layout takes the largest size that fits, so a quarter of
 * allowance was drawn on every block that had room for it, and a page whose lettering was set at
 * 24px came out at 30px. Eight percent is enough to keep a two-word line from looking cramped
 * without turning the page's lettering into a different size than the artist drew.
 */
private const val ORIGINAL_SIZE_ALLOWANCE = 1.08f

private const val LOW_CONFIDENCE = 0.7f

/** Residual ink above which the region is filled again with the aggressive mask. */
private const val RETRY_RESIDUAL_LIMIT = 0.06f

/**
 * Residual ink above which the fill is called a failure: the lettering is still on the page, so it
 * is restored untouched and left in the original language rather than painted over.
 */
private const val UNERASED_RESIDUAL_LIMIT = 0.30f

/**
 * How many times its own box the mask may reach outside before the region is called a mis-read.
 * A stroke past a tight box is normal; lettering that covers several times the box is the
 * background, and filling it is the flat patch a reader notices.
 */
private const val MAX_MASK_REACH_BOXES = 1.2f

/** Mask reach past its box above which its colour fit is treated as a background reading. */
private const val FALLBACK_REACH_LIMIT = 0.45f

/** Line ink still present after the first fill that makes a line-local mask worth trying. */
private const val CONTRAST_FALLBACK_LEFTOVER = 0.50f
/**
 * Mean Laplacian under a fallback line below which the ground is smooth enough to fill from its
 * own neighbours. A translucent caption plate is smooth; speed lines and painted art are not.
 */
private const val LOCAL_GROUND_TEXTURE = 12f

/**
 * How much of the source lettering a fitted container has to accept. A container that cannot hold
 * most of the lettering is not the bubble — a wall was missed, or ink that should have been erased
 * was read as one — and the box is used instead. It is measured over the union of the line boxes,
 * so a bubble drawn close around a short line, or around a turned strip whose region box is only
 * the corner of it, counts as holding all of the ink rather than a fraction of a guess.
 */
private const val MIN_CONTAINER_COVERAGE = 0.35f

/**
 * How much larger than its lettering a detected bubble interior may be before it stops being that
 * lettering's container. A phone screen row or a panel behind a caption can enclose the text and
 * pass the outline test, but laying a short line out across the whole screen makes every message
 * collide with the next one; the lettering's own box is the bound known to belong to this line.
 *
 * The ratio alone reads a turned block wrong: its axis-aligned box is the corner of the strip the
 * letters run along, so the interior of a tilted caption comes back three to five times its box
 * with the lettering fully inside it. The pixel slack covers the other end — a two-word line in a
 * small bubble is many times its own box by any ratio, and still that bubble is its container.
 */
private const val MAX_CONTAINER_DIMENSION_GROWTH = 4.0f
private const val CONTAINER_SLACK_PX = 96f

/**
 * How much larger than its lettering a measured plate may be and still be that lettering's
 * container. A plate detector walking out from the text inside a flat background runs to the edge
 * of the page, and that strip is not the caption's box: it is the paper around it.
 */
private const val MAX_PLATE_DIMENSION_GROWTH = 2.6f

/**
 * Where a mask stops: the bubble the segmenter measured around the lettering, or the plate the
 * region was found on when no closed container was read.
 *
 * A plate is a colour fit, and on a flat background it runs to the edge of the page; a mask clipped
 * to it keeps a band of the bubble's wall and of the artwork beside it, and the fill then paints
 * that band flat. The frame's interior is the area the outline encloses — the artist's own bound.
 * An interior open to the edge of the crop is a bound local to that crop and not the container, so
 * it is never used here.
 */
internal fun maskClipBounds(mask: TextMask, plateBounds: RectI?): RectI? {
    val frame = mask.frame
    if (frame != null && !frame.openToEdge) {
        val interior = frame.interiorBounds
        if (interior != null) return interior.translated(mask.left, mask.top)
    }
    return plateBounds
}

/**
 * Letters that hang below the baseline. Mirrors the rule the estimator uses to tell a line that
 * fills its em box from a line of capitals; kept here so the ring is only taken back off a box
 * that the ring alone made taller.
 */
private const val LETTERS_BELOW_BASELINE = "gjpqy,;()[]{}|ạẹịọụỳỵỷỹ"

/** How far a box may exceed the fill plus the ring and still be the ring's own box. */
private const val RING_IN_BOX_HEADROOM = 1.15f

/**
 * Stroke-to-pitch ratios that separate the page's lettering weights.
 *
 * The mask measures a stroke as twice the mean distance from an ink pixel to the nearest
 * background pixel, which includes the anti-aliased edge and so reads about a third wider than the
 * drawn stem. On a real chapter a light italic face measured 0.10 to 0.17 across its lines and a
 * heavy display face 0.20 and up, so the line between regular and bold sits above the light face's
 * whole range rather than inside it.
 */
private const val PAGE_REGULAR_STROKE = 0.16f
private const val PAGE_BLACK_STROKE = 0.30f

/** How far a block's own stroke ratio has to sit from the page's before its weight moves a step. */
private const val PAGE_HEAVIER_STEP = 1.35f
private const val PAGE_LIGHTER_STEP = 0.75f

/** Lines a hand-drawn frame may take. A narrow frame on a long line needs more than a bubble. */
private const val MANUAL_FRAME_MAX_LINES = 20

/** Size a hand-drawn frame uses when neither the reader nor the page measured one. */
private const val DEFAULT_MANUAL_FRAME_SIZE = 22f

/** Colour distance at which a pixel counts as the fill of the lettering. */
private const val FILL_COLOUR_TOLERANCE = 26

/** Clearance kept from the box when no bubble was measured, as a share of its smaller side. */
private const val CONTAINER_PADDING_SHARE = 0.06f
private const val MIN_CONTAINER_PADDING = 3f
private const val REREAD_MIN_PADDING = 8

/**
 * How far a block's own measurement may sit from the page's typical size before it is treated as a
 * measurement error rather than a block drawn at that size.
 *
 * The block's own measurement is what the translation is drawn at: a page sets its dialogue at one
 * size and its whispers and shouts at others, and pulling every block to the page's median is what
 * made a 18px whisper come out at 24px and a 46px shout at 29px. What the page's size is still for
 * is a block whose measurement is missing, and a block whose measurement is far outside the band —
 * a box the scan stage grew over two lines reads twice the lettering, and that is the box being
 * wrong, not the artist drawing one bubble twice as large as its neighbours.
 */
private const val PAGE_SIZE_OUTLIER_LOW = 0.5f
private const val PAGE_SIZE_OUTLIER_HIGH = 2f
private const val SEAM_RENDER_OVERLAP_PX = 80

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
    /**
     * Starts the translation round trip before the page's lettering is erased, so the network wait
     * runs while the CPU rebuilds the bubbles. An on-device backend would instead compete with the
     * eraser for the same cores, so those callers keep the stages sequential.
     */
    private val overlapTranslationWithErase: Boolean = true,
) {
    /** What the last page's colorize stage measured, for a page report. */
    var lastColorize: ColorizeEngine.Stats? = null
        private set

    /** Whether the last page's lettering palette survived colorization, box by box. */
    var lastPaletteStability: PaletteStability.Result? = null
        private set

    private val layoutEngine = TextLayoutEngine(measurer)
    @Volatile
    private var activeRecognizer: TileRecognizer = recognizer
    @Volatile
    private var pageScript: SourceScript? = null
    @Volatile
    private var activePlan: ComicPagePlan? = null
    private val scriptLock = Any()

    /** The plan of the page being processed, or a safe concrete default outside a page run. */
    private val plan: ComicPagePlan
        get() = activePlan ?: ComicModeDetector.planFor(ComicMode.MANHWA)
    private val aggressiveMaskOptions = TextMaskBuilder.Options(
        linePadding = 6,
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
        /** Regions whose lettering survived the fill, so nothing may be drawn over them. */
        val unerased: List<TextRegion> = emptyList(),
    )

    /**
     * [onTranslating] runs once the page is read and erased and only the translation round trip is
     * left, so a caller can release what the reading held while the network answers.
     */
    suspend fun process(
        page: ArgbImage,
        options: PipelineOptions,
        onTranslating: suspend () -> Unit = {},
        onDetected: (List<TextRegion>) -> Unit = {},
        translationContext: TranslationContext? = null,
        onProgress: (PipelineProgress) -> Unit = {},
    ): PageProcessingResult {
        pageScript = null
        val pagePlan = ComicModeDetector.resolve(
            page = page,
            preference = options.comicModePreference,
            fallback = options.comicMode,
            scriptHint = options.script,
        )
        activePlan = pagePlan
        val effective = options.copy(comicMode = pagePlan.mode)
        val bands = planBands(page, effective)
        if (bands.size > 1) {
            return processBands(page, bands, effective, onTranslating, onDetected, onProgress, translationContext)
        }
        return processBand(
            page = page,
            bandTop = 0,
            bandBottom = page.height,
            contextTop = 0,
            contextBottom = page.height,
            options = effective,
            onTranslating = onTranslating,
            onDetected = onDetected,
            progressBase = 0f,
            progressSpan = 1f,
            onProgress = onProgress,
            translationContext = translationContext,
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
        // Evaluate each candidate row using both its own flatness and a vertical safety slab
        // around it: a 10px gap between lines inside a white speech bubble looks flat on one row
        // but has dark outlines and lettering right beside it, whereas a true panel gutter stays
        // clean across the entire slab.
        val rowMean = DoubleArray(page.height)
        val rowStd = DoubleArray(page.height)
        val rowDark = IntArray(page.height)
        val slabFrom = (from - 10).coerceAtLeast(0)
        val slabTo = (to + 10).coerceAtMost(page.height - 1)
        for (y in slabFrom..slabTo) {
            var sum = 0.0
            var sumSquares = 0.0
            var count = 0
            var dark = 0
            var x = 0
            while (x < page.width) {
                val value = Colors.luminance(page.get(x, y)).toDouble()
                sum += value
                sumSquares += value * value
                if (value < 200.0) dark++
                count++
                x += 2
            }
            if (count > 0) {
                val mean = sum / count
                val variance = (sumSquares / count - mean * mean).coerceAtLeast(0.0)
                rowMean[y] = mean
                rowStd[y] = kotlin.math.sqrt(variance)
                rowDark[y] = dark
            }
        }
        var bestRow = ideal.coerceIn(1, page.height - 1)
        var bestScore = Double.MAX_VALUE
        for (y in from until to) {
            var maxStd = 0.0
            var totalDark = 0
            var minMean = 255.0
            for (ny in maxOf(slabFrom, y - 8)..minOf(slabTo, y + 8)) {
                if (rowStd[ny] > maxStd) maxStd = rowStd[ny]
                if (rowMean[ny] < minMean) minMean = rowMean[ny]
                totalDark += rowDark[ny]
            }
            val score = rowStd[y] + maxStd * 0.8 + (255.0 - rowMean[y]) * 0.5 +
                (255.0 - minMean) * 0.35 + totalDark * 4.0
            if (score < bestScore) {
                bestScore = score
                bestRow = y
            }
        }
        return bestRow.coerceIn(1, page.height - 1)
    }

    private data class SeamPatch(
        val pageX: Int,
        val pageY: Int,
        val image: ArgbImage,
    )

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

    /** One band's read boxes, kept between the detection pass and the erase pass. */
    private data class BandDetection(
        val band: IntRange,
        val contextTop: Int,
        val contextBottom: Int,
        val coreTop: Int,
        val coreBottom: Int,
        val kept: List<TextRegion>,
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
        onDetected: (List<TextRegion>) -> Unit = {},
        onProgress: (PipelineProgress) -> Unit,
        translationContext: TranslationContext? = null,
    ): PageProcessingResult {
        val started = System.currentTimeMillis()
        val cleaned = ArgbImage(page.width, page.height, IntArray(page.width * page.height))
        val rendered = ArgbImage(page.width, page.height, IntArray(page.width * page.height))
        val regions = ArrayList<TextRegion>()
        val skipped = ArrayList<TextRegion>()
        val warnings = ArrayList<String>()
        val works = ArrayList<BandWork>()
        val unerased = ArrayList<TextRegion>()
        val seamPatches = ArrayList<SeamPatch>()
        val pagePixelsInMask = LinkedHashMap<Int, Int>()
        var nextId = 0

        val detections = ArrayList<BandDetection>(bands.size)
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
            val classified = classifyRegions(slice, detected, options, warnings, page.height)
            val numbered = classified.kept.map { it.copy(id = nextId++) }
            detections += BandDetection(
                band = band,
                contextTop = contextTop,
                contextBottom = contextBottom,
                coreTop = coreTop,
                coreBottom = coreBottom,
                kept = numbered,
                skipped = classified.skipped,
            )
            regions += numbered.map { it.translated(0, contextTop) }
            skipped += classified.skipped.map { it.translated(0, contextTop) }
        }

        if (regions.isNotEmpty()) onDetected(regions)

        return coroutineScope {
            val early = if (overlapTranslationWithErase && regions.isNotEmpty()) {
                async(Dispatchers.Default) {
                    translateRegions(
                        regions,
                        options,
                        translationContext,
                        reportProgress = false,
                        onProgress = onProgress,
                    )
                }
            } else {
                null
            }

            detections.forEachIndexed { index, detection ->
                val base = index.toFloat() / bands.size
                val span = 1f / bands.size
                val slice = page.crop(
                    RectI(0, detection.contextTop, page.width, detection.contextBottom),
                )
                val scoped: (PipelineProgress) -> Unit = { progress ->
                    onProgress(
                        PipelineProgress(
                            stage = progress.stage,
                            fraction = base + progress.fraction * span,
                            message = progress.message,
                        ),
                    )
                }
                scoped(PipelineProgress.of(PipelineStage.ERASING, 0.5f, "Xoá chữ gốc"))
                val prepared = prepare(
                    slice,
                    detection.kept,
                    detection.skipped,
                    options,
                    warnings,
                    pageHeight = page.height,
                    pageOffsetY = detection.contextTop,
                )
                cleaned.blit(
                    prepared.cleaned.crop(
                        RectI(0, detection.coreTop, page.width, detection.coreBottom),
                    ),
                    0,
                    detection.band.first,
                )
                // Preserve erased regions that cross a band boundary so the adjacent band does not
                // overwrite half of a straddling bubble with raw untranslated source ink.
                for (region in prepared.regions) {
                    val erasedBox = region.box.expanded(48)
                    val left = erasedBox.left.coerceIn(0, page.width)
                    val right = erasedBox.right.coerceIn(left, page.width)
                    if (right <= left) continue
                    if (erasedBox.top < detection.coreTop) {
                        val top = erasedBox.top.coerceAtLeast(0)
                        val bottom = minOf(detection.coreTop, prepared.cleaned.height)
                        if (bottom > top) {
                            val rect = RectI(left, top, right, bottom)
                            seamPatches += SeamPatch(
                                left,
                                detection.contextTop + top,
                                prepared.cleaned.crop(rect),
                            )
                        }
                    }
                    if (erasedBox.bottom > detection.coreBottom) {
                        val top = detection.coreBottom.coerceAtLeast(0)
                        val bottom = minOf(erasedBox.bottom, prepared.cleaned.height)
                        if (bottom > top) {
                            val rect = RectI(left, top, right, bottom)
                            seamPatches += SeamPatch(
                                left,
                                detection.contextTop + top,
                                prepared.cleaned.crop(rect),
                            )
                        }
                    }
                }
                for ((id, count) in prepared.pagePixelsInMask) pagePixelsInMask[id] = count
                works += BandWork(
                    detection.band,
                    detection.contextTop,
                    detection.contextBottom,
                    prepared.regions,
                    prepared.skipped,
                )
                unerased += prepared.unerased.map { it.translated(0, detection.contextTop) }
            }
            for (patch in seamPatches) {
                cleaned.blit(patch.image, patch.pageX, patch.pageY)
            }

            val measuredRegions = works.flatMap { work ->
                work.regions.map { it.translated(0, work.contextTop) }
            }
            if (measuredRegions.isEmpty()) {
                early?.cancel()
                if (regions.isEmpty()) {
                    val recognizerFailed = warnings.any { it.startsWith("Nhận diện chữ thất bại") }
                    when {
                        recognizerFailed && skipped.isEmpty() -> Unit
                        skipped.isEmpty() -> warnings += "Không tìm thấy vùng chữ nào trên trang này"
                        else -> warnings += "Chỉ tìm thấy hiệu ứng âm thanh trên trang này"
                    }
                }
                onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, "Hoàn tất"))
                return@coroutineScope PageProcessingResult(
                    image = cleaned,
                    cleanedImage = cleaned,
                    regions = emptyList(),
                    translations = emptyList(),
                    skipped = skipped,
                    unerased = unerased,
                    warnings = warnings.distinct(),
                    elapsedMillis = System.currentTimeMillis() - started,
                    pagePixelsInMask = pagePixelsInMask,
                    comicPlan = plan,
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
            val batch = early?.await()
                ?: translateRegions(
                    regions,
                    options,
                    translationContext,
                    reportProgress = true,
                    onProgress = onProgress,
                )
            warnings += batch.warnings
            val measuredIds = measuredRegions.mapTo(HashSet()) { it.id }
            val translations = batch.translations.filter { it.regionId in measuredIds }
            val byId = translations.associateBy { it.regionId }

            onProgress(PipelineProgress.of(PipelineStage.RENDERING, 0.84f, "Vẽ bản dịch"))
            val pageLetteringPx = medianLetteringPx(measuredRegions)
            val drawnCount = java.util.concurrent.atomic.AtomicInteger(0)
            coroutineScope {
                val renderGate = Semaphore(3)
                works.map { work ->
                    async(Dispatchers.Default) {
                        renderGate.withPermit {
                            val overlapping = measuredRegions.filter { pageRegion ->
                                val box = expandedBox(pageRegion.uprightBox(), options.boxExpansion)
                                box.bottom + SEAM_RENDER_OVERLAP_PX >= work.band.first &&
                                    box.top - SEAM_RENDER_OVERLAP_PX <= work.band.last + 1
                            }
                            if (overlapping.isEmpty()) {
                                val coreBox = RectI(0, work.band.first, page.width, work.band.last + 1)
                                rendered.blit(cleaned.crop(coreBox), 0, work.band.first)
                                return@withPermit
                            }
                            val sliceTop = minOf(
                                work.contextTop,
                                overlapping.minOf { expandedBox(it.uprightBox(), options.boxExpansion).top } - SEAM_RENDER_OVERLAP_PX,
                            ).coerceAtLeast(0)
                            val sliceBottom = maxOf(
                                work.contextBottom,
                                overlapping.maxOf { expandedBox(it.uprightBox(), options.boxExpansion).bottom } + SEAM_RENDER_OVERLAP_PX,
                            ).coerceAtMost(page.height)
                            val bandCleaned = cleaned.crop(RectI(0, sliceTop, page.width, sliceBottom))
                            val sliceRegions = overlapping.map { it.translated(0, -sliceTop) }
                            val bandTranslations = overlapping.mapNotNull { byId[it.id] }
                            val bandImage = compose(
                                bandCleaned,
                                sliceRegions,
                                bandTranslations,
                                options,
                                pageLetteringPxOverride = pageLetteringPx,
                            ) { count -> drawnCount.addAndGet(count) }
                            val coreTop = work.band.first - sliceTop
                            val coreBottom = work.band.last + 1 - sliceTop
                            rendered.blit(bandImage.crop(RectI(0, coreTop, page.width, coreBottom)), 0, work.band.first)
                        }
                    }
                }.awaitAll()
            }
            val drawn = drawnCount.get()
            onProgress(PipelineProgress.of(PipelineStage.RENDERING, 0.92f, "Vẽ $drawn khối chữ"))
            onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, "Hoàn tất"))

            PageProcessingResult(
                image = rendered,
                cleanedImage = cleaned,
                regions = measuredRegions,
                translations = translations,
                skipped = skipped,
                unerased = unerased,
                warnings = warnings.distinct(),
                elapsedMillis = System.currentTimeMillis() - started,
                pagePixelsInMask = pagePixelsInMask,
                comicPlan = plan,
            )
        }
    }

    private suspend fun processBand(
        page: ArgbImage,
        bandTop: Int,
        bandBottom: Int,
        contextTop: Int,
        contextBottom: Int,
        options: PipelineOptions,
        onTranslating: suspend () -> Unit,
        onDetected: (List<TextRegion>) -> Unit = {},
        progressBase: Float,
        progressSpan: Float,
        onProgress: (PipelineProgress) -> Unit,
        translationContext: TranslationContext? = null,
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
        return processSlice(
            slice,
            options,
            onTranslating,
            onDetected,
            coreTop,
            coreBottom,
            contextTop,
            scoped,
            translationContext,
        )
    }

    private suspend fun processSlice(
        page: ArgbImage,
        options: PipelineOptions,
        onTranslating: suspend () -> Unit,
        onDetected: (List<TextRegion>) -> Unit = {},
        coreTop: Int = 0,
        coreBottom: Int = Int.MAX_VALUE,
        pageOffsetY: Int = 0,
        onProgress: (PipelineProgress) -> Unit,
        translationContext: TranslationContext? = null,
    ): PageProcessingResult {
        val started = System.currentTimeMillis()
        val warnings = ArrayList<String>()
        onProgress(PipelineProgress.of(PipelineStage.PREPARING, 0.02f, "Chuẩn bị trang"))

        val detected = detect(page, options, warnings, onProgress, coreTop, coreBottom, pageOffsetY)
        val classified = classifyRegions(page, detected, options, warnings, page.height)
        return coroutineScope {
            val early = if (overlapTranslationWithErase && classified.kept.isNotEmpty()) {
                async(Dispatchers.Default) {
                    translateRegions(
                        classified.kept,
                        options,
                        translationContext,
                        reportProgress = false,
                        onProgress = onProgress,
                    )
                }
            } else {
                null
            }
            onProgress(PipelineProgress.of(PipelineStage.ERASING, 0.5f, "Xoá chữ gốc"))
            val prepared = prepare(
                page,
                classified.kept,
                classified.skipped,
                options,
                warnings,
                pageHeight = page.height,
                pageOffsetY = 0,
            )

            if (prepared.regions.isEmpty()) {
                early?.cancel()
                val recognizerFailed = warnings.any { it.startsWith("Nhận diện chữ thất bại") }
                when {
                    recognizerFailed && prepared.skipped.isEmpty() -> Unit
                    prepared.skipped.isEmpty() && prepared.unerased.isEmpty() ->
                        warnings += "Không tìm thấy vùng chữ nào trên trang này"
                    prepared.unerased.isNotEmpty() -> Unit
                    else -> warnings += "Chỉ tìm thấy hiệu ứng âm thanh, không có lời thoại để dịch"
                }
                onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, "Hoàn tất"))
                return@coroutineScope PageProcessingResult(
                    image = prepared.cleaned,
                    cleanedImage = prepared.cleaned,
                    regions = emptyList(),
                    translations = emptyList(),
                    skipped = prepared.skipped,
                    unerased = prepared.unerased,
                    warnings = warnings,
                    elapsedMillis = System.currentTimeMillis() - started,
                    comicPlan = plan,
                )
            }

            onProgress(
                PipelineProgress.of(
                    PipelineStage.TRANSLATING,
                    0.62f,
                    "Đang dịch ${prepared.regions.size} vùng chữ",
                ),
            )
            onDetected(prepared.regions)
            onTranslating()
            val batch = early?.await()
                ?: translateRegions(
                    prepared.regions,
                    options,
                    translationContext,
                    reportProgress = true,
                    onProgress = onProgress,
                )
            warnings += batch.warnings
            val byId = batch.translations.associateBy { it.regionId }
            val translations = prepared.regions.mapNotNull { byId[it.id] }

            onProgress(PipelineProgress.of(PipelineStage.RENDERING, 0.84f, "Vẽ bản dịch"))
            val rendered = compose(prepared.cleaned, prepared.regions, translations, options) { count ->
                onProgress(PipelineProgress.of(PipelineStage.RENDERING, 0.92f, "Vẽ $count khối chữ"))
            }
            onProgress(PipelineProgress.of(PipelineStage.DONE, 1f, "Hoàn tất"))

            PageProcessingResult(
                image = rendered,
                cleanedImage = prepared.cleaned,
                regions = prepared.regions,
                translations = translations,
                skipped = prepared.skipped,
                unerased = prepared.unerased,
                warnings = warnings,
                elapsedMillis = System.currentTimeMillis() - started,
                pagePixelsInMask = prepared.pagePixelsInMask,
                comicPlan = plan,
            )
        }
    }

    private suspend fun translateRegions(
        regions: List<TextRegion>,
        options: PipelineOptions,
        translationContext: TranslationContext?,
        reportProgress: Boolean,
        onProgress: (PipelineProgress) -> Unit,
    ): TranslationBatchResult = translationService.translate(
        regions = regions,
        script = options.script,
        target = options.target,
        minLetterCount = options.minLetterCount,
        context = translationContext,
        comicMode = options.comicMode,
        onProgress = { fraction ->
            if (reportProgress) {
                onProgress(
                    PipelineProgress.of(
                        PipelineStage.TRANSLATING,
                        0.62f + 0.18f * fraction,
                        "Đang dịch ${regions.size} vùng chữ",
                    ),
                )
            }
        },
    )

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
        val fontSizes = LinkedHashMap<Int, Float>()
        val items = planItems(cleaned, regions, translations, options, faces, fontSizes)
        return PageRender(
            image = compositor.compose(cleaned.copy(), items),
            faces = faces,
            fontSizes = fontSizes,
            items = items,
            pageLetteringPx = medianLetteringPx(regions),
            pageStrokeRatio = medianStrokeRatio(regions),
        )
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
        pageStrokeRatio: Float? = null,
    ): com.manhwatranslate.core.layout.TextLayout {
        val style = options.render
        val override = region.styleOverride
        val baseBox = region.uprightBox()
        // What the container has to hold is the ink, not the region: the region box is the reader's
        // guess at the whole block, and on a turned line it is the corner of the strip the letters
        // run along. Measuring coverage against that box let a page-wide panel pass as the bubble
        // (it holds all of the box) and rejected a real bubble drawn tight around a short line.
        val inkBox = letteringBox(region, baseBox)
        // A frame the reader drew by hand is the space the text is set in. The bubble the page
        // shows is not: it is wider than the frame the reader just narrowed, so the block kept the
        // old width, did not re-wrap, and spilled over the frame. The editor also asks for the
        // region box even before a resize so the purple OCR frame and the text always agree.
        val manualFrame = override?.frameIsContainer == true
        val boxIsContainer = manualFrame || options.forceRegionBoxContainer
        val expanded = expandedBox(baseBox, options.boxExpansion)
        val measured = if (cleaned != null && !boxIsContainer) {
            BubbleLayoutAnalyzer.interior(cleaned, baseBox, expanded, region.rotationDegrees)
        } else {
            null
        }
        // A bubble the page shows gives the translation its interior — the widest row of it, not
        // the box the lettering happened to fill. When the walls cannot be read the analyzer hands
        // back the box it was asked about, which is the region grown by the reader's expansion: on
        // a bubble whose outline the eraser took a stretch of, that rectangle sets the translation
        // over the outline and onto the artwork beside it. The source lettering's own box is the
        // last place known to be inside, so a fallback lays out there instead of in the grown one.
        // A container that cannot hold most of the lettering is not the bubble: ink that survived
        // the fill, or artwork beside the letters, was read as a wall, and drawing in it squeezes
        // the translation into a sliver of the space the lettering occupied.
        val detected = measured?.takeIf { it.holdsLettering(inkBox) }
        // A measured plate is a flat container the page states outright, and a caption may be a
        // white box on artwork with no bubble walls at all. It is only the container when it
        // actually surrounds the lettering: a plate measured in another coordinate space (a band
        // rendered from a shifted slice) or latched onto a patch of artwork is not this block's
        // bubble, and drawing inside it puts the text somewhere else on the page. A plate that
        // swells past a couple of times the lettering is such a band, not a pad around it — the
        // page-wide strip read on a flat background is the plate, not the caption's own box.
        val plateBox = if (boxIsContainer) null else {
            region.plate?.clamped(cleaned?.width ?: Int.MAX_VALUE, cleaned?.height ?: Int.MAX_VALUE)
        }
        val plate = plateBox?.takeIf { it.surroundsWithin(inkBox, MAX_PLATE_DIMENSION_GROWTH) }
        val contour = if (cleaned != null && detected == null && plate == null && !boxIsContainer && region.rotationDegrees == 0f) {
            fitBubbleEllipse(cleaned, baseBox, region.originalTextColorArgb)
                ?.takeIf { ellipse ->
                    val corners = listOf(
                        ellipse.inside(baseBox.left, baseBox.top),
                        ellipse.inside(baseBox.right - 1, baseBox.top),
                        ellipse.inside(baseBox.left, baseBox.bottom - 1),
                        ellipse.inside(baseBox.right - 1, baseBox.bottom - 1),
                    )
                    corners.any { it } && corners.any { !it }
                }
                ?.let { ellipse ->
                    val room = RectI(
                        expanded.left,
                        minOf(expanded.top, baseBox.top - baseBox.height),
                        expanded.right,
                        expanded.bottom,
                    )
                    bubbleContourContainer(ellipse, room)
                }
        } else {
            null
        }
        // A measured bubble beats a plate: the plate is a colour fit with a rectangle around it,
        // the interior is where the walls are, and a caption plate measured across the whole page
        // would otherwise set a two-line message on the far side of the artwork.
        val container = when {
            boxIsContainer -> containerForBox(baseBox, widthBoundPadding = manualFrame)
            detected != null -> detected
            contour != null -> contour
            plate != null -> {
                val pad = maxOf(2f, minOf(plate.width, plate.height) * 0.06f)
                TextContainer.rectangle(
                    box = plate.expanded(-pad.toInt()).let { inset ->
                        if (inset.width > 0 && inset.height > 0) inset else plate
                    },
                    paddingPx = pad,
                )
            }
            else -> containerForBox(if (region.rotationDegrees != 0f) baseBox else inkBox)
        }
        val targetBox = container.bounds
        val typography = BubbleTypographyProfile.infer(region, container, baseBox)
        val profile = ComicProfiles.of(options.comicMode)
        val font = fontFor(region, style, pageStrokeRatio)
        // A translator can return a character the face it was matched to has no glyph for — an
        // ellipsis in a shout line, an em dash in a caption. Settle the text on what the face can
        // draw before it is measured, so the width the layout works out is the width it draws.
        val face = override?.customAssetPath
            ?: ManhwaFonts.assetFor(font.family, font.weight, font.italic)
            ?: style.facePath
        // The bundled dialogue faces draw lowercase as small capitals, so a Vietnamese sentence
        // came out looking shouted and filled the bubble with capitals. A sentence-cased line is
        // drawn in the pack's lowercase face instead; a genuinely all-caps line and a face the
        // reader pinned keep what they had.
        val pinnedFace = override?.customAssetPath != null || style.fontMode == FontMode.CUSTOM
        val drawFace = if (pinnedFace) face else ManhwaFonts.sentenceCaseFace(face, text)
        val drawFont = if (drawFace != face) {
            // The swap changes the file, not the style the page was matched to. The pack's lowercase
            // dialogue face ships in one weight, so a bold original is drawn bold by the renderer's
            // own emboldening; forcing the weight back to regular here is what made every
            // sentence-cased line read thinner than the lettering it replaced, however heavy the
            // original was measured to be.
            val swapped = font.copy(customFacePath = drawFace)
            swapped.copy(tracking = override?.letterSpacingEm ?: FontTracking.em(measurer, swapped))
        } else {
            font
        }
        val drawable = faceCoverage.fit(drawFace, text)
        // The size the original lettering was measured at, not the size that fills the bubble. A page
        // reference (the typical measured size) keeps every bubble on one size; a bubble only shrinks
        // when its own text does not fit.
        val ownSize = region.originalTextSizePx.takeIf { it > 0f }
        val measuredSize = when {
            ownSize == null -> pageLetteringPx
            pageLetteringPx == null -> ownSize
            ownSize > pageLetteringPx * PAGE_SIZE_OUTLIER_HIGH -> pageLetteringPx * PAGE_SIZE_OUTLIER_HIGH
            ownSize < pageLetteringPx * PAGE_SIZE_OUTLIER_LOW -> pageLetteringPx * PAGE_SIZE_OUTLIER_LOW
            else -> ownSize
        }
        val originalSize = if (options.render.autoSizeFromOriginal) {
            (measuredSize ?: (baseBox.height.toFloat() / region.lines.size.coerceAtLeast(1)) * 0.78f) *
                ORIGINAL_SIZE_ALLOWANCE
        } else {
            Float.MAX_VALUE
        }
        val explicitSize = override?.fontSizePx?.takeIf { it > 0f }
        // A hand-drawn frame keeps the size the block is set at and takes as many lines as the
        // frame's width needs. Letting the engine shrink the text to hold the source's line count
        // is what squeezed a block the reader had just narrowed instead of re-wrapping it. A
        // frame with neither a pinned size nor a measured source size still needs a stable size,
        // otherwise dragging its height changes the font size along with it.
        val fallbackFrameSize = DEFAULT_MANUAL_FRAME_SIZE.coerceIn(
            style.minTextSizePx,
            maxOf(style.minTextSizePx, style.maxTextSizePx),
        )
        val frameSize = if (manualFrame) explicitSize ?: ownSize ?: fallbackFrameSize else null
        val minSize = frameSize ?: explicitSize ?: (maxOf(style.minTextSizePx, profile.minTextSizePx) *
            style.textSizeScale.coerceAtLeast(0.2f))
        val maxSize = frameSize ?: explicitSize ?: (
            minOf(style.maxTextSizePx, maxOf(style.minTextSizePx, minOf(targetBox.height.toFloat(), originalSize))) *
                style.textSizeScale.coerceAtLeast(0.2f)
            )
        val effectiveStroke = override?.strokeWidthFactor
            ?: if (style.strokeWidthFactor > 0f) style.strokeWidthFactor else 0f
        val layoutStyle = LayoutStyle(
            minTextSizePx = minSize,
            maxTextSizePx = maxSize,
            // A hand-drawn frame keeps one line spacing. The source pitch is measured from the
            // region's own line boxes, and a resize scales those boxes, so reading it back made
            // the spacing change every time the frame was dragged.
            lineSpacing = override?.lineSpacing ?: if (manualFrame || sourceLinePitch(region) <= 0f) {
                style.lineSpacing
            } else {
                typography.lineSpacing
            },
            maxLines = if (manualFrame) MANUAL_FRAME_MAX_LINES else minOf(style.maxLines, profile.maxPreferredLines),
            // The frame keeps the block's size, so the search may not trade size for fewer lines:
            // without this a narrow frame answered with one tiny line instead of four readable ones.
            minTextSizeRatio = if (manualFrame) 1f else LayoutStyle.DEFAULT_MIN_TEXT_SIZE_RATIO,
            font = drawFont,
            strokeWidthFactor = effectiveStroke,
            preferredLines = if (manualFrame) 0 else preferredLinesFor(region, text, container, options, profile),
            // A frame the reader drew is a text box: its lines are centred in it unless the
            // reader picked an alignment. The inferred alignment describes the source lettering,
            // which the frame no longer follows.
            alignment = override?.alignment ?: if (manualFrame) TextAlignment.CENTER else typography.alignment,
            sourceLinePitchPx = if (manualFrame || override?.lineSpacing != null) 0f else sourceLinePitch(region),
            sourceTextSizePx = ownSize ?: 0f,
            preferredSizePx = explicitSize ?: measuredSize ?: (frameSize ?: 0f),
            // The reader's frame is a text box: its block centres in the box it drew, not on the
            // source lettering's own band, which would drift or stay pinned while the frame grows.
            capBandCenterYPx = if (manualFrame || contour != null) null else capBandCenterY(region),
            preserveLineBreaks = !(override?.autoWrap ?: true),
        )
        val layout = layoutEngine.layout(drawable, container, layoutStyle)
        // The reader's frame is the last word on the block's size, so a block that still overflows
        // it is drawn as it is rather than pulled back to a size the reader did not ask for.
        return layout.copy(facePath = drawFace, fitScaleAllowed = !manualFrame)
    }

    /**
     * How many lines the translation should aim for.
     *
     * A Japanese bubble is tall and narrow: its source columns are not the shape of a horizontal
     * Vietnamese sentence, and forcing one line (the old rule) left the layout engine only one to
     * four lines to try. The estimate follows the bubble width and the translation length instead,
     * then lets the layout engine score around it.
     */
    private fun preferredLinesFor(
        region: TextRegion,
        text: String,
        container: TextContainer,
        options: PipelineOptions,
        profile: com.manhwatranslate.core.model.ComicProfile,
    ): Int {
        if (text.isBlank()) return 1
        val sourceLines = region.lines.size.coerceAtLeast(1)
        if (!options.comicMode.isManga || !isVerticalCjk(region)) {
            return minOf(sourceLines, profile.maxPreferredLines)
        }
        val width = container.maxWidth.coerceAtLeast(1f)
        val glyphWidth = maxOf(4.5f, minOf(profile.minTextSizePx, options.render.maxTextSizePx) * 0.58f)
        val perLine = maxOf(4, (width / glyphWidth).toInt())
        val estimated = (text.length + perLine - 1) / perLine
        return maxOf(2, minOf(profile.maxPreferredLines, maxOf(sourceLines + 1, estimated)))
    }

    /**
     * Baseline-to-baseline distance of the original lettering, from the recognised line boxes.
     * Zero when there is only one line or the boxes do not describe a plausible pitch.
     */
    private fun sourceLinePitch(region: TextRegion): Float {
        if (region.lines.size < 2 || isVerticalCjk(region)) return 0f
        val centers = region.lines.map { it.box.centerY }.sorted()
        val deltas = centers.zipWithNext { first, second -> (second - first).toFloat() }.filter { it > 0f }
        if (deltas.isEmpty()) return 0f
        val median = deltas.sorted()[deltas.size / 2]
        val average = region.box.height.toFloat() / region.lines.size
        return if (median > average * 2.4f) 0f else median
    }

    /** Japanese columns run across the box, not down it; their centres are not a line pitch. */
    private fun isVerticalCjk(region: TextRegion): Boolean {
        val cjk = region.text.any {
            it in '\u3040'..'\u30FF' || it in '\u3400'..'\u9FFF' || it in '\uAC00'..'\uD7AF'
        }
        return cjk && region.lines.isNotEmpty() &&
            region.lines.all { it.box.height > it.box.width * 1.4f }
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

    private fun fontFor(region: TextRegion, style: RenderStyle, pageStrokeRatio: Float?): FontSpec {
        val estimated = region.font
        val override = region.styleOverride
        val customPath = override?.customAssetPath
        val family = when {
            customPath != null -> FontFamilyKind.CUSTOM
            override?.fontFamily != null -> override.fontFamily
            else -> when (style.fontMode) {
                FontMode.AUTO -> estimated.family
                FontMode.SANS -> FontFamilyKind.SANS
                FontMode.SERIF -> FontFamilyKind.SERIF
                FontMode.CONDENSED -> FontFamilyKind.CONDENSED
                FontMode.MONOSPACE -> FontFamilyKind.MONOSPACE
                FontMode.CUSTOM -> FontFamilyKind.CUSTOM
            }
        }
        val font = FontSpec(
            family = family,
            weight = override?.fontWeight ?: style.fontWeightOverride
                ?: pageWeight(region.strokeRatio, pageStrokeRatio)
                ?: estimated.weight,
            italic = override?.italic ?: estimated.italic,
            customFacePath = customPath,
        )
        val defaultTracking = FontTracking.em(measurer, font)
        return font.copy(tracking = override?.letterSpacingEm ?: defaultTracking)
    }

    /**
     * The container for a block whose bubble could not be measured.
     *
     * The rectangle is the OCR box, which hugs the original letters and in a real bubble ends at,
     * or a few pixels inside, the wall. Drawing a translation that is a little wider than the
     * original in that rectangle exactly lets the last line touch the outline, so the box is inset
     * before it is used as a container. The inset is small on purpose: it must not squeeze a tight
     * bubble whose original lettering already filled it.
     */
    private fun containerForBox(
        box: com.manhwatranslate.core.geometry.RectI,
        widthBoundPadding: Boolean = false,
    ): TextContainer {
        // A hand-drawn frame's padding follows its width only. Reading the height into it made
        // dragging the frame taller narrow the text column, re-wrap the block and jump the frame
        // height back and forth while the finger was still moving.
        val pad = if (widthBoundPadding) {
            maxOf(MIN_CONTAINER_PADDING, box.width.coerceAtLeast(0) * CONTAINER_PADDING_SHARE)
        } else {
            maxOf(
                MIN_CONTAINER_PADDING,
                minOf(box.width.coerceAtLeast(0), box.height.coerceAtLeast(0)) * CONTAINER_PADDING_SHARE,
            )
        }
        return TextContainer.rectangle(box, paddingPx = pad)
    }

    /**
     * The ink's own extent on the page: the union of the line boxes the reader found, or the
     * region's box with the page tilt undone when it found no lines. Judging a container by this
     * instead of the region box keeps the question "does it hold the lettering" about the letters.
     */
    private fun letteringBox(
        region: TextRegion,
        baseBox: com.manhwatranslate.core.geometry.RectI,
    ): com.manhwatranslate.core.geometry.RectI {
        val lines = region.lineBoxes
        if (lines.isEmpty()) return baseBox
        return lines.drop(1).fold(lines.first()) { acc, box -> acc.union(box) }
    }

    /** Whether a measured bubble interior can hold [inkBox] without becoming another place on the page. */
    private fun TextContainer.holdsLettering(inkBox: com.manhwatranslate.core.geometry.RectI): Boolean {
        // The analyzer hands back the box it was asked about when it read no walls at all. That
        // box is the region grown by the reader's expansion, and laying out in it is the mistake
        // this whole choice exists to avoid.
        if (!foundOutline) return false
        if (inkBox.width <= 0 || inkBox.height <= 0) return false
        if (coverageOf(inkBox) < MIN_CONTAINER_COVERAGE) return false
        return bounds.width <= inkBox.width * MAX_CONTAINER_DIMENSION_GROWTH + CONTAINER_SLACK_PX &&
            bounds.height <= inkBox.height * MAX_CONTAINER_DIMENSION_GROWTH + CONTAINER_SLACK_PX
    }

    /** Whether a plate surrounds [inkBox] and stays close enough to it to be the box itself. */
    private fun com.manhwatranslate.core.geometry.RectI.surroundsWithin(
        inkBox: com.manhwatranslate.core.geometry.RectI,
        growth: Float,
    ): Boolean = contains(inkBox) &&
        width <= inkBox.width * growth && height <= inkBox.height * growth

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
        lettering: List<RectI>?,
    ): List<TextRegion> {
        // A tile is cut twice: the tiler keeps a slice of page small enough to hold at once, and
        // the resolution cut keeps it short enough that the recogniser gives each letter the
        // pixels it wants. The second cut only runs when the caller asked for it, because it
        // trades recogniser calls for glyph size.
        val tiles = ImageTiler.split(page, tileHeight, options.tileOverlap)
            .flatMap { tile ->
                OcrResolution.slices(tile, options.ocrPixelBudget, options.ocrTileAspect, options.tileOverlap)
            }
            .mapIndexed { index, tile -> if (tile.index == index) tile else tile.copy(index = index) }
        if (tiles.isEmpty()) return emptyList()
        val completedCount = java.util.concurrent.atomic.AtomicInteger(0)

        suspend fun processOneTile(tile: ImageTile): List<TextRegion> {
            val done = completedCount.incrementAndGet()
            onProgress(
                PipelineProgress.of(
                    PipelineStage.DETECTING,
                    0.05f + 0.42f * ((done - 1).toFloat() / tiles.size.toFloat()),
                    "Nhận diện chữ ($done/${tiles.size})",
                ),
            )
            if (isFlat(tile.image)) return emptyList()
            val turned = if (pageOffsetY == 0) {
                tile
            } else {
                ImageTile(tile.index, tile.rect.translated(0, pageOffsetY), tile.image)
            }
            val found = try {
                activeRecognizer.recognize(turned, scriptFor(options), options.ocrPixelBudget)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                retryWithBackup(error, turned, scriptFor(options), warnings, tile.index)
            }
            lockPageScript(options, found)
            val mapped = ArrayList<TextRegion>(found.size + 4)
            mapped += if (pageOffsetY == 0) found else found.map { it.translated(0, -pageOffsetY) }
            val mayBeSlanted = lettering == null || lettering.any { it.intersects(tile.rect) }
            // A tile with two upright bubbles and one tilted caption already has its level boxes,
            // so counting them is not enough to know the tile is level: a slanted line reads as a
            // tall rectangle with its text in it, and the turned pass is what measures its angle.
            val slanted = found.any { looksSlanted(turned, it) }
            if ((found.size < TILTED_PASS_MIN_LEVEL_BOXES || slanted) && mayBeSlanted &&
                options.rotationAngles.isNotEmpty()
            ) {
                mapped += readTilted(tile, options)
            }
            // Japanese manga is set in columns that some ML Kit builds only read after the page is
            // turned a quarter turn. Try that pass when the page is known Japanese, and once on an
            // AUTO page whose upright pass found nothing, so the first bubble can lock the script.
            val vertical = when {
                !mayBeSlanted || !options.comicMode.isManga -> emptyList()
                !options.script.isAuto && options.script == SourceScript.JAPANESE &&
                    found.size < TILTED_PASS_MIN_LEVEL_BOXES ->
                    readTilted(tile, options, listOf(VERTICAL_SCAN_ANGLE))
                options.script.isAuto && pageScript == null && found.isEmpty() ->
                    readTilted(tile, options, listOf(VERTICAL_SCAN_ANGLE))
                pageScript == SourceScript.JAPANESE && found.size < TILTED_PASS_MIN_LEVEL_BOXES ->
                    readTilted(tile, options, listOf(VERTICAL_SCAN_ANGLE))
                else -> emptyList()
            }
            if (vertical.isNotEmpty()) {
                lockPageScript(options, vertical)
                mapped += vertical
            }
            return mapped
        }

        // If script is still AUTO and pageScript not yet locked, scan the first tiles sequentially
        // to lock pageScript once so all subsequent tiles only run a single language recognizer.
        // The probe is bounded: on a strip whose opening tiles are banners or artwork, waiting for
        // a lock through the whole page would serialise every OCR pass, which is slower than the
        // per-tile language detection the lock is meant to avoid.
        val perTileResults = ArrayList<List<TextRegion>>(tiles.size)
        var startIndex = 0
        if (options.script.isAuto && pageScript == null) {
            val probes = minOf(tiles.size, AUTO_SCRIPT_PROBE_TILES)
            for (i in 0 until probes) {
                val res = processOneTile(tiles[i])
                perTileResults += res
                startIndex = i + 1
                if (pageScript != null) break
            }
        }
        if (startIndex < tiles.size) {
            val remaining = tiles.subList(startIndex, tiles.size)
            val parallelGate = Semaphore(options.ocrTileConcurrency)
            val restResults = coroutineScope {
                remaining.map { tile ->
                    async(Dispatchers.Default) {
                        parallelGate.withPermit { processOneTile(tile) }
                    }
                }.awaitAll()
            }
            perTileResults += restResults
        }
        val raw = perTileResults.flatten()
        return dedupe(raw, page)
    }

    /**
     * Whether a level reading is in fact a turned line: its box is tall for a line of text, and the
     * ink inside it starts further right (or left) the further down the box it is read.
     *
     * A recogniser that expects a straight baseline still finds a slanted line, because a detector
     * that runs a mask over the strokes does not care about the angle. What comes back is the
     * axis-aligned corner of it — 2 to 3 times the glyph height — with the text read and
     * `rotationDegrees = 0`. Without this test the tilted pass was skipped on every tile that had
     * already read two boxes, so a page of tilted bubbles was never measured for its angle and the
     * translation was drawn level over a slanted bubble (inventory DET-06).
     *
     * Only a single-line region is judged: a centre-aligned block of several lines also starts its
     * rows at different x, and that is the layout's business, not a slant.
     */
    private fun looksSlanted(tile: ImageTile, region: TextRegion): Boolean {
        if (region.lines.size > 1) return false
        val box = region.box
        if (box.width <= 0 || box.height <= 0) return false
        if (box.height < box.width * SLANTED_BOX_SHAPE) return false
        val local = box.translated(-tile.rect.left, -tile.rect.top)
            .clamped(tile.image.width, tile.image.height) ?: return false
        if (local.width < 24 || local.height < 16) return false
        val slope = kotlin.math.abs(inkSlant(tile.image, local))
        // A column of vertical text has its axis near 90 degrees: that is the vertical reader's
        // business, not a slant, and its tangent runs away from the range a slant can take.
        return slope >= SLANTED_LINE_SLOPE && slope <= SLANTED_LINE_MAX
    }

    /**
     * The direction the ink spreads: the tangent of its principal axis, or 0 when the box reads as
     * level.
     *
     * Reading the ink row by row was the first attempt and it measured the shape's corners rather
     * than its angle: the first rows of a turned band clip one corner of it, so their middles sweep
     * sideways far faster than the band itself. The axis of the whole ink cloud is the band, however
     * thick the strokes and however the corners fall. The paper is the box's own median luminance,
     * so the reading works on a white bubble and on a dark panel alike.
     */
    private fun inkSlant(image: ArgbImage, box: RectI): Float {
        val safe = box.clamped(image.width, image.height) ?: return 0f
        val luminances = ArrayList<Float>(safe.width * safe.height / 4 + 1)
        var y = safe.top
        while (y < safe.bottom) {
            var x = safe.left
            while (x < safe.right) {
                luminances += Colors.luminance(image.get(x, y))
                x += 2
            }
            y += 2
        }
        if (luminances.isEmpty()) return 0f
        luminances.sort()
        val paper = luminances[luminances.size / 2]
        var count = 0L
        var sumX = 0.0
        var sumY = 0.0
        y = safe.top
        while (y < safe.bottom) {
            var x = safe.left
            while (x < safe.right) {
                if (kotlin.math.abs(Colors.luminance(image.get(x, y)) - paper) >= INK_FROM_PAPER) {
                    count++
                    sumX += x
                    sumY += y
                }
                x++
            }
            y++
        }
        if (count < 24) return 0f
        val meanX = sumX / count
        val meanY = sumY / count
        var sxx = 0.0
        var syy = 0.0
        var sxy = 0.0
        y = safe.top
        while (y < safe.bottom) {
            var x = safe.left
            while (x < safe.right) {
                if (kotlin.math.abs(Colors.luminance(image.get(x, y)) - paper) >= INK_FROM_PAPER) {
                    val dx = x - meanX
                    val dy = y - meanY
                    sxx += dx * dx
                    syy += dy * dy
                    sxy += dx * dy
                }
                x++
            }
            y++
        }
        if (sxx <= 0.0 && syy <= 0.0) return 0f
        val angle = 0.5 * kotlin.math.atan2(2.0 * sxy, sxx - syy)
        return kotlin.math.tan(angle).toFloat()
    }

    /**
     * Reads the tile again turned by each configured angle, and maps what comes back onto the
     * page with the angle it was found at. A slanted bubble produces nothing at zero degrees, so
     * without this pass it is neither erased nor translated.
     */
    private suspend fun readTilted(
        tile: ImageTile,
        options: PipelineOptions,
        angles: List<Float> = options.rotationAngles,
    ): List<TextRegion> {
        if (angles.isEmpty()) return emptyList()
        val found = ArrayList<TextRegion>()
        for (angle in angles) {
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
                activeRecognizer.recognize(turned, scriptFor(options), options.ocrPixelBudget)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            for (region in regions) {
                val box = rotation.toSource(region.box)
                if (box.width < 8 || box.height < 8) continue
                val lines = region.lines.map { line ->
                    line.copy(
                        box = rotation.toSource(line.box),
                        parts = line.parts.map { part -> part.copy(box = rotation.toSource(part.box)) },
                    )
                }
                val mapped = region.copy(
                    box = box,
                    lines = lines,
                    // The turn that levelled the line is the clockwise angle it was drawn at, so
                    // rotating by the same angle aligns the translation with the original baseline.
                    // A quarter turn is a reading aid for tategaki, not the text's baseline: the
                    // columns are upright on the page and the horizontal translation must be too.
                    rotationDegrees = if (kotlin.math.abs(angle) >= 80f) 0f else angle,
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
    private fun dedupe(regions: List<TextRegion>, page: ArgbImage? = null): List<TextRegion> {
        val kept = ArrayList<TextRegion>(regions.size)
        // Level readings are the page's own lines; a turned pass is a second opinion. Keeping the
        // level boxes first stops a bad tilted read of a card from swallowing the level lines it
        // overlaps before they can be compared.
        val ordered = regions.sortedBy { if (it.rotationDegrees == 0f) 0 else 1 }
        for (region in ordered) {
            var duplicate = false
            val isTilted = region.rotationDegrees != 0f
            if (isTilted) {
                // A turned pass that swallowed two separate level lines is a merge, not a better
                // reading of either one: a display sound effect beside a bubble's dialogue is the
                // common case. Keep the level lines and drop the merged tilted box.
                val levelHits = kept.count { other ->
                    other.rotationDegrees == 0f &&
                        overlaps(other.box, region.box) > 0.25f &&
                        (other.letterCount > 2 || other.lines.size > 1)
                }
                if (levelHits > 1) continue
            }
            for (index in kept.indices) {
                val other = kept[index]
                val overlap = overlaps(other.box, region.box)
                val threshold = if (isTilted && other.rotationDegrees == 0f) 0.25f else 0.45f
                if (overlap <= threshold) continue
                duplicate = true
                val sameOrientation = isTilted == (other.rotationDegrees != 0f)
                if (sameOrientation && !isTilted && OcrTextMerge.compatible(other.text, region.text)) {
                    // Two level readings of the same line: one may have missed the first or last
                    // word the other caught. Merge the words instead of dropping one reading.
                    val lines = RegionMerger.dedupeLines(other.lines + region.lines)
                    kept[index] = other.copy(
                        box = other.box.union(region.box),
                        lines = lines,
                        text = OcrTextMerge.merge(other.text, region.text),
                        confidence = maxOf(other.confidence ?: 0f, region.confidence ?: 0f),
                        script = if (other.script == SourceScript.AUTO) region.script else other.script,
                    )
                    break
                }
                val replaceLevelFragment = isTilted &&
                    other.rotationDegrees == 0f &&
                    other.letterCount <= 2 &&
                    region.lines.size <= 1 &&
                    region.uprightWidthPx >= other.box.width * 2 &&
                    region.letterCount >= maxOf(6, other.letterCount * 4)
                val fullerSameOrientation = sameOrientation && region.letterCount > other.letterCount
                // The level pass read the same line as a tall rectangle. The turned pass carries
                // its angle and the lettering's upright size, which is what the layout and the
                // compositor need, so it wins even when both read the same number of letters.
                // One line only: the turned pass also merges a pile of upright lines into one
                // block of several, and that block is not a better reading of any single one.
                val levelIsSlanted = page == null ||
                    kotlin.math.abs(inkSlant(page, other.box)) >= SLANTED_LINE_SLOPE
                val replacesLevelRead = isTilted && other.rotationDegrees == 0f &&
                    region.lines.size <= 1 &&
                    other.box.height >= other.box.width * SLANTED_BOX_SHAPE &&
                    levelIsSlanted &&
                    region.letterCount >= other.letterCount
                if (replaceLevelFragment || fullerSameOrientation || replacesLevelRead) {
                    kept[index] = region
                }
                break
            }
            if (!duplicate) kept += region
        }
        return kept
    }

    private fun overlapShare(a: com.manhwatranslate.core.geometry.RectI, b: com.manhwatranslate.core.geometry.RectI): Float {
        val left = maxOf(a.left, b.left)
        val top = maxOf(a.top, b.top)
        val right = minOf(a.right, b.right)
        val bottom = minOf(a.bottom, b.bottom)
        if (right <= left || bottom <= top) return 0f
        val intersection = (right - left).toFloat() * (bottom - top).toFloat()
        val smallest = minOf(a.width.toFloat() * a.height.toFloat(), b.width.toFloat() * b.height.toFloat())
        return if (smallest <= 0f) 0f else intersection / smallest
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
        if (letters >= MIN_LETTERS_TO_LOCK_SCRIPT) {
            synchronized(scriptLock) {
                if (pageScript == null) pageScript = script
            }
        }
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
            synchronized(warnings) {
                warnings += "Nhận diện chữ thất bại ở khối ${index + 1}: $reason"
            }
            return emptyList()
        }
        activeRecognizer = backup
        synchronized(warnings) {
            warnings += "Máy đọc chữ bên ngoài lỗi ($reason), đã chuyển sang đọc chữ trên máy"
        }
        return try {
            backup.recognize(tile, script)
        } catch (fallbackError: CancellationException) {
            throw fallbackError
        } catch (fallbackError: Exception) {
            synchronized(warnings) {
                warnings += "Nhận diện chữ thất bại ở khối ${index + 1}: " +
                    (fallbackError.message ?: fallbackError.javaClass.simpleName)
            }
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
        val refined = RegionMerger.refine(raw, mergerOptions)
        val withMissed = if (proposals != null) {
            val extra = recognizeMissed(page, refined, proposals, options, onProgress, pageOffsetY)
            if (extra.isEmpty()) {
                refined
            } else {
                // The extra crops overlap the lines the first pass already read. Merge the
                // compatible readings and drop the duplicates before grouping, or one caption
                // arrives as its own words repeated in a different order.
                RegionMerger.refine(dedupe(refined + extra, page), mergerOptions)
            }
        } else {
            refined
        }
        val reread = rereadLowConfidence(page, withMissed, options)
        val profile = ComicProfiles.of(options.comicMode)
        val panels = if (profile.panelLayout) PanelGridDetector.detect(page) else emptyList()
        val panelCuts = panels.map { it.top }.distinct().sorted()
        val joined = RegionGrouper.group(
            page,
            reread,
            grouperOptions.copy(verticalColumns = profile.verticalColumns, horizontalCuts = panelCuts),
        )
        // Two balloons can overlap until their outlines hide the seam; the outer notch still tells
        // them apart, and translating the union as one sentence puts two speakers in one bubble.
        val balloons = if (profile.verticalColumns) BubbleContourSplitter.split(page, joined) else joined
        val split = RegionSplitter.split(
            page,
            balloons,
            splitterOptions.copy(verticalColumns = profile.verticalColumns),
        )
            .filter { region ->
                val center = (region.box.top + region.box.bottom) / 2
                center >= coreTop && center < coreBottom
            }
        // Furigana is filtered before the reading order is fixed: a ruby run that OCR returned as
        // its own tiny line would otherwise be ordered as a line of dialogue.
        val withFragments = if (profile.rubyFilter) RubyFilter.absorbFragments(split) else split
        val withoutRuby = if (profile.rubyFilter) {
            withFragments.map { RubyFilter.refine(it) }.filter { it.text.isNotBlank() }
        } else {
            withFragments
        }
        // A tight OCR box can stop before the last glyph of a column or caption. Grow it over the
        // page's own ink before the plate is measured, so the eraser and the editor both cover the
        // whole lettering block instead of leaving a tail under the translation.
        val extended = withoutRuby.map { RegionBoxExtender.extend(page, it) }
        val ordered = BubbleLayoutAnalyzer.sortPanelReadingOrder(
            page,
            extended,
            rightToLeft = profile.rightToLeft,
            panels = panels,
        )
        // A plate/bubble is measured on the original page, where its outline is still visible. It
        // is the container the later erase and layout stages use; the tight OCR box is only a hint.
        val grouped = if (profile.plateDetection) {
            ordered.map { region ->
                val plate = CaptionPlateDetector.detect(page, region.box)
                if (plate == null || !plate.box.contains(region.box) ||
                    plate.box.area < region.box.area * 1.08f
                ) {
                    region
                } else {
                    region.copy(plate = plate.box)
                }
            }
        } else {
            ordered
        }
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
    ): List<TextRegion> {
        val needsReread = regions.any { (it.confidence ?: 1f) < LOW_CONFIDENCE }
        if (!needsReread) return regions
        val gate = Semaphore(options.ocrTileConcurrency)
        return coroutineScope {
            regions.map { region ->
                val confidence = region.confidence
                if (confidence == null || confidence >= LOW_CONFIDENCE || region.lines.size > 1) {
                    async { region }
                } else {
                    async(Dispatchers.Default) {
                        gate.withPermit {
                            val padding = maxOf(REREAD_MIN_PADDING, region.box.height / 2)
                            val rect = region.box.expanded(padding).clamped(page.width, page.height)
                                ?: return@withPermit region
                            val tile = ImageTile(index = 0, rect = rect, image = page.crop(rect))
                            val reread = try {
                                activeRecognizer.recognize(tile, scriptFor(options), options.ocrPixelBudget)
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                return@withPermit region
                            }
                            val best = reread.filter { it.letterCount > 0 }.maxByOrNull { it.confidence ?: 0f }
                                ?: return@withPermit region
                            if ((best.confidence ?: 0f) <= confidence) return@withPermit region
                            if (!fitsReread(region, best)) return@withPermit region
                            // The recognizer already reports page coordinates: it was handed a
                            // tile anchored at this crop, and every backend adds that origin to
                            // its own boxes. Translating them again would move the whole region by
                            // the crop's position, so the page would be erased where the text is
                            // not and the translation drawn beside it.
                            best.copy(id = region.id)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    /**
     * Whether a re-read still describes the lettering it was asked about.
     *
     * The crop is the region plus half its height, so the recognizer may legitimately return a box
     * a little wider or taller than the first read. A box far larger than the region is different
     * text: the padded crop reached the next balloon or the caption under it, and accepting that
     * answer would replace one line with several speakers' words.
     */
    private fun fitsReread(region: TextRegion, reread: TextRegion): Boolean {
        val maxWidth = (region.box.width * REREAD_MAX_GROWTH).toInt() + REREAD_GROWTH_PAD
        val maxHeight = (region.box.height * REREAD_MAX_GROWTH).toInt() + REREAD_GROWTH_PAD
        if (reread.box.width > maxWidth || reread.box.height > maxHeight) return false
        // A second look at a crop is allowed to fix letters, not to lose words. The crop is padded,
        // so a recogniser that answers with half of what the first pass read has read the half it
        // could see and dropped the rest; that is more confident than the first pass and worse for
        // the reader (inventory OCR-07). Short readings are exempt: comparing one letter against
        // two is noise, not a loss.
        if (region.letterCount < REREAD_LETTER_COUNT_FLOOR) return true
        return reread.letterCount * 2 >= region.letterCount
    }

    private fun detectProposals(page: ArgbImage, warnings: MutableList<String>): List<RectI>? {
        val detector = textDetector ?: return null
        return try {
            val raw = detector.detect(page)
            val refined = TextProposalRefiner.refine(raw, page.width, page.height)
            if (refined.discardedInvalid > 0 || refined.discardedDuplicates > 0 || refined.clipped > 0) {
                warnings += "Dò chữ bổ sung: đã chuẩn hoá ${raw.size} vùng " +
                    "(loại ${refined.discardedInvalid} vùng lỗi, " +
                    "${refined.discardedDuplicates} vùng trùng, " +
                    "giới hạn ${refined.clipped} vùng vào khung ảnh)"
            }
            refined.boxes
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            warnings += "Dò chữ bổ sung lỗi: ${error.message ?: error.javaClass.simpleName}"
            null
        }
    }

    private suspend fun recognizeMissed(
        page: ArgbImage,
        known: List<TextRegion>,
        lettering: List<RectI>,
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
        proposals.forEachIndexed { index, box ->
            val crop = box.expanded(EXTRA_PADDING).clamped(page.width, page.height) ?: return@forEachIndexed
            if (crop.width < MIN_EXTRA_SIDE || crop.height < MIN_EXTRA_SIDE) return@forEachIndexed
            val tile = ImageTile(index, crop.translated(0, pageOffsetY), page.crop(crop))
            val regions = try {
                activeRecognizer.recognize(tile, scriptFor(options), options.ocrPixelBudget)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            val mapped = if (pageOffsetY == 0) regions else regions.map { it.translated(0, -pageOffsetY) }
            found += mapped.filter { it.letterCount >= options.minLetterCount.coerceAtLeast(1) }
        }
        return found
    }

    /**
     * A tile of one flat colour is a gutter or an empty margin between panels, and running four
     * OCR models over it finds nothing. Sampled at a stride small enough that a glyph stroke
     * still lands on a sample, so a tile with lettering on it is never mistaken for flat.
     */
    private companion object {
        /** Quarter turn used to read vertical Japanese columns as horizontal lines. */
        private const val VERTICAL_SCAN_ANGLE = 90f
        /** Luminance spread under which a tile holds one flat colour rather than artwork. */
        const val FLAT_SHADE_SPAN = 20

        /**
         * A level pass that already finds this many boxes in a tile means the tile holds upright
         * lettering; the two tilted OCR passes would only repeat it, so they are skipped. A tile
         * below this count might hold a slanted line the level pass cannot see and still gets them.
         * A tile above it is still read again when one of its boxes looks slanted.
         */
        const val TILTED_PASS_MIN_LEVEL_BOXES = 2

        /** A single line of text is rarely this tall relative to its width; a turned one always is. */
        private const val SLANTED_BOX_SHAPE = 0.28f

        /** Ink that moves this far sideways per row of text is a turned line, not a wobbly one. */
        private const val SLANTED_LINE_SLOPE = 0.12f

        /** Steepest slope still read as a slant; past it the ink is a column, not a tilted line. */
        private const val SLANTED_LINE_MAX = 1.8f

        /** Luminance distance from the box's own paper at which a pixel is lettering. */
        private const val INK_FROM_PAPER = 48f

        /**
         * A tile with only a few letters can be a sound effect written in another alphabet, so the
         * page's script waits until enough text has been read to tell which language the page is in.
         */
        const val MIN_LETTERS_TO_LOCK_SCRIPT = 12

        /** Shortest tile the retry pass may use, so the recognizer always gains resolution. */
        const val MIN_RETRY_TILE_HEIGHT = 400

        /**
         * Tiles read one at a time while an AUTO page's script is still unknown. A strip whose
         * first tiles hold no dialogue must not serialise the whole chapter's OCR waiting for a
         * lock that may never come.
         */
        const val AUTO_SCRIPT_PROBE_TILES = 2

        /**
         * How much larger than the region a low-confidence re-read may be and still describe the
         * same lettering. The padded crop allows a little growth; a much larger box is the next
         * balloon, not a better reading of this one.
         */
        const val REREAD_MAX_GROWTH = 1.6f
        const val REREAD_GROWTH_PAD = 8

        /** Letters under which a re-read is not compared by how much of the text it kept. */
        const val REREAD_LETTER_COUNT_FLOOR = 4

        const val EXTRA_PADDING = 12
        const val MIN_EXTRA_SIDE = 16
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
        options: PipelineOptions,
    ) {
        val engine = colorizer ?: return
        if (options.comicMode.isManga && !options.colorizeManga) {
            // Manga is meant to stay ink on paper. The colorizer used to run on every grayscale
            // page as soon as its 66 MB graph had downloaded, which silently recoloured the art.
            lastColorize = null
            lastPaletteStability = null
            return
        }
        val style = options.render
        // Most webtoon pages are already in colour. Measuring that first keeps the stage from
        // copying a full page only to hand the copy back untouched.
        val gate = engine.gate(working)
        if (!gate.grayscale) {
            lastColorize = ColorizeEngine.Stats(applied = false, gate = gate, failure = gate.reason)
            lastPaletteStability = null
            return
        }
        val boxes = regions.map {
            PaletteStability.Box(rect = it.box, textSizePx = it.originalTextSizePx)
        }
        val before = working.copy()
        val stats = engine.colorize(working, gate)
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

    private data class ClassifiedRegions(
        val kept: List<TextRegion>,
        val skipped: List<TextRegion>,
    )

    /** Splits detected boxes into dialogue and effects before either translation or erasing starts. */
    private fun classifyRegions(
        page: ArgbImage,
        detected: List<TextRegion>,
        options: PipelineOptions,
        warnings: MutableList<String>,
        pageHeight: Int = 0,
    ): ClassifiedRegions {
        val skipped = ArrayList<TextRegion>()
        val kept = ArrayList<TextRegion>()
        val profile = ComicProfiles.of(options.comicMode)
        for (region in detected) {
            val kind = RegionClassifier.classify(
                page,
                region,
                options.comicMode,
                options.sfxSensitivity,
                pageHeight = pageHeight,
            )
            val annotated = region.copy(kind = kind)
            when {
                kind == RegionKind.CREDIT || kind == RegionKind.PAGE_NUMBER ||
                    kind == RegionKind.WATERMARK -> skipped += annotated
                kind == RegionKind.SOUND_EFFECT && (!profile.keepSoundEffects || !options.translateSfx) ->
                    skipped += annotated
                else -> kept += annotated
            }
        }
        val creditSkipped = skipped.filter {
            it.kind == RegionKind.CREDIT || it.kind == RegionKind.PAGE_NUMBER ||
                it.kind == RegionKind.WATERMARK
        }
        if (creditSkipped.isNotEmpty()) {
            val overlapping = kept.filter { region ->
                creditSkipped.any { credit -> overlapShare(region.box, credit.box) >= 0.30f }
            }
            if (overlapping.isNotEmpty()) {
                kept.removeAll(overlapping.toSet())
                skipped += overlapping.map { region -> region.copy(kind = RegionKind.CREDIT) }
            }
        }
        val sfx = skipped.count { it.kind == RegionKind.SOUND_EFFECT }
        val credits = skipped.count {
            it.kind == RegionKind.CREDIT || it.kind == RegionKind.PAGE_NUMBER ||
                it.kind == RegionKind.WATERMARK
        }
        if (sfx > 0) warnings += "Bỏ qua $sfx vùng hiệu ứng âm thanh"
        if (credits > 0) warnings += "Bỏ qua $credits vùng credit/số trang/watermark"
        return ClassifiedRegions(kept, skipped)
    }

    private fun measuredRegion(
        page: ArgbImage,
        region: TextRegion,
        mask: TextMask,
        lettering: EstimatedLettering?,
        forceInk: Int = 0,
    ): TextRegion = region.copy(
        lines = region.lines.map { line ->
            line.copy(
                originalTextColorArgb = if (forceInk != 0) {
                    forceInk
                } else {
                    InkColorEstimator.forLine(page, mask, line)
                },
            )
        },
        font = lettering?.font ?: region.font,
        originalTextSizePx = lettering?.sizePx ?: region.originalTextSizePx,
        originalTextColorArgb = mask.inkArgb,
        strokeWidthFactor = lettering?.strokeWidthFactor ?: 0f,
        strokeRatio = lettering?.strokeRatio ?: region.strokeRatio,
        lettering = lettering?.style,
        lineAnglesDegrees = lettering?.lineRotations ?: emptyList(),
    )

    private fun lineArea(region: TextRegion): Int {
        val boxes = region.eraseBoxes.ifEmpty { listOf(region.box) }
        return boxes.sumOf { it.width.coerceAtLeast(1) * it.height.coerceAtLeast(1) }
    }

    /**
     * Share of the line's own high-contrast marks still standing in the filled page.
     *
     * The colour-specific residual check can only see the ink the mask measured. On tilted UI text
     * that ink is often the panel rather than the white letters, so this pass decides light/dark
     * from each line itself and asks whether the fill actually removed it. It is the signal that a
     * second, line-local mask is needed.
     */
    private fun lineInkLeftover(
        original: ArgbImage,
        processed: ArgbImage,
        region: TextRegion,
        mask: TextMask,
    ): Float {
        val paper = mask.backgroundArgb
        if (paper == 0) return 0f
        val paperLum = Colors.luminance(paper)
        val boxes = region.eraseBoxes.ifEmpty { listOf(region.box) }
        var strong = 0
        var remaining = 0
        for (line in boxes) {
            val rect = line.intersection(RectI(0, 0, original.width, original.height)) ?: continue
            if (rect.width < 4 || rect.height < 4) continue
            val lums = ArrayList<Float>(rect.width * rect.height)
            for (y in rect.top until rect.bottom) {
                for (x in rect.left until rect.right) lums += Colors.luminance(original.get(x, y))
            }
            if (lums.size < 16) continue
            lums.sort()
            val low = lums[(lums.size * 0.10f).toInt().coerceIn(0, lums.lastIndex)]
            val high = lums[(lums.size * 0.90f).toInt().coerceIn(0, lums.lastIndex)]
            val lightSpan = high - paperLum
            val darkSpan = paperLum - low
            val light = lightSpan >= darkSpan
            val span = maxOf(lightSpan, darkSpan)
            if (span < 22f) continue
            val threshold = if (light) paperLum + maxOf(14f, lightSpan * 0.40f) else paperLum - maxOf(14f, darkSpan * 0.40f)
            for (y in rect.top until rect.bottom) {
                for (x in rect.left until rect.right) {
                    val before = original.get(x, y)
                    val beforeLum = Colors.luminance(before)
                    val onInk = if (light) beforeLum >= threshold else beforeLum <= threshold
                    if (!onInk || Colors.distance(before, paper) < 26f) continue
                    strong++
                    val after = processed.get(x, y)
                    val afterLum = Colors.luminance(after)
                    val afterOnInk = if (light) afterLum >= threshold else afterLum <= threshold
                    if (afterOnInk && Colors.distance(after, before) < 72f) remaining++
                }
            }
        }
        return if (strong < 8) 0f else remaining.toFloat() / strong
    }

    private fun prepare(
        page: ArgbImage,
        kept: List<TextRegion>,
        skipped: List<TextRegion>,
        options: PipelineOptions,
        warnings: MutableList<String>,
        pageHeight: Int = page.height,
        pageOffsetY: Int = 0,
    ): PreparedPage {
        val working = page.copy()
        val profile = ComicProfiles.of(options.comicMode)
        // Manga is ink on paper, not a gradient: AUTO's patch/neural branches can copy screentone
        // into a white bubble, so the profile gives the reader a solid, measured fill unless they
        // explicitly asked for another mode.
        val eraseMode = if (options.eraseMode == EraseMode.AUTO && profile.preferredEraseMode != null) {
            profile.preferredEraseMode
        } else {
            options.eraseMode
        }
        val eraser = TextEraser(
            options.erase.copy(mode = eraseMode, matchBackground = options.matchBackgroundColor),
            filler = backgroundFiller,
        )
        val measured = ArrayList<TextRegion>(kept.size)
        val unerased = ArrayList<TextRegion>()
        val pagePixels = LinkedHashMap<Int, Int>()
        for (region in kept) {
            val eraseBounds = if (profile.bubbleBoundedErase) {
                region.plate?.union(region.box)
            } else {
                null
            }
            // OCR can stop a line short of the bubble wall, leaving the last glyphs outside every
            // line box. The plate is measured paper, so its interior is safe to include in the
            // mask search; without this the tail stays on the page below the translation.
            val coverage = (eraseBounds ?: region.box).let { base ->
                val shrink = maxOf(6, minOf(base.width, base.height) / 12)
                base.expanded(-shrink)
                    .union(region.box)
                    .takeIf { it.width > 0 && it.height > 0 }
            }
            // The bubble the page shows bounds the mask better than the plate does. A plate is a
            // colour fit, and on a flat background it runs to the edge of the page; clipping the
            // mask to it keeps a band of the bubble wall, which the fill then paints over — the
            // outline the artist drew goes missing along the edge of the translation. The segmenter
            // measures the outline and the area it encloses, so the clip follows that when the
            // container is closed; an interior open to the edge of the crop is a local bound of
            // that crop and not the container, and is left out of the decision.
            fun clipped(mask: TextMask): TextMask =
                maskClipBounds(mask, eraseBounds)?.let { mask.clippedTo(it) } ?: mask
            // The tight line mask is what measures the source lettering's size, weight and shadow.
            // The plate-wide mask is only for erasing: it catches glyphs OCR left outside the line
            // boxes without letting their shadow change the typography of the translation.
            var styleMask = maskBuilder.build(page, region)?.let { clipped(it) }
            var mask = maskBuilder.build(page, region, coverage = coverage)?.let { clipped(it) } ?: styleMask
            if (mask == null) {
                // Nothing could be read as lettering here, so nothing may be painted over it: a
                // translation drawn on top of the artist's own words is the block that ends up
                // unreadable and looks like the app wrote across the artwork.
                unerased += region
                continue
            }
            // A dense mask on a background the flat/surface fit cannot explain is stylised cover
            // lettering over artwork, not dialogue on paper. Painting it smears the artwork and
            // leaves fragments of the original, so keep the artist's cover intact instead. The
            // page-furniture band keeps this from refusing ordinary dialogue on a textured bubble.
            val regionTop = region.box.top + pageOffsetY
            val regionBottom = region.box.bottom + pageOffsetY
            val pageFurniture = regionBottom <= pageHeight * 0.15f ||
                regionTop >= pageHeight * 0.85f
            var stylizedMask = false
            if (region.box.height > page.width * 0.15f &&
                mask.coverage() > 0.60f && mask.surfaceError > 30f
            ) {
                val built = StylizedLetteringMask.build(page, region)
                if (built == null) {
                    unerased += region
                    continue
                }
                mask = built
                stylizedMask = true
            }
            if (!stylizedMask && pageFurniture && mask.surfaceError > 30f &&
                (region.letterCount <= 4 || mask.coverage() > 0.40f && region.kind != RegionKind.DIALOGUE)
            ) {
                unerased += region
                continue
            }
            // A fallback or a refused region puts its rectangle back from the page. Two OCR
            // regions can overlap around the same bubble (a block and one of its lines), so
            // restoring the original page here would also put back text another region already
            // erased. Keep the pre-region state of the area this region may touch and restore
            // from that instead.
            val backupBase = (eraseBounds ?: region.box).union(maskRect(mask))
                .expanded(128)
                .clamped(page.width, page.height)
            val beforeRegion = backupBase?.let { working.crop(it) }
            fun restoreRegion(rect: RectI) {
                val clamped = rect.clamped(page.width, page.height) ?: return
                val base = backupBase
                if (base == null || beforeRegion == null) {
                    restore(working, page, clamped)
                    return
                }
                val left = maxOf(clamped.left, base.left)
                val top = maxOf(clamped.top, base.top)
                val right = minOf(clamped.right, base.right)
                val bottom = minOf(clamped.bottom, base.bottom)
                if (right > left && bottom > top) {
                    val local = RectI(
                        left - base.left,
                        top - base.top,
                        right - base.left,
                        bottom - base.top,
                    )
                    working.blit(beforeRegion.crop(local), left, top)
                }
            }
            var eraseMask = mask
            var lettering = estimateLettering(page, region, styleMask ?: mask, options)
            var updated = measuredRegion(page, region, styleMask ?: mask, lettering)
            var usedContrastFallback = false
            var erased = maskRect(eraseMask)
            if (stylizedMask) {
                fillStylizedBackground(working, eraseMask, region.box)
            } else {
                eraser.erase(working, eraseMask)
            }

            // A tilted UI panel or painted caption can make the normal colour fit mark a broad
            // background band and still leave half the words behind. When the mask reaches past its
            // own box, or the fill leaves lettering in the line itself, a line-local contrast mask
            // is the second opinion: it reads light/dark per line and keeps only glyph-shaped marks.
            val leftover = lineInkLeftover(page, working, region, mask)
            val reachBefore = maskReachOutsideBox(mask, region.box)
            val denseOnArt = mask.coverage() > 0.25f && mask.surfaceError > 30f
            if (!stylizedMask && (
                    denseOnArt ||
                        (reachBefore > FALLBACK_REACH_LIMIT && reachBefore <= MAX_MASK_REACH_BOXES) ||
                        leftover > CONTRAST_FALLBACK_LEFTOVER
                    )
            ) {
                val fallback = maskBuilder.buildLineContrastFallback(page, region)?.let { clipped(it) }
                if (fallback != null && fallback.markedCount() >= maxOf(12, lineArea(region) / 100)) {
                    restoreRegion(erased.union(maskRect(fallback)))
                    styleMask = fallback
                    eraseMask = clipped(fallback) ?: fallback
                    val textured = fallback.backgroundContrast > LOCAL_GROUND_TEXTURE
                    val flatTone = Colors.luminance(fallback.backgroundArgb) < 40f ||
                        Colors.luminance(fallback.backgroundArgb) > 215f
                    if (textured) {
                        eraseMask = rectangularMask(eraseMask, listOf(region.box), padding = 4)
                    }
                    lettering = estimateLettering(page, region, fallback, options)
                        ?.let { trustedFallbackLettering(it, styleMask) }
                    updated = measuredRegion(page, region, fallback, lettering, forceInk = fallback.inkArgb)
                    erased = maskRect(eraseMask)
                    usedContrastFallback = true
                    if (!textured) {
                        if (region.box.width > region.box.height) {
                            fillFromLocalGround(working, eraseMask)
                        } else {
                            fillFromExpandedGround(working, eraseMask)
                        }
                    } else if (flatTone && fillFromBubbleContour(
                            working,
                            eraseMask,
                            region.box,
                            fallback.backgroundArgb,
                        )
                    ) {
                        // The line straddles a flat bubble wall: the contour rebuilds the wall
                        // instead of cutting a rectangular notch through it.
                    } else if (flatTone) {
                        fillFromNearestGround(working, eraseMask)
                    } else {
                        val fillEraser = if (backgroundFiller != null) {
                            TextEraser(
                                options.erase.copy(mode = EraseMode.MODEL, matchBackground = options.matchBackgroundColor),
                                filler = backgroundFiller,
                            )
                        } else {
                            eraser
                        }
                        fillEraser.erase(working, eraseMask)
                    }
                }
            }
            if (!stylizedMask && !usedContrastFallback &&
                residualInkRatio(working, eraseMask) > RETRY_RESIDUAL_LIMIT
            ) {
                val retry = maskBuilder.build(page, region, aggressiveMaskOptions, coverage)?.let { clipped(it) }
                if (retry != null) {
                    eraser.erase(working, retry)
                    erased = erased.union(maskRect(retry))
                }
            }
            val reach = maskReachOutsideBox(eraseMask, coverage ?: region.box)
            if (reach > MAX_MASK_REACH_BOXES && !usedContrastFallback) {
                // What was read as lettering spreads far past its own box, so it is the background
                // rather than text: the page keeps the drawing and the region is reported, instead
                // of one colour being laid over structure the artist put there.
                unerased += region
                restoreRegion(erased)
                continue
            }
            if (!usedContrastFallback && residualInkRatio(working, eraseMask) > UNERASED_RESIDUAL_LIMIT) {
                // The fill could not lift the lettering, so the page is put back exactly as the
                // artist drew it and the region is reported instead of being written over.
                unerased += region
                restoreRegion(erased)
                continue
            }
            if (!stylizedMask && !usedContrastFallback) {
                cleanPaperHalo(working, eraseMask, region.box)
                cleanBubbleSpecks(working, eraseMask, mask)
            }
            if (eraseMask.pagePixelsInMask > 0) pagePixels[region.id] = eraseMask.pagePixelsInMask
            val maskQuality = EraseQualityInspector.inspect(eraseMask, region)
            if (maskQuality.hasWarnings) {
                val details = maskQuality.warnings.joinToString(", ")
                val coveragePct = (maskQuality.coverage * 100f).toInt()
                val outsidePct = (maskQuality.outsideRegionShare * 100f).toInt()
                val edgePct = (maskQuality.cropEdgeShare * 100f).toInt()
                warnings += "Kiểm tra mask vùng ${region.id}: $details " +
                    "(phủ ${coveragePct}%, ngoài khung ${outsidePct}%, sát mép ${edgePct}%)"
            }
            val imageQuality = ImageQualityInspector.inspect(page, working, eraseMask)
            if (imageQuality.hasWarnings) {
                warnings += "Chất lượng xoá vùng ${region.id}: ${imageQuality.warnings.joinToString(", ")} " +
                    "(mực còn nghi ngờ ${(imageQuality.residualInkShare * 100f).toInt()}%, " +
                    "lệch màu mép ${imageQuality.meanBoundaryColorDistance.toInt()})"
            }
            measured += updated
        }
        if (unerased.isNotEmpty()) {
            warnings += "Giữ nguyên ${unerased.size} vùng chưa xoá được chữ gốc"
        }
        if (eraser.budgetSkips > 0) {
            warnings += "Ngân sách tô nền đã hết: ${eraser.budgetSkips} vùng dùng nền hình học"
        }
        applyColorize(working, measured, warnings, options)
        return PreparedPage(measured, skipped, working, pagePixels, unerased)
    }

    /**
     * The region as the lettering's ink, with the ring the page drew around it taken back off.
     *
     * A line of lettering with an outline is detected as one band — fill plus ring — so its OCR box
     * is the ring's outer edge. Measured as ink, that box is taller than the letters by the ring on
     * both sides. Half the ring comes off each side, and the style rides along so the estimator can
     * see what was measured.
     *
     * Only for a line with something below its baseline: such a line fills its em box, so the ring
     * is the only thing the detection box adds on top of the lettering. A line of capitals is the
     * cap height alone, and the estimator's own factor for those boxes was measured with the ring
     * still on them — taking it off there needs that factor re-measured first, and is left to the
     * layout seam (see the Wave 3 report).
     */
    private fun withoutRing(region: TextRegion, page: ArgbImage, style: LetteringStyle): TextRegion {
        val ring = style.outlineWidthPx
            .takeIf { it > 0f && region.text.any { letter -> letter.lowercaseChar() in LETTERS_BELOW_BASELINE } }
            ?.takeIf { ringFitsInsideBox(region, page, style, it) }
            ?: return region.copy(lettering = style)
        val inset = kotlin.math.round(ring / 2f).toInt().coerceAtLeast(1)
        val body = region.box.expanded(-inset)
        if (body.width <= 0 || body.height <= 0) return region.copy(lettering = style)
        val lines = region.lines.map { line ->
            val shrunk = line.box.expanded(-inset)
            if (shrunk.width > 0 && shrunk.height > 0) line.copy(box = shrunk) else line
        }
        return region.copy(box = body, lines = lines, lettering = style)
    }

    /**
     * Whether the ring was measured inside the detection box rather than left outside it.
     *
     * A detector that ran out to the ring's outer edge reports a box holding the fill and the ring
     * both; one that stopped at the fill's edge reports a box holding the fill alone, and the ring
     * is then outside it — cutting the ring off such a box takes away lettering, not padding. The
     * fill's own rows are read off the page to tell the two apart.
     */
    private fun ringFitsInsideBox(
        region: TextRegion,
        page: ArgbImage,
        style: LetteringStyle,
        ring: Float,
    ): Boolean {
        val box = region.lines.firstOrNull()?.box ?: region.box
        val clamped = box.clamped(page.width, page.height) ?: return false
        if (clamped.width <= 0 || clamped.height <= 0) return false
        val fill = style.ink
        val fillRows = maxOf(
            inkRowsIn(page, clamped, fill),
            style.gradient?.stops?.maxOfOrNull { inkRowsIn(page, clamped, it.argb) } ?: 0,
        )
        if (fillRows <= 0) return false
        return fillRows + ring <= clamped.height * RING_IN_BOX_HEADROOM
    }

    /** Rows of [box] that carry the colour [argb], within a small distance of it. */
    private fun inkRowsIn(page: ArgbImage, box: RectI, argb: Int): Int {
        if (argb == 0) return 0
        val red = Colors.red(argb)
        val green = Colors.green(argb)
        val blue = Colors.blue(argb)
        var rows = 0
        for (y in box.top until box.bottom) {
            var hits = 0
            for (x in box.left until box.right) {
                val pixel = page.get(x, y)
                if (kotlin.math.abs(Colors.red(pixel) - red) > FILL_COLOUR_TOLERANCE) continue
                if (kotlin.math.abs(Colors.green(pixel) - green) > FILL_COLOUR_TOLERANCE) continue
                if (kotlin.math.abs(Colors.blue(pixel) - blue) > FILL_COLOUR_TOLERANCE) continue
                hits++
                if (hits >= 2) break
            }
            if (hits >= 2) rows++
        }
        return rows
    }

    /**
     * Fills the mask from the ground immediately around each glyph.
     *
     * A translucent caption plate over artwork has no single paper colour: the art shows through
     * and the plate is a gradient. A neural fill asked to rebuild a whole line of lettering there
     * can hallucinate an outline or a dark band, while the pixels beside each stroke still carry
     * the plate's own colour. Sampling those neighbours keeps the plate and removes the words.
     */
    private data class BubbleEllipse(
        val centerX: Float,
        val centerY: Float,
        val radiusX: Float,
        val radiusY: Float,
        val insideArgb: Int,
        val outsideArgb: Int,
    ) {
        fun value(x: Int, y: Int): Float {
            val u = (x - centerX) / radiusX
            val v = (y - centerY) / radiusY
            return u * u + v * v
        }

        fun inside(x: Int, y: Int): Boolean = value(x, y) <= 1f
    }

    /**
     * Fits the flat bubble around [box] as an ellipse, when the box sits across its wall.
     *
     * A line of lettering can straddle the edge of a white bubble on black artwork: the words are
     * dark on the paper and light on the artwork. The bubble is still visible around the line, so
     * flood its paper colour, take the outer contour and fit an axis-aligned ellipse. Returns null
     * when no enclosed flat paper component surrounds the box or the contour is not a clean ellipse.
     */
    private fun fitBubbleEllipse(
        image: ArgbImage,
        box: RectI,
        hintInsideArgb: Int,
    ): BubbleEllipse? {
        val margin = maxOf(24, maxOf(box.width, box.height))
        val area = RectI(
            box.left - margin,
            box.top - margin,
            box.right + margin,
            box.bottom + margin,
        ).clamped(image.width, image.height) ?: return null
        val width = area.width
        val height = area.height
        val pixels = IntArray(width * height) { index ->
            image.get(area.left + index % width, area.top + index / width)
        }
        val candidates = ArrayList<Int>()
        fun addCandidate(argb: Int) {
            if (argb == 0) return
            if (candidates.none { Colors.distance(it, argb) < 30f }) candidates += argb
        }
        addCandidate(hintInsideArgb)
        val samples = listOf(
            box.centerX to box.top - 8,
            box.centerX to box.top - 16,
            box.centerX to box.bottom + 8,
            box.left - 8 to box.centerY,
            box.right + 8 to box.centerY,
            box.centerX to box.centerY,
        )
        for ((x, y) in samples) {
            if (x in 0 until image.width && y in 0 until image.height) addCandidate(image.get(x, y))
        }
        val queue = IntArray(width * height)
        val component = BooleanArray(width * height)
        val outsideReach = BooleanArray(width * height)
        for (candidate in candidates) {
            val paper = BooleanArray(width * height) { index ->
                Colors.distance(pixels[index], candidate) < 48f
            }
            var seed = -1
            val centerX = box.centerX - area.left
            val centerY = box.centerY - area.top
            val seedRadius = maxOf(8, minOf(box.width, box.height) / 2)
            for (radius in 0..seedRadius) {
                for (dy in -radius..radius) {
                    for (dx in -radius..radius) {
                        if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != radius) continue
                        val x = centerX + dx
                        val y = centerY + dy
                        if (x !in 0 until width || y !in 0 until height) continue
                        val index = y * width + x
                        if (paper[index]) {
                            seed = index
                            break
                        }
                    }
                    if (seed >= 0) break
                }
                if (seed >= 0) break
            }
            if (seed < 0) continue
            component.fill(false)
            var head = 0
            var tail = 0
            component[seed] = true
            queue[tail++] = seed
            var touchesBorder = false
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                if (x == 0 || y == 0 || x == width - 1 || y == height - 1) touchesBorder = true
                if (x > 0 && paper[index - 1] && !component[index - 1]) {
                    component[index - 1] = true; queue[tail++] = index - 1
                }
                if (x + 1 < width && paper[index + 1] && !component[index + 1]) {
                    component[index + 1] = true; queue[tail++] = index + 1
                }
                if (y > 0 && paper[index - width] && !component[index - width]) {
                    component[index - width] = true; queue[tail++] = index - width
                }
                if (y + 1 < height && paper[index + width] && !component[index + width]) {
                    component[index + width] = true; queue[tail++] = index + width
                }
            }
            val boxArea = box.width.toLong() * box.height
            if (touchesBorder || tail < maxOf(500L, boxArea)) continue
            var inBox = 0
            val boxLeft = box.left - area.left
            val boxTop = box.top - area.top
            val boxRight = box.right - area.left
            val boxBottom = box.bottom - area.top
            for (y in maxOf(0, boxTop) until minOf(height, boxBottom)) {
                for (x in maxOf(0, boxLeft) until minOf(width, boxRight)) {
                    if (component[y * width + x]) inBox++
                }
            }
            if (inBox < boxArea * 0.15) continue
            // Only the outer contour is the bubble wall; holes left by lettering inside the bubble
            // are not part of the shape. Flood the non-component pixels from the crop border.
            outsideReach.fill(false)
            head = 0
            tail = 0
            fun pushOutside(index: Int) {
                if (!component[index] && !outsideReach[index]) {
                    outsideReach[index] = true
                    queue[tail++] = index
                }
            }
            for (x in 0 until width) {
                pushOutside(x)
                pushOutside((height - 1) * width + x)
            }
            for (y in 0 until height) {
                pushOutside(y * width)
                pushOutside(y * width + width - 1)
            }
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                if (x > 0) pushOutside(index - 1)
                if (x + 1 < width) pushOutside(index + 1)
                if (y > 0) pushOutside(index - width)
                if (y + 1 < height) pushOutside(index + width)
            }
            val textLeft = box.left - 6 - area.left
            val textTop = box.top - 6 - area.top
            val textRight = box.right + 6 - area.left
            val textBottom = box.bottom + 6 - area.top
            val pointsX = ArrayList<Int>()
            val pointsY = ArrayList<Int>()
            var minX = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE
            for (y in 1 until height - 1) {
                for (x in 1 until width - 1) {
                    val index = y * width + x
                    if (!component[index]) continue
                    if (!(outsideReach[index - 1] || outsideReach[index + 1] || outsideReach[index - width] || outsideReach[index + width])) continue
                    if (x in textLeft..textRight && y in textTop..textBottom) continue
                    val pageX = area.left + x
                    val pageY = area.top + y
                    pointsX += pageX
                    pointsY += pageY
                    if (pageX < minX) minX = pageX
                    if (pageX > maxX) maxX = pageX
                    if (pageY < minY) minY = pageY
                    if (pageY > maxY) maxY = pageY
                }
            }
            if (pointsX.size < 24) continue
            val halfW = (maxX - minX) / 2f
            val halfH = (maxY - minY) / 2f
            if (halfW < 8f || halfH < 8f) continue
            val originX = (minX + maxX) / 2f
            val originY = (minY + maxY) / 2f
            val matrix = Array(4) { DoubleArray(4) }
            val rhs = DoubleArray(4)
            for (i in pointsX.indices) {
                val nx = ((pointsX[i] - originX) / halfW).toDouble()
                val ny = ((pointsY[i] - originY) / halfH).toDouble()
                val row = doubleArrayOf(nx * nx, ny * ny, nx, ny)
                for (a in 0 until 4) {
                    rhs[a] += row[a]
                    for (b in 0 until 4) matrix[a][b] += row[a] * row[b]
                }
            }
            val solution = solveLinear(matrix, rhs) ?: continue
            val a = solution[0]
            val c = solution[1]
            val d = solution[2]
            val e = solution[3]
            if (a <= 0.0 || c <= 0.0) continue
            val centerNx = -d / (2.0 * a)
            val centerNy = -e / (2.0 * c)
            val radiusSq = 1.0 + a * centerNx * centerNx + c * centerNy * centerNy
            if (radiusSq <= 0.0) continue
            val radiusX = kotlin.math.sqrt(radiusSq / a) * halfW
            val radiusY = kotlin.math.sqrt(radiusSq / c) * halfH
            if (radiusX < 8.0 || radiusY < 8.0) continue
            val centerXPage = originX + centerNx.toFloat() * halfW
            val centerYPage = originY + centerNy.toFloat() * halfH
            if (centerXPage < area.left - radiusX || centerXPage > area.right + radiusX ||
                centerYPage < area.top - radiusY || centerYPage > area.bottom + radiusY
            ) continue
            val ellipse = BubbleEllipse(
                centerX = centerXPage,
                centerY = centerYPage,
                radiusX = radiusX.toFloat(),
                radiusY = radiusY.toFloat(),
                insideArgb = candidate,
                outsideArgb = 0,
            )
            // The artwork colour outside the bubble: the median of the original pixels inside the
            // mask box but outside the fitted contour. The box is the only area the fill paints,
            // so the median there is the colour that belongs behind the line; a mostly flat
            // outside is required, otherwise the artwork is left to the neural fill.
            val bounds = RectI(
                box.left - 4,
                box.top - 4,
                box.right + 4,
                box.bottom + 4,
            ).clamped(image.width, image.height) ?: continue
            val outsideRed = ArrayList<Int>()
            val outsideGreen = ArrayList<Int>()
            val outsideBlue = ArrayList<Int>()
            for (y in bounds.top until bounds.bottom) {
                for (x in bounds.left until bounds.right) {
                    if (ellipse.inside(x, y)) continue
                    val pixel = image.get(x, y)
                    outsideRed += Colors.red(pixel)
                    outsideGreen += Colors.green(pixel)
                    outsideBlue += Colors.blue(pixel)
                }
            }
            if (outsideRed.size < 16) continue
            outsideRed.sort()
            outsideGreen.sort()
            outsideBlue.sort()
            val mid = outsideRed.size / 2
            val outsideArgb = Colors.opaque(outsideRed[mid], outsideGreen[mid], outsideBlue[mid])
            var near = 0
            for (i in outsideRed.indices) {
                val sample = Colors.opaque(outsideRed[i], outsideGreen[i], outsideBlue[i])
                if (Colors.distance(sample, outsideArgb) <= 60f) near++
            }
            if (near.toFloat() / outsideRed.size < 0.55f) continue
            return ellipse.copy(outsideArgb = outsideArgb)
        }
        return null
    }

    /**
     * Rebuilds a flat bubble wall that a rectangular mask cut through.
     *
     * A line of lettering can sit across the edge of a white bubble on black artwork: the words
     * are dark on the paper and light on the artwork, so neither a glyph mask nor a flat fill
     * removes them without leaving a rim or a rectangular notch. The bubble itself is still
     * visible around the line, so flood its paper colour, fit the outer contour as an ellipse,
     * and paint the mask with the paper inside that contour and the artwork colour outside it.
     * Returns false when the contour is not a clean flat ellipse, leaving the caller its usual
     * fill.
     */
    private fun fillFromBubbleContour(
        image: ArgbImage,
        mask: TextMask,
        box: RectI,
        insideArgb: Int,
    ): Boolean {
        val ellipse = fitBubbleEllipse(image, box, insideArgb) ?: return false
        val bounds = maskRect(mask).clamped(image.width, image.height) ?: return false
        var filled = 0
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                if (!mask.at(x - mask.left, y - mask.top)) continue
                image.set(x, y, if (ellipse.inside(x, y)) ellipse.insideArgb else ellipse.outsideArgb)
                filled++
            }
        }
        return filled > 0
    }

    /**
     * The part of a fitted bubble that belongs to a line straddling its wall: the region's own
     * expanded box clipped to the ellipse, with the ellipse's row spans. Keeping it near the
     * original line stops the translation from moving to the middle of a bubble that already
     * holds another block.
     */
    private fun bubbleContourContainer(
        ellipse: BubbleEllipse,
        expanded: RectI,
    ): TextContainer? {
        val left = kotlin.math.ceil((ellipse.centerX - ellipse.radiusX).toDouble()).toInt()
        val top = maxOf(expanded.top, kotlin.math.ceil((ellipse.centerY - ellipse.radiusY).toDouble()).toInt())
        val right = kotlin.math.floor((ellipse.centerX + ellipse.radiusX).toDouble()).toInt()
        val bottom = minOf(expanded.bottom, kotlin.math.floor((ellipse.centerY + ellipse.radiusY).toDouble()).toInt())
        if (right - left < 8 || bottom - top < 8) return null
        val bounds = RectI(left, top, right, bottom)
        val lefts = IntArray(bounds.height)
        val rights = IntArray(bounds.height)
        for (row in 0 until bounds.height) {
            val y = bounds.top + row
            val v = (y - ellipse.centerY) / ellipse.radiusY
            val half = kotlin.math.sqrt((1f - v * v).coerceAtLeast(0f)) * ellipse.radiusX
            lefts[row] = maxOf(left, kotlin.math.ceil((ellipse.centerX - half).toDouble()).toInt())
            rights[row] = minOf(right, kotlin.math.floor((ellipse.centerX + half).toDouble()).toInt())
            if (rights[row] <= lefts[row]) {
                lefts[row] = left
                rights[row] = left
            }
        }
        val widest = (0 until bounds.height).maxOfOrNull { rights[it] - lefts[it] } ?: 0
        if (widest < 8) return null
        return TextContainer.ofSpans(
            bounds = bounds,
            paddingPx = 0f,
            outlinePx = 0f,
            foundOutline = true,
            lefts = lefts,
            rights = rights,
        )
    }

    private fun solveLinear(matrix: Array<DoubleArray>, rhs: DoubleArray): DoubleArray? {
        val n = rhs.size
        val a = Array(n) { matrix[it].copyOf() }
        val b = rhs.copyOf()
        for (column in 0 until n) {
            var pivot = column
            for (row in column + 1 until n) {
                if (kotlin.math.abs(a[row][column]) > kotlin.math.abs(a[pivot][column])) pivot = row
            }
            if (kotlin.math.abs(a[pivot][column]) < 1e-9) return null
            if (pivot != column) {
                val row = a[column]; a[column] = a[pivot]; a[pivot] = row
                val value = b[column]; b[column] = b[pivot]; b[pivot] = value
            }
            for (row in column + 1 until n) {
                val factor = a[row][column] / a[column][column]
                for (col in column until n) a[row][col] -= factor * a[column][col]
                b[row] -= factor * b[column]
            }
        }
        val result = DoubleArray(n)
        for (row in n - 1 downTo 0) {
            var sum = b[row]
            for (col in row + 1 until n) sum -= a[row][col] * result[col]
            result[row] = sum / a[row][row]
        }
        return result
    }

    /**
     * Fills a rectangular mask with the colour of the nearest unmasked pixel. On a flat two-tone
     * ground (a white bubble over black artwork) this rebuilds the bubble edge along the mask's
     * boundary instead of cutting a rectangular notch or smearing a median across it.
     */
    private fun fillFromNearestGround(image: ArgbImage, mask: TextMask): Int {
        val bounds = maskRect(mask).clamped(image.width, image.height) ?: return 0
        val width = bounds.width
        val height = bounds.height
        val masked = BooleanArray(width * height)
        var count = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (mask.at(bounds.left + x - mask.left, bounds.top + y - mask.top)) {
                    masked[y * width + x] = true
                    count++
                }
            }
        }
        if (count == 0) return 0
        val visited = BooleanArray(width * height)
        val queue = IntArray(width * height)
        var head = 0
        var tail = 0
        for (index in masked.indices) {
            if (!masked[index]) {
                visited[index] = true
                queue[tail++] = index
            }
        }
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            val color = image.get(bounds.left + x, bounds.top + y)
            fun visit(nx: Int, ny: Int) {
                val next = ny * width + nx
                if (visited[next]) return
                visited[next] = true
                image.set(bounds.left + nx, bounds.top + ny, color)
                queue[tail++] = next
            }
            if (x > 0) visit(x - 1, y)
            if (x + 1 < width) visit(x + 1, y)
            if (y > 0) visit(x, y - 1)
            if (y + 1 < height) visit(x, y + 1)
        }
        return count
    }

    private fun fillFromLocalGround(image: ArgbImage, mask: TextMask): Int {
        val bounds = maskRect(mask).clamped(image.width, image.height) ?: return 0
        val width = bounds.width
        val height = bounds.height
        val source = image.copy()
        val masked = BooleanArray(width * height)
        var count = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (mask.at(bounds.left + x - mask.left, bounds.top + y - mask.top)) {
                    masked[y * width + x] = true
                    count++
                }
            }
        }
        if (count == 0) return 0
        val lineBoxes = mask.lineBoxes.ifEmpty { listOf(maskRect(mask)) }
        fun inLineBox(pageX: Int, pageY: Int): Boolean = lineBoxes.any { it.contains(pageX, pageY) }
        val inkLum = if (mask.inkArgb != 0) Colors.luminance(mask.inkArgb) else 0f
        val darkInk = mask.inkArgb != 0 && inkLum < 128f
        fun isInk(pixel: Int): Boolean {
            if (mask.inkArgb != 0 && Colors.distance(pixel, mask.inkArgb) < 70f) return true
            if (mask.secondaryInkArgb != 0 && Colors.distance(pixel, mask.secondaryInkArgb) < 70f) return true
            if (mask.inkArgb != 0) {
                val lum = Colors.luminance(pixel)
                if (darkInk && lum < 150f) return true
                if (!darkInk && lum > 150f) return true
            }
            return false
        }
        // Dark artwork showing through a translucent plate is not the plate's own ground. When a
        // boundary pixel is much darker than the plate around it, mark it as part of the hole so
        // the fill does not smear the artwork across the words.
        val sampleRadius = 24
        val sampleSize = (2 * sampleRadius + 1) * (2 * sampleRadius + 1)
        val reds = IntArray(sampleSize)
        val greens = IntArray(sampleSize)
        val blues = IntArray(sampleSize)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (masked[index]) continue
                val pageX = bounds.left + x
                val pageY = bounds.top + y
                if (!inLineBox(pageX, pageY)) continue
                val pixel = source.get(pageX, pageY)
                val lum = Colors.luminance(pixel)
                if (lum > 150f) continue
                var n = 0
                val left = maxOf(0, x - sampleRadius)
                val top = maxOf(0, y - sampleRadius)
                val right = minOf(width, x + sampleRadius + 1)
                val bottom = minOf(height, y + sampleRadius + 1)
                for (sy in top until bottom) {
                    for (sx in left until right) {
                        val si = sy * width + sx
                        if (masked[si]) continue
                        val sample = source.get(bounds.left + sx, bounds.top + sy)
                        if (isInk(sample)) continue
                        reds[n] = Colors.red(sample)
                        greens[n] = Colors.green(sample)
                        blues[n] = Colors.blue(sample)
                        n++
                    }
                }
                if (n < 8) continue
                reds.sort(0, n)
                greens.sort(0, n)
                blues.sort(0, n)
                val mid = n / 2
                val medianLum = 0.299f * reds[mid] + 0.587f * greens[mid] + 0.114f * blues[mid]
                if (medianLum > lum + 25f) {
                    masked[index] = true
                    count++
                }
            }
        }
        // Fill each masked pixel from the median of its own neighbourhood. A translucent card is a
        // gradient, not one colour: diffusing a global average across the whole line leaves a
        // lighter or darker ghost of the original words, while the local median follows the card.
        val fillRadius = 10
        val fillSize = (2 * fillRadius + 1) * (2 * fillRadius + 1)
        val fillR = IntArray(fillSize)
        val fillG = IntArray(fillSize)
        val fillB = IntArray(fillSize)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = y * width + x
                if (!masked[index]) continue
                var n = 0
                val left = maxOf(0, x - fillRadius)
                val top = maxOf(0, y - fillRadius)
                val right = minOf(width, x + fillRadius + 1)
                val bottom = minOf(height, y + fillRadius + 1)
                for (sy in top until bottom) {
                    for (sx in left until right) {
                        val si = sy * width + sx
                        if (masked[si]) continue
                        val sample = source.get(bounds.left + sx, bounds.top + sy)
                        if (isInk(sample)) continue
                        fillR[n] = Colors.red(sample)
                        fillG[n] = Colors.green(sample)
                        fillB[n] = Colors.blue(sample)
                        n++
                    }
                }
                val color = if (n >= 4) {
                    fillR.sort(0, n)
                    fillG.sort(0, n)
                    fillB.sort(0, n)
                    val mid = n / 2
                    Colors.opaque(fillR[mid], fillG[mid], fillB[mid])
                } else {
                    mask.backgroundArgb
                }
                image.set(bounds.left + x, bounds.top + y, color)
            }
        }
        return count
    }

    private fun fillFromExpandedGround(image: ArgbImage, mask: TextMask): Int {
        val boxes = mask.lineBoxes.ifEmpty { listOf(maskRect(mask)) }
        val source = image.copy()
        val radius = 14
        var written = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                if (!mask.at(x, y)) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                val box = boxes.firstOrNull { it.contains(pageX, pageY) } ?: maskRect(mask)
                val sample = box.expanded(12).clamped(image.width, image.height) ?: box
                fun collect(left: Int, top: Int, right: Int, bottom: Int): Triple<ArrayList<Int>, ArrayList<Int>, ArrayList<Int>> {
                    val reds = ArrayList<Int>()
                    val greens = ArrayList<Int>()
                    val blues = ArrayList<Int>()
                    for (sy in top until bottom) {
                        for (sx in left until right) {
                            val localX = sx - mask.left
                            val localY = sy - mask.top
                            if (localX in 0 until mask.width && localY in 0 until mask.height && mask.at(localX, localY)) continue
                            val pixel = source.get(sx, sy)
                            if (mask.inkArgb != 0 && Colors.distance(pixel, mask.inkArgb) < 70f) continue
                            if (mask.secondaryInkArgb != 0 && Colors.distance(pixel, mask.secondaryInkArgb) < 70f) continue
                            reds += Colors.red(pixel)
                            greens += Colors.green(pixel)
                            blues += Colors.blue(pixel)
                        }
                    }
                    return Triple(reds, greens, blues)
                }
                var samples = collect(
                    maxOf(sample.left, pageX - radius),
                    maxOf(sample.top, pageY - radius),
                    minOf(sample.right, pageX + radius + 1),
                    minOf(sample.bottom, pageY + radius + 1),
                )
                if (samples.first.size < 8) {
                    samples = collect(sample.left, sample.top, sample.right, sample.bottom)
                }
                val (reds, greens, blues) = samples
                val color = if (reds.size >= 8) {
                    reds.sort()
                    greens.sort()
                    blues.sort()
                    val mid = reds.size / 2
                    Colors.opaque(reds[mid], greens[mid], blues[mid])
                } else {
                    mask.backgroundArgb
                }
                image.set(pageX, pageY, color)
                written++
            }
        }
        return written
    }

    /**
     * A mask covering whole line boxes rather than glyph shapes. Outlined lettering on artwork
     * leaves a thin rim of its halo outside a glyph mask, and a neural fill asked to rebuild a
     * glyph-shaped hole can reproduce that rim; a rectangle over the line lets the fill rebuild
     * the artwork underneath instead.
     */
    private fun rectangularMask(base: TextMask, boxes: List<RectI>, padding: Int): TextMask {
        val left = minOf(base.left, boxes.minOf { it.left - padding })
        val top = minOf(base.top, boxes.minOf { it.top - padding })
        val right = maxOf(base.right, boxes.maxOf { it.right + padding })
        val bottom = maxOf(base.bottom, boxes.maxOf { it.bottom + padding })
        val width = right - left
        val height = bottom - top
        val data = ByteArray(width * height)
        for (box in boxes) {
            val boxLeft = maxOf(left, box.left - padding)
            val boxTop = maxOf(top, box.top - padding)
            val boxRight = minOf(right, box.right + padding)
            val boxBottom = minOf(bottom, box.bottom + padding)
            for (y in boxTop until boxBottom) {
                val row = (y - top) * width
                for (x in boxLeft until boxRight) data[row + (x - left)] = 1
            }
        }
        val sameBounds = left == base.left && top == base.top && width == base.width && height == base.height
        return TextMask(
            left = left,
            top = top,
            width = width,
            height = height,
            data = data,
            backgroundArgb = base.backgroundArgb,
            backgroundContrast = base.backgroundContrast,
            inkArgb = base.inkArgb,
            surface = if (sameBounds) base.surface else null,
            metrics = base.metrics,
            secondaryInkArgb = base.secondaryInkArgb,
            surfaceError = base.surfaceError,
            roiMask = if (sameBounds) base.roiMask else null,
            inkColours = base.inkColours,
            pagePixelsInMask = base.pagePixelsInMask,
            frame = if (sameBounds) base.frame else null,
            lineTints = base.lineTints,
            lineBoxes = base.lineBoxes,
        )
    }

    private fun maskRect(mask: TextMask): RectI = RectI(mask.left, mask.top, mask.right, mask.bottom)

    /**
     * Share of the mask that lies outside the box the lettering was reported in.
     *
     * A stroke that runs past a tight box is normal — OCR reports a fragment of a line often — but
     * the mask cannot be many times the box and still be that box's lettering. Where it is, the
     * component that was read as text is the background itself: a panel edge, a rule, a shaded
     * field. Painting it lays one colour over structure the page had, which is the flat patch a
     * reader sees; on the page this rule comes from, the mis-read box measured 6.4x its own area
     * while every real line stayed under its box.
     */
    private fun maskReachOutsideBox(mask: TextMask, box: RectI): Float {
        val over = box.intersection(maskRect(mask))
        val boxArea = box.width * box.height
        if (boxArea <= 0) return 0f
        var outside = 0
        for (y in 0 until mask.height) {
            val row = y * mask.width
            for (x in 0 until mask.width) {
                if (mask.data[row + x].toInt() == 0) continue
                val pageX = mask.left + x
                val pageY = mask.top + y
                if (over != null && over.contains(pageX, pageY)) continue
                outside++
            }
        }
        return outside.toFloat() / boxArea
    }

    /** Share of [box] the mask marks, which is how much of the reported area the fill would paint. */
    private fun maskedShareInBox(mask: TextMask, box: RectI): Float {
        val over = box.intersection(maskRect(mask)) ?: return 0f
        if (over.isEmpty) return 0f
        var marked = 0
        for (y in over.top until over.bottom) {
            val row = (y - mask.top) * mask.width - mask.left
            for (x in over.left until over.right) if (mask.data[row + x].toInt() != 0) marked++
        }
        return marked.toFloat() / (over.width * over.height)
    }

    /** Puts [rect] of the page back exactly as it was before the fill touched it. */
    private fun restore(target: ArgbImage, source: ArgbImage, rect: RectI) {
        val clamped = rect.clamped(source.width, source.height) ?: return
        target.blit(source.crop(clamped), clamped.left, clamped.top)
    }

    /**
     * Share of the text ROI still standing out along the ink colour axis after the fill. Complex
     * artwork backgrounds are skipped so non-letter details do not trigger an aggressive wipe.
     */
    private fun residualInkRatio(image: ArgbImage, mask: TextMask): Float {
        val strictGradient = mask.surfaceError > 18f || mask.backgroundContrast > 18f
        val minPaperDistance = if (strictGradient) maxOf(72f, mask.surfaceError * 2.5f) else 56f
        val minAxisBlend = if (strictGradient) 0.50f else 0.35f
        val axisLimit = if (strictGradient) 44f else 56f
        fun matchesInk(pixel: Int, paper: Int, paperDistance: Float, inkArgb: Int): Boolean {
            if (inkArgb == 0) return false
            if (Colors.isOnColorAxis(pixel, paper, inkArgb, residualLimit = axisLimit, minBlend = minAxisBlend)) return true
            return if (strictGradient) {
                Colors.distance(pixel, inkArgb) < 52f
            } else {
                Colors.distance(pixel, inkArgb) < paperDistance
            }
        }
        val surface = mask.surface
        val roi = mask.roiMask
        var total = 0
        var leftover = 0
        for (y in 0 until mask.height) {
            for (x in 0 until mask.width) {
                val idx = y * mask.width + x
                if (roi != null && roi[idx].toInt() == 0 && !nearRoiBorder(roi, x, y, mask.width, mask.height)) continue
                val pixel = image.get(mask.left + x, mask.top + y)
                val paper = surface?.argbAt(x, y) ?: mask.backgroundArgb
                total++
                val paperDistance = Colors.distance(pixel, paper)
                if (paperDistance <= minPaperDistance) continue
                if (matchesInk(pixel, paper, paperDistance, mask.inkArgb) ||
                    matchesInk(pixel, paper, paperDistance, mask.secondaryInkArgb)
                ) {
                    leftover++
                }
            }
        }
        if (total == 0) return 0f
        return leftover.toFloat() / total.toFloat()
    }

    private fun nearRoiBorder(roi: ByteArray, x: Int, y: Int, width: Int, height: Int): Boolean {
        val x0 = maxOf(0, x - 2)
        val x1 = minOf(width - 1, x + 2)
        val y0 = maxOf(0, y - 2)
        val y1 = minOf(height - 1, y + 2)
        for (ny in y0..y1) {
            val row = ny * width
            for (nx in x0..x1) {
                if (roi[row + nx].toInt() != 0) return true
            }
        }
        return false
    }

    /** Lettering measured off the artwork: face, size, and how its outline and shadow were drawn. */
    private data class EstimatedLettering(
        val font: FontSpec,
        val sizePx: Float,
        val strokeWidthFactor: Float,
        val strokeRatio: Float,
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
        // The style is measured over the text itself, not over the whole erased box: the bubble's
        // own border and tail are artwork, not lettering. It comes before the size because the ring
        // it measures is drawn outside the fill, and the OCR box was drawn around both: reading a
        // size from that box counts the ring as lettering and draws every outlined line bigger than
        // its original. Taking the ring back off the line boxes leaves the ink to be measured.
        val style = LetteringStyler.measure(page, mask, region.lines.map { it.box }.reduceOrNull { a, b -> a.union(b) })
        val inkRegion = withoutRing(region, page, style)
        val result = FontEstimator.estimate(
            region = inkRegion,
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
            outlineWidthPx = style.outlineWidthPx,
        )
        return EstimatedLettering(
            font = font,
            sizePx = result.estimatedTextSizePx,
            strokeWidthFactor = stroke,
            strokeRatio = result.strokeRatio,
            style = style,
            lineRotations = SourceLetteringEstimator.lineRotations(mask, region),
        )
    }

    /**
     * The fallback mask measured the actual strokes, so its ink is the one to draw. Style
     * estimates made over a panel that happened to be inside the old box can read the panel's tint,
     * gradient or shadow; keeping them is what turned white chat text orange.
     */
    private fun trustedFallbackLettering(
        lettering: EstimatedLettering,
        mask: TextMask,
    ): EstimatedLettering {
        val ink = mask.inkArgb.takeIf { it != 0 } ?: lettering.style.ink
        val paper = mask.backgroundArgb
        val contrast = if (ink != 0 && paper != 0) Colors.contrastRatio(ink, paper) else 0f
        if (ink == 0 || contrast < 1.35f) return lettering
        val outline = mask.secondaryInkArgb
        val style = lettering.style.copy(
            ink = ink,
            outline = if (outline != 0) outline else lettering.style.outline,
            gradient = null,
            shadow = null,
        )
        return lettering.copy(
            style = style,
            strokeWidthFactor = lettering.strokeWidthFactor.coerceIn(0f, 0.12f),
        )
    }

    private fun compose(
        cleaned: ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        options: PipelineOptions,
        pageLetteringPxOverride: Float? = null,
        onPlanned: (Int) -> Unit,
    ): ArgbImage {
        val items = planItems(cleaned, regions, translations, options, pageLetteringPxOverride = pageLetteringPxOverride)
        onPlanned(items.size)
        return compositor.compose(cleaned.copy(), items)
    }

    /** The drawn page and the face + measured size each block was set in, keyed by region id. */
    data class PageRender(
        val image: ArgbImage,
        val faces: Map<Int, String?>,
        val fontSizes: Map<Int, Float> = emptyMap(),
        /** The blocks this page was drawn with, so one of them can be re-planned on its own. */
        val items: List<RenderItem> = emptyList(),
        /** The page's own lettering size and weight, which a single-block re-plan has to reuse. */
        val pageLetteringPx: Float? = null,
        val pageStrokeRatio: Float? = null,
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
        fontSizes: MutableMap<Int, Float>? = null,
        pageLetteringPxOverride: Float? = null,
    ): List<RenderItem> {
        val byId = translations.associateBy { it.regionId }
        val items = ArrayList<RenderItem>(regions.size)
        val pageLetteringPx = pageLetteringPxOverride ?: medianLetteringPx(regions)
        val pageStrokeRatio = medianStrokeRatio(regions)
        val orderedRegions = regions.sortedBy { it.styleOverride?.zOrder ?: 0 }
        for (region in orderedRegions) {
            val item = planItem(
                cleaned = cleaned,
                region = region,
                translation = byId[region.id],
                options = options,
                pageLetteringPx = pageLetteringPx,
                pageStrokeRatio = pageStrokeRatio,
                faces = faces,
                fontSizes = fontSizes,
            ) ?: continue
            items += item
        }
        return items
    }

    /**
     * One block of a page, planned exactly as [planItems] would plan it.
     *
     * The editor redraws a single block when the reader drags its frame, and it has to draw the
     * same size and face the page's own pass would: the page's lettering size and weight are
     * passed in from the last full render instead of being re-measured from one block.
     */
    fun planItem(
        cleaned: ArgbImage?,
        region: TextRegion,
        translation: RegionTranslation?,
        options: PipelineOptions,
        pageLetteringPx: Float?,
        pageStrokeRatio: Float?,
        faces: MutableMap<Int, String?>? = null,
        fontSizes: MutableMap<Int, Float>? = null,
    ): RenderItem? {
        run {
            val override = region.styleOverride
            if (override?.hidden == true) return null
            val text = when {
                translation == null -> if (options.keepOriginalWhenFailed) region.text else ""
                translation.status == com.manhwatranslate.core.model.TranslationStatus.SKIPPED &&
                    !options.keepOriginalWhenFailed -> ""
                translation.status == com.manhwatranslate.core.model.TranslationStatus.FAILED &&
                    !options.keepOriginalWhenFailed -> ""
                else -> translation.translatedText
            }
            if (text.isBlank()) return null
            val layout = layoutFor(region, text, options, cleaned, pageLetteringPx, pageStrokeRatio)
            faces?.put(region.id, layout.facePath)
            fontSizes?.put(region.id, layout.textSizePx)
            val effectiveStyle = if (override == null) {
                options.render
            } else {
                val hasExplicitColor = override.textColorArgb != null || override.strokeColorArgb != null
                val hasExplicitStroke = override.strokeColorArgb != null ||
                    (override.strokeWidthFactor != null && override.strokeWidthFactor > 0f)
                val hasExplicitShadow = override.shadowEnabled != null || override.shadowColorArgb != null ||
                    override.shadowOffsetX != null || override.shadowOffsetY != null || override.shadowSpreadPx != null
                options.render.copy(
                    autoContrast = override.autoContrast ?: if (hasExplicitColor) false else options.render.autoContrast,
                    textColor = override.textColorArgb ?: options.render.textColor,
                    strokeColor = override.strokeColorArgb ?: options.render.strokeColor,
                    strokeWidthFactor = override.strokeWidthFactor ?: options.render.strokeWidthFactor,
                    shadowEnabled = override.shadowEnabled ?: options.render.shadowEnabled,
                    shadowColor = override.shadowColorArgb ?: options.render.shadowColor,
                    opacity = override.opacity ?: options.render.opacity,
                    lineSpacing = override.lineSpacing ?: options.render.lineSpacing,
                    facePath = override.customAssetPath ?: options.render.facePath,
                    explicitStroke = hasExplicitStroke,
                    explicitShadow = hasExplicitShadow,
                    plateColorArgb = override.backgroundColorArgb ?: 0,
                )
            }
            val effectiveLettering = when {
                override?.shadowEnabled == false -> region.lettering?.copy(shadow = null)
                override?.shadowColorArgb != null -> region.lettering?.copy(shadow = null)
                else -> region.lettering
            }
            return RenderItem(
                layout = layout,
                style = effectiveStyle,
                rotationDegrees = region.rotationDegrees,
                originalTextColorArgb = if (override?.textColorArgb != null) 0 else region.originalTextColorArgb,
                lineTextColors = if (override?.textColorArgb != null) emptyList() else sourceLineColors(region, layout.lines.size),
                strokeWidthFactor = override?.strokeWidthFactor ?: region.strokeWidthFactor,
                lettering = effectiveLettering,
                sourceTextSizePx = region.originalTextSizePx,
                lineRotationsDegrees = sourceLineRotations(region.lineAnglesDegrees, layout.lines.size),
                plateColorArgb = override?.backgroundColorArgb ?: 0,
                plateShape = override?.plateShape ?: com.manhwatranslate.core.model.PlateShape.ROUNDED,
                platePaddingPx = override?.platePaddingPx ?: 0f,
                explicitStrokeWidth = override?.strokeWidthFactor != null,
                shadowOffsetX = override?.shadowOffsetX,
                shadowOffsetY = override?.shadowOffsetY,
                shadowSpreadPx = override?.shadowSpreadPx,
            )
        }
    }

    private fun medianLetteringPx(regions: List<TextRegion>): Float? {
        val sizes = regions.map { it.originalTextSizePx }.filter { it > 0f }.sorted()
        return sizes.getOrNull(sizes.size / 2)
    }

    /** The page's own lettering weight: the median stroke-to-pitch ratio of its blocks. */
    private fun medianStrokeRatio(regions: List<TextRegion>): Float? {
        val ratios = regions.map { it.strokeRatio }.filter { it > 0f }.sorted()
        return ratios.getOrNull(ratios.size / 2)
    }

    /**
     * The weight a block is drawn at, decided for the page rather than for the block.
     *
     * A chapter is set in one or two lettering faces, so the page's median stroke ratio is what
     * says whether its dialogue is light or heavy; a per-block threshold on the same measurement
     * flips between regular and bold from one bubble to the next, because the measurement moves by
     * a third of itself between lines of the same face. A block that is clearly heavier or lighter
     * than the page — a shout in a heavy face, a whispered note in a light one — still moves one
     * step away from it.
     */
    private fun pageWeight(own: Float, page: Float?): FontWeightLevel? {
        if (page == null || page <= 0f || own <= 0f) return null
        val base = when {
            page < PAGE_REGULAR_STROKE -> FontWeightLevel.REGULAR
            page < PAGE_BLACK_STROKE -> FontWeightLevel.BOLD
            else -> FontWeightLevel.BLACK
        }
        val relative = own / page
        return when {
            relative >= PAGE_HEAVIER_STEP -> when (base) {
                FontWeightLevel.REGULAR -> FontWeightLevel.BOLD
                FontWeightLevel.BOLD -> FontWeightLevel.BLACK
                else -> FontWeightLevel.BLACK
            }
            relative <= PAGE_LIGHTER_STEP -> when (base) {
                FontWeightLevel.BLACK -> FontWeightLevel.BOLD
                FontWeightLevel.BOLD -> FontWeightLevel.REGULAR
                else -> FontWeightLevel.REGULAR
            }
            else -> base
        }
    }

    private fun sourceLineRotations(sourceAngles: List<Float>, targetLineCount: Int): List<Float> {
        if (sourceAngles.isEmpty() || targetLineCount <= 0 || sourceAngles.all { it == 0f }) return emptyList()
        if (sourceAngles.size == targetLineCount) return sourceAngles
        if (targetLineCount == 1) {
            val mean = sourceAngles.average().toFloat()
            return if (kotlin.math.abs(mean) < SourceLetteringEstimator.MIN_LINE_ANGLE_DEGREES) emptyList() else listOf(mean)
        }
        val mapped = List(targetLineCount) { targetIndex ->
            val pos = targetIndex.toFloat() * sourceAngles.lastIndex / (targetLineCount - 1)
            val lo = pos.toInt().coerceIn(0, sourceAngles.lastIndex)
            val hi = (lo + 1).coerceIn(0, sourceAngles.lastIndex)
            val frac = pos - lo
            val angle = sourceAngles[lo] * (1f - frac) + sourceAngles[hi] * frac
            if (kotlin.math.abs(angle) < SourceLetteringEstimator.MIN_LINE_ANGLE_DEGREES) 0f else angle
        }
        return if (mapped.all { it == 0f }) emptyList() else mapped
    }

    private fun sourceLineColors(region: TextRegion, targetLineCount: Int): List<Int> {
        val sourceColors = region.lines.map { line ->
            line.originalTextColorArgb.takeIf { it != 0 } ?: region.originalTextColorArgb
        }
        if (sourceColors.isEmpty() || sourceColors.all { it == 0 }) return emptyList()
        return SourceLineColorMapper.map(sourceColors, targetLineCount)
    }
}

/**
 * Rebuilds the painted background behind stylized display lettering that was erased from
 * artwork: a smoothed boundary patch supplies the colour gradient while the harmonic fill of the
 * dilated glyph mask carries bokeh/sparkle detail, and the outer band feathers into the artwork.
 */
internal fun fillStylizedBackground(image: ArgbImage, mask: TextMask, box: RectI) {
    // The title sits inside a clean border. A Coons patch built from four smoothed boundary bands
    // gives the low-frequency colour of the painted gradient without repeating the lettering
    // silhouette; a harmonic fill on the dilated glyph mask carries the original bokeh/sparkle
    // detail through the patch. Swapping the patch's low frequency onto the harmonic detail keeps
    // circles continuous and matches the surrounding background on every side.
    val fillRect = box.expanded(FILL_MARGIN).clamped(image.width, image.height) ?: return
    val left = fillRect.left
    val top = fillRect.top
    val width = fillRect.width
    val height = fillRect.height
    if (width < 8 || height < 8) return
    val right = left + width
    val bottom = top + height

    fun rowsBand(from: Int, to: Int, insideFrom: Int, insideTo: Int): IntRange {
        val clampedFrom = from.coerceIn(0, image.height)
        val clampedTo = to.coerceIn(0, image.height)
        if (clampedTo - clampedFrom >= 2) return clampedFrom until clampedTo
        val fallbackFrom = insideFrom.coerceIn(0, image.height)
        val fallbackTo = insideTo.coerceIn(0, image.height)
        return fallbackFrom until fallbackTo
    }
    fun colsBand(from: Int, to: Int, insideFrom: Int, insideTo: Int): IntRange {
        val clampedFrom = from.coerceIn(0, image.width)
        val clampedTo = to.coerceIn(0, image.width)
        if (clampedTo - clampedFrom >= 2) return clampedFrom until clampedTo
        val fallbackFrom = insideFrom.coerceIn(0, image.width)
        val fallbackTo = insideTo.coerceIn(0, image.width)
        return fallbackFrom until fallbackTo
    }

    val topRows = rowsBand(top - 20, top - 4, top + 4, top + 20)
    val bottomRows = rowsBand(bottom + 4, bottom + 20, bottom - 20, bottom - 4)
    val leftCols = colsBand(left - 18, left - 4, left + 4, left + 18)
    val rightCols = colsBand(right + 4, right + 18, right - 18, right - 4)
    if (topRows.isEmpty() || bottomRows.isEmpty() || leftCols.isEmpty() || rightCols.isEmpty()) return

    val topProfile = smoothProfile(
        medianProfile(sampleRows(image, left, width, topRows), radius = 24),
        radius = 36,
    )
    val bottomProfile = smoothProfile(
        medianProfile(sampleRows(image, left, width, bottomRows), radius = 24),
        radius = 36,
    )
    val leftProfile = smoothProfile(
        medianProfile(sampleCols(image, top, height, leftCols), radius = 12),
        radius = 20,
    )
    val rightProfile = smoothProfile(
        medianProfile(sampleCols(image, top, height, rightCols), radius = 12),
        radius = 20,
    )

    val topLeftR = (topProfile[0] + leftProfile[0]) * 0.5f
    val topLeftG = (topProfile[1] + leftProfile[1]) * 0.5f
    val topLeftB = (topProfile[2] + leftProfile[2]) * 0.5f
    val topRightIndex = (width - 1) * 3
    val topRightR = (topProfile[topRightIndex] + rightProfile[0]) * 0.5f
    val topRightG = (topProfile[topRightIndex + 1] + rightProfile[1]) * 0.5f
    val topRightB = (topProfile[topRightIndex + 2] + rightProfile[2]) * 0.5f
    val bottomLeftIndex = (height - 1) * 3
    val bottomLeftR = (bottomProfile[0] + leftProfile[bottomLeftIndex]) * 0.5f
    val bottomLeftG = (bottomProfile[1] + leftProfile[bottomLeftIndex + 1]) * 0.5f
    val bottomLeftB = (bottomProfile[2] + leftProfile[bottomLeftIndex + 2]) * 0.5f
    val bottomRightR = (bottomProfile[topRightIndex] + rightProfile[bottomLeftIndex]) * 0.5f
    val bottomRightG = (bottomProfile[topRightIndex + 1] + rightProfile[bottomLeftIndex + 1]) * 0.5f
    val bottomRightB = (bottomProfile[topRightIndex + 2] + rightProfile[bottomLeftIndex + 2]) * 0.5f

    val harmonicMask = TextMask(
        left = mask.left,
        top = mask.top,
        width = mask.width,
        height = mask.height,
        data = mask.data,
        backgroundArgb = mask.backgroundArgb,
        backgroundContrast = 0f,
        inkArgb = 0,
        surfaceError = 0f,
    )
    val harmonic = HarmonicFill.reconstruct(image, harmonicMask, passes = 10)

    val blurRadius = 28
    val pad = blurRadius + 2
    val localRect = RectI(left - pad, top - pad, right + pad, bottom + pad)
        .clamped(image.width, image.height) ?: return
    val localWidth = localRect.width
    val localHeight = localRect.height
    if (localWidth.toLong() * localHeight > MAX_STYLIZED_FILL_PIXELS) return
    val lowFrequencyPatch = FloatArray(localWidth * localHeight * 3)
    val harmonicDetail = FloatArray(localWidth * localHeight * 3)
    for (ly in 0 until localHeight) {
        val pageY = localRect.top + ly
        for (lx in 0 until localWidth) {
            val pageX = localRect.left + lx
            val pixel = image.get(pageX, pageY)
            val index = (ly * localWidth + lx) * 3
            val r = Colors.red(pixel).toFloat()
            val g = Colors.green(pixel).toFloat()
            val b = Colors.blue(pixel).toFloat()
            lowFrequencyPatch[index] = r
            lowFrequencyPatch[index + 1] = g
            lowFrequencyPatch[index + 2] = b
            val inMask = pageX >= mask.left && pageX < mask.right &&
                pageY >= mask.top && pageY < mask.bottom &&
                mask.data[(pageY - mask.top) * mask.width + (pageX - mask.left)].toInt() != 0
            if (inMask) {
                val filled = harmonic[(pageY - mask.top) * mask.width + (pageX - mask.left)]
                harmonicDetail[index] = Colors.red(filled).toFloat()
                harmonicDetail[index + 1] = Colors.green(filled).toFloat()
                harmonicDetail[index + 2] = Colors.blue(filled).toFloat()
            } else {
                harmonicDetail[index] = r
                harmonicDetail[index + 1] = g
                harmonicDetail[index + 2] = b
            }
        }
    }

    val feather = minOf(FILL_FEATHER, width / 4, height / 4).coerceAtLeast(1)
    val maxX = (width - 1).toFloat()
    val maxY = (height - 1).toFloat()
    for (y in 0 until height) {
        val v = y / maxY
        val pageY = top + y
        val ly = pageY - localRect.top
        for (x in 0 until width) {
            val u = x / maxX
            val pageX = left + x
            val tIndex = x * 3
            val lIndex = y * 3
            val tR = topProfile[tIndex]
            val tG = topProfile[tIndex + 1]
            val tB = topProfile[tIndex + 2]
            val bR = bottomProfile[tIndex]
            val bG = bottomProfile[tIndex + 1]
            val bB = bottomProfile[tIndex + 2]
            val lR = leftProfile[lIndex]
            val lG = leftProfile[lIndex + 1]
            val lB = leftProfile[lIndex + 2]
            val rR = rightProfile[lIndex]
            val rG = rightProfile[lIndex + 1]
            val rB = rightProfile[lIndex + 2]
            val cornerWeight = (1f - u) * (1f - v)
            val topRightWeight = u * (1f - v)
            val bottomLeftWeight = (1f - u) * v
            val bottomRightWeight = u * v
            val patchR = (1f - v) * tR + v * bR + (1f - u) * lR + u * rR -
                (cornerWeight * topLeftR + topRightWeight * topRightR +
                    bottomLeftWeight * bottomLeftR + bottomRightWeight * bottomRightR)
            val patchG = (1f - v) * tG + v * bG + (1f - u) * lG + u * rG -
                (cornerWeight * topLeftG + topRightWeight * topRightG +
                    bottomLeftWeight * bottomLeftG + bottomRightWeight * bottomRightG)
            val patchB = (1f - v) * tB + v * bB + (1f - u) * lB + u * rB -
                (cornerWeight * topLeftB + topRightWeight * topRightB +
                    bottomLeftWeight * bottomLeftB + bottomRightWeight * bottomRightB)
            val original = image.get(pageX, pageY)
            val depth = minOf(x, width - 1 - x, y, height - 1 - y)
            val alpha = if (depth < feather) (depth + 0.5f) / feather else 1f
            val outR = Colors.red(original) + (patchR - Colors.red(original)) * alpha
            val outG = Colors.green(original) + (patchG - Colors.green(original)) * alpha
            val outB = Colors.blue(original) + (patchB - Colors.blue(original)) * alpha
            val index = ((ly) * localWidth + (pageX - localRect.left)) * 3
            lowFrequencyPatch[index] = outR
            lowFrequencyPatch[index + 1] = outG
            lowFrequencyPatch[index + 2] = outB
        }
    }

    val blurredPatch = boxBlur(lowFrequencyPatch, localWidth, localHeight, blurRadius)
    val blurredHarmonic = boxBlur(harmonicDetail, localWidth, localHeight, blurRadius)
    for (y in 0 until height) {
        val pageY = top + y
        val ly = pageY - localRect.top
        for (x in 0 until width) {
            val pageX = left + x
            val depth = minOf(x, width - 1 - x, y, height - 1 - y)
            if (depth < 2) continue
            val index = (ly * localWidth + (pageX - localRect.left)) * 3
            val r = (blurredPatch[index] + harmonicDetail[index] - blurredHarmonic[index]).toInt().coerceIn(0, 255)
            val g = (blurredPatch[index + 1] + harmonicDetail[index + 1] - blurredHarmonic[index + 1]).toInt().coerceIn(0, 255)
            val b = (blurredPatch[index + 2] + harmonicDetail[index + 2] - blurredHarmonic[index + 2]).toInt().coerceIn(0, 255)
            val original = image.get(pageX, pageY)
            image.set(pageX, pageY, Colors.pack(Colors.alpha(original), r, g, b))
        }
    }
}

private const val FILL_MARGIN = 10
private const val FILL_FEATHER = 6
private const val MAX_STYLIZED_FILL_PIXELS = 1_500_000L

private fun boxBlur(source: FloatArray, width: Int, height: Int, radius: Int): FloatArray {
    var current = source.copyOf()
    var scratch = FloatArray(source.size)
    val window = (2 * radius + 1).toFloat()
    repeat(3) {
        for (y in 0 until height) {
            val row = y * width
            for (channel in 0 until 3) {
                var sum = 0f
                for (dx in -radius..radius) {
                    val xx = dx.coerceIn(0, width - 1)
                    sum += current[(row + xx) * 3 + channel]
                }
                for (x in 0 until width) {
                    scratch[(row + x) * 3 + channel] = sum / window
                    val remove = (x - radius).coerceIn(0, width - 1)
                    val add = (x + radius + 1).coerceIn(0, width - 1)
                    sum += current[(row + add) * 3 + channel] - current[(row + remove) * 3 + channel]
                }
            }
        }
        for (x in 0 until width) {
            for (channel in 0 until 3) {
                var sum = 0f
                for (dy in -radius..radius) {
                    val yy = dy.coerceIn(0, height - 1)
                    sum += scratch[(yy * width + x) * 3 + channel]
                }
                for (y in 0 until height) {
                    current[(y * width + x) * 3 + channel] = sum / window
                    val remove = (y - radius).coerceIn(0, height - 1)
                    val add = (y + radius + 1).coerceIn(0, height - 1)
                    sum += scratch[(add * width + x) * 3 + channel] - scratch[(remove * width + x) * 3 + channel]
                }
            }
        }
    }
    return current
}

private fun sampleRows(image: ArgbImage, left: Int, width: Int, rows: IntRange): FloatArray {
    val profile = FloatArray(width * 3)
    val count = rows.last - rows.first + 1
    for (x in 0 until width) {
        var r = 0L
        var g = 0L
        var b = 0L
        for (y in rows) {
            val pixel = image.get(left + x, y)
            r += Colors.red(pixel)
            g += Colors.green(pixel)
            b += Colors.blue(pixel)
        }
        val index = x * 3
        profile[index] = r.toFloat() / count
        profile[index + 1] = g.toFloat() / count
        profile[index + 2] = b.toFloat() / count
    }
    return profile
}

private fun sampleCols(image: ArgbImage, top: Int, height: Int, cols: IntRange): FloatArray {
    val profile = FloatArray(height * 3)
    val count = cols.last - cols.first + 1
    for (y in 0 until height) {
        var r = 0L
        var g = 0L
        var b = 0L
        for (x in cols) {
            val pixel = image.get(x, top + y)
            r += Colors.red(pixel)
            g += Colors.green(pixel)
            b += Colors.blue(pixel)
        }
        val index = y * 3
        profile[index] = r.toFloat() / count
        profile[index + 1] = g.toFloat() / count
        profile[index + 2] = b.toFloat() / count
    }
    return profile
}

private fun medianProfile(profile: FloatArray, radius: Int): FloatArray {
    val count = profile.size / 3
    if (count <= 1 || radius <= 0) return profile
    val r = minOf(radius, count - 1)
    val window = FloatArray(2 * r + 1)
    val out = FloatArray(profile.size)
    for (i in 0 until count) {
        for (channel in 0 until 3) {
            for (d in -r..r) {
                val j = (i + d).coerceIn(0, count - 1)
                window[d + r] = profile[j * 3 + channel]
            }
            window.sort()
            out[i * 3 + channel] = window[r]
        }
    }
    return out
}

private fun smoothProfile(profile: FloatArray, radius: Int): FloatArray {
    val count = profile.size / 3
    if (count <= 1 || radius <= 0) return profile
    val out = FloatArray(profile.size)
    for (i in 0 until count) {
        var r = 0f
        var g = 0f
        var b = 0f
        var weight = 0f
        for (d in -radius..radius) {
            val j = (i + d).coerceIn(0, count - 1)
            val w = (radius + 1 - kotlin.math.abs(d)).toFloat()
            val index = j * 3
            r += profile[index] * w
            g += profile[index + 1] * w
            b += profile[index + 2] * w
            weight += w
        }
        val index = i * 3
        out[index] = r / weight
        out[index + 1] = g / weight
        out[index + 2] = b / weight
    }
    return out
}

/**
 * Removes the tiny opaque fragments a mask left behind inside a closed, flat paper bubble
 * (a clipped word tail, a dot of a line OCR dropped). Only small isolated marks close to the
 * measured ink are painted back to paper; drawings and the bubble's own outline are kept.
 */
internal fun cleanBubbleSpecks(image: ArgbImage, mask: TextMask, frameMask: TextMask) {
    if (mask.surfaceError > 24f) return
    val frame = frameMask.frame ?: return
    if (frame.openToEdge) return
    val paper = mask.backgroundArgb
    if (Colors.luminance(paper) < 200f) return
    val ink = mask.inkArgb
    if (ink == 0 || Colors.distance(ink, paper) < 70f) return
    val width = frameMask.width
    val height = frameMask.height
    val interior = frame.interior
    val backgroundAt = { x: Int, y: Int ->
        mask.surface?.argbAt(x - mask.left, y - mask.top) ?: paper
    }
    val mark = BooleanArray(width * height)
    for (y in 0 until height) {
        val row = y * width
        val pageY = frameMask.top + y
        for (x in 0 until width) {
            val index = row + x
            if (interior[index].toInt() == 0) continue
            val pageX = frameMask.left + x
            val pixel = image.get(pageX, pageY)
            val background = backgroundAt(pageX, pageY)
            if (Colors.distance(pixel, background) <= 48f) continue
            if (Colors.luminance(pixel) >= Colors.luminance(background) - 38f) continue
            if (Colors.distance(pixel, ink) >= Colors.distance(pixel, background) * 0.9f) continue
            mark[index] = true
        }
    }
    val seen = BooleanArray(width * height)
    val queue = IntArray(width * height)
    val component = IntArray(width * height)
    for (start in mark.indices) {
        if (!mark[start] || seen[start]) continue
        var head = 0
        var tail = 0
        queue[tail++] = start
        seen[start] = true
        while (head < tail) {
            val index = queue[head++]
            component[head - 1] = index
            val x = index % width
            val y = index / width
            if (x > 0 && mark[index - 1] && !seen[index - 1]) {
                seen[index - 1] = true
                queue[tail++] = index - 1
            }
            if (x + 1 < width && mark[index + 1] && !seen[index + 1]) {
                seen[index + 1] = true
                queue[tail++] = index + 1
            }
            if (y > 0 && mark[index - width] && !seen[index - width]) {
                seen[index - width] = true
                queue[tail++] = index - width
            }
            if (y + 1 < height && mark[index + width] && !seen[index + width]) {
                seen[index + width] = true
                queue[tail++] = index + width
            }
        }
        if (tail > 320) continue
        for (k in 0 until tail) {
            val index = component[k]
            val pageX = frameMask.left + index % width
            val pageY = frameMask.top + index / width
            image.set(pageX, pageY, backgroundAt(pageX, pageY))
        }
    }
}

/**
 * Removes the faint anti-aliased halo a flat bright bubble can leave around a glyph. Pixels
 * inside the text box that are in the mask or touch it, are still close to the paper colour,
 * and are nearly as bright as the paper are painted with the paper; a bubble outline or
 * artwork beside the lettering is left alone.
 */
internal fun cleanPaperHalo(image: ArgbImage, mask: TextMask, box: RectI) {
    if (mask.surfaceError > 18f) return
    val paper = mask.backgroundArgb
    val paperLum = Colors.luminance(paper)
    if (paperLum < 200f) return
    val left = maxOf(mask.left, box.left)
    val top = maxOf(mask.top, box.top)
    val right = minOf(mask.right, box.right)
    val bottom = minOf(mask.bottom, box.bottom)
    if (right <= left || bottom <= top) return
    val changes = ArrayList<Int>()
    for (y in top until bottom) {
        for (x in left until right) {
            val mx = x - mask.left
            val my = y - mask.top
            val inMask = mask.at(mx, my)
            if (!inMask) {
                val touches = (mx > 0 && mask.at(mx - 1, my)) ||
                    (mx + 1 < mask.width && mask.at(mx + 1, my)) ||
                    (my > 0 && mask.at(mx, my - 1)) ||
                    (my + 1 < mask.height && mask.at(mx, my + 1))
                if (!touches) continue
            }
            val pixel = image.get(x, y)
            if (Colors.luminance(pixel) < paperLum - 40f) continue
            if (Colors.distance(pixel, paper) > 52f) continue
            changes.add(y * image.width + x)
        }
    }
    for (index in changes) image.set(index % image.width, index / image.width, paper)
}

