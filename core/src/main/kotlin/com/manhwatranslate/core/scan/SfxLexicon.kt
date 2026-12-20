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
        // A manga effect is often drawn as a busy texture rather than one word: sparks, footsteps,
        // a heartbeat. They are katakana runs of two to four syllables, which the generic lexicon
        // has no entry for and which the surround test alone reads as artwork instead of a shout.
        "ズバッ", "バキッ", "ドサッ", "ガンッ", "ピカッ", "キラキラ", "ワクワク", "ドキドキ",
        "ズキズキ", "ニヤニヤ", "ムカムカ", "ゴクゴク", "バリバリ", "ガリガリ", "グングン", "ズンズン",
        "ドクドク", "ズズズ", "ゴゴゴゴゴ", "ウワア", "キャア",
    )

    private val ENGLISH = setOf(
        "BAM", "POW", "CRASH", "BOOM", "WHOOSH", "THUD", "SLAM", "BANG", "CLANG", "SMASH",
        "WHAM", "ZAP", "WHOMP", "THWACK", "RUMBLE", "SPLASH", "CREAK", "SNAP", "POP", "TWANG",
        "KRAK", "KABOOM", "HIYAH", "HIYA", "HAH", "HAHA", "HUFF", "PUFF", "GASP", "SIGH",
        "CLANK", "THUMP", "STOMP", "RATTLE", "CRUNCH", "SCREECH", "HISS", "GROWL", "ROAR",
        "CLATTER", "SHATTER", "SWOOSH", "GRR", "RIP", "TEAR", "WHIP", "WHIRR", "CHUG",
    )

    private val KOREAN = setOf(
        "휙", "슥", "쾅", "쿵", "탁", "덜컥", "쨍", "찍", "삐", "삐익", "우르르", "와르르",
        "두근", "두근두근", "하하", "헉", "허억", "으악", "앗", "아", "어", "오", "휙휙",
        // Manhwa draws its effects as brushy hangul on the artwork: wind, a growl, footsteps on
        // stone. Without them the display-type test still needs the letters to be huge, so a
        // medium-sized effect painted across a panel was read as a caption and translated over.
        "슬렁", "으르렁", "부들부들", "씩씩", "웅웅", "짜잔", "철컥", "덜컹", "우당탕", "꽈광",
        "타앙", "빠앙", "위잉", "지잉", "째잉", "뚜둑", "두둑", "찌릿", "하악", "크윽", "흐읍",
        "주르륵", "딸깍", "부스스", "캬악", "끼익", "삐걱", "휘이익",
    )

    private val CHINESE = setOf(
        "轰", "轰隆", "砰", "砰砰", "啪", "啪啪", "咚", "咚咚", "咔嚓", "哗", "哗啦", "嘭", "嘭嘭",
        "咣", "咣当", "嘶", "呼呼", "沙沙", "滋滋", "嘿嘿", "哈哈",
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
        if (korean && (compact in KOREAN || repeated(compact) || repeatedSyllable(compact) != null)) {
            return compact
        }

        // Chinese manhua draws its effects as one or two hanzi repeated: 轰轰, 砰砰. Hanzi are also
        // kanji, so this is only used where the page reads Chinese.
        val chinese = compact.all { it in '\u4E00'..'\u9FFF' }
        if (chinese && (compact in CHINESE || repeatedSyllable(compact) != null)) return compact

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

    /**
     * The same short syllable written twice or more: ワクワク, ドキドキ, 두근두근, 轰轰.
     *
     * A sound effect is the one kind of lettering an artist writes by repeating a stroke group, and
     * the repetition is what makes it a shout rather than a word: a two-to-four character run that
     * is one unit repeated is never a sentence in any of the source languages.
     */
    private fun repeatedSyllable(text: String): String? {
        if (text.length < 2 || text.length > 12) return null
        for (size in 2..3) {
            if (text.length % size != 0) continue
            val count = text.length / size
            if (count < 2) continue
            val unit = text.substring(0, size)
            if ((1 until count).all { text.substring(it * size, it * size + size) == unit }) return unit
        }
        return null
    }
}
