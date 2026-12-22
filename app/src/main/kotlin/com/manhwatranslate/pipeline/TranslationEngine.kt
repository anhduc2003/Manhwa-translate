package com.manhwatranslate.pipeline

import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FaceCoverage
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.model.ComicPagePlan
import com.manhwatranslate.core.model.PageProcessingResult
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.pipeline.AreaReading
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTiler
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.translate.DialogueRepairProvider
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationMemory
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import com.manhwatranslate.core.translate.mergeTranslations
import com.manhwatranslate.core.web.WebPipelineProfile
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.render.AndroidTextMeasurer

/**
 * Wires the platform pieces (on-device ONNX / ML Kit OCR, translation backend, Android text drawing)
 * into the core pipeline.
 */
class TranslationEngine(
    private val recognizerResolver: (AppSettings) -> TileRecognizer,
    private val measurer: AndroidTextMeasurer,
    private val compositor: PageCompositor,
    private val providerResolver: (AppSettings) -> TranslationProvider,
    private val backupsResolver: (AppSettings) -> List<TranslationProvider> = { emptyList() },
    private val backupRecognizer: TileRecognizer? = null,
    private val textDetector: TextDetector? = null,
    private val backgroundFiller: BackgroundFiller? = null,
    /**
     * What each lettering face can draw. The bundled faces are known to `:core`; this adds the font
     * library and a face the reader imported, so a translation is never drawn as a blank box.
     */
    private val faceCoverage: FaceCoverage = FaceCoverage.Bundled,
    /**
     * Colors a greyscale page after cleaning. Asked per page rather than captured once, because the
     * graph is unpacked from the APK's assets in the background: the first page after a cold start
     * may arrive before it is ready and is rendered as cleaned, and every page after that is
     * coloured with no prompt and no setting. Null keeps every page as cleaned.
     */
    private val colorizeModel: () -> com.manhwatranslate.core.colorize.ColorFieldModel? = { null },
    /**
     * Starts whatever fetches or setup the settings imply before a page runs. It must not block:
     * every graph the APK no longer carries has a bundled stand-in that answers this page.
     */
    private val prepareModels: (AppSettings) -> Unit = {},
    /**
     * Lines already translated this session, shared by every page and every re-translation. A
     * webtoon repeats its shouts and effects, so the second page of a chapter asks the backend for
     * far less than the first.
     */
    private val memory: TranslationMemory? = null,
) {

    private class CachedRender(
        val settings: AppSettings,
        val pipeline: TranslationPipeline,
        val options: PipelineOptions,
    )

    @Volatile
    private var cachedRender: CachedRender? = null

    /**
     * Pipeline and options used for layout and drawing only. Building a pipeline resolves the OCR
     * recognizer and translation provider, which a preview or a single-block re-plan never calls;
     * keeping the last one makes dragging a frame cheap instead of constructing those collaborators
     * and rebuilding the options on every pointer move.
     */
    private fun cachedRenderFor(settings: AppSettings): CachedRender {
        val cached = cachedRender
        if (cached != null && cached.settings === settings) return cached
        return CachedRender(settings, createPipeline(settings), settings.toPipelineOptions()).also {
            cachedRender = it
        }
    }

    private fun renderPipeline(settings: AppSettings): TranslationPipeline = cachedRenderFor(settings).pipeline

    private fun createPipeline(settings: AppSettings): TranslationPipeline {
        val provider = providerResolver(settings)
        return TranslationPipeline(
            recognizer = recognizerResolver(settings),
            translationService = TranslationService(
                provider,
                backups = backupsResolver(settings),
                memory = memory,
                memoryVariant = settings.translationVariant(),
                maxParallelBatches = settings.provider.parallelBatches,
                // A prompt-carrying backend can re-ask a line the quality gate refused; the
                // machine-translation APIs cannot, so they keep the deterministic cleanup only.
                repairer = provider as? DialogueRepairProvider,
            ),
            measurer = measurer,
            compositor = compositor,
            backupRecognizer = backupRecognizer,
            textDetector = textDetector,
            backgroundFiller = backgroundFiller,
            colorizer = colorizeModel()?.let { com.manhwatranslate.core.colorize.ColorizeEngine(it) },
            faceCoverage = faceCoverage,
            overlapTranslationWithErase = !settings.provider.runsOnDevice,
        )
    }

    suspend fun processPage(
        page: ArgbImage,
        settings: AppSettings,
        options: PipelineOptions = settings.toPipelineOptions().copy(maxTileHeight = tileHeightFor(page.height)),
        onTranslating: suspend () -> Unit = {},
        onDetected: (List<TextRegion>) -> Unit = {},
        translationContext: TranslationContext? = null,
        onProgress: (PipelineProgress) -> Unit = {},
    ): PageProcessingResult {
        prepareModels(settings)
        val pipeline = createPipeline(settings)
        return pipeline.process(
            page = page,
            options = options,
            onTranslating = onTranslating,
            onDetected = onDetected,
            onProgress = onProgress,
            translationContext = translationContext,
        )
    }

    /**
     * Starts whatever the page would load lazily before the first pixel arrives: the optional
     * graphs a cold start has to fetch, and whatever native state the recognizer opens on its
     * first tile. Safe to call as soon as the reader opens so the first strip does not pay for it.
     */
    fun prepare(settings: AppSettings) {
        prepareModels(settings)
        runCatching { recognizerResolver(settings).warmUp() }
    }

    /**
     * Fast webtoon profile for WebReader: preserves full bubble erasing, SFX filtering and layout,
     * while skipping expensive triple-angle OCR rotations and duplicate full-page ONNX heatmap
     * scanning unless the user explicitly requested maximum quality preset.
     */
    fun webOptions(settings: AppSettings, pageHeight: Int): PipelineOptions =
        WebPipelineProfile.options(settings.toPipelineOptions(), settings.translationSpeed, pageHeight)

    /**
     * Re-translates a finished page with the backend the user picked and draws it back over the
     * same erased artwork, which is how a page shows a readable translation immediately and a
     * better one as soon as the cloud model answers.
     */
    suspend fun refineTranslation(
        result: PageProcessingResult,
        settings: AppSettings,
    ): PageProcessingResult {
        if (result.regions.isEmpty()) return result
        val provider = providerResolver(settings)
        val service = TranslationService(
            provider,
            backups = backupsResolver(settings),
            memory = memory,
            memoryVariant = settings.translationVariant(),
            repairer = provider as? DialogueRepairProvider,
        )
        val options = settings.toPipelineOptions()
        val batch = service.translate(
            regions = result.regions,
            script = options.script,
            target = options.target,
            minLetterCount = options.minLetterCount,
            comicMode = result.comicPlan?.mode ?: options.comicMode,
        )
        val translations = mergeTranslations(result.translations, batch.translations)
        val image = recompose(
            cleaned = result.cleanedImage,
            regions = result.regions,
            translations = translations,
            settings = settings,
            comicPlan = result.comicPlan,
        )
        return result.copy(
            image = image,
            translations = translations,
            warnings = (result.warnings + batch.warnings).distinct(),
        )
    }

    suspend fun readArea(
        page: ArgbImage,
        area: RectI,
        settings: AppSettings,
    ): AreaReading {
        val rect = requireNotNull(area.clamped(page.width, page.height)) { "area lies outside the page" }
        val options = settings.toPipelineOptions().copy(maxTileHeight = tileHeightFor(rect.height))
        return createPipeline(settings).readArea(page, rect, options)
    }

    fun recompose(
        cleaned: ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        settings: AppSettings,
        options: PipelineOptions = settings.toPipelineOptions(),
        comicPlan: ComicPagePlan? = null,
    ): ArgbImage = createPipeline(settings).recompose(
        cleaned,
        regions,
        translations,
        if (comicPlan != null) options.copy(comicMode = comicPlan.mode) else options,
    )

    /**
     * The page image and the face each block on it was set in, from one layout pass. The editor
     * reads this to name the faces in its header without laying the page out a second time.
     */
    fun render(
        cleaned: ArgbImage,
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        settings: AppSettings,
        options: PipelineOptions = settings.toPipelineOptions(),
        comicPlan: ComicPagePlan? = null,
    ): TranslationPipeline.PageRender = renderPipeline(settings).render(
        cleaned,
        regions,
        translations,
        if (comicPlan != null) options.copy(comicMode = comicPlan.mode) else options,
    )

    /**
     * One block of a page, planned the way the page's own render plans it.
     *
     * The editor redraws a single block while the reader drags its frame; the page's lettering
     * size and weight come from the last full render so the block is drawn at the same size and
     * face it will have once the page is composed again.
     */
    fun planItem(
        cleaned: ArgbImage,
        region: TextRegion,
        translation: RegionTranslation?,
        settings: AppSettings,
        pageLetteringPx: Float?,
        pageStrokeRatio: Float?,
        forceRegionBoxContainer: Boolean = false,
    ): RenderItem? {
        val cached = cachedRenderFor(settings)
        val options = if (forceRegionBoxContainer) {
            cached.options.copy(forceRegionBoxContainer = true)
        } else {
            cached.options
        }
        return cached.pipeline.planItem(
            cleaned = cleaned,
            region = region,
            translation = translation,
            options = options,
            pageLetteringPx = pageLetteringPx,
            pageStrokeRatio = pageStrokeRatio,
        )
    }

    /** Draws one planned block onto a bitmap the caller already holds. */
    fun drawOnto(
        bitmap: android.graphics.Bitmap,
        page: ArgbImage,
        item: RenderItem,
        originX: Int = 0,
        originY: Int = 0,
        clipLeft: Int = 0,
        clipTop: Int = 0,
        clipWidth: Int = bitmap.width,
        clipHeight: Int = bitmap.height,
    ) {
        (compositor as? com.manhwatranslate.render.CanvasPageCompositor)?.drawOnto(
            bitmap,
            page,
            item,
            originX,
            originY,
            clipLeft,
            clipTop,
            clipWidth,
            clipHeight,
        )
    }

    /** Draws several planned blocks in order onto one bitmap. */
    fun drawItemsOnto(
        bitmap: android.graphics.Bitmap,
        page: ArgbImage,
        items: List<RenderItem>,
        originX: Int = 0,
        originY: Int = 0,
        clipLeft: Int = 0,
        clipTop: Int = 0,
        clipWidth: Int = bitmap.width,
        clipHeight: Int = bitmap.height,
    ) {
        (compositor as? com.manhwatranslate.render.CanvasPageCompositor)?.drawItemsOnto(
            bitmap,
            page,
            items,
            originX,
            originY,
            clipLeft,
            clipTop,
            clipWidth,
            clipHeight,
        )
    }

    /**
     * The block a region's text lays out to under [settings], for the editor's frame tools.
     *
     * The editor needs the height a block takes at the width the reader just dragged, so the frame
     * can grow to hold it instead of letting the text spill out of the frame.
     */
    fun layoutFor(
        region: TextRegion,
        text: String,
        settings: AppSettings,
        cleaned: ArgbImage? = null,
        pageLetteringPx: Float? = null,
        pageStrokeRatio: Float? = null,
        forceRegionBoxContainer: Boolean = false,
    ): TextLayout {
        val cached = cachedRenderFor(settings)
        val options = if (forceRegionBoxContainer) {
            cached.options.copy(forceRegionBoxContainer = true)
        } else {
            cached.options
        }
        return cached.pipeline.layoutFor(
            region = region,
            text = text,
            options = options,
            cleaned = cleaned,
            pageLetteringPx = pageLetteringPx,
            pageStrokeRatio = pageStrokeRatio,
        )
    }

    private fun tileHeightFor(height: Int): Int =
        minOf(ImageTiler.DEFAULT_MAX_TILE_HEIGHT, maxOf(600, height / 2))
}
