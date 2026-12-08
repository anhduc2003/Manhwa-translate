package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.ComicTranslationStyle

/**
 * Keeps one address register across a chapter when the backend cannot be told to.
 *
 * A context-aware model follows the prompt's pronoun rules. A plain machine-translation endpoint
 * translates each line on its own, so the same two characters can address each other as
 * "tôi–cậu" in one bubble, "tao–mày" in the next and "bạn" in a third — which is exactly what a
 * reader notices first. The webtoon reader cannot change what the endpoint answered, but it can
 * see how the chapter as a whole speaks and bring the odd lines back to that register.
 *
 * The rewrite is deliberately narrow: only the rough pair (tao/mày/mi/ngươi) is touched, and only
 * while it is the minority of the chapter. A chapter that really speaks roughly keeps every line
 * of it, and kinship words (cô, chú, anh, chị, em, ông, bà, con, cháu) are never rewritten because
 * they say who the characters are, not which register the translation chose.
 */
class VietnameseRegisterNormalizer(
    private val style: ComicTranslationStyle,
) {
    private val NOT_LETTER = Regex("[^\\p{L}]+")
    private val strongSelf = Regex("""(?<![\p{L}])tao(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val strongOther = Regex("""(?<![\p{L}])(mày|mi|ngươi)(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val strongAny = Regex("""(?<![\p{L}])(tao|mày|mi|ngươi)(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val polite = Regex(
        """(?<![\p{L}])(tôi|tớ|mình|cậu|bạn|anh|chị|em|con|cháu|ông|bà|cô|chú)(?![\p{L}])""",
        RegexOption.IGNORE_CASE,
    )
    private val firstPerson = Regex("""(?<![\p{L}])(tôi|tớ|mình|tao)(?![\p{L}])""", RegexOption.IGNORE_CASE)
    private val secondPersonInformal = Regex("""(?<![\p{L}])bạn(?![\p{L}])""", RegexOption.IGNORE_CASE)

    companion object {
        /** Share of a line's letters that makes it a shouted line. */
        private const val SHOUT_SHARE = 0.4f
    }

    private var strongLines = 0
    private var totalLines = 0

    /** Style that leaves the model's own wording alone. */
    private val literal get() = style == ComicTranslationStyle.LITERAL || style.selfPronoun.isEmpty()

    val selfPronoun: String get() = if (literal) "" else style.selfPronoun
    val otherPronoun: String get() = if (literal) "" else style.otherPronoun

    /** Records which register one translated line used, before [normalize] decides anything. */
    fun observe(line: String) {
        if (line.isBlank()) return
        totalLines += 1
        if (strongAny.containsMatchIn(line)) strongLines += 1
    }

    /**
     * True while the chapter mostly speaks politely, so a rough line is the odd one out. A
     * chapter where half the lines are rough keeps its own voice.
     */
    fun roughIsMinority(): Boolean = totalLines < 6 || strongLines * 2 < totalLines

    fun normalize(line: String): String {
        if (literal || line.isBlank() || !roughIsMinority()) return line
        var result = line
        if (strongSelf.containsMatchIn(result)) {
            selfPronoun.takeIf { it.isNotEmpty() }?.let { term ->
                result = strongSelf.replace(result) { match -> matchCase(match.value, term) }
            }
        }
        if (strongOther.containsMatchIn(result)) {
            otherPronoun.takeIf { it.isNotEmpty() }?.let { term ->
                result = strongOther.replace(result) { match -> matchCase(match.value, term) }
            }
        }
        // "Bạn" beside a first-person "tôi/mình" is the same neutral pair the style asks for, just
        // spelled the way the endpoint spells it; align it so one chapter does not use both.
        if (style == ComicTranslationStyle.NATURAL_CASUAL &&
            firstPerson.containsMatchIn(result) &&
            secondPersonInformal.containsMatchIn(result) &&
            otherPronoun.isNotEmpty()
        ) {
            result = secondPersonInformal.replace(result) { match -> matchCase(match.value, otherPronoun) }
        }
        return matchLineCase(result)
    }

    /**
     * Machine backends keep the acronyms of an all-caps original and lower-case everything else,
     * which draws a line like "BẠN CÓ LÀ Kẻ hủy diệt?" a lettering artist would never set. A line
     * that is mostly capitals is set in capitals.
     */
    private fun matchLineCase(line: String): String {
        var upper = 0
        var lower = 0
        line.forEach { char ->
            if (char.isUpperCase()) upper++ else if (char.isLowerCase()) lower++
        }
        if (upper + lower < 4) return line
        val share = upper.toFloat() / (upper + lower)
        if (share >= 1f) return line
        // The artifact is a shouted original whose short words came back in capitals and whose
        // long ones did not: at least one all-caps word in a line that is mostly capitals.
        val shoutWord = line.split(NOT_LETTER).any { word -> word.length >= 2 && word.all { it.isUpperCase() } }
        if (!shoutWord || share < SHOUT_SHARE) return line
        return line.uppercase()
    }

    private fun matchCase(source: String, replacement: String): String {
        if (source.isEmpty() || replacement.isEmpty()) return replacement
        val first = source.firstOrNull() ?: return replacement
        val upper = source.length > 1 && source.all { it.isUpperCase() || !it.isLetter() }
        return when {
            upper -> replacement.uppercase()
            first.isUpperCase() -> replacement.replaceFirstChar { it.uppercaseChar() }
            else -> replacement
        }
    }
}
