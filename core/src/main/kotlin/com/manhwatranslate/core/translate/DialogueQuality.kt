package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.TranslationLanguage

/** What a reader would notice as wrong in one finished bubble. */
enum class DialogueIssueKind(val label: String) {
    EMPTY("bỏ trống"),
    MARKUP_LEAK("lẫn ký hiệu hoặc lời dẫn"),
    UNTRANSLATED_SCRIPT("còn chữ gốc"),
    UNTRANSLATED_WORD("còn chữ tiếng Anh"),
    SOURCE_ECHO("trả lại nguyên văn"),
    LENGTH_BLOWUP("dài bất thường so với câu gốc"),
    REPETITION("lặp cụm từ"),
    LOST_ENDING("mất dấu câu cuối"),
}

data class DialogueIssue(val kind: DialogueIssueKind, val detail: String = "")

/**
 * Checks a finished line against the source before it reaches the canvas.
 *
 * An on-device model that drops a bubble in Korean, repeats a phrase until the token limit, or
 * answers with two sentences for a five-word shout looks finished to the pipeline but not to a
 * reader. Those are the cases worth spending one more generation on, so this gate is deliberately
 * only about defects a human would immediately see; a translation that merely reads stiffly is
 * left alone.
 */
object DialogueQuality {

    private val HANGUL = Regex("""[\uAC00-\uD7A3\u1100-\u11FF\u3130-\u318F]""")
    private val KANA = Regex("""[\u3040-\u30FF]""")
    private val HAN = Regex("""[\u4E00-\u9FFF]""")
    private val MARKER_LEAK = Regex("""\[\[|\]\]|\s=>\s""")
    private val LABEL_LEAK = Regex(
        """(?i)^\s*(?:câu gốc|bản dịch|bản nháp|dịch|sai|lỗi|translation|tiếng việt|vietnamese)\s*:|\ttiếng việt\s*:""",
    )
    // The gate's own wording only shows up in a reply when the model echoed the complaint; the
    // empty-line label is left out because "bỏ trống" is ordinary dialogue.
    private val ISSUE_LABELS = DialogueIssueKind.entries
        .filter { it != DialogueIssueKind.EMPTY }
        .map { Regex(Regex.escape(it.label), RegexOption.IGNORE_CASE) }
    private val REPEATED_WORD = Regex("""(?i)\b(\p{L}{2,})\b(?:\s+\1){3,}""")
    private val ASCII_WORD = Regex("[A-Za-z]{3,}")

    // Words Vietnamese readers already treat as their own; leaving one is not a defect.
    private val LATIN_LOANWORDS = setOf(
        "tv", "mv", "idol", "fan", "camera", "video", "app", "web", "shop", "selfie",
        "boss", "couple", "show", "game", "live", "gym", "club", "taxi", "okay",
    )

    fun inspect(
        source: String,
        translated: String,
        target: TranslationLanguage,
    ): List<DialogueIssue> {
        if (source.isBlank()) return emptyList()
        val sourceLetters = source.count(Char::isLetter)
        if (sourceLetters == 0) return emptyList()

        val issues = ArrayList<DialogueIssue>()
        val text = translated.trim()
        if (text.isEmpty()) {
            issues += DialogueIssue(DialogueIssueKind.EMPTY)
            return issues
        }
        if (MARKER_LEAK.containsMatchIn(text) ||
            LABEL_LEAK.containsMatchIn(text) ||
            ISSUE_LABELS.any { it.containsMatchIn(text) }
        ) {
            issues += DialogueIssue(DialogueIssueKind.MARKUP_LEAK, text.take(40))
        }
        if (!target.isCjkTarget()) {
            val residual = residualSourceLetters(text)
            if (residual > 0) {
                issues += DialogueIssue(DialogueIssueKind.UNTRANSLATED_SCRIPT, "$residual ký tự")
            }
        }
        if (target == TranslationLanguage.VIETNAMESE && latinLeftovers(source, text) > 0) {
            issues += DialogueIssue(DialogueIssueKind.UNTRANSLATED_WORD, "từ tiếng Anh")
        }
        if (isEcho(source, text)) {
            issues += DialogueIssue(DialogueIssueKind.SOURCE_ECHO)
        }
        if (isBloated(sourceLetters, text, dense = isDenseScript(source))) {
            issues += DialogueIssue(DialogueIssueKind.LENGTH_BLOWUP, "${text.count(Char::isLetter)} chữ")
        }
        if (hasRunawayRepeat(text)) {
            issues += DialogueIssue(DialogueIssueKind.REPETITION)
        }
        if (lostEnding(source, text)) {
            issues += DialogueIssue(DialogueIssueKind.LOST_ENDING)
        }
        return issues
    }

    /**
     * True for the defects a reader cannot read past. [DialogueIssueKind.LOST_ENDING] is not one:
     * the punctuation can be restored without asking the model again.
     */
    fun isBlocking(issue: DialogueIssue): Boolean = when (issue.kind) {
        DialogueIssueKind.EMPTY,
        DialogueIssueKind.MARKUP_LEAK,
        DialogueIssueKind.UNTRANSLATED_SCRIPT,
        DialogueIssueKind.UNTRANSLATED_WORD,
        DialogueIssueKind.SOURCE_ECHO,
        DialogueIssueKind.LENGTH_BLOWUP,
        DialogueIssueKind.REPETITION,
        -> true
        DialogueIssueKind.LOST_ENDING -> false
    }

