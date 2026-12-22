package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.model.RegionStyleOverride
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationStatus
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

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

    fun toTitleCase(text: String): String {
        val lower = text.lowercase(vietnameseLocale)
        val out = StringBuilder(lower.length)
        var capitalizeNext = true
        for (ch in lower) {
            if (capitalizeNext && ch.isLetter()) {
                out.append(ch.toString().uppercase(vietnameseLocale))
                capitalizeNext = false
            } else {
                out.append(ch)
                capitalizeNext = ch.isWhitespace() || ch == '-' || ch == '/' || ch == '(' || ch == '「'
            }
        }
        return out.toString()
    }

    fun insertDialogueDash(text: String): String {
        val lines = text.replace("\r\n", "\n").split('\n')
        return lines.joinToString("\n") { line ->
            val trimmed = line.trimStart()
            when {
                trimmed.isEmpty() -> line
                trimmed.startsWith("—") || trimmed.startsWith("-") -> trimmed
                else -> "— $trimmed"
            }
        }
    }

    fun cycleEndingPunctuation(text: String): String {
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return text
        val cycle = listOf(".", "…", "!", "?!")
        val matched = cycle.firstOrNull { trimmed.endsWith(it) }
        return if (matched == null) {
            "$trimmed…"
        } else {
            val base = trimmed.removeSuffix(matched)
            val next = cycle[(cycle.indexOf(matched) + 1) % cycle.size]
            "$base$next"
        }
    }

    fun wrapBalancedLines(text: String, lineCount: Int): String {
        val clean = text.replace("\r\n", "\n").replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty() || lineCount <= 1) return clean
        val words = clean.split(' ')
        if (words.size <= lineCount) return words.joinToString("\n")
        val targetLen = clean.length.toFloat() / lineCount
        val out = ArrayList<String>(lineCount)
        var idx = 0
        for (lineIdx in 0 until lineCount) {
            if (idx >= words.size) break
            if (lineIdx == lineCount - 1) {
                out += words.subList(idx, words.size).joinToString(" ")
                break
            }
            val current = StringBuilder(words[idx++])
            val remainingLines = lineCount - lineIdx - 1
            while (idx < words.size && words.size - idx > remainingLines) {
                val candidateLen = current.length + 1 + words[idx].length
                if (abs(candidateLen - targetLen) <= abs(current.length - targetLen)) {
                    current.append(' ').append(words[idx++])
                } else {
                    break
                }
            }
            out += current.toString()
        }
        return out.joinToString("\n")
    }

    fun joinSingleLine(text: String): String =
        text.replace("\r\n", "\n").replace('\n', ' ').replace(Regex("\\s{2,}"), " ").trim()

    fun stripExtraSpaces(text: String): String =
        text.replace("\r\n", "\n")
            .lines()
            .map { it.trim().replace(Regex("[ \t]{2,}"), " ") }
            .filter { it.isNotEmpty() }
            .joinToString("\n")

    fun wrapWithBrackets(text: String, open: String, close: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return trimmed
        return if (trimmed.startsWith(open) && trimmed.endsWith(close)) {
            trimmed.removePrefix(open).removeSuffix(close).trim()
        } else {
            "$open$trimmed$close"
        }
    }

    fun applyPronounPairs(text: String, pairs: List<Pair<String, String>>): String {
        val valid = pairs
            .mapNotNull { (from, to) -> from.trim().takeIf { it.isNotEmpty() }?.let { it to to } }
            .sortedByDescending { it.first.length }
        if (valid.isEmpty()) return text
        val replacementMap = LinkedHashMap<String, String>(valid.size)
        for ((from, to) in valid) {
            replacementMap.putIfAbsent(from.lowercase(vietnameseLocale), to)
        }
        val pattern = valid.joinToString("|") { Regex.escape(it.first) }
        val regex = Regex("(?<!\\p{L})(?:$pattern)(?!\\p{L})", RegexOption.IGNORE_CASE)
        return regex.replace(text) { match ->
            val src = match.value
            val to = replacementMap[src.lowercase(vietnameseLocale)] ?: return@replace src
            when {
                src.all { !it.isLetter() || it.isUpperCase() } && src.any { it.isLetter() } ->
                    to.uppercase(vietnameseLocale)
                src.firstOrNull { it.isLetter() }?.isUpperCase() == true ->
                    to.replaceFirstChar { it.uppercase(vietnameseLocale) }
                else -> to.lowercase(vietnameseLocale)
            }
        }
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
                val cl = l.coerceIn(fixed.left, fixed.right - 4)
                val ct = t.coerceIn(fixed.top, fixed.bottom - 4)
                line.copy(
                    box = RectI(
                        cl,
                        ct,
                        r.coerceIn(cl + 4, fixed.right),
                        b.coerceIn(ct + 4, fixed.bottom),
                    ),
                )
            }
        }
        val stableSize = region.originalTextSizePx.takeIf { it > 0f }
            ?: ((region.box.height.toFloat() / region.lines.size.coerceAtLeast(1)) * 0.78f)
                .coerceAtLeast(8f)
        return region.copy(
            box = fixed,
            lines = scaledLines,
            // The frame the reader just drew is the space the text is set in from now on; the
            // bubble the page showed is not, or the block would keep the old width and spill out.
            styleOverride = (region.styleOverride ?: RegionStyleOverride.Empty).copy(frameIsContainer = true),
            // A block whose source size was never measured still has to keep one size across
            // drags. The size of the box it is leaving is the only stable reference left.
            originalTextSizePx = stableSize,
            uprightWidthPx = if (region.rotationDegrees != 0f) fixed.width else 0,
            uprightHeightPx = if (region.rotationDegrees != 0f) fixed.height else 0,
        )
    }

    /**
     * Grows [region]'s frame until it holds [layout], without changing its width or its text size.
     *
     * A block wrapped into a frame can be taller than the box the reader dragged, and the layout's
     * descenders count as ink too. Growing the frame is what keeps the last line and its tails
     * inside the purple outline instead of painting them over the artwork. When the block is near
     * the bottom of the page the frame grows upward so it stays on the page; [growUp] keeps the
     * edge the reader is not dragging fixed for a frame edited from its top corners.
     */
    fun fitFrameToLayout(
        region: TextRegion,
        layout: TextLayout,
        pageHeight: Int,
        growUp: Boolean = false,
    ): TextRegion {
        if (layout.lines.isEmpty()) return region
        val needed = ceil(layout.requiredHeightPx).toInt().coerceAtLeast(1)
        val box = region.box
        if (needed <= box.height) return region
        val extra = needed - box.height
        var top = box.top
        var bottom = box.bottom
        if (growUp) {
            top = (box.top - extra).coerceAtLeast(0)
            if (bottom - top < needed) {
                bottom = (top + needed).coerceAtMost(pageHeight)
                top = (bottom - needed).coerceAtLeast(0)
            }
        } else {
            bottom = (box.bottom + extra).coerceAtMost(pageHeight)
            if (bottom - top < needed) {
                top = (bottom - needed).coerceAtLeast(0)
                bottom = (top + needed).coerceAtMost(pageHeight)
            }
        }
        if (top == box.top && bottom == box.bottom) return region
        val fittedBox = RectI(box.left, top, box.right, bottom)
        return region.copy(
            box = fittedBox,
            uprightWidthPx = if (region.rotationDegrees != 0f) fittedBox.width else region.uprightWidthPx,
            uprightHeightPx = if (region.rotationDegrees != 0f) fittedBox.height else region.uprightHeightPx,
        )
    }

    fun expandOrShrinkRegion(region: TextRegion, deltaPx: Int, pageWidth: Int, pageHeight: Int): TextRegion {
        val next = RectI(
            left = region.box.left - deltaPx,
            top = region.box.top - deltaPx,
            right = region.box.right + deltaPx,
            bottom = region.box.bottom + deltaPx,
        )
        return resizeRegion(region, next, pageWidth, pageHeight)
    }

    fun centerHorizontally(region: TextRegion, pageWidth: Int): TextRegion {
        val targetLeft = ((pageWidth - region.box.width) / 2).coerceAtLeast(0)
        val dx = targetLeft - region.box.left
        return moveRegion(region, dx, 0, pageWidth, Int.MAX_VALUE / 2)
    }

    fun centerVertically(region: TextRegion, pageHeight: Int): TextRegion {
        val targetTop = ((pageHeight - region.box.height) / 2).coerceAtLeast(0)
        val dy = targetTop - region.box.top
        return moveRegion(region, 0, dy, Int.MAX_VALUE / 2, pageHeight)
    }

    fun alignToPageMargin(region: TextRegion, pageWidth: Int, alignLeft: Boolean, marginPx: Int = 24): TextRegion {
        val targetLeft = if (alignLeft) marginPx.coerceAtMost((pageWidth - region.box.width).coerceAtLeast(0))
        else (pageWidth - region.box.width - marginPx).coerceAtLeast(0)
        return moveRegion(region, targetLeft - region.box.left, 0, pageWidth, Int.MAX_VALUE / 2)
    }

    fun matchSizeOf(region: TextRegion, reference: TextRegion, pageWidth: Int, pageHeight: Int): TextRegion {
        val cx = region.box.centerX
        val cy = region.box.centerY
        val halfW = reference.box.width / 2
        val halfH = reference.box.height / 2
        return resizeRegion(
            region,
            RectI(cx - halfW, cy - halfH, cx + reference.box.width - halfW, cy + reference.box.height - halfH),
            pageWidth,
            pageHeight,
        )
    }

    fun snapCenterXTo(region: TextRegion, reference: TextRegion, pageWidth: Int, pageHeight: Int): TextRegion {
        val dx = reference.box.centerX - region.box.centerX
        return moveRegion(region, dx, 0, pageWidth, pageHeight)
    }

    fun sortReadingOrder(regions: List<TextRegion>): List<TextRegion> =
        regions.sortedWith(compareBy<TextRegion> { it.box.top / 40 }.thenBy { it.box.left })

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
            originalTextSizePx = 24f,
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
