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
import com.manhwatranslate.translate.LocalLlmTranslationProvider
import com.manhwatranslate.translate.MlKitTranslationProvider
import com.manhwatranslate.translate.ModelDownloader
import com.manhwatranslate.translate.ModelDownloadManager
import com.manhwatranslate.translate.MyMemoryTranslationProvider
import com.manhwatranslate.translate.OnnxNmtModelStore
import com.manhwatranslate.translate.OnnxNmtTranslationProvider
import com.manhwatranslate.translate.OpenAiTranslationProvider
import com.manhwatranslate.core.model.OcrProviderType
import com.manhwatranslate.core.pipeline.TileRecognizer
import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.vision.ColorizeModelStore
import com.manhwatranslate.vision.MlKitTextRecognizer
import com.manhwatranslate.vision.OnnxAccelerator
import com.manhwatranslate.vision.OnnxBackgroundFiller
import com.manhwatranslate.vision.OnnxOcrModelStore
import com.manhwatranslate.vision.OnnxPaddleOcrRecognizer
import com.manhwatranslate.vision.OnnxTextDetector
import com.manhwatranslate.vision.OptionalModelStore
import com.manhwatranslate.web.AdBlocker
import com.manhwatranslate.vision.PaddleOcrRecognizer

class AppContainer(context: Context) {

    private val appContext = context.applicationContext

    /** App-wide scope so a model download keeps going if the user leaves the settings screen. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val modelDownloader = ModelDownloader(appContext, ModelDownloader.client())

    val settingsRepository = SettingsRepository(appContext)

    /** One download for the whole app, so leaving the settings screen does not lose it. */
    val modelDownloadManager = ModelDownloadManager(
        scope = appScope,
        download = { url, onProgress -> modelDownloader.download(url, onProgress) },
        persist = { model ->
            // Downloading a GGUF is a request to translate with it: leaving the backend on an
            // online provider made a finished download look like nothing happened at all.
            settingsRepository.update {
                it.copy(
                    localLlmModelPath = model.path,
                    localLlmModelName = model.name,
                    provider = TranslationProviderType.LOCAL_LLM,
                )
            }
        },
        discard = { url -> modelDownloader.discardPartial(url) },
    )
    val secretsStore = SecretsStore(appContext)
    val imageStore = ImageStore(appContext)
    val projectStore = ProjectStore(appContext, imageStore)
    val fontStore = FontStore(appContext)
    val measurer = AndroidTextMeasurer(appContext.assets)

    val onnxAccelerator = OnnxAccelerator()
    val optionalModelStore = OptionalModelStore(appContext)
    val onnxTextDetector = OnnxTextDetector(appContext, onnxAccelerator, models = optionalModelStore)
    val onnxBackgroundFiller = OnnxBackgroundFiller(appContext, onnxAccelerator, models = optionalModelStore)
    val onnxOcrModelStore = OnnxOcrModelStore(appContext)
    val colorizeModelStore = ColorizeModelStore(appContext)

    /**
     * The colorization graph, fetched in the background at startup.
     *
     * The graph is 66 MB and most pages never ask for colour, so it is not in the APK: the store
     * fetches it from this repository's model release once per install, and every grayscale page
     * after that is coloured with no prompt and no setting. A page rendered while the fetch is still
     * running stays grey, and a fetch that fails to verify leaves colorize out rather than failing
     * the page.
     */
    @Volatile
    private var colorizeModel: com.manhwatranslate.core.colorize.ColorFieldModel? = null
    val onnxNmtModelStore = OnnxNmtModelStore(appContext)
    @Volatile
    private var latestSettings: AppSettings = AppSettings()

