package com.manhwatranslate.core.scan

import com.manhwatranslate.core.model.TextRegion

/**
 * Recognises the lettering a chapter carries for its own sake rather than as dialogue: site
 * addresses, Discord invites and scanlation credits. Translating that text erases the group's
 * mark and draws Vietnamese over a banner, which looks worse than leaving the page as it is, so
 * those regions are kept untouched.
 */
object CreditFilter {

    /**
     * A site address as a whole token. The dot has to sit on the word that follows it: a space
     * after the dot is a sentence ending ("STAY WITH ME. ME AND YOU"), and reading the next word
     * as a top-level domain skipped the line as page furniture. Spaces before the dot stay
     * allowed, because banners do write "DISCORD .GG".
     */
    private val DOMAIN = Regex("""[a-z0-9-]+\s*\.(com|org|net|gg|io|me|xyz|tv|co|vn|info|site|app)\b""", RegexOption.IGNORE_CASE)

    private val CREDIT_WORDS = setOf(
        "scan", "scans", "scanslation", "scanlations", "scanlation", "scanslations",
        "translator", "translated", "typesetter", "proofreader", "redraw", "redrawer",
        "editor", "cleaner", "discord", "patreon", "ko-fi", "kofi", "read", "early",
        "credits", "chapter", "episode",
    )

    /** A word that names a scanlation group by itself when it appears on a banner. */
    private val SCAN_WORDS = setOf(
        "scan", "scans", "scanlation", "scanlations", "scanslation", "scanslations",
    )

    /** Credit markers in the source scripts; these are not English words. */
    private val CJK_CREDIT_MARKERS = listOf(
        "翻訳", "監修", "最新話", "日本語", "번역", "편집", "연재", "汉化", "漢化", "翻譯",
        "翻译", "嵌字", "校正", "润色", "潤色", "字幕", "制作", "製作",
    )

    /** Words that only a chapter's own outro uses: channels, invites and calls for staff. */
    private val OUTRO_WORDS = setOf(
        "discord", "patreon", "kofi", "ko-fi", "scanlation", "scanlations", "scanlator",
        "recruiting", "recruitment", "recruit", "hiring",
    )

    /** Roles a scanlation group advertises, which no bubble talks about. */
    private val ROLE_WORDS = setOf(
        "translator", "translater", "typesetter", "proofreader", "redrawer", "letterer",
        "cleaner", "editor", "encoder", "recruiter",
    )

    private val PAID_WORDS = setOf("paid", "apply", "salary", "position", "positions", "vacancy")

    /**
     * The word a scanlation card prints beside each role. It is set in the card's decorative face,
     * so OCR returns "Stafr" or "StafF" as often as "Staff"; one letter of noise is still the card.
     */
    private val CARD_WORDS = setOf("staff", "team", "credits", "credit")

    /** Letter pairs a decorative face makes OCR swap, in either direction. */
    private val OCR_CONFUSIONS = setOf(
        'f' to 'r', 'r' to 'f', 'f' to 't', 't' to 'f', 'l' to 'i', 'i' to 'l',
        'i' to 'j', 'j' to 'i', 'c' to 'e', 'e' to 'c', 'o' to '0', '0' to 'o',
    )

    private val PAGE_NUMBER = Regex("""^\d{1,3}$""")

    /** Top-level domains a watermark writes after the group name, with or without its dot. */
    private val DOMAIN_TAILS = setOf(
        "com", "org", "net", "gg", "io", "me", "xyz", "tv", "co", "vn", "info", "site", "app",
    )

