package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.LetteringOrientation
import com.manhwatranslate.core.model.RubySpan
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextPart
import com.manhwatranslate.core.model.TextRegion

/**
 * Removes Japanese furigana (ruby) from the sentence handed to the translator.
 *
 * A manga bubble can print a small kana run beside every kanji. OCR sometimes returns that run as
 * its own line, sometimes inside the line's text, and sometimes as element boxes inside one line.
 * Feeding it to the translator produces doubled syllables and sentences that no longer match the
 * artwork. The ruby is still part of the original lettering, so its box stays in [TextRegion.ruby]
 * and the eraser covers it with the rest of the bubble; only the text the translator reads is
 * shortened.
 *
 * The filter is conservative: it needs a small kana-only run next to a kanji run, and it refuses to
 * touch a line that is not clearly smaller than the page's own lettering. A short shout on its own
 * is dialogue, not ruby.
 */
object RubyFilter {

    /** A ruby run is this share of the main lettering's height, at most. */
    private const val RUBY_HEIGHT_RATIO = 0.62f

    /** How far the search for the kanji a ruby run belongs to reaches, in ruby heights. */
    private const val ADJACENCY_HEIGHTS = 2.2f

    /**
     * Absorbs small kana/OCR fragments that sit inside a larger dialogue region.
     *
     * ML Kit can return each furigana run as its own block, so grouping sees two regions at the
     * same place and only the large one reaches [refine]. The leftover block is then translated
     * and drawn as a tiny line of its own. When a tiny block lies inside a larger Japanese region
     * and is shorter than that region's lettering, it is part of the same lettering: move its box
     * into the main region's ruby spans (so the eraser still covers it) and drop the separate
     * region. Small separate speech bubbles are not contained by the main box and stay untouched.
     */
    fun absorbFragments(regions: List<TextRegion>): List<TextRegion> {
        if (regions.size < 2) return regions
        val working = ArrayList(regions)
        var changed = true
        while (changed) {
            changed = false
            outer@ for (index in working.indices) {
                val candidate = working[index]
                if (!isFragment(candidate)) continue
                val mainIndex = working.indices
                    .filter { it != index && isFragmentHost(candidate, working[it]) }
                    .maxByOrNull { working[it].box.area }
                    ?: continue
                val main = working[mainIndex]
                val spans = candidate.lines
                    .ifEmpty { listOf(TextLine(candidate.box, candidate.text)) }
                    .filter { it.text.isNotBlank() }
                    .map { RubySpan(it.box, it.text) }
                working[mainIndex] = main.copy(ruby = main.ruby + candidate.ruby + spans)
                working.removeAt(index)
                changed = true
                break@outer
            }
        }
        return working
    }

    private fun isFragment(region: TextRegion): Boolean =
        region.text.isNotBlank() &&
            region.letterCount <= 8 &&
            region.lines.size <= 2 &&
            !region.text.contains('?') && !region.text.contains('!') &&
            !region.text.contains('？') && !region.text.contains('！')

    private fun isFragmentHost(fragment: TextRegion, main: TextRegion): Boolean {
        if (main === fragment || main.text.isBlank()) return false
        if (main.box.area < fragment.box.area * 2) return false
        if (main.box.height < fragment.box.height * 1.25f) return false
        val median = median(main.lines.map { it.box.height })
        if (fragment.box.height > median * 0.75f) return false
        if (!main.box.expanded(6).contains(fragment.box.centerX, fragment.box.centerY)) return false
        // A fragment whose own box carries a full sentence is a separate caption/bubble that
        // happens to share a parent box; only the short ruby-like runs belong to the main block.
        return fragment.letterCount < main.letterCount ||
            fragment.lines.all { line -> isKanaOnly(line.text) || containsKanji(line.text) }
    }

