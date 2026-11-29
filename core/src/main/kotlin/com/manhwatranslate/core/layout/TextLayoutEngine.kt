package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI

data class LayoutStyle(
    val minTextSizePx: Float = 11f,
    val maxTextSizePx: Float = 96f,
    val paddingFactor: Float = 0.05f,
    val minPaddingPx: Float = 2f,
    val lineSpacing: Float = 1.12f,
    val maxLines: Int = 8,
    val minTextSizeRatio: Float = 0.55f,
    val font: FontSpec = FontSpec.Default,
    /** Outline drawn around the letters, reserved on both sides so nothing spills out of the box. */
    val strokeWidthFactor: Float = 0f,
    /** Line count of the original lettering; the translation aims for the same shape. */
    val preferredLines: Int = 0,
    val alignment: TextAlignment = TextAlignment.CENTER,
)

/**
 * A ready-to-draw block of translated text: chosen font size, wrapped lines and the
 * vertical position of the block inside the original text box.
 */
data class TextLayout(
    val lines: List<String>,
    val textSizePx: Float,
    val lineHeightPx: Float,
    val blockHeightPx: Float,
    val box: RectI,
    val padding: Float,
    val font: FontSpec,
    val fits: Boolean,
    val alignment: TextAlignment = TextAlignment.CENTER,
    val capHeightPx: Float = 0f,
) {
    val availableWidth: Float get() = (box.width - 2 * padding).coerceAtLeast(1f)

    fun leftFor(lineWidthPx: Float): Float = when (alignment) {
        TextAlignment.LEFT -> box.left + padding
        TextAlignment.CENTER -> box.left + (box.width - lineWidthPx) / 2f
        TextAlignment.RIGHT -> box.right - lineWidthPx - padding
    }

    /**
     * Puts the visible capitals of the block, from the first cap top to the last baseline, at the
     * vertical centre of [box]. Centring the line box instead leaves the text high on the bubble.
     */
    fun baselineFor(lineIndex: Int): Float {
        val lastIndex = (lines.size - 1).coerceAtLeast(0)
        val firstBaseline = box.centerY + (capHeightPx - lastIndex * lineHeightPx) / 2f
        return firstBaseline + lineIndex * lineHeightPx
    }

    /**
     * Extra scale the block needs so it cannot leave [box]. The search already shrinks the font,
     * but a box that is too small for the translation at any readable size, or a text size the
     * reader raised, can still overflow; compositors apply this so a line never spills onto the
     * artwork next to the bubble.
     */
    fun scaleToFit(maxLineWidthPx: Float): Float {
        if (fits) return 1f
        val widthScale = if (maxLineWidthPx > 0f) availableWidth / maxLineWidthPx else 1f
        val availableHeight = (box.height - 2 * padding).coerceAtLeast(1f)
        val heightScale = if (blockHeightPx > 0f) availableHeight / blockHeightPx else 1f
        return minOf(1f, widthScale, heightScale).coerceIn(0.05f, 1f)
    }
}

/**
 * Fits translated text back into the space the original text occupied.
 *
 * The engine searches for the largest font size at which the wrapped text still fits the
 * region, then wraps greedily at word boundaries (any character for CJK), falling back to a
 * hard character break when a single word is wider than the box.
 */
class TextLayoutEngine(private val measurer: TextMeasurer) {

    private companion object {
        /** How much smaller than the largest fit the text may go to keep the original line count (one line when unknown). */
        const val SHAPE_MATCH_SCALE = 0.75f

        /** Below this share of the original size the line-count limit is allowed to give way. */
        const val ROOMY_SIZE_RATIO = 0.85f
        const val ROOMY_GAIN = 1.1f
    }

