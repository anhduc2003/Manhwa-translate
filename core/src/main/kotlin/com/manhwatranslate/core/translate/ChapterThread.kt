package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.SourceScript

/**
 * What the pages before this one already said, so a chapter is translated as one script.
 *
 * A webtoon chapter is read as thirty images that each get their own OCR and translation call. The
 * model that translates page eleven has no idea that page ten ended with a challenge answered here,
 * or that the two leads have been addressing each other as "em–anh" since page two; without memory
 * it re-invents the relationship every page, which is exactly the broken seam a reader notices.
 *
 * This keeps a short, bounded record — the last few pages' source/translation pairs, the address
 * terms the chapter has shown, and the pronoun pair the translation has settled into — and hands it
 * to the next page's prompt as read-only context.
 *
 * The record is keyed by page, not by arrival: three strips are in flight at once, so page 4 can
 * finish before page 3. A page only ever sees the lines of the pages before it (and, for a tall
 * page cut into slices, the slices already finished above it), never dialogue from a later page.
 */
class ChapterThread(
    private val pairLimit: Int = 16,
    private val noteLimit: Int = 8,
) {

    private val pages = LinkedHashMap<Int, MutableList<TranslationPair>>()
    private val notes = LinkedHashSet<String>()
    private var settledPronoun: String = ""
    private var key: String = ""
    private var storedPairs = 0

    /** Starts a fresh chapter when the reader moves to another page of the site. */
    @Synchronized
    fun begin(chapterKey: String) {
        if (chapterKey == key) return
        key = chapterKey
        pages.clear()
        notes.clear()
        settledPronoun = ""
        storedPairs = 0
    }

    @Synchronized
    fun reset() {
        key = ""
        pages.clear()
        notes.clear()
        settledPronoun = ""
        storedPairs = 0
    }

    /**
     * Adds one finished piece of the chapter — a page, or one slice of a tall page — under the
     * strip's own [stripIndex] (the reader's 0-based image index). Called as each piece lands, so the next piece already sees its
     * predecessor; a piece that finishes early still waits its turn in the reading order.
     */
    @Synchronized
    fun record(stripIndex: Int, script: SourceScript, translated: List<TranslationPair>) {
        if (translated.isEmpty()) return
        val clean = translated.mapNotNull { pair ->
            val source = pair.source.replace('\n', ' ').trim()
            val target = pair.translated.replace('\n', ' ').trim()
            if (source.isEmpty() || target.isEmpty() || source == target) null else TranslationPair(source, target)
        }
        if (clean.isEmpty()) return
        pages.getOrPut(stripIndex) { ArrayList() }.apply {
            addAll(clean)
            storedPairs += clean.size
        }
        trimToLimit()
        val addressScript = if (script.isAuto) dominantScript(clean) else script
        AddressTerms.signals(clean.map { it.source }, addressScript, limit = noteLimit).forEach {
            notes.add(it.note())
        }
        while (notes.size > noteLimit) {
            val oldest = notes.firstOrNull() ?: break
            notes.remove(oldest)
        }
        pronounPairIn(clean.joinToString("\n") { it.translated })?.let { settledPronoun = it }
    }

    /**
     * The context a piece at [stripIndex] translates with: every line of the pages before it, plus
     * the slices of its own page that already finished, and never a later page's dialogue.
     */
    @Synchronized
    fun context(
        stripIndex: Int,
        pageUrl: String,
        pageCount: Int,
        chapterTitle: String = "",
        sourceLines: List<String> = emptyList(),
    ): TranslationContext {
        val earlier = ArrayList<TranslationPair>(storedPairs)
        for ((index, pairs) in pages.toSortedMap()) {
            if (index > stripIndex) break
            earlier += pairs
        }
        return TranslationContext(
            pageUrl = pageUrl,
            pageIndex = stripIndex + 1,
            pageCount = pageCount,
            chapterTitle = chapterTitle,
            sourceLines = sourceLines,
            recentPairs = earlier.takeLast(pairLimit),
            continuityNotes = buildList {
                if (settledPronoun.isNotBlank()) {
                    add(
                        "Cặp xưng hô đã dùng từ các trang trước của chương: $settledPronoun — " +
                            "giữ nguyên nếu vẫn cùng quan hệ, chỉ đổi khi cảnh đổi rõ rệt",
                    )
                }
                addAll(notes)
            },
            settledPronounPair = settledPronoun,
        )
    }

    private fun trimToLimit() {
        while (storedPairs > pairLimit && pages.isNotEmpty()) {
            val oldestIndex = pages.keys.minOrNull() ?: return
            val oldest = pages[oldestIndex] ?: return
            val dropped = oldest.size.coerceAtMost(storedPairs - pairLimit)
            repeat(dropped) { oldest.removeAt(0) }
            storedPairs -= dropped
            if (oldest.isEmpty()) pages.remove(oldestIndex)
        }
    }

    private fun dominantScript(pairs: List<TranslationPair>): SourceScript =
        pairs.groupingBy { scriptOf(it.source) }.eachCount()
            .filterKeys { !it.isAuto }
            .maxByOrNull { it.value }
            ?.key ?: SourceScript.AUTO

    private fun scriptOf(text: String): SourceScript = when {
        text.any { it in '\uAC00'..'\uD7A3' || it in '\u1100'..'\u11FF' } -> SourceScript.KOREAN
        text.any { it in '\u3040'..'\u30FF' } -> SourceScript.JAPANESE
        text.any { it in '\u4E00'..'\u9FFF' } -> SourceScript.CHINESE
        else -> SourceScript.LATIN
    }

    /**
     * The pair the translation has actually been using. A model drifts between "tôi/cậu" and
     * "tao/mày" across pages; once one pair dominates the chapter's finished lines, naming it in
     * the next prompt is what keeps a page from restyling the relationship again.
     */
    private fun pronounPairIn(text: String): String? {
        if (text.isBlank()) return null
        var best: String? = null
        var bestScore = MIN_PAIR_USES - 1
        for (pair in PRONOUN_PAIRS) {
            // Both halves of a pair have to be in use: a page where "mày" appears but "tao" never
            // does is addressing, not the chapter's own voice.
            val score = minOf(countTerm(text, pair.first), countTerm(text, pair.second))
            if (score > bestScore) {
                bestScore = score
                best = "${pair.first}–${pair.second}"
            }
        }
        return best
    }

    private fun countTerm(text: String, term: String): Int =
        Regex("""(?<![\p{L}\p{N}])${Regex.escape(term)}(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
            .findAll(text)
            .count()

    private companion object {
        /** One use is an accident of the scene; two of each is the chapter's habit. */
        const val MIN_PAIR_USES = 2

        val PRONOUN_PAIRS: List<Pair<String, String>> = listOf(
            "tao" to "mày",
            "tôi" to "cậu",
            "ta" to "ngươi",
            "em" to "anh",
            "em" to "chị",
            "anh" to "em",
            "tôi" to "anh",
            "tôi" to "chị",
            "con" to "mẹ",
            "con" to "bố",
            "cháu" to "ông",
            "cháu" to "bà",
            "mình" to "cậu",
        )
    }
}
