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
}