    fun blocking(issues: List<DialogueIssue>): List<DialogueIssue> = issues.filter(::isBlocking)

    /** How many blocking defects a whole batch still has, for comparing two attempts. */
    fun blockingCount(
        sources: List<String>,
        translated: List<String>,
        target: TranslationLanguage,
    ): Int = sources.indices.sumOf { index ->
        if (index >= translated.size) 1 else blocking(inspect(sources[index], translated[index], target)).size
    }

    /**
     * True when a batch is broken enough that a plain retry (no page context) is worth one more
     * generation. Weak models start echoing or summarising when the context block grows past what
     * they can follow, and a shorter prompt often gets the page back.
     */
    fun needsPageRetry(
        sources: List<String>,
        translated: List<String>,
        target: TranslationLanguage,
    ): Boolean {
        if (target != TranslationLanguage.VIETNAMESE || sources.size < 2) return false
        if (translated.size != sources.size) return true
        val broken = sources.indices.count { index ->
            blocking(inspect(sources[index], translated[index], target)).isNotEmpty()
        }
        return broken * 3 >= sources.size
    }

    /** One short Vietnamese sentence naming what went wrong, for the repair prompt. */
    fun describe(issues: List<DialogueIssue>): String =
        issues.joinToString("; ") { it.kind.label }

    private fun isEcho(source: String, translated: String): Boolean {
        val sourceLetters = source.filter(Char::isLetter)
        if (sourceLetters.length < 3) return false
        // A lone name that comes back untouched is a translation, not a failure; a whole phrase
        // echoed in the source script means the model gave up.
        if (sourceLetters.length < 6 && !source.contains(' ')) return false
        return sourceLetters.lowercase() == translated.filter(Char::isLetter).lowercase()
    }

    private fun isDenseScript(source: String): Boolean =
        HANGUL.containsMatchIn(source) || HAN.containsMatchIn(source) || KANA.containsMatchIn(source)

    private fun isBloated(sourceLetters: Int, translated: String, dense: Boolean): Boolean {
        val translatedLetters = translated.count(Char::isLetter)
        val limit = if (dense) sourceLetters * 5 + 30 else sourceLetters * 2 + 30
        return translatedLetters > limit && translatedLetters > 45
    }

    /** Any source-script character in a Latin-script target is a defect: a mixed bubble reads as broken. */
    private fun residualSourceLetters(text: String): Int {
        var residual = 0
        residual += HANGUL.findAll(text).count()
        residual += KANA.findAll(text).count()
        residual += HAN.findAll(text).count()
        return residual
    }

    /**
     * English words a Latin-script source still leaves in the line. A model that stalls on a word
     * keeps it as typed ("Feels như thế nào?", "co bó tight quá"), which reads as an unfinished
     * bubble; a word the source capitalises is treated as a kept name and left alone.
     */
    private fun latinLeftovers(source: String, text: String): Int {
        val letters = source.count(Char::isLetter)
        if (letters == 0) return 0
        val asciiLetters = source.count { it in 'A'..'Z' || it in 'a'..'z' }
        if (asciiLetters * 2 < letters) return 0
        if (text.trim().equals(source.trim(), ignoreCase = true)) return 0
        val sourceWords = ASCII_WORD.findAll(source)
            .associateBy { it.value.lowercase() }
        if (sourceWords.isEmpty()) return 0
        val mixedCase = source.any { it in 'a'..'z' }
        return ASCII_WORD.findAll(text).count { match ->
            val word = match.value.lowercase()
            val inSource = sourceWords[word] ?: return@count false
            if (word in LATIN_LOANWORDS) return@count false
            if (mixedCase && inSource.value.first().isUpperCase()) return@count false
            // In an all-caps source every word is capitalised, so a word the translation keeps
            // in title case mid-sentence is a character name, not an English leftover.
            val before = text.substring(0, match.range.first).trimEnd()
            val atSentenceStart = before.isEmpty() || before.last() in ".!?…"
            val keptName = !mixedCase && match.value.first().isUpperCase() && !atSentenceStart
            !keptName
        }
    }

    private fun hasRunawayRepeat(text: String): Boolean {
        if (text.length < 24) return false
        if (REPEATED_WORD.containsMatchIn(text)) return true
        val lower = text.lowercase()
        val longest = minOf(24, lower.length / 3)
        for (size in 6..longest) {
            var start = 0
            while (start + size * 3 <= lower.length) {
                val unit = lower.substring(start, start + size)
                if (unit.any(Char::isLetter) && lower.startsWith(unit + unit + unit, start)) return true
                start++
            }
        }
        return false
    }

    private fun lostEnding(source: String, translated: String): Boolean {
        val trimmed = source.trim()
        if (trimmed.isEmpty()) return false
        val wanted = trimmed.takeLast(2)
        val needsQuestion = '?' in wanted
        val needsExclaim = '!' in wanted
        if (!needsQuestion && !needsExclaim) return false
        return (needsQuestion && '?' !in translated) || (needsExclaim && '!' !in translated)
    }

    private fun TranslationLanguage.isCjkTarget(): Boolean = when (this) {
        TranslationLanguage.KOREAN,
        TranslationLanguage.JAPANESE,
        TranslationLanguage.CHINESE_SIMPLIFIED,
        TranslationLanguage.CHINESE_TRADITIONAL,
        -> true
        else -> false
    }
}