    fun layout(text: String, box: RectI, style: LayoutStyle = LayoutStyle()): TextLayout {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        val padding = maxOf(style.minPaddingPx, minOf(box.width, box.height) * style.paddingFactor)
        val availableWidth = (box.width - 2 * padding).coerceAtLeast(4f)
        val availableHeight = (box.height - 2 * padding).coerceAtLeast(4f)
        val font = style.font

        if (normalized.isEmpty()) {
            return TextLayout(
                lines = emptyList(),
                textSizePx = style.minTextSizePx,
                lineHeightPx = measurer.lineHeight(style.minTextSizePx, font),
                blockHeightPx = 0f,
                box = box,
                padding = padding,
                font = font,
                fits = true,
                alignment = style.alignment,
            )
        }

        val hardFloor = maxOf(4f, style.minTextSizePx * style.minTextSizeRatio)
        val absoluteFloor = 6f
        val shapeLimit = if (style.preferredLines > 0) {
            minOf(style.maxLines, style.preferredLines + 1)
        } else {
            style.maxLines
        }

        fun largestFit(wholeWords: Boolean, lineLimit: Int = shapeLimit): Pair<Float, List<String>>? {
            var candidate = style.maxTextSizePx
            while (true) {
                val width = lineWidth(candidate, availableWidth, style)
                val wrapped = wrap(normalized, candidate, width, font)
                val height = measurer.lineHeight(candidate, font) * style.lineSpacing * wrapped.size
                if (wrapped.size <= lineLimit && height <= availableHeight &&
                    (!wholeWords || wordsFit(normalized, candidate, width, font))
                ) {
                    return candidate to wrapped
                }
                if (candidate <= hardFloor) return null
                candidate -= 1f
            }
        }

        // A word cut across two lines reads as a typo, so a smaller size that keeps every word
        // whole wins over a larger one that has to break one.
        var found = largestFit(wholeWords = true) ?: largestFit(wholeWords = false)
        // Keeping the original line count must not cost the lettering its size: when that makes the
        // text clearly smaller than the original and the box has the height for more lines, take them.
        if (style.preferredLines > 0 && found != null && found.first < style.maxTextSizePx * ROOMY_SIZE_RATIO) {
            val roomier = largestFit(wholeWords = true, lineLimit = style.maxLines)
            if (roomier != null && roomier.first >= found.first * ROOMY_GAIN) found = roomier
        }
        var size = found?.first ?: style.maxTextSizePx
        var lines = found?.second ?: emptyList()
        var fits = found != null

        val targetLines = maxOf(1, style.preferredLines)
        if (fits && lines.size > targetLines) {
            val floor = maxOf(hardFloor, size * SHAPE_MATCH_SCALE)
            var trial = size
            while (trial > floor) {
                trial -= 1f
                val trialLines = wrap(normalized, trial, lineWidth(trial, availableWidth, style), font)
                val trialHeight = measurer.lineHeight(trial, font) * style.lineSpacing * trialLines.size
                if (trialLines.size <= targetLines && trialHeight <= availableHeight) {
                    size = trial
                    lines = trialLines
                    break
                }
            }
        }

        if (!fits) {
            size = hardFloor
            while (true) {
                lines = wrap(normalized, size, lineWidth(size, availableWidth, style), font)
                val height = measurer.lineHeight(size, font) * style.lineSpacing * lines.size
                if ((lines.size <= style.maxLines && height <= availableHeight) || size <= absoluteFloor) {
                    fits = lines.size <= style.maxLines && height <= availableHeight
                    break
                }
                size -= 1f
            }
        }

        val lineHeight = measurer.lineHeight(size, font)
        val blockHeight = lineHeight * style.lineSpacing * lines.size
        return TextLayout(
            lines = lines,
            textSizePx = size,
            lineHeightPx = lineHeight * style.lineSpacing,
            blockHeightPx = blockHeight,
            box = box,
            padding = padding,
            font = font,
            fits = fits,
            alignment = style.alignment,
            capHeightPx = measurer.capHeight(size, font),
        )
    }

    private fun wordsFit(text: String, sizePx: Float, maxWidth: Float, font: FontSpec): Boolean =
        text.split(Regex("\\s+")).all { word -> measurer.measureWidth(word, sizePx, font) <= maxWidth || word.any { it.isCjkChar() } }

    /** Wrapping width for one size, leaving room for the outline that will be drawn later. */
    private fun lineWidth(sizePx: Float, availableWidth: Float, style: LayoutStyle): Float =
        (availableWidth - sizePx * style.strokeWidthFactor * 2f).coerceAtLeast(4f)

    fun wrap(text: String, sizePx: Float, maxWidth: Float, font: FontSpec = FontSpec.Default): List<String> {
        if (text.isEmpty()) return emptyList()
        val hardLines = text.split('\n')
        val result = ArrayList<String>()
        for (hardLine in hardLines) {
            result += wrapParagraph(hardLine, sizePx, maxWidth, font)
        }
        return result
    }

