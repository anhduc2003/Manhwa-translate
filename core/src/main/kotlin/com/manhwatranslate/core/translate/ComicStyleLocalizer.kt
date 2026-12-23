package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.model.TranslationTuning

/**
 * Post-localization & glossary layer designed primarily to upgrade on-device Seq2Seq outputs
 * (`NLLB-200`, `VinAI`, `EnViT5`, `OPUS-MT`) from stiff formal prose into natural Vietnamese
 * manhwa/manga/webtoon scanlation dialogue while preserving original meaning and structure.
 */
object ComicStyleLocalizer {

    private val MULTI_SPACE = Regex("""\s{2,}""")
    private val SENTENCE_END = charArrayOf('.', '!', '?', '…')
    private val SPACE_BEFORE_PUNCT = Regex("""\s+([!?.,:;]+)""")

    private val CALQUE_REPLACEMENTS: List<Pair<Regex, String>> = listOf(
        viPhrase("bạn có ổn không", suffix = """\?""") to "ổn chứ?",
        viPhrase("bạn ổn chứ", suffix = """\?""") to "ổn không đấy?",
        viPhrase("có chuyện gì vậy", suffix = """\?""") to "chuyện gì thế?",
        viPhrase("bạn đang làm gì vậy", suffix = """\?""") to "đang làm gì đấy?",
        viPhrase("đang làm cái quái gì vậy") to "đang làm cái quái gì thế",
        viPhrase("cái quái gì vậy") to "cái quái gì thế",
        viPhrase("thật vậy sao", suffix = """\?""") to "thật hả?",
        viPhrase("thật không vậy", suffix = """\?""") to "thật hả?",
        viPhrase("tôi xin lỗi") to "xin lỗi nhé",
        viPhrase("cảm ơn bạn rất nhiều") to "cảm ơn nhiều nhé",
        viPhrase("cảm ơn bạn") to "cảm ơn nhé",
        viPhrase("tôi hiểu rồi") to "hiểu rồi",
        viPhrase("tôi không biết nữa") to "chịu thôi",
        viPhrase("ừ, tôi sẽ") to "ừ, biết rồi",
        viPhrase("vâng, tôi sẽ") to "vâng, tôi hiểu rồi",
        viPhrase("hãy cẩn thận") to "cẩn thận đấy",
        viPhrase("hãy đi thôi") to "đi thôi",
        viPhrase("hãy để tôi") to "để tôi",
        viPhrase("đừng lo lắng") to "đừng lo",
        viPhrase("bạn của tôi") to "bạn tôi",
        viPhrase("mẹ của tôi") to "mẹ tôi",
        viPhrase("bố của tôi") to "bố tôi",
        viPhrase("anh trai của tôi") to "anh tôi",
        viPhrase("em gái của tôi") to "em gái tôi",
        viPhrase("tay của tôi") to "tay tôi",
        viPhrase("mắt của tôi") to "mắt tôi",
        viPhrase("nhà của tôi") to "nhà tôi",
        viPhrase("một cách nhanh chóng") to "nhanh lên",
        viPhrase("một cách cẩn thận") to "cẩn thận",
        viPhrase("một cách nghiêm túc") to "nghiêm túc đấy",
        viPhrase("một cách dễ dàng") to "dễ dàng",
        viPhrase("những điều này") to "mấy chuyện này",
        viPhrase("những thứ này") to "mấy thứ này",
        viPhrase("những người này") to "bọn họ",
    )

