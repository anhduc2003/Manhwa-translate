package com.manhwatranslate.core.translate

import java.text.Normalizer

/**
 * Normalizes OCR comic lettering before feeding neural translators (`NLLB-200`, `VinAI`, `EnViT5`, `OPUS-MT`, local LLMs):
 * - Rejoins hyphenated line-wrapped words (`"CARE-\nFUL"` / `"CARE- FUL"` -> `"CAREFUL"`) before spacing collapse.
 * - Collapses soft line breaks (`\n`, `\r`, `\t`) inside speech bubbles into spaces so tokenizers never emit `<unk>`.
 * - Normalizes Unicode (`NFKC`) to turn fullwidth punctuation / smart quotes into standard tokens.
 * - Converts majority ALL-CAPS English manga/manhwa lettering (even with 1-2 OCR lowercase glitches like `"YOu'RE"`)
 *   into natural sentence case while preserving `"I"`, `"OK"`, `"HP"`, and hyphenated character names (`"Sung-Jin"`).
 * - Provides [splitClauses] so multi-sentence bubbles never lose interjections or trailing sentences in Seq2Seq models.
 */
object ComicTextNormalizer {

    private val HYPHEN_LINE_WRAP = Regex("""([A-Za-z]{2,})-\s*[\r\n]+\s*([A-Za-z]{2,})""")
    private val HYPHEN_SPACE_SPLIT = Regex("""([A-Za-z]{2,})-\s+([A-Za-z]{2,})""")
    private val WHITESPACE = Regex("""[\r\n\t]+|\s{2,}""")
    private val STRAY_EDGES = Regex("""^[|\[\]]+|\s+[|\[\]]+$""")
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([!?.,:;]+)""")
    private val STANDALONE_I = Regex("""\bi(?=('m|'ve|'ll|'d|'s|\b))""", RegexOption.IGNORE_CASE)
    private val SHORT_KEEP_UPPER = setOf("OK", "HP", "MP", "XP", "SP", "KO", "VIP", "NPC", "GM", "UI", "AI", "IQ", "GG", "VS", "TV")
    private val ABBREVIATIONS = setOf("mr", "mrs", "ms", "dr", "prof", "st", "lv", "no", "jr", "sr", "vs", "etc")

    fun normalize(text: String): String {
        val dehyphenated = Normalizer.normalize(text, Normalizer.Form.NFKC)
            .replace(HYPHEN_LINE_WRAP, "$1$2")
            .replace(HYPHEN_SPACE_SPLIT, "$1$2")
        val collapsed = dehyphenated
            .replace(WHITESPACE, " ")
            .replace(SPACE_BEFORE_PUNCT, "$1")
            .replace("..", "...")
            .replace("....", "...")
            .replace(STRAY_EDGES, "")
            .trim()
        if (collapsed.isEmpty()) return collapsed
        return if (isAllCapsLatin(collapsed)) toSentenceCase(collapsed) else collapsed
    }

    /**
     * Splits a multi-sentence bubble into independent clauses at strong sentence terminators (`.`, `!`, `?`,
     * `。`, `！`, `？`) so Seq2Seq models like NLLB-200 never truncate a second sentence or drop leading interjections
     * such as `"What? You were awake?"` or `"Oi, Sung-Jin! You're going to school?"`.
     */
    fun splitClauses(normalizedText: String): List<String> {
        val clean = normalizedText.trim()
        if (clean.length <= 14) return listOf(clean)

        val parts = ArrayList<String>(4)
        var start = 0
        var i = 0
        while (i < clean.length) {
            val ch = clean[i]
            val isAsciiEnd = ch == '.' || ch == '!' || ch == '?'
            val isCjkEnd = ch == '。' || ch == '！' || ch == '？'
            if (isAsciiEnd || isCjkEnd) {
                var end = i + 1
                while (end < clean.length && clean[end] in charArrayOf('.', '!', '?', '。', '！', '？', '"', '\'', '”', '’', ')')) {
                    end++
                }
                val slice = clean.substring(start, end)
                val isEllipsis = slice.endsWith("...") || slice.endsWith("…")
                val lastWord = slice.trimEnd('.', '!', '?', '"', '\'', ' ').substringAfterLast(' ').lowercase()
                val nextStart = if (end < clean.length && clean[end] == ' ') end + 1 else end
                val hasFollowingClause = nextStart < clean.length &&
                    clean.length - nextStart >= 3 &&
                    (!isAsciiEnd || end < clean.length && (clean[end] == ' ' || isCjkEnd))

                if (!isEllipsis && lastWord !in ABBREVIATIONS && hasFollowingClause) {
                    val trimmed = slice.trim()
                    if (trimmed.isNotEmpty()) parts += trimmed
                    start = nextStart
                    i = nextStart
                    continue
                }
            }
            i++
        }
        if (start < clean.length) {
            val tail = clean.substring(start).trim()
            if (tail.isNotEmpty()) parts += tail
        }
        return if (parts.size <= 1) listOf(clean) else parts
    }

    private fun isAllCapsLatin(text: String): Boolean {
        var upper = 0
        var lower = 0
        for (ch in text) {
            if (ch in 'A'..'Z') upper++
            else if (ch in 'a'..'z') lower++
        }
        return upper >= 4 && (lower == 0 || upper >= lower * 4)
    }

    private fun toSentenceCase(text: String): String {
        val tokens = text.split(' ')
        val sb = StringBuilder(text.length)
        var capitalizeNext = true
        for ((index, rawToken) in tokens.withIndex()) {
            if (index > 0) sb.append(' ')
            val cleanAlpha = rawToken.trim { !it.isLetter() }
            val fixed = if (cleanAlpha.uppercase() in SHORT_KEEP_UPPER && cleanAlpha.length <= 3) {
                rawToken.uppercase()
            } else {
                formatToken(rawToken, capitalizeFirst = capitalizeNext)
            }
            sb.append(fixed)
            capitalizeNext = rawToken.endsWith('.') || rawToken.endsWith('!') || rawToken.endsWith('?')
        }
        return sb.toString()
    }

    private fun formatToken(rawToken: String, capitalizeFirst: Boolean): String {
        // Hyphenated tokens in comic bubbles (e.g. "SUNG-JIN") are commonly Romanized Korean/Japanese names;
        // capitalize each hyphen segment so NMT models preserve them as proper names instead of dropping them.
        if ('-' in rawToken && rawToken.count { it == '-' } == 1 && rawToken.any { it.isLetter() }) {
            val segments = rawToken.split('-')
            if (segments.all { seg -> seg.count { it.isLetter() } in 2..8 }) {
                return segments.joinToString("-") { seg -> capitalizeLeadingLetter(seg.lowercase()) }
            }
        }
        val lower = rawToken.lowercase()
        val replacedI = STANDALONE_I.replace(lower) { "I" }
        return if (capitalizeFirst) capitalizeLeadingLetter(replacedI) else replacedI
    }

    private fun capitalizeLeadingLetter(token: String): String {
        val chars = token.toCharArray()
        val firstLetterIdx = chars.indexOfFirst { it.isLetter() }
        if (firstLetterIdx >= 0) {
            chars[firstLetterIdx] = chars[firstLetterIdx].uppercaseChar()
        }
        return String(chars)
    }
}