    private fun wrapParagraph(paragraph: String, sizePx: Float, maxWidth: Float, font: FontSpec): List<String> {
        val trimmed = paragraph.trim()
        if (trimmed.isEmpty()) return emptyList()
        val tokens = tokenize(trimmed)
        val lines = ArrayList<String>()
        var current = StringBuilder()

        fun flush() {
            if (current.isNotEmpty()) {
                lines += current.toString().trim()
                current = StringBuilder()
            }
        }

        for (token in tokens) {
            val needsSpace = !token.cjk && current.isNotEmpty() && !current.lastIsCjkChar()
            val candidate = if (needsSpace) "$current ${token.text}" else "$current${token.text}"
            if (measurer.measureWidth(candidate, sizePx, font) <= maxWidth) {
                current = StringBuilder(candidate)
                continue
            }
            if (current.isEmpty()) {
                if (measurer.measureWidth(token.text, sizePx, font) <= maxWidth) {
                    current = StringBuilder(token.text)
                } else {
                    lines += splitLongToken(token.text, sizePx, maxWidth, font)
                }
            } else {
                flush()
                if (measurer.measureWidth(token.text, sizePx, font) <= maxWidth) {
                    current = StringBuilder(token.text)
                } else {
                    lines += splitLongToken(token.text, sizePx, maxWidth, font)
                }
            }
        }
        flush()
        if (lines.isEmpty()) lines += trimmed
        return balanceLines(lines, sizePx, maxWidth, font)
    }

    private fun balanceLines(lines: List<String>, sizePx: Float, maxWidth: Float, font: FontSpec): List<String> {
        if (lines.size < 2) return lines
        val balanced = lines.toMutableList()
        repeat(2) {
            for (index in 0 until balanced.lastIndex) {
                val previousWords = balanced[index].split(' ').toMutableList()
                val nextWords = balanced[index + 1].split(' ').toMutableList()
                if (previousWords.size < 2 || nextWords.isEmpty()) continue

                while (previousWords.size > 1) {
                    val movedWord = previousWords.last()
                    val nextCandidate = (listOf(movedWord) + nextWords).joinToString(" ")
                    if (measurer.measureWidth(nextCandidate, sizePx, font) > maxWidth) break
                    val previousLine = previousWords.joinToString(" ")
                    val previousCandidate = previousWords.dropLast(1).joinToString(" ")
                    val currentDifference = kotlin.math.abs(
                        measurer.measureWidth(previousLine, sizePx, font) -
                            measurer.measureWidth(balanced[index + 1], sizePx, font),
                    )
                    val balancedDifference = kotlin.math.abs(
                        measurer.measureWidth(previousCandidate, sizePx, font) -
                            measurer.measureWidth(nextCandidate, sizePx, font),
                    )
                    if (balancedDifference >= currentDifference) break
                    previousWords.removeAt(previousWords.lastIndex)
                    nextWords.add(0, movedWord)
                    balanced[index] = previousWords.joinToString(" ")
                    balanced[index + 1] = nextWords.joinToString(" ")
                }
            }
        }
        return balanced
    }

    private fun splitLongToken(token: String, sizePx: Float, maxWidth: Float, font: FontSpec): List<String> {
        val pieces = ArrayList<String>()
        var remaining = token
        var guard = 0
        while (remaining.isNotEmpty() && guard++ < 200) {
            val fit = measurer.breakIndex(remaining, sizePx, font, maxWidth)
            val take = fit.coerceIn(1, remaining.length)
            pieces += remaining.substring(0, take)
            remaining = remaining.substring(take)
        }
        return pieces
    }

    private data class Token(val text: String, val cjk: Boolean)

    private fun tokenize(text: String): List<Token> {
        val tokens = ArrayList<Token>()
        val word = StringBuilder()
        fun flushWord() {
            if (word.isNotEmpty()) {
                tokens += Token(word.toString(), cjk = false)
                word.clear()
            }
        }
        for (char in text) {
            when {
                char.isWhitespace() -> flushWord()
                char.isCjkChar() -> {
                    flushWord()
                    tokens += Token(char.toString(), cjk = true)
                }
                else -> word.append(char)
            }
        }
        flushWord()
        return tokens
    }

    private fun Char.isCjkChar(): Boolean {
        val code = code
        return (code in 0x3040..0x30FF) ||
            (code in 0x3400..0x4DBF) ||
            (code in 0x4E00..0x9FFF) ||
            (code in 0xAC00..0xD7AF) ||
            (code in 0xF900..0xFAFF) ||
            (code in 0x20000..0x2FA1F)
    }

    private fun StringBuilder.lastIsCjkChar(): Boolean {
        if (isEmpty()) return false
        return this[length - 1].isCjkChar()
    }
}
