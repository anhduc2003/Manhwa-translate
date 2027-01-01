package com.manhwatranslate.di

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.data.FontStore
import com.manhwatranslate.data.ImageStore
import com.manhwatranslate.data.ProjectStore
import com.manhwatranslate.data.SecretsStore
import com.manhwatranslate.data.SettingsRepository
import com.manhwatranslate.data.WebChapterStore
import com.manhwatranslate.pipeline.TranslationEngine
import com.manhwatranslate.render.AndroidTextMeasurer
import com.manhwatranslate.render.CanvasPageCompositor
import com.manhwatranslate.translate.DeepLTranslationProvider
import com.manhwatranslate.translate.FreeProviders
import com.manhwatranslate.translate.GeminiTranslationProvider
import com.manhwatranslate.translate.GoogleCloudTranslationProvider
import com.manhwatranslate.translate.GoogleFreeTranslationProvider
import com.manhwatranslate.translate.LibreTranslateProvider
import com.manhwatranslate.translate.LocalizedTranslationProvider
import com.manhwatranslate.translate.MlKitTranslationProvider
import com.manhwatranslate.translate.MyMemoryTranslationProvider
import com.manhwatranslate.translate.OpenAiTranslationProvider
import com.manhwatranslate.core.model.OcrProviderType
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.vision.ColorizeModelStore
import com.manhwatranslate.vision.MlKitTextRecognizer
import com.manhwatranslate.vision.OnnxAccelerator
import com.manhwatranslate.vision.LamaBackgroundFiller
import com.manhwatranslate.vision.OnnxBackgroundFiller
import com.manhwatranslate.vision.EasyOcrModelStore
import com.manhwatranslate.vision.EasyOcrRecognizer
import com.manhwatranslate.vision.OnnxTextDetector
import com.manhwatranslate.vision.OptionalModelStore
import com.manhwatranslate.jcc.JccMetaRepository
import com.manhwatranslate.jcc.JccTextTranslator
import com.manhwatranslate.update.UpdateChecker
import com.manhwatranslate.update.UpdateDownloader
import com.manhwatranslate.update.UpdateRepository
import com.manhwatranslate.web.AdBlocker

