package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationStatus
import java.util.Locale

/**
 * Pure, testable text & region geometry operations for the Manhwa canvas editor.
 */
object TextEditOperations {

    private val vietnameseLocale = Locale.forLanguageTag("vi-VN")

    fun toUpperCase(text: String): String = text.uppercase(vietnameseLocale)

    fun toLowerCase(text: String): String = text.lowercase(vietnameseLocale)

    fun toSentenceCase(text: String): String {
        val lower = text.lowercase(vietnameseLocale)
        val out = StringBuilder(lower.length)
        var capitalizeNext = true
        for (ch in lower) {
            if (capitalizeNext && ch.isLetter()) {
                out.append(ch.toString().uppercase(vietnameseLocale))
                capitalizeNext = false
            } else {
                out.append(ch)
                if (ch == '.' || ch == '!' || ch == '?' || ch == '\n' || ch == '…') {
                    capitalizeNext = true
                }
            }
        }
        return out.toString()
    }

    /** Normalizes common OCR/translation punctuation quirks for clean Manhwa lettering. */
    fun cleanManhwaPunctuation(text: String): String {
        var result = text.replace("\r\n", "\n").replace('\r', '\n')
        result = result.replace("...", "…")
        result = result.replace(Regex("[ \t]{2,}"), " ")
        result = result.replace(Regex(" +([,.!?;:…])"), "$1")
        result = result.replace(Regex("!\\s+\\?"), "!?")
        result = result.replace(Regex("\\?\\s+!"), "?!")
        return result.lines().joinToString("\n") { it.trim() }.trim()
    }

    data class ReplaceResult(
        val translations: List<RegionTranslation>,
        val replacedRegions: Int,
        val replacedOccurrences: Int,
    )

    fun findAndReplaceAll(
        translations: List<RegionTranslation>,
        query: String,
        replacement: String,
        ignoreCase: Boolean = true,
    ): ReplaceResult {
        if (query.isEmpty()) return ReplaceResult(translations, 0, 0)
        val regex = Regex(
            Regex.escape(query),
            if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet(),
        )
        var regionsChanged = 0
        var occurrences = 0
        val updated = translations.map { tr ->
            val count = regex.findAll(tr.translatedText).count()
            if (count == 0) {
                tr
            } else {
                regionsChanged++
                occurrences += count
                tr.copy(
                    translatedText = regex.replace(tr.translatedText, Regex.escapeReplacement(replacement)),
                    status = TranslationStatus.EDITED,
                )
            }
        }
        return ReplaceResult(updated, regionsChanged, occurrences)
    }

    fun moveRegion(region: TextRegion, dx: Int, dy: Int, pageWidth: Int, pageHeight: Int): TextRegion {
        val w = region.box.width
        val h = region.box.height
        val clampedLeft = (region.box.left + dx).coerceIn(0, (pageWidth - w).coerceAtLeast(0))
        val clampedTop = (region.box.top + dy).coerceIn(0, (pageHeight - h).coerceAtLeast(0))
        val actualDx = clampedLeft - region.box.left
        val actualDy = clampedTop - region.box.top
        return region.translated(actualDx, actualDy)
    }

    fun resizeRegion(region: TextRegion, newBox: RectI, pageWidth: Int, pageHeight: Int): TextRegion {
        val clamped = RectI(
            left = newBox.left.coerceIn(0, (pageWidth - 20).coerceAtLeast(0)),
            top = newBox.top.coerceIn(0, (pageHeight - 20).coerceAtLeast(0)),
            right = newBox.right.coerceIn(20, pageWidth),
            bottom = newBox.bottom.coerceIn(20, pageHeight),
        )
        val fixed = RectI(
            left = minOf(clamped.left, clamped.right - 20).coerceAtLeast(0),
            top = minOf(clamped.top, clamped.bottom - 20).coerceAtLeast(0),
            right = maxOf(clamped.right, minOf(clamped.left, clamped.right - 20) + 20).coerceAtMost(pageWidth),
            bottom = maxOf(clamped.bottom, minOf(clamped.top, clamped.bottom - 20) + 20).coerceAtMost(pageHeight),
        )
        val scaledLines = if (region.lines.isEmpty()) {
            listOf(TextLine(fixed, region.text))
        } else {
            val oldW = region.box.width.coerceAtLeast(1).toFloat()
            val oldH = region.box.height.coerceAtLeast(1).toFloat()
            val scaleX = fixed.width / oldW
            val scaleY = fixed.height / oldH
            region.lines.map { line ->
                val l = fixed.left + ((line.box.left - region.box.left) * scaleX).toInt()
                val t = fixed.top + ((line.box.top - region.box.top) * scaleY).toInt()
                val r = fixed.left + ((line.box.right - region.box.left) * scaleX).toInt()
                val b = fixed.top + ((line.box.bottom - region.box.top) * scaleY).toInt()
                line.copy(
                    box = RectI(
                        l.coerceIn(fixed.left, fixed.right - 4),
                        t.coerceIn(fixed.top, fixed.bottom - 4),
                        r.coerceIn(l.coerceIn(fixed.left, fixed.right - 4) + 4, fixed.right),
                        b.coerceIn(t.coerceIn(fixed.top, fixed.bottom - 4) + 4, fixed.bottom),
                    ),
                )
            }
        }
        return region.copy(
            box = fixed,
            lines = scaledLines,
            uprightWidthPx = if (region.rotationDegrees != 0f) fixed.width else 0,
            uprightHeightPx = if (region.rotationDegrees != 0f) fixed.height else 0,
        )
    }