    fun isPageCredit(
        region: TextRegion,
        pageWidth: Int = 0,
        pageHeight: Int = 0,
    ): Boolean {
        val text = region.text.lowercase()
        if (text.isBlank()) return false
        if (DOMAIN.containsMatchIn(text)) return true
        if (CJK_CREDIT_MARKERS.any { it in text }) return true
        val words = text.split(Regex("[^a-z0-9\u00C0-\u024F]+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return false

        // "RANGER SCAN" is two words and carries no domain, but it is a banner all the same. A
        // scan word on an all-caps line at the top or bottom of the page is page furniture; the
        // same word in a lowercase sentence ("scan the area") is not.
        //
        // A group names itself as one word — MEGASCANS, OMEGASCANS, REAPERSCANS — so the scan word
        // is also matched as a suffix. Without that, the banner at the top of a chapter was read as
        // dialogue and the group's own mark was erased and redrawn in the translation's face.
        val scanWord = words.any {
            it in SCAN_WORDS || it.endsWith("scans") || it.endsWith("scan") || it.contains("scans")
        }
        if (scanWord) {
            // A watermark in the middle of a strip writes the group and its domain as two words
            // when OCR loses the dot ("omegascans org"). It is still the group's mark, not dialogue.
            if (words.size <= 3 && words.any { it in DOMAIN_TAILS }) return true
            val originalLetters = region.text.filter { it.isLetter() }
            val allCaps = originalLetters.isNotEmpty() && originalLetters.all { it.isUpperCase() }
            val nearEdge = pageHeight > 0 && (
                region.box.top < pageHeight * 0.12f || region.box.bottom > pageHeight * 0.88f
                )
            // A banner is an edge strip ("RANGER SCAN") or a line that names several credits.
            // "SCAN THE AREA" in a bubble is dialogue even though it contains the same word.
            if (nearEdge && allCaps && words.size <= 6) return true
            if (allCaps && words.count { it in CREDIT_WORDS } >= 2) return true
        }

        if (words.size >= 3) {
            val credits = words.count { it in CREDIT_WORDS }
            if (credits >= 2 && credits * 2 >= words.size) return true
        }

        // A card prints one word per slot — "Staff" under TL, PR, ED and QC — and that word on a
        // line of its own is the card, never a bubble. The card sits over artwork, so translating
        // it paints Vietnamese across the group's own title panel.
        if (words.size == 1 && isCardWord(words.first())) return true

        // An invite is written "discord.gg", "discordgg" and "discord gg" on real banners; the
        // first is caught by the domain rule, the other two by the word it starts with. An invite
        // is a credit whatever case it is written in, so this is checked before the caps gate.
        if (words.any { it.startsWith("discord") }) return true

        // A chapter's outro is lettering too: the "read early" pitch and the recruitment ad sit on
        // the last strip over artwork, and translating them paints a block across the artist's
        // panel. They are set in caps and read as channels or roles, which is what separates them
        // from a bubble whose line happens to contain "join" or "paid".
        val caps = region.text.filter { it.isLetter() }.let { it.isNotEmpty() && it.all(Char::isUpperCase) }
        if (!caps) return false
        if (words.any { it in OUTRO_WORDS }) return true
        val roles = words.count { it in ROLE_WORDS }
        if (roles >= 1 && words.any { it in PAID_WORDS }) return true
        if ("paid" in words && (
                words.any { it in PAID_WORDS && it != "paid" } ||
                    "mtl" in words || "fonts" in words || "font" in words
                )
        ) {
            return true
        }
        if (roles >= 2) return true
        if ("join" in words && ("discord" in words || "server" in words)) return true
        return "read" in words &&
            ("chapter" in words || "chapters" in words) &&
            "early" in words
    }

    private fun isCardWord(word: String): Boolean {
        if (word in CARD_WORDS) return true
        // Only the pairs a decorative face actually swaps are forgiven: "Stafr" for "Staff". A
        // blanket one-letter tolerance would read "STUFF" as the card as well.
        return CARD_WORDS.any { candidate ->
            if (candidate.length != word.length) return@any false
            val off = candidate.indices.filter { candidate[it] != word[it] }
            off.size == 1 && (candidate[off[0]] to word[off[0]]) in OCR_CONFUSIONS
        }
    }

    /**
     * Page numbers are small numeric strips at the page edge. Translating "20" into "20" and
     * erasing the folio is noise, and on a manga page the number can be inside a panel.
     */
    fun isPageNumber(
        region: TextRegion,
        pageWidth: Int = 0,
        pageHeight: Int = 0,
    ): Boolean {
        val text = region.text.trim()
        if (!PAGE_NUMBER.matches(text)) return false
        if (pageHeight <= 0 || pageWidth <= 0) return true
        val nearBottom = region.box.top > pageHeight * 0.88f
        val nearTop = region.box.bottom < pageHeight * 0.08f
        val small = region.box.height <= pageHeight * 0.06f
        return (nearBottom || nearTop) && small
    }
}