    init {
        appScope.launch {
            val customTypeface = withContext(Dispatchers.IO) { fontStore.loadTypeface() }
            if (customTypeface != null) measurer.setCustomTypeface(customTypeface)
        }
        appScope.launch {
            val file = colorizeModelStore.ensure() ?: return@launch
            colorizeModel = withContext(Dispatchers.IO) {
                runCatching { com.manhwatranslate.vision.OnnxColorizerModel(file) }.getOrNull()
            }
        }
        // The reader can pick any face from the bundled pack; load it once so a page never
        // redraws with a different lettering than the one chosen in the settings.
        appScope.launch {
            settingsRepository.settings.collect { settings ->
                latestSettings = settings
                onnxAccelerator.mode = settings.accelerationMode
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
    val onnxPaddleRecognizer = OnnxPaddleOcrRecognizer(
        context = appContext,
        accelerator = onnxAccelerator,
        modelStore = onnxOcrModelStore,
        fallbackDetector = onnxTextDetector,
        settingsProvider = { latestSettings },
    )

    fun recognizerFor(settings: AppSettings): TileRecognizer = when (settings.ocrProvider) {
        OcrProviderType.ML_KIT -> mlKitRecognizer
        OcrProviderType.PADDLE_ONNX -> onnxPaddleRecognizer
        OcrProviderType.PADDLE_OCR -> PaddleOcrRecognizer(
            serverUrl = settings.paddleOcrUrl,
            token = settings.paddleOcrToken,
        )
    }
    val onDeviceTranslator = MlKitTranslationProvider()
    private val localLlmLock = Any()
    private var cachedLocalLlm: LocalLlmTranslationProvider? = null
    private val onnxNmtLock = Any()
    private var cachedOnnxNmt: OnnxNmtTranslationProvider? = null

    private fun localLlmFor(modelPath: String): LocalLlmTranslationProvider = synchronized(localLlmLock) {
        val existing = cachedLocalLlm
        if (existing != null && existing.modelPath == modelPath) return existing
        existing?.close()
        return LocalLlmTranslationProvider(
            modelPath = modelPath,
            context = appContext,
            tuningProvider = { latestSettings.toTranslationTuning() },
            accelerationModeProvider = { latestSettings.accelerationMode },
            gpuLayersProvider = { latestSettings.llmGpuLayers },
        ).also { cachedLocalLlm = it }
    }

    val aiAssistantService = com.manhwatranslate.ai.AiAssistantService(
        localLlmResolver = { localLlmFor(latestSettings.localLlmModelPath) },
    )

    fun hardwareProfileSummary(): String =
        com.manhwatranslate.ai.DeviceHardwareProfiler.profile(appContext).summary()

    private fun onnxNmtFor(packId: String): OnnxNmtTranslationProvider = synchronized(onnxNmtLock) {
        val existing = cachedOnnxNmt
        if (existing != null && existing.packId == packId) return existing
        existing?.close()
        return OnnxNmtTranslationProvider(
            packId = packId,
            modelStore = onnxNmtModelStore,
            accelerator = onnxAccelerator,
            tuningProvider = { latestSettings.toTranslationTuning() },
        ).also { cachedOnnxNmt = it }
    }

    /**
     * Which glyphs each lettering face can draw, read from the bundled assets once per face. The
     * eight faces the renderer chooses between are compiled into `:core`; this covers the font
     * library and a face the reader imported, so a translation never draws a blank box.
     */
    val faceCoverage = com.manhwatranslate.core.layout.FaceCoverage.of { path ->
        runCatching { appContext.assets.open(path).use { it.readBytes() } }.getOrNull()
    }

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
    )

    /** One fetch per graph per run, so a queue of pages does not queue a download each. */
    private val warmedModels = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * Starts the fetch for the graphs the APK no longer carries, on the first page that would have
     * used one. Both have a bundled stand-in that answers the page in hand, so nothing here blocks
     * and nothing waits: the fetch runs behind the translation and the next page opens with the
     * larger graph.
     */
    private fun warmOptionalModels(settings: AppSettings) {
        val wanted = buildList {
            if (settings.useTextDetector) add(OptionalModelStore.Model.COMIC_DETECTOR)
            // Only AUTO may reach for the neural fill, and MODEL always does; a pinned geometric
            // mode never opens it, so it does not pay for it.
            if (settings.eraseMode == EraseMode.AUTO || settings.eraseMode == EraseMode.MODEL) {
                add(OptionalModelStore.Model.MIGAN)
            }
        }
        for (model in wanted) {
            if (optionalModelStore.cached(model) != null) continue
            if (!warmedModels.add(model.name)) continue
            appScope.launch { optionalModelStore.ensure(model) }
        }
    }

    fun providerFor(settings: AppSettings): TranslationProvider = when (settings.provider) {
        // The NMT and LLM backends already take the tuning (comic style, custom prompt, glossary,
        // uncensored) and localize their own output. The plain machine-translation APIs (Google
        // Cloud, DeepL) and the keyless sources have no prompt, so their output is localized here.
        TranslationProviderType.FREE_AUTO -> localized(FreeProviders.chain(settings.libreTranslateUrl), settings)
        TranslationProviderType.ON_DEVICE -> localized(onDeviceTranslator, settings)
        TranslationProviderType.ONNX_NMT -> {
            val base = onnxNmtFor(settings.onnxNmtPackId)
            if (settings.hybridNmtLlmEdit && settings.localLlmModelPath.isNotBlank()) {
                com.manhwatranslate.translate.HybridNmtLlmProvider(
                    onnxNmt = base,
                    localLlm = localLlmFor(settings.localLlmModelPath),
                )
            } else {
                base
            }
        }
        TranslationProviderType.LOCAL_LLM -> localLlmFor(settings.localLlmModelPath)
        TranslationProviderType.GOOGLE_FREE -> localized(GoogleFreeTranslationProvider(), settings)
        TranslationProviderType.MYMEMORY -> localized(MyMemoryTranslationProvider(), settings)
        TranslationProviderType.LIBRE_TRANSLATE -> localized(LibreTranslateProvider(settings.libreTranslateUrl), settings)
        TranslationProviderType.GOOGLE_CLOUD -> localized(
            GoogleCloudTranslationProvider(requireKey(settings.provider)),
            settings,
        )
        TranslationProviderType.DEEPL -> localized(
            DeepLTranslationProvider(apiKey = requireKey(settings.provider), pro = settings.deeplPro),
            settings,
        )
        TranslationProviderType.OPENAI_COMPATIBLE -> OpenAiTranslationProvider(
            baseUrl = settings.openAiBaseUrl,
            apiKey = requireKey(settings.provider),
            model = settings.openAiModel,
            tuning = settings.toTranslationTuning(),
        )
        TranslationProviderType.GEMINI -> GeminiTranslationProvider(
            apiKey = requireKey(settings.provider),
            model = settings.geminiModel,
            tuning = settings.toTranslationTuning(),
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
    private fun backupsFor(settings: AppSettings): List<TranslationProvider> = when {
        settings.provider == TranslationProviderType.ON_DEVICE -> emptyList()
        settings.provider == TranslationProviderType.ONNX_NMT -> emptyList()
        settings.provider == TranslationProviderType.LOCAL_LLM -> emptyList()
        settings.provider == TranslationProviderType.FREE_AUTO -> listOf(localized(onDeviceTranslator, settings))
        else -> listOf(
            localized(FreeProviders.chain(settings.libreTranslateUrl), settings),
            localized(onDeviceTranslator, settings),
        )
    }

    private fun requireKey(provider: TranslationProviderType): String =
        secretsStore.apiKey(provider)
}
