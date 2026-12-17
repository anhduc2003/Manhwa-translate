package com.manhwatranslate.core.scan

import com.manhwatranslate.core.model.TextRegion

/**
 * Recognises the lettering a chapter carries for its own sake rather than as dialogue: site
 * addresses, Discord invites and scanlation credits. Translating that text erases the group's
 * mark and draws Vietnamese over a banner, which looks worse than leaving the page as it is, so
 * those regions are kept untouched.
 */
object CreditFilter {

    private val DOMAIN = Regex("""[a-z0-9-]+\s*\.\s*(com|org|net|gg|io|me|xyz|tv|co|vn|info|site|app)\b""", RegexOption.IGNORE_CASE)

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

    private val PAGE_NUMBER = Regex("""^\d{1,3}$""")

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
        val scanWord = words.any { it in SCAN_WORDS }
        if (scanWord) {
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
            return credits >= 2 && credits * 2 >= words.size
        }
        return false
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
