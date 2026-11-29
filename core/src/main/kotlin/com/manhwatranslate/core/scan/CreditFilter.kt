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
        "scans", "scanslation", "scanlation", "translator", "translated", "typesetter",
        "proofreader", "redraw", "redrawer", "editor", "discord", "patreon", "ko-fi", "kofi",
        "read", "early", "credits", "chapter", "episode",
    )

    /** The same short mark stamped over the artwork this many times is a watermark, not lettering. */
    private const val WATERMARK_MIN_REPEATS = 3

    private const val WATERMARK_MAX_CHARS = 24

    fun isPageCredit(region: TextRegion): Boolean {
        val text = region.text.lowercase()
        if (text.isBlank()) return false
        if (DOMAIN.containsMatchIn(text)) return true
        val words = text.split(Regex("[^a-z0-9\u00C0-\u024F]+")).filter { it.isNotBlank() }
        if (words.size >= 3) {
            return words.count { it in CREDIT_WORDS } >= 2 &&
                words.count { it in CREDIT_WORDS } * 2 >= words.size
        }
        return false
    }

    /**
     * The ids of every region that belongs to the page's own furniture rather than to its
     * dialogue: the credits themselves, and any short mark stamped over the artwork again and
     * again. A stamp has no bubble of its own, so translated it lands as text on bare artwork —
     * and every copy of it is erased and repainted with a colour sampled from the picture behind.
     */
    fun pageFurniture(regions: List<TextRegion>): Set<Int> {
        val marks = HashSet<Int>()
        regions.filter(::isPageCredit).forEach { marks += it.id }
        marks += watermarks(regions)
        return marks
    }

    /** Short text stamped over the artwork more than once: a watermark, not something to read. */
    private fun watermarks(regions: List<TextRegion>): Set<Int> {
        val copies = regions
            .filter { it.text.length in 1..WATERMARK_MAX_CHARS }
            .groupBy { it.text.lowercase().filter { letter -> letter.isLetterOrDigit() } }
        return copies
            .filter { (key, members) ->
                key.count { it.isLetter() } >= 2 && members.size >= WATERMARK_MIN_REPEATS
            }
            .values
            .flatMap { it }
            .map { it.id }
            .toSet()
    }
}