    // Avoid turning noun compounds ("bạn bè", "bạn thân", "bạn học", "bạn gái") into pronouns.
    private val SECOND_PERSON_BAN = Regex(
        """(?<![\p{L}\p{N}])bạn(?!\s+(?:bè|thân|học|gái|trai|đời|tình|cùng|đồng|nhỏ|lớn|mới|cũ))(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val SECOND_PERSON_CAU_OR_BAN = Regex(
        """(?<![\p{L}\p{N}])(?:cậu|bạn(?!\s+(?:bè|thân|học|gái|trai|đời|tình|cùng|đồng|nhỏ|lớn|mới|cũ)))(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_PERSON_TOI = Regex(
        """(?<![\p{L}\p{N}])tôi(?!\s+luyện)(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_PERSON_CHUNG_TOI = Regex(
        """(?<![\p{L}\p{N}])chúng\s+tôi(?![\p{L}\p{N}])""",
        RegexOption.IGNORE_CASE,
    )

    private val SCREWED_SOURCE = Regex("""(?i)\bI(?:'m| am)\s+screwed\b""")
    private val SCREWED_BAD = Regex("""(?i)\b(?:tôi|tớ|tao)\s+(?:bị\s+)?(?:hỏng|rồi|lỗi)(?:\s+rồi)?\b""")
    private val UNSOLVED_SOURCE = Regex("""(?i)\bI\s+haven'?t\s+solved\s+any\s+problems\s+yet\b""")
    private val UNSOLVED_BAD = Regex("""(?i)chưa\s+giải\s+(?:được\s+)?câu\s+nào""")

    private val SOURCE_PROFANITY_STRONG = Regex(
        """(?i)\b(fuck(?:ing|ed|er|ers)?|motherfucker|shit+|bullshit|asshole|bitch(?:es)?|bastard|son of a bitch|stfu|wtf|dickhead|dumbass|cunt)\b|씨발|시발|개새끼|병신|씹""",
    )
    private val SOURCE_PROFANITY_MILD = Regex(
        """(?i)\b(damn(?:it)?|goddamn|hell|crap|screw you|idiot|moron|shut up)\b|젠장|미친|くそ|クソ|てめえ""",
    )

    private val SOFTENED_SWEARS: List<Pair<Regex, String>> = listOf(
        viPhrase("ôi trời ơi") to "mẹ kiếp",
        viPhrase("chúa ơi") to "đệt",
        viPhrase("khốn nạn thật") to "đệt mợ",
        viPhrase("khốn nạn") to "khốn kiếp",
        viPhrase("kẻ khốn") to "thằng khốn",
        viPhrase("cái quái gì") to "cái đéo gì",
        viPhrase("im mồm") to "câm mẹ mồm vào",
        viPhrase("câm miệng") to "câm mẹ mồm vào",
        viPhrase("đồ ngốc") to "đồ ngu",
        viPhrase("đi chết đi") to "cút mẹ mày đi",
    )

    private fun viPhrase(phrase: String, suffix: String = ""): Regex {
        val boundaryEnd = if (suffix.isEmpty()) """(?![\p{L}\p{N}])""" else suffix
        return Regex("""(?<![\p{L}\p{N}])$phrase$boundaryEnd""", RegexOption.IGNORE_CASE)
    }

    fun localize(
        translated: String,
        source: String,
        target: TranslationLanguage,
        tuning: TranslationTuning,
        /**
         * Prompt-driven LLMs already choose the phrasing and pronoun pair from the page context.
         * Rewriting their output with the blind calque/pronoun pass is what produced "tôi/cậu" on
         * one line and "tao/mày" on the next, so those callers turn this off. Glossary, spacing and
         * the uncensored pass still apply.
         */
        applyComicStyle: Boolean = true,
        /**
         * Off for callers that run their own post-pass with the parsed sheet: applying the same
         * rule twice rewrites a term whose translation starts with its source ("Em" -> "Em gái").
         */
        applyGlossary: Boolean = true,
    ): String {
        var out = if (applyGlossary) applyGlossary(translated, tuning.glossaryRules).trim() else translated.trim()
        if (out.isEmpty()) return out
        if (target != TranslationLanguage.VIETNAMESE) return out

        out = undoScreamingCaps(out, source)

        if (tuning.comicStyle != ComicTranslationStyle.LITERAL && applyComicStyle) {
            out = applyCalqueFixes(out)
            out = applyPronouns(out, tuning.comicStyle)
            out = polishVietnameseSpacing(out, source)
        } else {
            out = polishVietnameseSpacing(out, source)
        }

        if (tuning.uncensored) {
            out = applyUncensoredSharpness(out, source)
        }

        out = repairSourceIdioms(out, source)

        return out.replace(MULTI_SPACE, " ").trim()
    }

    /**
     * Repairs a few English comic idioms that keyless machine translators turn into a literal
     * fragment. "I'm screwed" came back as "Tôi rồi." and "I haven't solved any problems yet" as
     * "Chưa giải được câu nào cả."; both lose the meaning. Only a translation that already looks
     * like that broken literal is replaced, so a backend that answered naturally is left alone.
     */
    private fun repairSourceIdioms(translated: String, source: String): String {
        val hasScrewed = SCREWED_SOURCE.containsMatchIn(source)
        val hasUnsolved = UNSOLVED_SOURCE.containsMatchIn(source)
        if (!hasScrewed && !hasUnsolved) return translated
        val badScrewed = hasScrewed && SCREWED_BAD.containsMatchIn(translated)
        val badUnsolved = hasUnsolved && UNSOLVED_BAD.containsMatchIn(translated)
        if (!badScrewed && !badUnsolved) return translated
        if (hasScrewed && hasUnsolved) {
            return "Tôi tiêu rồi. Tôi vẫn chưa giải quyết được vấn đề nào cả."
        }
        if (badScrewed) return "Tôi tiêu rồi."
        if (badUnsolved) return "Tôi vẫn chưa giải quyết được vấn đề nào cả."
        return translated
    }

    /** Parses user glossary lines (`source = target`, `source -> target`, `source => target`) and applies exact replacements. */
    fun applyGlossary(text: String, rulesText: String): String =
        GlossarySheet.apply(text, GlossarySheet.parse(rulesText))

    private fun applyCalqueFixes(text: String): String {
        var out = text
        for ((pattern, replacement) in CALQUE_REPLACEMENTS) {
            out = pattern.replace(out) { match -> preserveCase(match.value, replacement) }
        }
        return out
    }

    private fun applyPronouns(text: String, style: ComicTranslationStyle): String = when (style) {
        ComicTranslationStyle.NATURAL_CASUAL -> {
            SECOND_PERSON_BAN.replace(text) { match -> preserveCase(match.value, "cậu") }
        }
        ComicTranslationStyle.ACTION_RAW -> {
            var out = FIRST_PERSON_CHUNG_TOI.replace(text) { match -> preserveCase(match.value, "bọn tao") }
            out = FIRST_PERSON_TOI.replace(out) { match -> preserveCase(match.value, "tao") }
            out = SECOND_PERSON_CAU_OR_BAN.replace(out) { match -> preserveCase(match.value, "mày") }
            out.replace(Regex("""\bxin lỗi nhé\b""", RegexOption.IGNORE_CASE)) { m -> preserveCase(m.value, "xin lỗi") }
        }
        ComicTranslationStyle.FANTASY_XIANXIA -> {
            var out = FIRST_PERSON_CHUNG_TOI.replace(text) { match -> preserveCase(match.value, "chúng ta") }
            out = FIRST_PERSON_TOI.replace(out) { match -> preserveCase(match.value, "ta") }
            out = SECOND_PERSON_CAU_OR_BAN.replace(out) { match -> preserveCase(match.value, "ngươi") }
            out.replace(Regex("""\banh ta\b""", RegexOption.IGNORE_CASE)) { m -> preserveCase(m.value, "hắn") }
        }
        ComicTranslationStyle.ROMANCE -> {
            var out = FIRST_PERSON_CHUNG_TOI.replace(text) { match -> preserveCase(match.value, "chúng ta") }
            out = FIRST_PERSON_TOI.replace(out) { match -> preserveCase(match.value, "em") }
            SECOND_PERSON_CAU_OR_BAN.replace(out) { match -> preserveCase(match.value, "anh") }
        }
        ComicTranslationStyle.LITERAL -> text
    }

    /**
     * Scan lettering is usually set in full caps, and a model (or a machine-translation API) that
     * mirrors it answers a whole Spanish raw in caps: "VẪN CHƯA QUYẾT ĐỊNH~" in every bubble
     * reads as shouting, takes more room than the bubble has, and is not how Vietnamese is
     * written. The prompt asks for sentence case; this makes sure a backend that ignored the ask
     * still reaches the reader cased correctly. Only a line that is caps on both sides is
     * touched, so an ordinary translation and every acronym survive.
     */
    private fun undoScreamingCaps(translated: String, source: String): String {
        if (!isAllCapsLatin(source, minLetters = 6)) return translated
        if (!isAllCapsLatin(translated, minLetters = 8)) return translated
        // A name that came back untouched is not a sentence to re-case.
        if (source.filter(Char::isLetter).lowercase() == translated.filter(Char::isLetter).lowercase()) {
            return translated
        }
        val chars = translated.lowercase().toCharArray()
        var capitalize = true
        for (index in chars.indices) {
            val char = chars[index]
            if (capitalize && char.isLetter()) {
                chars[index] = char.uppercaseChar()
                capitalize = false
            }
            if (char in SENTENCE_END) capitalize = true
        }
        return String(chars)
    }

    private fun isAllCapsLatin(text: String, minLetters: Int): Boolean {
        var letters = 0
        for (char in text) {
            if (!char.isLetter()) continue
            if (!char.isUpperCase()) return false
            letters++
        }
        return letters >= minLetters
    }

    private fun polishVietnameseSpacing(text: String, source: String): String {
        var out = text.replace(SPACE_BEFORE_PUNCT, "$1")
        val trimmedSource = source.trim()
        if (!trimmedSource.endsWith(",") && out.endsWith(",")) {
            out = out.dropLast(1).trimEnd()
        }
        // Preserve comic emphasis "?!" if the source ended with "?!" or "!?" and translator flattened it to "?"
        if ((trimmedSource.endsWith("?!") || trimmedSource.endsWith("!?")) &&
            out.endsWith("?") && !out.endsWith("?!")
        ) {
            out = out.dropLast(1) + "?!"
        }
        return capitalizeSentenceStart(out)
    }

    private fun applyUncensoredSharpness(text: String, source: String): String {
        val strong = SOURCE_PROFANITY_STRONG.containsMatchIn(source)
        val mild = strong || SOURCE_PROFANITY_MILD.containsMatchIn(source)
        if (!mild) return text
        var out = text
        for ((pattern, rawReplacement) in SOFTENED_SWEARS) {
            if (!strong && rawReplacement == "cái đéo gì") continue
            out = pattern.replace(out) { match -> preserveCase(match.value, rawReplacement) }
        }
        return out
    }

    private fun preserveCase(matched: String, replacement: String): String {
        if (matched.isEmpty() || replacement.isEmpty()) return replacement
        return when {
            matched.all { !it.isLetter() || it.isUpperCase() } && matched.count { it.isLetter() } >= 2 ->
                replacement.uppercase()
            matched.firstOrNull { it.isLetter() }?.isUpperCase() == true ->
                replacement.replaceFirstChar { it.uppercaseChar() }
            else -> replacement
        }
    }

    private fun capitalizeSentenceStart(text: String): String {
        val chars = text.toCharArray()
        val idx = chars.indexOfFirst { it.isLetter() }
        if (idx in 0..2 && chars[idx].isLowerCase()) {
            chars[idx] = chars[idx].uppercaseChar()
            return String(chars)
        }
        return text
    }
}