    fun centerHorizontally(region: TextRegion, pageWidth: Int): TextRegion {
        val targetLeft = ((pageWidth - region.box.width) / 2).coerceAtLeast(0)
        val dx = targetLeft - region.box.left
        return moveRegion(region, dx, 0, pageWidth, Int.MAX_VALUE / 2)
    }

    fun addManualRegion(
        box: RectI,
        initialText: String,
        newId: Int,
        pageWidth: Int,
        pageHeight: Int,
    ): Pair<TextRegion, RegionTranslation> {
        val clamped = box.clamped(pageWidth, pageHeight) ?: RectI(0, 0, minOf(120, pageWidth), minOf(60, pageHeight))
        val sized = RectI(
            clamped.left,
            clamped.top,
            maxOf(clamped.right, (clamped.left + 32).coerceAtMost(pageWidth)),
            maxOf(clamped.bottom, (clamped.top + 24).coerceAtMost(pageHeight)),
        )
        val region = TextRegion(
            id = newId,
            box = sized,
            lines = listOf(TextLine(sized, initialText)),
            text = initialText,
        )
        val translation = RegionTranslation(
            regionId = newId,
            sourceText = "",
            translatedText = initialText,
            status = TranslationStatus.EDITED,
        )
        return region to translation
    }

    fun duplicateRegion(
        region: TextRegion,
        translation: RegionTranslation?,
        newId: Int,
        pageWidth: Int,
        pageHeight: Int,
        offsetPx: Int = 24,
    ): Pair<TextRegion, RegionTranslation> {
        val shifted = moveRegion(region, offsetPx, offsetPx, pageWidth, pageHeight)
            .copy(
                id = newId,
                styleOverride = region.styleOverride?.copy(locked = false),
            )
        val copiedTr = RegionTranslation(
            regionId = newId,
            sourceText = translation?.sourceText ?: region.text,
            translatedText = translation?.translatedText ?: region.text,
            status = TranslationStatus.EDITED,
        )
        return shifted to copiedTr
    }

    fun mergeRegions(
        first: TextRegion,
        second: TextRegion,
        firstTr: RegionTranslation?,
        secondTr: RegionTranslation?,
    ): Pair<TextRegion, RegionTranslation> {
        val ordered = if (first.box.top <= second.box.top) first to second else second to first
        val a = ordered.first
        val b = ordered.second
        val trA = if (a.id == first.id) firstTr else secondTr
        val trB = if (a.id == first.id) secondTr else firstTr
        val mergedRegion = first.copy(
            box = a.box.union(b.box),
            lines = (a.lines + b.lines).sortedBy { it.box.top },
            text = listOf(a.text, b.text).filter { it.isNotBlank() }.joinToString(" "),
            originalTextSizePx = maxOf(a.originalTextSizePx, b.originalTextSizePx),
            uprightWidthPx = 0,
            uprightHeightPx = 0,
            rotationDegrees = if (a.rotationDegrees == b.rotationDegrees) a.rotationDegrees else 0f,
            lineAnglesDegrees = emptyList(),
        )
        val mergedText = listOf(
            trA?.translatedText ?: a.text,
            trB?.translatedText ?: b.text,
        ).filter { it.isNotBlank() }.joinToString("\n")
        val mergedTranslation = RegionTranslation(
            regionId = mergedRegion.id,
            sourceText = mergedRegion.text,
            translatedText = mergedText,
            status = TranslationStatus.EDITED,
        )
        return mergedRegion to mergedTranslation
    }

    /**
     * Splits a multi-line region (or multi-line translation) into individual single-line regions.
     * Returns null when the region only has one line and cannot be split.
     */
    fun splitRegion(
        region: TextRegion,
        translation: RegionTranslation?,
        nextIdStart: Int,
    ): Pair<List<TextRegion>, List<RegionTranslation>>? {
        val translatedLines = (translation?.translatedText ?: region.text)
            .replace("\r\n", "\n")
            .split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val sourceLines = region.lines
        val count = maxOf(sourceLines.size, translatedLines.size)
        if (count < 2) return null

        val sliceCount = if (sourceLines.size >= 2) sourceLines.size else translatedLines.size
        val outRegions = ArrayList<TextRegion>(sliceCount)
        val outTranslations = ArrayList<RegionTranslation>(sliceCount)

        for (i in 0 until sliceCount) {
            val id = if (i == 0) region.id else nextIdStart + (i - 1)
            val box = if (sourceLines.size >= sliceCount) {
                sourceLines[i].box
            } else {
                val h = region.box.height / sliceCount
                val top = region.box.top + i * h
                val bottom = if (i == sliceCount - 1) region.box.bottom else top + h
                RectI(region.box.left, top, region.box.right, bottom)
            }
            val srcText = sourceLines.getOrNull(i)?.text ?: ""
            val trText = when {
                translatedLines.size >= sliceCount -> translatedLines[i]
                i == 0 -> translation?.translatedText ?: region.text
                else -> srcText
            }
            outRegions += region.copy(
                id = id,
                box = box,
                lines = listOf(TextLine(box, srcText.ifBlank { trText })),
                text = srcText.ifBlank { trText },
                lineAnglesDegrees = emptyList(),
                uprightWidthPx = 0,
                uprightHeightPx = 0,
            )
            outTranslations += RegionTranslation(
                regionId = id,
                sourceText = srcText,
                translatedText = trText,
                status = TranslationStatus.EDITED,
            )
        }
        return outRegions to outTranslations
    }
}
