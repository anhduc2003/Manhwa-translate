package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage

/**
 * A translation backend. Implementations must return exactly one entry per input text, in
 * the same order; the on-device ML Kit model, Google Cloud, DeepL and any OpenAI-compatible
 * chat model all plug in here.
 */
/**
 * A backend failure. [transient] tells the caller whether the same request could succeed on a
 * retry: a timeout or a 5xx may, while a bad key or a 404 never will, and those should go
 * straight to the backup backend instead of spending another timeout.
 */
open class TranslationFailure(
    message: String,
    cause: Throwable? = null,
    val transient: Boolean = true,
) : Exception(message, cause)

interface TranslationProvider {
    val id: String

    val displayName: String

    /** LLM providers translate the whole page in one call to keep the context. */
    val recommendedBatchSize: Int get() = 8

    /**
     * True for a machine-translation backend whose output is a bare sentence that still benefits
     * from the deterministic [DialoguePolish] pass (labels, added quotes, a dropped final `?`).
     * Prompt-carrying providers are polished by [TranslationService] directly; test doubles and
     * raw backends keep the default so their answers are not rewritten.
     */
    val needsDialoguePolish: Boolean get() = false

    /**
     * True for a prompt-carrying model that reads the page's original lettering better than
     * sentence-cased OCR text. Keeping the source's capitals preserves character names and
     * emphasis; the prompt already tells the model not to mirror all-caps in the translation.
     */
    val preservesLettering: Boolean get() = false

    suspend fun translate(
        texts: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String>

    /**
     * Translates [texts] while also receiving the original OCR line for each entry. The pipeline
     * normalizes lettering before the backend sees it, which lowercases names set in caps; a
     * localizing wrapper uses [sources] to restore their spelling. Backends that do not care
     * simply ignore the extra list.
     */
    suspend fun translateWithSources(
        texts: List<String>,
        sources: List<String>,
        sourceLanguage: SourceScript,
        target: TranslationLanguage,
    ): List<String> = translate(texts, sourceLanguage, target)
}

/**
 * True when a backend handed the batch back unchanged: a model whose moderation fires answers with
 * its input instead of an error, and counting that as a translation is what left pages sitting in
 * the original language.
 */
internal fun isEchoResult(batch: List<String>, result: List<String>): Boolean {
    if (batch.size != result.size) return true
    val letters = batch.indices.any { index ->
        batch[index].any(Char::isLetter) && batch[index].trim() == result[index].trim()
    }
    return letters && batch.indices.all { batch[it].trim() == result[it].trim() }
}

/** Numbers the pages' texts so a batch call can be matched back to its region reliably. */
object BatchFormatter {
    private const val SEPARATOR = "\n"
    const val MARKER_PREFIX = "[["
    const val MARKER_SUFFIX = "]]"

    fun format(texts: List<String>): String =
        texts.mapIndexed { index, text -> "$MARKER_PREFIX${index + 1}$MARKER_SUFFIX $text" }.joinToString(SEPARATOR)

    fun parse(raw: String, expected: Int): List<String>? {
        val pattern = Regex("""\[\[(\d+)]]""")
        val matches = pattern.findAll(raw).toList()
        if (matches.isEmpty()) return null
        val collected = arrayOfNulls<String>(expected)
        matches.forEachIndexed { index, match ->
            val number = match.groupValues[1].toIntOrNull()?.minus(1) ?: return@forEachIndexed
            if (number < 0 || number >= expected) return@forEachIndexed
            val start = match.range.last + 1
            val end = if (index + 1 < matches.size) matches[index + 1].range.first else raw.length
            val value = raw.substring(start, end).trim()
            if (value.isNotEmpty()) collected[number] = value
        }
        if (collected.any { it == null }) return null
        return collected.map { it!! }
    }

    /**
     * Lenient parser for LLM batch responses where one or two markers out of a large page may be
     * omitted or formatted with single brackets `[n]`. Returns null only if fewer than half the
     * expected slots were answered; missing slots are `""` so callers keep the original for those
     * individual bubbles instead of failing the entire page.
     */
    fun parseLenient(raw: String, expected: Int): List<String>? {
        if (expected <= 0) return emptyList()
        val pattern = Regex("""\[?\[(\d+)]]?""")
        val matches = pattern.findAll(raw).toList()
        if (matches.isEmpty()) return null
        val collected = arrayOfNulls<String>(expected)
        matches.forEachIndexed { index, match ->
            val number = match.groupValues[1].toIntOrNull()?.minus(1) ?: return@forEachIndexed
            if (number < 0 || number >= expected) return@forEachIndexed
            val start = match.range.last + 1
            val end = if (index + 1 < matches.size) matches[index + 1].range.first else raw.length
            val value = raw.substring(start, end).trim()
            if (value.isNotEmpty() && collected[number] == null) collected[number] = value
        }
        val filled = collected.count { it != null }
        if (filled * 2 < expected) return null
        return collected.map { it.orEmpty() }
    }
}
