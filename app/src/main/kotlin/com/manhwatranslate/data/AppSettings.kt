package com.manhwatranslate.data

import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.layout.FontLibrary
import com.manhwatranslate.core.layout.FontMode
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.scan.SfxSensitivity
import com.manhwatranslate.core.model.AccelerationMode
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.ThemeMode
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.OcrProviderType
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.core.model.TranslationSpeedPreset
import com.manhwatranslate.core.model.TranslationTuning
import com.manhwatranslate.core.pipeline.PipelineOptions
import com.manhwatranslate.core.web.WebAutoSkill
import com.manhwatranslate.core.render.RenderStyle
import kotlinx.serialization.Serializable

@Serializable
data class AppSettings(
    /** Manhwa/webtoon or Japanese manga; persisted so the reader can switch at any time. */
    val comicMode: ComicMode = ComicMode.MANHWA,
    /** Whether the page may choose its own kind; a concrete value pins the mode. */
    val comicModePreference: ComicModePreference = ComicModePreference.AUTO,
    /**
     * Light, dark or follow the phone. Dark is the default and also what an older settings blob
     * decodes to, since the field did not exist when those were written.
     */
    val themeMode: ThemeMode = ThemeMode.DARK,
    /** Lets the colorizer run on a manga page; off by default so the ink stays black and white. */
    val colorizeManga: Boolean = false,
    /** Translates lettering classified as a sound effect; off keeps those effects as artwork. */
    val translateSfx: Boolean = false,
    val sourceScript: SourceScript = SourceScript.AUTO,
    /**
     * The language printed on the page. Auto reads it from the script and, for a Latin page, from
     * the words themselves — a Spanish or Indonesian manhwa used to be announced as English.
     */
    val sourceLanguage: SourceLanguage = SourceLanguage.AUTO,
    /** The source each mode remembers, so switching does not throw away the other mode's pick. */
    val manhwaSourceLanguage: SourceLanguage = ComicMode.MANHWA.defaultSourceLanguage,
    val mangaSourceLanguage: SourceLanguage = ComicMode.MANGA.defaultSourceLanguage,
    val target: TranslationLanguage = TranslationLanguage.VIETNAMESE,
    val provider: TranslationProviderType = TranslationProviderType.FREE_AUTO,
    val openAiBaseUrl: String = "https://api.openai.com/v1",
    val openAiModel: String = "gpt-4o-mini",
    val geminiModel: String = "gemini-2.0-flash",
    val deeplPro: Boolean = false,
    val eraseMode: EraseMode = EraseMode.AUTO,
    val fontMode: FontMode = FontMode.AUTO,
    val fontWeight: FontWeightLevel? = null,
    val autoSizeFromOriginal: Boolean = true,
    val customFontName: String = "",
    /** File name inside the bundled pack, used when the reader picks one of the shipped faces. */
    val bundledFont: String = "",
    val sfxSensitivity: SfxSensitivity = SfxSensitivity.LOW,
    val matchBackgroundColor: Boolean = true,
    val autoContrast: Boolean = true,
    val textColor: Int = 0xFF101010.toInt(),
    val textSizeScale: Float = 1f,
    val minTextSizePx: Float = 11f,
    val maxTextSizePx: Float = 96f,
    val strokeWidthFactor: Float = 0.09f,
    val lineSpacing: Float = 1.12f,
    val maxLines: Int = 8,
    val boxExpansion: Float = 1.15f,
    val maxPagePixels: Int = 24_000_000,
    val ocrProvider: OcrProviderType = OcrProviderType.ML_KIT,
    val webBlockAds: Boolean = true,
    val webBlockerSources: Set<String> = setOf("builtin", "easylist", "easyprivacy", "peterlowe"),
    val webAutoTranslate: Boolean = true,
    /** Names of the web auto skills the reader has left enabled. */
    val webAutoSkills: Set<String> = WebAutoSkill.entries.map { it.name }.toSet(),
    val webReaderMode: Boolean = true,
    val webDesktopMode: Boolean = false,
    val webKeepAwake: Boolean = true,
    /** Offers to translate the following chapter in the background once this one finishes. */
    val webPrefetchNextChapter: Boolean = true,
    val libreTranslateUrl: String = "",
    val paddleOcrUrl: String = "http://192.168.1.10:8866",
    val paddleOcrToken: String = "",
    val useTextDetector: Boolean = true,
    val accelerationMode: AccelerationMode = AccelerationMode.AUTO,
    val onnxOcrPackId: String = "small",
    val onnxOcrDetPath: String = "",
    val onnxOcrRecPath: String = "",
    val onnxOcrDictPath: String = "",
    val translationSpeed: TranslationSpeedPreset = TranslationSpeedPreset.BALANCED,
    val comicStyle: ComicTranslationStyle = ComicTranslationStyle.NATURAL_CASUAL,
    val uncensoredTranslation: Boolean = false,
    val customTranslationPrompt: String = "",
    val translationGlossary: String = "",
    val llmTemperature: Float = 0.22f,
    val keepOriginalOnFailure: Boolean = true,
    val aiAssistantPresetId: String = "kilo_free",
    val aiAssistantBaseUrl: String = "https://api.kilo.ai/api/gateway",
    val aiAssistantModel: String = "kilo-auto/free",
    val aiAssistantAutoExecute: Boolean = true,
    val aiAssistantHybridInstant: Boolean = true,
    val aiAssistantDeepThinking: Boolean = true,
) {
    /**
     * Switches the reading model and restores the source that mode last used. The two modes keep
     * independent choices: a Spanish webtoon opened in Manhwa does not make a Japanese manga page
     * be read as Spanish after switching, and switching back restores the Spanish pick.
     */
    fun switchComicMode(mode: ComicMode): AppSettings {
        if (mode == comicMode) return this
        val saved = when (comicMode) {
            ComicMode.MANHWA -> copy(manhwaSourceLanguage = sourceLanguage)
            ComicMode.MANGA -> copy(mangaSourceLanguage = sourceLanguage)
        }
        val source = when (mode) {
            ComicMode.MANHWA -> saved.manhwaSourceLanguage
            ComicMode.MANGA -> saved.mangaSourceLanguage
        }
        return saved.copy(
            comicMode = mode,
            comicModePreference = mode.fixedPreference(),
            sourceLanguage = source,
            sourceScript = source.script,
        )
    }

    /** Switches between automatic page detection and one of the two concrete modes. */
    fun withComicModePreference(preference: ComicModePreference): AppSettings {
        val fixed = preference.fixedMode ?: return copy(
            comicModePreference = preference,
            // The concrete mode pinned the source script to Japanese when it was picked. Leaving
            // that hint in place would make the detector treat every AUTO page as manga, so the
            // release also releases the language the mode switch derived.
            sourceLanguage = SourceLanguage.AUTO,
            sourceScript = SourceScript.AUTO,
        )
        return switchComicMode(fixed).copy(comicModePreference = preference)
    }

    fun withSourceLanguage(language: SourceLanguage): AppSettings = copy(
        sourceLanguage = language,
        sourceScript = language.script,
        manhwaSourceLanguage = if (comicMode == ComicMode.MANHWA) language else manhwaSourceLanguage,
        mangaSourceLanguage = if (comicMode == ComicMode.MANGA) language else mangaSourceLanguage,
    )

    fun toTranslationTuning(): TranslationTuning = TranslationTuning(
        speedPreset = translationSpeed,
        comicStyle = comicStyle,
        comicMode = comicMode,
        uncensored = uncensoredTranslation,
        customPrompt = customTranslationPrompt,
        glossaryRules = translationGlossary,
        llmTemperature = llmTemperature,
    )

    /**
     * Fingerprint of everything that can change a line's wording. The translation memory stores it
     * with each remembered line, so switching backend, model or prompt misses the old answers.
     */
    fun translationVariant(): String = buildString {
        append(provider.name).append('|').append(target.name).append('|')
        append(sourceLanguage.name).append('|').append(sourceScript.name).append('|')
        append(openAiBaseUrl).append('|').append(openAiModel).append('|').append(geminiModel).append('|')
        append(deeplPro).append('|').append(libreTranslateUrl).append('|')
        append(toTranslationTuning())
    }

    fun toRenderStyle(): RenderStyle = RenderStyle(
        fontMode = fontMode,
        fontWeightOverride = fontWeight,
        autoSizeFromOriginal = autoSizeFromOriginal,
        autoContrast = autoContrast,
        textColor = textColor,
        // The ring is a separation device, not a decoration: the palette drops it where it would
        // not show (the ink's own colour, or the paper's), so its colour is the light default.
        strokeColor = 0xFFFFFFFF.toInt(),
        strokeWidthFactor = strokeWidthFactor,
        shadowEnabled = true,
        minTextSizePx = minTextSizePx,
        maxTextSizePx = maxTextSizePx,
        lineSpacing = lineSpacing,
        maxLines = maxLines,
        textSizeScale = textSizeScale,
        // The reader's own pick has no family of its own, so the pipeline is told which file it is.
        facePath = FontLibrary.face(bundledFont.takeIf { fontMode == FontMode.CUSTOM }.orEmpty())?.assetPath,
    )

    /**
     * Reading effort follows the speed preset: Nhanh spends one straight pass, Cân bằng adds the
     * slanted re-reads and the missed-text detector, Chuẩn sâu forces the detector on. Before this
     * the preset only changed the web reader, so choosing it in the settings sheet looked broken
     * when translating an image.
     */
    fun toPipelineOptions(): PipelineOptions =
        com.manhwatranslate.core.pipeline.SpeedProfile.options(pipelineOptions(), translationSpeed)

    private fun pipelineOptions(): PipelineOptions = PipelineOptions(
        // Lettering drawn on a slant is invisible to a level OCR pass, so the app reads each
        // tile again at two angles. Manga panels are usually squarer, so their re-read spends
        // less on tilt and the manga pipeline instead adds a quarter-turn pass for tategaki.
        rotationAngles = if (comicMode.isManga) listOf(-10f, 10f) else listOf(-20f, 20f),
        detectMissedText = useTextDetector,
        comicModePreference = comicModePreference,
        colorizeManga = colorizeManga,
        translateSfx = translateSfx,
        script = when {
            // In auto mode the page decides the kind, so a script pinned by the last concrete mode
            // would make a manhwa page go through the Japanese model. An explicit language still
            // wins; only an untouched "auto" source is loosened.
            comicModePreference == ComicModePreference.AUTO && sourceLanguage.isAuto -> SourceScript.AUTO
            comicMode.isManga && sourceScript.isAuto -> SourceScript.JAPANESE
            else -> sourceScript
        },
        comicMode = comicMode,
        target = target,
        eraseMode = eraseMode,
        render = toRenderStyle(),
        minLetterCount = 1,
        keepOriginalWhenFailed = keepOriginalOnFailure,
        boxExpansion = boxExpansion,
        sfxSensitivity = sfxSensitivity,
        matchBackgroundColor = matchBackgroundColor,
    )
}

/** The concrete preference that pins this mode. */
private fun ComicMode.fixedPreference(): ComicModePreference = when (this) {
    ComicMode.MANHWA -> ComicModePreference.MANHWA
    ComicMode.MANGA -> ComicModePreference.MANGA
}