class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    /** App-wide scope for work that outlives one screen (fonts, colour, warm-ups). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val settingsRepository = SettingsRepository(appContext)

    /** Golden Spatula meta assistant: bundled seed, automatic live refresh and on-demand tips. */
    val jccMetaRepository by lazy { JccMetaRepository(appContext, appScope) }
    val jccTextTranslator = JccTextTranslator(this)

    /** Checks GitHub for a newer release, downloads its APK and hands it to the system installer. */
    val updateRepository = UpdateRepository(
        context = appContext,
        checker = UpdateChecker(currentVersionName = com.manhwatranslate.BuildConfig.VERSION_NAME),
        downloader = UpdateDownloader(appContext),
        scope = appScope,
    )

    val secretsStore = SecretsStore(appContext)
    val imageStore = ImageStore(appContext)
    val projectStore = ProjectStore(appContext, imageStore)
    val webChapterStore = WebChapterStore(appContext)
    val fontStore = FontStore(appContext)
    val measurer = AndroidTextMeasurer(appContext.assets)

    val onnxAccelerator = OnnxAccelerator()
    val optionalModelStore = OptionalModelStore(appContext)
    val onnxTextDetector = OnnxTextDetector(appContext, onnxAccelerator, models = optionalModelStore)
    private val fillNetFiller = OnnxBackgroundFiller(appContext, onnxAccelerator, models = optionalModelStore)
    val onnxBackgroundFiller = LamaBackgroundFiller(
        onnxAccelerator,
        models = optionalModelStore,
        fallback = fillNetFiller,
    )
    val easyOcrModelStore = EasyOcrModelStore(appContext)
    val colorizeModelStore = ColorizeModelStore(appContext)

    /**
     * The colorization graph, fetched only when the reader turns manga colouring on.
     *
     * The graph is 66 MB and most pages never ask for colour, so it is not in the APK: the store
     * fetches it from this repository's model release once the setting is enabled. A page rendered
     * while the fetch is still running stays in its original tone, and a fetch that fails to verify
     * leaves colorize out rather than failing the page.
     */
    @Volatile
    private var colorizeModel: com.manhwatranslate.core.colorize.ColorFieldModel? = null
    private var colorizeRequested = false
    @Volatile
    private var latestSettings: AppSettings = AppSettings()

    init {
        appScope.launch {
            val customTypeface = withContext(Dispatchers.IO) { fontStore.loadTypeface() }
            if (customTypeface != null) measurer.setCustomTypeface(customTypeface)
        }
        // The 66 MB colorizer is not fetched until the reader explicitly asks for a manga page
        // to be coloured. It used to download on every install and recolor the first grayscale
        // page that arrived, which is the opposite of keeping a manga's ink untouched.
        // The reader can pick any face from the bundled pack; load it once so a page never
        // redraws with a different lettering than the one chosen in the settings.
        appScope.launch {
            settingsRepository.settings.collect { settings ->
                latestSettings = settings
                onnxAccelerator.mode = settings.accelerationMode
                if (settings.colorizeManga && !colorizeRequested && colorizeModel == null) {
                    colorizeRequested = true
                    appScope.launch {
                        val file = withContext(Dispatchers.IO) { colorizeModelStore.ensure() } ?: return@launch
                        colorizeModel = withContext(Dispatchers.IO) {
                            runCatching { com.manhwatranslate.vision.OnnxColorizerModel(file) }.getOrNull()
                        }
                    }
                }
                val file = settings.bundledFont.takeIf { it.isNotBlank() }
                val typeface = withContext(Dispatchers.IO) {
                    file?.let {
                        runCatching {
                            android.graphics.Typeface.createFromAsset(
                                appContext.assets,
                                "${com.manhwatranslate.core.layout.FontLibrary.ASSET_DIR}/$it",
                            )
                        }.getOrNull()
                    }
                }
                measurer.setBundledTypeface(typeface)
            }
        }
    }
    val compositor = CanvasPageCompositor(measurer)
    val adBlocker = AdBlocker.fromAssets(appContext)
    val mlKitRecognizer = MlKitTextRecognizer()
    val easyOcrRecognizer = EasyOcrRecognizer(
        context = appContext,
        accelerator = onnxAccelerator,
        modelStore = easyOcrModelStore,
        fallbackDetector = onnxTextDetector,
        settingsProvider = { latestSettings },
    )

    fun recognizerFor(settings: AppSettings): TileRecognizer = when (settings.ocrProvider) {
        OcrProviderType.ML_KIT -> mlKitRecognizer
        OcrProviderType.EASY_OCR -> easyOcrRecognizer
    }
    /** One ML Kit client per page language: the downloaded pack is reused per language. */
    private val mlKitTranslators = java.util.concurrent.ConcurrentHashMap<com.manhwatranslate.core.model.SourceLanguage, MlKitTranslationProvider>()

    val aiAssistantService = com.manhwatranslate.ai.AiAssistantService()

    fun hardwareProfileSummary(): String =
        com.manhwatranslate.ai.DeviceHardwareProfiler.profile(appContext).summary()

    val faceCoverage = com.manhwatranslate.core.layout.FaceCoverage.of { path ->
        runCatching { appContext.assets.open(path).use { it.readBytes() } }.getOrNull()
    }

    /** Survives pages, screens and provider rebuilds for the life of the process. */
    val translationMemory = com.manhwatranslate.core.translate.TranslationMemory()

    val engine = TranslationEngine(
        faceCoverage = faceCoverage,
        recognizerResolver = { settings -> recognizerFor(settings) },
        measurer = measurer,
        compositor = compositor,
        backupRecognizer = mlKitRecognizer,
        textDetector = onnxTextDetector,
        backgroundFiller = onnxBackgroundFiller,
        prepareModels = { settings -> warmOptionalModels(settings) },
        colorizeModel = { colorizeModel },
        providerResolver = { settings -> providerFor(settings) },
        backupsResolver = { settings -> backupsFor(settings) },
        memory = translationMemory,
    )

    /** One fetch per graph per run, so a queue of pages does not queue a download each. */
    private val warmedModels = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Starts the fetch for the graphs the APK no longer carries, on the first page that would have
     * used one. Every graph has a bundled stand-in that answers the page in hand, so nothing here
     * blocks and nothing waits: the fetch runs behind the translation and the next page opens with
     * the larger graph.
     */
    private fun warmOptionalModels(settings: AppSettings) {
        val wanted = buildList {
            if (settings.useTextDetector) add(OptionalModelStore.Model.COMIC_DETECTOR)
            // Only AUTO may reach for the neural fill, and MODEL always does; a pinned geometric
            // mode never opens it, so it does not pay for it.
            // LaMa is bundled in the APK and unpacked once into app files, so the model can be
            // opened from a file instead of holding a second 104 MB copy on the Java heap.
            if (settings.eraseMode == EraseMode.AUTO || settings.eraseMode == EraseMode.MODEL) {
                add(OptionalModelStore.Model.LAMA)
            }
        }
        for (model in wanted) {
            if (optionalModelStore.cached(model) != null) continue
            if (!warmedModels.add(model.name)) continue
            appScope.launch { optionalModelStore.ensure(model) }
        }
    }

    fun providerFor(settings: AppSettings): TranslationProvider = when (settings.provider) {
        // The prompt-carrying backends localize their own output. The plain machine-translation
        // APIs (Google Cloud, DeepL) and the keyless sources have no prompt, so their output is
        // localized here.
        TranslationProviderType.FREE_AUTO -> localized(
            FreeProviders.chain(settings.libreTranslateUrl, settings.sourceLanguage),
            settings,
        )
        TranslationProviderType.ON_DEVICE -> localized(mlKitFor(settings), settings)
        TranslationProviderType.GOOGLE_FREE -> localized(GoogleFreeTranslationProvider(settings.sourceLanguage), settings)
        TranslationProviderType.MYMEMORY -> localized(MyMemoryTranslationProvider(settings.sourceLanguage), settings)
        TranslationProviderType.LIBRE_TRANSLATE -> localized(
            LibreTranslateProvider(settings.libreTranslateUrl, settings.sourceLanguage),
            settings,
        )
        TranslationProviderType.GOOGLE_CLOUD -> localized(
            GoogleCloudTranslationProvider(requireKey(settings.provider), settings.sourceLanguage),
            settings,
        )
        TranslationProviderType.DEEPL -> localized(
            DeepLTranslationProvider(
                apiKey = requireKey(settings.provider),
                pro = settings.deeplPro,
                source = settings.sourceLanguage,
            ),
            settings,
        )
        TranslationProviderType.OPENAI_COMPATIBLE -> OpenAiTranslationProvider(
            baseUrl = settings.openAiBaseUrl,
            apiKey = requireKey(settings.provider),
            model = settings.openAiModel,
            tuning = settings.toTranslationTuning(),
            source = settings.sourceLanguage,
        )
        TranslationProviderType.GEMINI -> GeminiTranslationProvider(
            apiKey = requireKey(settings.provider),
            model = settings.geminiModel,
            tuning = settings.toTranslationTuning(),
            source = settings.sourceLanguage,
        )
    }

    /** Applies the user's AI-dịch tuning (glossary, comic style, uncensored) on top of a backend. */
    private fun localized(
        provider: TranslationProvider,
        settings: AppSettings,
    ): TranslationProvider = LocalizedTranslationProvider(provider, settings.toTranslationTuning())

    /**
     * What picks up a batch the chosen backend refused: the keyless sources first, because they
     * read better than the on-device model, and the on-device model last because it always
     * answers, offline included. Automatic mode already runs the free sources, so only the
     * on-device model is left behind it.
     */
    fun backupsFor(settings: AppSettings): List<TranslationProvider> = when {
        settings.provider == TranslationProviderType.ON_DEVICE -> emptyList()
        settings.provider == TranslationProviderType.FREE_AUTO -> listOf(localized(mlKitFor(settings), settings))
        else -> listOf(
            localized(FreeProviders.chain(settings.libreTranslateUrl, settings.sourceLanguage), settings),
            localized(mlKitFor(settings), settings),
        )
    }

    /**
     * The on-device model is built per settings because the language on the page changes which
     * ML Kit model it opens; the instance keeps its downloaded language packs either way.
     */
    private fun mlKitFor(settings: AppSettings): TranslationProvider =
        mlKitTranslators.getOrPut(settings.sourceLanguage) {
            MlKitTranslationProvider(settings.sourceLanguage)
        }

    private fun requireKey(provider: TranslationProviderType): String =
        secretsStore.apiKey(provider)
}
