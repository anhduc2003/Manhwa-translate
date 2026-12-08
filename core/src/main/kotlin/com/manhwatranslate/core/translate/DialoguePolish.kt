package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.TranslationLanguage

/**
 * The last pass between a model's reply and a speech bubble.
 *
 * Small GGUF models wrap answers in quotes, announce them ("Bản dịch: …"), keep the `[[n]]`
 * marker, or answer a shout with a full stop. All of that is mechanical, so it is fixed here
 * instead of costing another generation; only defects that need the source again (a dropped
 * clause, Korean left in place) are sent back to the model by [DialogueQuality].
 */
object DialoguePolish {

    private val THINK_BLOCK = Regex("""(?is)<think>.*?</think>""")
    private val LEADING_MARKER = Regex("""^\s*\[\[\d+]]\s*""")
    private val ESCAPED_MARKER = Regex("""^\s*\\?\[\d+\\?]\s*""")
    private val LEADING_NUMBER = Regex("""^\s*\d{1,3}[.)]\s+""")
    private val LABEL = Regex(
        """^\s*(?:bản dịch|bản nháp|kết quả|tiếng việt|vietnamese|translation|dịch)\s*:\s*""",
        RegexOption.IGNORE_CASE,
    )
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([!?.,;:…])""")
    private val STRETCHED_ELLIPSIS = Regex("""\.{3,}""")
    private val STRAY_QUOTES = Regex("""^["“”'](.+)["“”']$""", RegexOption.DOT_MATCHES_ALL)

    // "Nó cảm giác như…" is the English "it feels like…" kept word for word; Vietnamese says "Cứ như".
    private val IT_FEELS_CALQUE = Regex("""(?iu)^\s*(?:nó|điều đó)\s+cảm (?:giác|thấy)\s+như\s+""")
    // A simile takes the bare classifier: "như một con nai" reads as a machine's "like a deer".
    private val SIMILE_ONE_CLASSIFIER = Regex("""(?iu)\b(như|tựa như|giống như)\s+một\s+(con|chiếc|cái|người|đứa)\s+""")
    private val PREFIXES = listOf(LEADING_MARKER, ESCAPED_MARKER, LEADING_NUMBER, LABEL)

    /**
     * Returns the first complete answer in [raw]: models emit a preamble, a plan, or the same
     * sentence twice, and the first non-empty line is the one written for the reader.
     */
    fun firstDialogueBlock(raw: String): String {
        val withoutThink = raw.replace(THINK_BLOCK, "").trim()
        if (withoutThink.isEmpty()) return ""
        return withoutThink.lineSequence()
            .map(::stripDecoration)
            .firstOrNull { line ->
                line.isNotEmpty() &&
                    !line.startsWith("Here's", ignoreCase = true) &&
                    !line.startsWith("Here is", ignoreCase = true) &&
                    !line.endsWith(":")
            }
            .orEmpty()
    }

    fun polish(
        source: String,
        translated: String,
        target: TranslationLanguage,
        terms: List<GlossaryTerm> = emptyList(),
    ): String {
        var text = stripDecoration(translated.replace(THINK_BLOCK, ""))
        if (text.isEmpty()) return text

        text = stripAddedQuotes(source, text)
        text = GlossarySheet.apply(text, terms)
        text = text.replace(SPACE_BEFORE_PUNCT, "$1")
        text = text.replace(STRETCHED_ELLIPSIS, "…")
        text = restoreEnding(source, text)
        if (target == TranslationLanguage.VIETNAMESE) {
            text = SIMILE_ONE_CLASSIFIER.replace(text, "$1 $2 ")
            text = IT_FEELS_CALQUE.replaceFirst(text, "Cứ như ")
        }
        text = text.replace(Regex("""[ \t]{2,}"""), " ").trim()
        return capitalizeStart(text, target)
    }

    /** A reply can carry "Bản dịch:" and "[[1]]" in either order, so the prefix is peeled until stable. */
    private fun stripDecoration(line: String): String {
        var text = line.trim()
        var changed = true
        while (changed) {
            changed = false
            for (pattern in PREFIXES) {
                val next = pattern.replaceFirst(text, "").trim()
                if (next != text) {
                    text = next
                    changed = true
                }
            }
        }
        return text
    }

    private fun stripAddedQuotes(source: String, translated: String): String {
        val sourceQuoted = source.trim().let { it.startsWith("\"") || it.startsWith("“") }
        if (sourceQuoted) return translated
        val match = STRAY_QUOTES.matchEntire(translated) ?: return translated
        return match.groupValues[1].trim()
    }

    private fun restoreEnding(source: String, translated: String): String {
        val trimmedSource = source.trim()
        if (trimmedSource.isEmpty()) return translated
        val wantedQuestion = trimmedSource.endsWith("?") || trimmedSource.endsWith("?!") || trimmedSource.endsWith("!?")
        val wantedExclaim = trimmedSource.endsWith("!") || trimmedSource.endsWith("?!") || trimmedSource.endsWith("!?")
        if (!wantedQuestion && !wantedExclaim) return translated
        if (wantedQuestion && '?' in translated) return translated
        if (wantedExclaim && '!' in translated) return translated
        if (translated.endsWith(".") || translated.endsWith(",")) {
            return translated.dropLast(1) + if (wantedQuestion) "?" else "!"
        }
        return translated + if (wantedQuestion) "?" else "!"
    }

    private fun capitalizeStart(text: String, target: TranslationLanguage): String {
        if (target == TranslationLanguage.KOREAN ||
            target == TranslationLanguage.JAPANESE ||
            target == TranslationLanguage.CHINESE_SIMPLIFIED ||
            target == TranslationLanguage.CHINESE_TRADITIONAL
        ) {
            return text
        }
        val chars = text.toCharArray()
        val first = chars.indexOfFirst { it.isLetter() }
        if (first in 0..2 && chars[first].isLowerCase()) {
            chars[first] = chars[first].uppercaseChar()
            return String(chars)
        }
        return text
    }
}