    fun refine(region: TextRegion): TextRegion {
        if (region.lines.isEmpty() || !hasJapanese(region.text)) return region
        val ruby = ArrayList<RubySpan>()
        val kept = ArrayList<TextLine>()
        // A bubble can carry several furigana runs beside a single kanji line. Taking the median
        // of every line would then describe the ruby itself, not the text it annotates.
        val mainLines = region.lines.filter { containsKanji(it.text) }
        val medianHeight = median((mainLines.ifEmpty { region.lines }).map { it.box.height })

        for (line in region.lines) {
            val parts = line.parts.filter { it.text.isNotBlank() }
            if (parts.size >= 2) {
                val mainParts = parts.filter { part -> !isKanaOnly(part.text) || containsKanji(part.text) }
                val mainHeight = median(mainParts.map { it.box.height }.ifEmpty { parts.map { it.box.height } })
                val small = parts.filter { part ->
                    part.box.height <= mainHeight * RUBY_HEIGHT_RATIO &&
                        isKanaOnly(part.text) &&
                        adjacentToKanji(part, parts)
                }
                if (small.isNotEmpty()) {
                    small.forEach { ruby += RubySpan(it.box, it.text) }
                    val remaining = parts.filter { it !in small }
                    val text = remaining.joinToString("") { it.text }.trim()
                    if (text.isEmpty()) continue
                    kept += line.copy(
                        text = text,
                        parts = remaining,
                        box = remaining.map { it.box }.reduce { left, right -> left.union(right) },
                    )
                    continue
                }
            }

            if (line.box.height <= medianHeight * RUBY_HEIGHT_RATIO &&
                isKanaOnly(line.text) &&
                adjacentToKanji(line.box, region.lines.filter { it !== line }.map { it.box to it.text })
            ) {
                ruby += RubySpan(line.box, line.text)
                continue
            }

            kept += line
        }

        if (ruby.isEmpty()) return region
        val vertical = isVertical(region)
        val text = if (vertical) {
            kept.joinToString("") { it.text }.trim()
        } else {
            kept.joinToString(" ") { it.text }.trim()
        }
        return region.copy(
            lines = kept,
            text = text,
            ruby = region.ruby + ruby,
            orientation = when {
                region.orientation != LetteringOrientation.UNKNOWN -> region.orientation
                vertical -> LetteringOrientation.VERTICAL
                else -> LetteringOrientation.HORIZONTAL
            },
        )
    }

    private fun hasJapanese(text: String): Boolean =
        text.any { it in '\u3040'..'\u30FF' || it in '\u3400'..'\u9FFF' }

    private fun isKanaOnly(text: String): Boolean {
        val visible = text.filter { !it.isWhitespace() }
        if (visible.isEmpty()) return false
        return visible.all { character ->
            character in '\u3040'..'\u309F' ||
                character in '\u30A0'..'\u30FF' ||
                character in '\uFF66'..'\uFF9D' ||
                character == 'ー' || character == '・' || character == '〜' || character == '～' ||
                character in "。、！？…「」『』（）()!?.,".toSet()
        } && visible.any { character ->
            character in '\u3040'..('\u309F') ||
                character in '\u30A0'..'\u30FF' ||
                character in '\uFF66'..'\uFF9D'
        }
    }

    private fun containsKanji(text: String): Boolean =
        text.any { it in '\u3400'..'\u9FFF' || it in '\uF900'..'\uFAFF' }

    private fun adjacentToKanji(part: TextPart, parts: List<TextPart>): Boolean {
        val reach = part.box.height.coerceAtLeast(4) * ADJACENCY_HEIGHTS
        val search = part.box.expanded(reach.toInt())
        return parts.any { other ->
            other !== part &&
                containsKanji(other.text) &&
                search.intersects(other.box)
        }
    }

    private fun adjacentToKanji(box: RectI, others: List<Pair<RectI, String>>): Boolean {
        val reach = box.height.coerceAtLeast(4) * ADJACENCY_HEIGHTS
        val search = box.expanded(reach.toInt())
        return others.any { (otherBox, text) -> containsKanji(text) && search.intersects(otherBox) }
    }

    private fun isVertical(region: TextRegion): Boolean {
        if (region.orientation == LetteringOrientation.VERTICAL) return true
        val lines = region.lines
        if (lines.isEmpty()) return false
        val widths = lines.map { it.box.width }.filter { it > 0 }.sorted()
        val heights = lines.map { it.box.height }.filter { it > 0 }.sorted()
        if (widths.isEmpty() || heights.isEmpty()) return false
        return heights[heights.size / 2] > widths[widths.size / 2] * 1.4f
    }

    private fun median(values: List<Int>): Int {
        if (values.isEmpty()) return 1
        val sorted = values.filter { it > 0 }.sorted()
        if (sorted.isEmpty()) return 1
        return sorted[sorted.size / 2].coerceAtLeast(1)
    }
}
