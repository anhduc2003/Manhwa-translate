package com.manhwatranslate.core.translate

/**
 * A phrase that has to be rendered the same way on every page: a character name, a skill, a place,
 * an honorific. A backend that writes "Kang Min-ho" on page 3 and "Khang Minho" on page 40 reads
 * like a different translator took over, which is the fastest way to lose a reader.
 */
data class GlossaryTerm(val source: String, val target: String)

/**
 * Reads the user's glossary box (`gốc = dịch`, `gốc -> dịch`, `gốc => dịch`) and applies it.
 *
 * The source side is matched longest-first in a single pass. Longest-first is what makes an entry
 * like "Luffy Gear 5 = Luffy Bánh Răng 5" win over a shorter "Luffy = Luffy"; a single pass is what
 * keeps one rule from rewriting the text a previous rule just produced.
 */
object GlossarySheet {

    private const val MAX_SOURCE_LENGTH = 80
    private const val MAX_TARGET_LENGTH = 120

    fun parse(rules: String): List<GlossaryTerm> {
        if (rules.isBlank()) return emptyList()
        val terms = ArrayList<GlossaryTerm>()
        val seen = HashSet<String>()
        for (rawLine in rules.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) continue
            val separator = when {
                "=>" in line -> line.indexOf("=>") to 2
                "->" in line -> line.indexOf("->") to 2
                "=" in line -> line.indexOf("=") to 1
                else -> null
            } ?: continue
            val source = line.substring(0, separator.first).trim()
            val target = line.substring(separator.first + separator.second).trim()
            if (source.isEmpty() || target.isEmpty()) continue
            if (source.length > MAX_SOURCE_LENGTH || target.length > MAX_TARGET_LENGTH) continue
            if (!seen.add(source.lowercase())) continue
            terms += GlossaryTerm(source, target)
        }
        return terms
    }

    fun apply(text: String, terms: List<GlossaryTerm>): String {
        if (text.isBlank() || terms.isEmpty()) return text
        val usable = terms.filter { it.source.isNotBlank() && it.target.isNotBlank() }
        if (usable.isEmpty()) return text

        val bySource = usable.associateBy { it.source.lowercase() }
        val alternation = usable
            .distinctBy { it.source.lowercase() }
            .sortedByDescending { it.source.length }
            .joinToString("|") { Regex.escape(it.source) }
        if (alternation.isEmpty()) return text

        val pattern = Regex("""(?<![\p{L}\p{N}])(?:$alternation)(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
        return pattern.replace(text) { match ->
            bySource[match.value.lowercase()]?.target ?: match.value
        }
    }
}
