package com.manhwatranslate.pipeline

import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.layout.FaceCoverage
import com.manhwatranslate.core.model.PageProcessingResult
import com.manhwatranslate.core.model.PipelineProgress
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.pipeline.AreaReading
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.pipeline.TranslationPipeline
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.scan.ImageTiler
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.RegionTranslator
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import com.manhwatranslate.core.translate.mergeTranslations
import com.manhwatranslate.core.web.ChapterTranslationSession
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
) {

    private fun createPipeline(
        settings: AppSettings,
        translator: RegionTranslator = translator(settings),
    ): TranslationPipeline = TranslationPipeline(
        recognizer = recognizerResolver(settings),
        translationService = translator,
        measurer = measurer,
        compositor = compositor,
        backupRecognizer = backupRecognizer,
        textDetector = textDetector,
        backgroundFiller = backgroundFiller,
        colorizer = colorizeModel()?.let { com.manhwatranslate.core.colorize.ColorizeEngine(it) },
        faceCoverage = faceCoverage,
        overlapTranslationWithErase = !settings.provider.runsOnDevice,
    )

    suspend fun processPage(
        page: ArgbImage,
        settings: AppSettings,
        options: PipelineOptions = settings.toPipelineOptions().copy(maxTileHeight = tileHeightFor(page.height)),
        /**
         * The chapter's shared translator. The reader keeps several strips in flight, and one
         * session answers all of them with a single backend call and one running context; a
         * single-page flow leaves it null and builds its own per-page service.
         */
        chapter: ChapterTranslationSession? = null,
        onTranslating: suspend () -> Unit = {},
        onDetected: (List<TextRegion>) -> Unit = {},
        translationContext: TranslationContext? = null,
        onProgress: (PipelineProgress) -> Unit = {},
    ): PageProcessingResult {
        prepareModels(settings)
        val pipeline = createPipeline(settings, chapter ?: translator(settings))
        return pipeline.process(
            page = page,
            options = options,
            onTranslating = onTranslating,
            onDetected = onDetected,
            onProgress = onProgress,
            translationContext = translationContext,
        )
    }

    /** The translator the settings currently ask for, without any page attached to it. */
    fun translator(settings: AppSettings): RegionTranslator = TranslationService(
        providerResolver(settings),
        backups = backupsResolver(settings),
    )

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
        val service = TranslationService(
            providerResolver(settings),
            backups = backupsResolver(settings),
        )
        val options = settings.toPipelineOptions()
        val batch = service.translate(
            regions = result.regions,
            script = options.script,
            target = options.target,
            minLetterCount = options.minLetterCount,
        )
        val translations = mergeTranslations(result.translations, batch.translations)
        val image = recompose(result.cleanedImage, result.regions, translations, settings)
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
    ): ArgbImage = createPipeline(settings).recompose(cleaned, regions, translations, options)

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
    ): TranslationPipeline.PageRender =
        createPipeline(settings).render(cleaned, regions, translations, options)

    private fun tileHeightFor(height: Int): Int =
        minOf(ImageTiler.DEFAULT_MAX_TILE_HEIGHT, maxOf(600, height / 2))
}
