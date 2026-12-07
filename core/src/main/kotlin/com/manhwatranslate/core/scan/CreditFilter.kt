package com.manhwatranslate.core.scan

import com.manhwatranslate.core.model.TextRegion

/**
 * Recognises the lettering a chapter carries for its own sake rather than as dialogue: site
 * addresses, Discord invites and scanlation credits. Translating that text erases the group's
 * mark and draws Vietnamese over a banner, which looks worse than leaving the page as it is, so
 * those regions are kept untouched.
 *
 * A scanlation team signs a strip in the top or bottom corner as often as in a paragraph, and
 * those signatures are one or two words ("OMEGASCANS", "Staff"), which the multi-word rule below
 * never saw. The band rule catches them: a short line of letters in the strip's edge band that
 * names a team, a role or a site is a credit, not dialogue.
 */
object CreditFilter {

    private val DOMAIN = Regex("""[a-z0-9-]+\s*\.\s*(com|org|net|gg|io|me|xyz|tv|co|vn|info|site|app)\b""", RegexOption.IGNORE_CASE)

    private val CREDIT_WORDS = setOf(
        "scans", "scanslation", "scanlation", "translator", "translated", "typesetter",
        "proofreader", "redraw", "redrawer", "editor", "discord", "patreon", "ko-fi", "kofi",
        "read", "early", "credits", "chapter", "episode",
        "staff", "author", "artist", "writer", "story", "drawing", "lettering", "cleaner",
    )

    /** A team name carries "scan" inside it: Omega Scans, AMEGA SCANS, Asura Scans. */
    private val TEAM_TOKEN = Regex("""^[a-z]*scan(s|lation)?[a-z]*$""", RegexOption.IGNORE_CASE)

    /** Share of a strip's height that belongs to the credits banner at either end. */
    private const val TOP_BAND = 0.12
    private const val BOTTOM_BAND = 0.08

    fun isPageCredit(region: TextRegion, pageWidth: Int = 0, pageHeight: Int = 0): Boolean {
        val text = region.text.lowercase()
        if (text.isBlank()) return false
        if (DOMAIN.containsMatchIn(text)) return true
        val words = text.split(Regex("[^a-z0-9\u00C0-\u024F]+")).filter { it.isNotBlank() }
        if (words.size >= 3) {
            return words.count { it in CREDIT_WORDS } >= 2 &&
                words.count { it in CREDIT_WORDS } * 2 >= words.size
        }
        if (pageHeight <= 0) return false
        if (!inEdgeBand(region, pageHeight)) return false
        if (words.isEmpty() || words.size > 4) return false
        // Uppercase is the usual signature style, but "Staff" is title case; what matters here is
        // that the line sits in the banner strip and names a role, a team or a site.
        return words.any { it in CREDIT_WORDS || TEAM_TOKEN.matches(it) }
    }

    private fun inEdgeBand(region: TextRegion, pageHeight: Int): Boolean {
        val top = region.box.top.toDouble() / pageHeight
        val bottom = region.box.bottom.toDouble() / pageHeight
        if (top <= TOP_BAND && region.box.height <= pageHeight * 0.06) return true
        return bottom >= 1.0 - BOTTOM_BAND && region.box.height <= pageHeight * 0.06
    }
}
