package com.manhwatranslate.jcc

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationProviderType
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.core.translate.TranslationContext
import com.manhwatranslate.core.translate.TranslationService
import com.manhwatranslate.data.AppSettings
import com.manhwatranslate.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Translates newly fetched Chinese strategy tips/comp names to Vietnamese on demand and caches
 * them for the process. Unit/item/augment names already come from the bundled CommunityDragon
 * dictionary, so this only runs for curated text the dictionary cannot cover.
 */
class JccTextTranslator(private val container: AppContainer) {
    private val cache = ConcurrentHashMap<String, String>()

    suspend fun translateComp(comp: JccComp): JccComp {
        val missingTips = comp.tips.filter { it.textVi.isBlank() }
        if (missingTips.isEmpty()) return comp
        val translated = translateLines(missingTips.map { it.text })
        val byText = HashMap<String, String>()
        for ((index, tip) in missingTips.withIndex()) {
            val value = translated.getOrNull(index).orEmpty().trim()
            if (value.isNotBlank() && value != tip.text) byText[tip.text] = value
        }
        if (byText.isEmpty()) return comp
        return comp.copy(
            tips = comp.tips.map { tip ->
                if (tip.textVi.isNotBlank()) tip else byText[tip.text]?.let { tip.copy(textVi = it) } ?: tip
            },
        )
    }

    suspend fun translateLines(lines: List<String>): List<String> {
        if (lines.isEmpty()) return emptyList()
        val result = arrayOfNulls<String>(lines.size)
        val missingIndices = ArrayList<Int>()
        val missing = ArrayList<String>()
        for ((index, line) in lines.withIndex()) {
            val cached = cache[line]
            if (cached != null) {
                result[index] = cached
            } else if (line.isNotBlank()) {
                missingIndices += index
                missing += line
            } else {
                result[index] = ""
            }
        }
        if (missing.isEmpty()) return result.map { it.orEmpty() }

        val settings = runCatching { container.settingsRepository.current() }.getOrNull() ?: AppSettings()
        val effective = settings.copy(
            provider = if (settings.provider == TranslationProviderType.ON_DEVICE) {
                TranslationProviderType.FREE_AUTO
            } else {
                settings.provider
            },
            sourceLanguage = SourceLanguage.CHINESE_SIMPLIFIED,
            sourceScript = SourceScript.CHINESE,
            target = TranslationLanguage.VIETNAMESE,
            comicMode = ComicMode.MANHWA,
        )
        val variant = "jcc|" + effective.translationVariant()
        val service = TranslationService(
            provider = container.providerFor(effective),
            backups = container.backupsFor(effective),
            maxRetries = 0,
            maxParallelBatches = 2,
            memory = container.translationMemory,
            memoryVariant = variant,
            repairer = null,
            maxRepairsPerPage = 0,
        )
        val regions = missing.mapIndexed { index, text ->
            val box = RectI(index, 0, index + 1, 1)
            TextRegion(
                id = index,
                box = box,
                lines = listOf(TextLine(box = box, text = text)),
                text = text,
                script = SourceScript.CHINESE,
            )
        }
        try {
            val batch = withTimeoutOrNull(TRANSLATE_TIMEOUT_MS) {
                service.translate(
                    regions = regions,
                    script = SourceScript.CHINESE,
                    target = TranslationLanguage.VIETNAMESE,
                    minLetterCount = 1,
                    context = TranslationContext(sourceLines = missing),
                    comicMode = ComicMode.MANHWA,
                    onProgress = {},
                )
            }
            if (batch != null) {
                val byId = batch.translations.associateBy { it.regionId }
                for ((position, originalIndex) in missingIndices.withIndex()) {
                    val translation = byId[position]
                    val text = translation?.translatedText?.trim().orEmpty()
                    if (translation != null && translation.status == TranslationStatus.DONE && text.isNotEmpty()) {
                        cache[lines[originalIndex]] = text
                        result[originalIndex] = text
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Fall back to the Chinese text when translation is unavailable/offline.
        }
        return result.mapIndexed { index, value -> value ?: lines[index] }
    }

    private companion object {
        const val TRANSLATE_TIMEOUT_MS = 15_000L
    }
}
