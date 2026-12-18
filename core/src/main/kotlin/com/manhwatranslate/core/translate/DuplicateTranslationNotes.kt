package com.manhwatranslate.core.translate

import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion

/**
 * Says on the page report when one translated sentence was drawn in two places.
 *
 * The reader cannot show a region's box for every block, so a page whose translations duplicate
 * is the one case worth naming: two boxes that came out with the same translated sentence mean
 * either the page really has the line twice or the pipeline kept two regions for one bubble, and
 * the note's boxes say which. It is the first thing to look at when a reader says a translation
 * was pushed onto the artwork.
 */
object DuplicateTranslationNotes {

    fun find(
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        minLetters: Int = 12,
        limit: Int = 2,
    ): List<String> {
        if (regions.size < 2 || translations.size < 2) return emptyList()
        val byId = regions.associateBy { it.id }
        val groups = LinkedHashMap<String, MutableList<RegionTranslation>>()
        for (translation in translations) {
            val text = translation.translatedText.trim()
            if (text.count { it.isLetterOrDigit() } < minLetters) continue
            if (translation.regionId !in byId) continue
            groups.getOrPut(text) { ArrayList(2) } += translation
        }
        val notes = ArrayList<String>(limit)
        for ((text, group) in groups) {
            if (notes.size >= limit) break
            if (group.size < 2) continue
            val boxes = group.mapNotNull { byId[it.regionId]?.box }.distinct()
            if (boxes.size < 2) continue
            val where = boxes.joinToString(" / ") { "[${it.left},${it.top},${it.right},${it.bottom}]" }
            notes += "một câu được vẽ ở nhiều vùng: $where — \"${text.take(28)}\""
        }
        return notes
    }
}
