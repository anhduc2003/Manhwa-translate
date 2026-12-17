package com.manhwatranslate.core.scan

import com.manhwatranslate.core.model.ComicMode

/**
 * Short onomatopoeia that are drawn as artwork rather than spoken. The generic surround test in
 * [SfxFilter] already catches the huge hand-lettered effects; this lexicon catches the small ones
 * that sit on a panel border or on a dark patch where the surround is not a clean bubble either.
 *
 * The lexicon only raises a score. A shout inside a clean bubble still wins the dialogue test, so
 * "HI-YAH!" spoken by a character is translated while the same word painted across the artwork is
 * left alone.
 */
object SfxLexicon {

    private val JAPANESE = setOf(
        "ワッ", "ワ", "ゴゴゴ", "ゴゴ", "ゴ", "ドドド", "ドド", "ド", "バン", "バ", "ガシャ", "ガ",
        "ズズ", "ズ", "キャー", "キャ", "ドン", "バタ", "ピシ", "ギャ", "ニャ", "フフ", "ハハ",
        "オオ", "ウワ", "ジャ", "シュ", "ズド", "ピ", "ポ", "パ", "チ", "キ", "ン", "キュ",
        "ギュ", "ドカ", "ズガ", "メキ", "ビシ", "ピキ", "ゴリ", "ボコ", "グシャ", "チャ", "ジャキ",
        "ピュ", "ヒュ", "フワ", "ワー", "キャ", "ウ", "ア", "オ", "エ", "イ", "ーン", "ゴゴゴゴ",
    )

    private val ENGLISH = setOf(
        "BAM", "POW", "CRASH", "BOOM", "WHOOSH", "THUD", "SLAM", "BANG", "CLANG", "SMASH",
        "WHAM", "ZAP", "WHOMP", "THWACK", "RUMBLE", "SPLASH", "CREAK", "SNAP", "POP", "TWANG",
        "KRAK", "KABOOM", "HIYAH", "HIYA", "HAH", "HAHA", "HUFF", "PUFF", "GASP", "SIGH",
    )

    private val KOREAN = setOf(
        "휙", "슥", "쾅", "쿵", "탁", "덜컥", "쨍", "찍", "삐", "삐익", "우르르", "와르르",
        "두근", "두근두근", "하하", "헉", "허억", "으악", "앗", "아", "어", "오", "휙휙",
    )

    /** Text that is an onomatopoeia in [mode]'s source script, or null when it is not one. */
    fun match(text: String, mode: ComicMode): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it == '?' || it == '!' || it == '.' || it == '。' || it == '！' || it == '？' }) {
            return null
        }
        val compact = trimmed.filterNot { it.isWhitespace() || it == 'ー' || it == '・' || it == '…' }
        if (compact.isEmpty() || compact.length > 12) return null
        if (compact.split(Regex("\\s+")).size > 2) return null

        val japanese = compact.all { it in '\u30A0'..'\u30FF' || it in '\uFF66'..'\uFF9D' }
        if (japanese && (compact in JAPANESE || repeated(compact))) return compact

        val english = compact.all { it.isLetter() || it == '-' } && compact.all { it.isUpperCase() }
        if (english && (compact in ENGLISH || repeated(compact))) return compact

        val korean = compact.all { it in '\uAC00'..'\uD7A3' }
        if (korean && (compact in KOREAN || repeated(compact))) return compact

        // A Japanese column read as one long katakana run is still a sound effect when every
        // character is the same, e.g. ゴゴゴゴ.
        if (japanese && repeated(compact)) return compact
        return null
    }

    private fun repeated(text: String): Boolean {
        if (text.length < 2) return false
        val first = text.first()
        return text.all { it == first }
    }
}
