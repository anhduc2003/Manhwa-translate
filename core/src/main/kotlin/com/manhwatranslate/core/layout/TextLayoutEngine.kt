package com.manhwatranslate.core.layout

import com.manhwatranslate.core.geometry.RectI

data class LayoutStyle(
    val minTextSizePx: Float = 11f,
    val maxTextSizePx: Float = 96f,
    val paddingFactor: Float = 0.05f,
    val minPaddingPx: Float = 2f,
    val lineSpacing: Float = 1.12f,
    val maxLines: Int = 8,
    val minTextSizeRatio: Float = DEFAULT_MIN_TEXT_SIZE_RATIO,
    val font: FontSpec = FontSpec.Default,
    /** Outline drawn around the letters, reserved on both sides so nothing spills out of the box. */
    val strokeWidthFactor: Float = 0f,
    /** Line count of the original lettering; the translation aims for the same shape. */
    val preferredLines: Int = 0,
    val alignment: TextAlignment = TextAlignment.CENTER,
    /**
     * Baseline-to-baseline distance of the original lettering, in pixels. The block keeps the
     * source pitch instead of guessing a multiplier, so loosely set lettering stays loose.
     */
    val sourceLinePitchPx: Float = 0f,
    /** Size the original lettering was measured at, which [sourceLinePitchPx] was measured with. */
    val sourceTextSizePx: Float = 0f,
    /**
     * Size the translation should be set at: the source lettering's own size, after the page's
     * median pulled it into line. Zero falls back to [maxTextSizePx].
     */
    val preferredSizePx: Float = 0f,
    /**
     * Centre of the original cap band. The translated block is centred on the lettering it
     * replaces rather than on the box, which is what keeps text off a bubble's chin.
     */
    val capBandCenterYPx: Float? = null,
    /** When true, keeps the caller's explicit `\n` line breaks instead of re-wrapping words. */
    val preserveLineBreaks: Boolean = false,
) {
    companion object {
        /** How far under [minTextSizePx] the search may go before it gives up on a line count. */
        const val DEFAULT_MIN_TEXT_SIZE_RATIO = 0.55f
    }
}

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
    /** How far the face reaches below the last baseline; reserved inside the box. */
    val descentPx: Float = 0f,
    /** Half the outline width drawn around the letters, reserved on every side of the ink. */
    val strokeReservePx: Float = 0f,
    /** Vertical centre of the cap band, after the box pulled it back inside. */
    val anchorY: Float? = null,
    /** Row span each line was fitted into, in draw order. Empty when the box was a plain rectangle. */
    val lineSpans: List<TextSpan> = emptyList(),
    /** The interior the lines were fitted into. */
    val container: TextContainer? = null,
    /**
     * Asset path of the face this block is actually drawn in, once the pipeline has resolved it:
     * the bundled face for the family and weight, or the reader's own file. Null for a layout the
     * engine produced on its own, which knows nothing about faces.
     */
    val facePath: String? = null,
    /**
     * Whether the compositor may pull this block back to fit its box. A block the reader framed by
     * hand is drawn at the size it was set at even when it overflows: shrinking it is what made a
     * narrowed frame squeeze the text instead of re-wrapping it.
     */
    val fitScaleAllowed: Boolean = true,
) {
    val availableWidth: Float get() = (box.width - 2 * padding).coerceAtLeast(1f)

    /**
     * Height of the drawn lettering: first cap top to last descender bottom. The line boxes can
     * be shorter than the ink on a face with deep descenders, and the box has to hold the ink.
     */
    val inkHeightPx: Float
        get() = if (lines.isEmpty()) {
            0f
        } else {
            (blockHeightPx - lineHeightPx + capHeightPx + descentPx + 2f * strokeReservePx).coerceAtLeast(1f)
        }

    /** Height the frame has to give the block so neither the line boxes nor the ink leave it. */
    val requiredHeightPx: Float
        get() = maxOf(blockHeightPx, inkHeightPx)

    /**
     * The same wrapped block moved into a frame of a new height, keeping its width and lines.
     *
     * A hand-drawn frame is wrapped at a fixed size; dragging its height only changes the frame
     * it is centred in, so the full line-breaking search does not need to run again.
     */
    fun reboxed(newBox: RectI): TextLayout {
        if (lines.isEmpty() || newBox == box) return this
        val fitsNow = newBox.height + 0.5f >= requiredHeightPx
        val anchor = if (fitsNow) {
            newBox.centerY.toFloat()
        } else {
            val band = (lines.size - 1) * lineHeightPx + capHeightPx
            val minCenter = newBox.top + band / 2f + strokeReservePx
            val maxCenter = newBox.bottom - band / 2f - descentPx - strokeReservePx
            if (minCenter > maxCenter) {
                (newBox.top + newBox.bottom - descentPx) / 2f
            } else {
                newBox.centerY.toFloat()
            }
        }
        return copy(box = newBox, anchorY = anchor, fits = fitsNow)
    }

    /** Shared horizontal body axis across [lineSpans] so one asymmetric row does not shift short lines off-center. */
    private val centeredAxisX: Float? = run {
        if (alignment != TextAlignment.CENTER || lineSpans.isEmpty()) return@run null
        val maxW = lineSpans.maxOf { it.width }
        if (maxW <= 0f) return@run null
        var weightedSum = 0.0
        var weightTotal = 0.0
        for (span in lineSpans) {
            if (span.width <= 0f) continue
            val ratio = (span.width / maxW).toDouble()
            val weight = ratio * ratio * ratio * ratio
            weightedSum += span.centerX.toDouble() * weight
            weightTotal += weight
        }
        if (weightTotal > 0.0) (weightedSum / weightTotal).toFloat() else null
    }

    fun leftFor(lineWidthPx: Float, lineIndex: Int = 0): Float {
        val span = lineSpans.getOrNull(lineIndex)
        if (span != null && span.width > 0f) {
            return when (alignment) {
                TextAlignment.LEFT -> span.left
                TextAlignment.CENTER -> {
                    val axis = centeredAxisX ?: span.centerX
                    val ideal = axis - lineWidthPx / 2f
                    ideal.coerceIn(span.left, (span.right - lineWidthPx).coerceAtLeast(span.left))
                }
                TextAlignment.RIGHT -> span.right - lineWidthPx
            }
        }
        return when (alignment) {
            TextAlignment.LEFT -> box.left + padding
            TextAlignment.CENTER -> box.left + (box.width - lineWidthPx) / 2f
            TextAlignment.RIGHT -> box.right - lineWidthPx - padding
        }
    }

    /**
     * Puts the visible capitals of the block, from the first cap top to the last baseline, at the
     * vertical centre of [box]. Centring the line box instead leaves the text high on the bubble.
     */
    fun baselineFor(lineIndex: Int): Float {
        val lastIndex = (lines.size - 1).coerceAtLeast(0)
        val center = anchorY ?: box.centerY.toFloat()
        val firstBaseline = center + (capHeightPx - lastIndex * lineHeightPx) / 2f
        return firstBaseline + lineIndex * lineHeightPx
    }

    /**
     * Extra scale the block needs so it cannot leave [box]. The search already shrinks the font,
     * but a box that is too small for the translation at any readable size, or a text size the
     * reader raised, can still overflow; compositors apply this so a line never spills onto the
     * artwork next to the bubble.
     */
    fun scaleToFit(maxLineWidthPx: Float): Float {
        if (fits || !fitScaleAllowed) return 1f
        val widthScale = if (maxLineWidthPx > 0f) availableWidth / maxLineWidthPx else 1f
        val availableHeight = (box.height - 2 * padding).coerceAtLeast(1f)
        val drawnHeight = requiredHeightPx
        val heightScale = if (drawnHeight > 0f) availableHeight / drawnHeight else 1f
        return minOf(1f, widthScale, heightScale).coerceIn(0.05f, 1f)
    }
}

/**
 * Fits translated text into the space the original lettering occupied.
 *
 * The engine scores whole layouts instead of filling each line greedily: every break opportunity
 * is a search state, a line costs the square of the room it leaves, and single-word lines,
 * orphans and inserted hyphens cost extra. That balances the block instead of leaving one full
 * line above a stub. Each line is fitted into its own span of the container, so a line near a
 * bubble's chin is shorter than one through its waist.
 */
class TextLayoutEngine(private val measurer: TextMeasurer) {

    private companion object {
        /** How much smaller than the source size the text may go to keep the original line count. */
        const val SHAPE_MATCH_SCALE = 0.75f

        /** What one line away from the original shape is worth against a share of the source size. */
        const val SHAPE_WEIGHT = 0.18f

        /**
         * How much bigger the text has to get for an extra line to be worth taking. A line more
         * than the original had is a visible change to the block, so it only happens when it buys
         * a real size gain.
         */
        const val SIZE_GAIN_FOR_EXTRA_LINES = 1.25f

        /** A line costs a little on its own, so a block of fewer lines wins when it is as even. */
        const val LINE_COST = 0.08f
        const val LAST_LINE_WEIGHT = 0.55f
        const val WIDOW_PENALTY = 0.45f
        const val INTERIOR_STUB_PENALTY = 0.65f
        const val ORPHAN_PENALTY = 0.6f
        const val SHORT_LAST_PENALTY = 0.35f
        const val HYPHEN_PENALTY = 1.2f
        const val SPAN_ITERATIONS = 4
    }

    fun layout(text: String, box: RectI, style: LayoutStyle = LayoutStyle()): TextLayout =
        layout(text, TextContainer.rectangle(box, paddingFor(box, style)), style)

    fun layout(text: String, container: TextContainer, style: LayoutStyle): TextLayout {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n').trim()
        val box = container.bounds
        val padding = container.paddingPx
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
                container = container,
            )
        }

        val hardFloor = maxOf(4f, style.minTextSizePx * style.minTextSizeRatio)
        val absoluteFloor = 6f
        val preferred = style.preferredLines.coerceAtLeast(0)
        val targetLines = maxOf(1, preferred)
        val shapeLimit = if (preferred > 0) minOf(style.maxLines, preferred + 1) else style.maxLines
        val topSize = style.maxTextSizePx.coerceAtLeast(hardFloor)

        if (style.preserveLineBreaks) {
            return layoutPreservingLineBreaks(normalized, container, style, hardFloor, topSize)
        }

        // A hand-drawn frame keeps the size the reader set and takes as many lines as its width
        // needs. The line-count search is not used here: if it ran out of its line budget it
        // started shrinking the text to make the block fit, which made narrowing a frame zoom the
        // words down instead of re-wrapping them. Wrapping at the fixed size can always continue
        // onto another line; the frame is what grows to hold the block.
        val fixedSize = style.minTextSizeRatio >= 1f &&
            style.maxTextSizePx <= style.minTextSizePx + 0.01f
        if (fixedSize) {
            return layoutFixedSize(normalized, container, style, topSize)
        }

        val ideal = (if (style.preferredSizePx > 0f) style.preferredSizePx else topSize).coerceAtMost(topSize)
        val caches = HashMap<Int, MeasureCache>()

        fun cacheFor(size: Float): MeasureCache = caches.getOrPut(size.toBits()) { MeasureCache(size, font) }
        // One solution per line count: for each, the largest size that still fits in that many
        // lines. Which of them wins is a single score, so the block ends up close to the size the
        // source was set at and close to its shape, and only leaves both when the text needs it.
        fun pool(allowHyphen: Boolean, limit: Int): Map<Int, Solution> {
            val out = LinkedHashMap<Int, Solution>()
            // Line counts far from the source shape cannot win the score, so they are not solved
            // for. One line is always tried: a short translation belongs on one line. The window
            // still has to cover the height the container gives: a tall narrow bubble holds six
            // lines of a readable size where the source's one line holds four of half the size,
            // and stopping three past the source left the block at a fifth of the bubble.
            val first = if (preferred > 0) maxOf(1, targetLines - 2) else 1
            val tightPitch = measurer.lineHeight(ideal, font) * 0.95f
            val heightLines = (box.height / tightPitch.coerceAtLeast(1f)).toInt()
            val last = if (preferred > 0) minOf(limit, maxOf(targetLines + 3, heightLines)) else limit
            for (lines in first..last) {
                val solution = bestForLines(normalized, lines, allowHyphen, container, style, hardFloor, ideal, ::cacheFor)
                if (solution != null) out[lines] = solution
            }
            if (first > 1) {
                bestForLines(normalized, 1, allowHyphen, container, style, hardFloor, ideal, ::cacheFor)?.let { out[1] = it }
            }
            return out
        }

        fun balancePenalty(solution: Solution): Float {
            if (solution.lines.size <= 1) return 0f
            var penalty = 0f
            for (i in solution.lines.indices) {
                val spanW = solution.spans.getOrNull(i)?.width ?: continue
                if (spanW <= 1f) continue
                val ratio = (solution.lines[i].width / spanW).coerceIn(0f, 1f)
                val isLast = i == solution.lines.lastIndex
                if (!isLast && ratio < 0.36f) penalty += 0.45f
                else if (isLast && ratio < 0.28f) penalty += 0.25f
            }
            return penalty
        }

        fun score(lines: Int, solution: Solution): Float =
            ((ideal - solution.size) / ideal).coerceAtLeast(0f) +
                SHAPE_WEIGHT * kotlin.math.abs(lines - targetLines) +
                balancePenalty(solution)

        // A word cut across two lines reads as a typo, so a smaller size that keeps every word
        // whole wins over a larger one that has to break one.
        var candidates = pool(allowHyphen = false, limit = style.maxLines)
        if (candidates.isEmpty()) candidates = pool(allowHyphen = true, limit = style.maxLines)

        if (candidates.isNotEmpty()) {
            // Matching the source shape may cost some size, but not much: a block set a quarter
            // smaller than the lettering around it reads as a mistake, not as a match.
            val close = candidates.filterValues { it.size >= ideal * SHAPE_MATCH_SCALE }
            val ranked = if (close.isNotEmpty()) close else candidates
            val shaped = ranked.entries.minWith(
                compareBy({ score(it.key, it.value) }, { it.value.size }),
            ).value
            // A block that cannot hold the original's line count is already set smaller than the
            // lettering around it. When breaking it further buys a quarter more size, that is the
            // room the bubble has and the block should use it: keeping a long translation in the
            // original's few lines set it at a third of the source size in a roomy bubble, which is
            // the shrunken block a real page reported.
            val roomy = candidates.entries.maxWith(compareBy({ it.value.size }, { -it.key })).value
            val chosen = if (roomy.size >= shaped.size * SIZE_GAIN_FOR_EXTRA_LINES) roomy else shaped
            return build(chosen, container, style, fits = true)
        }

        // Nothing fits at a readable size: keep the text at the floor and let the compositor scale it.
        var size = hardFloor
        var loose: Solution? = null
        while (size >= absoluteFloor) {
            val attempt = attemptAt(
                normalized,
                size,
                allowHyphen = true,
                lineLimit = Int.MAX_VALUE,
                container = container,
                style = style,
                ignoreHeight = true,
            )
            if (attempt != null && attempt.lines.size <= style.maxLines) {
                loose = attempt
                break
            }
            size -= 1f
        }
        val fallback = loose ?: attemptAt(
            normalized,
            absoluteFloor,
            allowHyphen = true,
            lineLimit = Int.MAX_VALUE,
            container = container,
            style = style,
            ignoreHeight = true,
        )
        return if (fallback != null) {
            build(fallback, container, style, fits = false)
        } else {
            val whole = normalized.replace('\n', ' ')
            build(
                Solution(
                    size = absoluteFloor,
                    lines = listOf(SolutionLine(0, 1, whole)),
                    pitch = measurer.lineHeight(absoluteFloor, font),
                    capHeight = measurer.capHeight(absoluteFloor, font),
                    anchor = box.centerY.toFloat(),
                    spans = listOf(TextSpan(box.left.toFloat(), box.right.toFloat())),
                ),
                container,
                style,
                fits = false,
            )
        }
    }

    private fun layoutPreservingLineBreaks(
        normalized: String,
        container: TextContainer,
        style: LayoutStyle,
        hardFloor: Float,
        topSize: Float,
    ): TextLayout {
        val manualLines = normalized.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
            .ifEmpty { listOf(normalized) }
        val box = container.bounds
        val font = style.font
        val strokeReserve = 2f * style.strokeWidthFactor.coerceAtLeast(0f)

        fun tryManualAt(size: Float, ignoreBounds: Boolean): Solution? {
            val placed = placement(size, manualLines.size, container, style, font, ignoreHeight = ignoreBounds)
                ?: return null
            val spans = spansFor(manualLines.size, placed, container, style, size)
            val outline = size * strokeReserve
            val solutionLines = ArrayList<SolutionLine>(manualLines.size)
            for ((index, lineText) in manualLines.withIndex()) {
                val width = measurer.measureWidth(lineText, size, font)
                if (!ignoreBounds && width + outline > spans[index].width + 0.5f) return null
                solutionLines += SolutionLine(index, index + 1, lineText, width)
            }
            return Solution(size, solutionLines, placed.pitch, placed.capHeight, placed.anchor, spans.toList())
        }

        var low = kotlin.math.ceil(hardFloor).toInt()
        var high = kotlin.math.floor(topSize).toInt()
        var best: Solution? = null
        while (low <= high) {
            val mid = (low + high) / 2
            val attempt = tryManualAt(mid.toFloat(), ignoreBounds = false)
            if (attempt != null) {
                best = attempt
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        if (best != null) return build(best, container, style, fits = true)
        val fallback = tryManualAt(hardFloor, ignoreBounds = true) ?: Solution(
            size = hardFloor,
            lines = manualLines.mapIndexed { index, text ->
                SolutionLine(index, index + 1, text, measurer.measureWidth(text, hardFloor, font))
            },
            spans = List(manualLines.size) { TextSpan(box.left.toFloat(), box.right.toFloat()) },
        )
        // A manual line longer than the frame is wrapped rather than drawn past its edge. The
        // reader's own line breaks stay where they are; only a line that cannot fit is broken.
        val placed = placement(hardFloor, fallback.lines.size, container, style, font, ignoreHeight = true)
        if (placed != null) {
            val spans = spansFor(fallback.lines.size, placed, container, style, hardFloor)
            val maxWidth = spans.minOfOrNull { it.width } ?: box.width.toFloat()
            val wrapped = wrapOverlongLines(fallback.lines.map { it.text }, hardFloor, font, maxWidth)
            if (wrapped != fallback.lines.map { it.text }) {
                val wrappedPlacement = placement(hardFloor, wrapped.size, container, style, font, ignoreHeight = true)
                if (wrappedPlacement != null) {
                    val wrappedSpans = spansFor(wrapped.size, wrappedPlacement, container, style, hardFloor)
                    val lines = wrapped.mapIndexed { index, line ->
                        SolutionLine(index, index + 1, line, measurer.measureWidth(line, hardFloor, font))
                    }
                    return build(
                        Solution(
                            size = hardFloor,
                            lines = lines,
                            pitch = wrappedPlacement.pitch,
                            capHeight = wrappedPlacement.capHeight,
                            anchor = wrappedPlacement.anchor,
                            spans = wrappedSpans.toList(),
                            descent = wrappedPlacement.descent,
                        ),
                        container,
                        style,
                        fits = false,
                    )
                }
            }
        }
        return build(fallback, container, style, fits = false)
    }

    /**
     * Wraps [text] at one fixed size, never shrinking it and never letting a line leave the
     * container's width. The block may be taller than the box; [TextLayout.fits] reports that so
     * the editor can grow the frame to hold it.
     */
    private fun layoutFixedSize(
        text: String,
        container: TextContainer,
        style: LayoutStyle,
        size: Float,
    ): TextLayout {
        val font = style.font
        val box = container.bounds
        val natural = attemptAt(
            text = text,
            size = size,
            allowHyphen = false,
            lineLimit = Int.MAX_VALUE,
            container = container,
            style = style,
            ignoreHeight = true,
        ) ?: attemptAt(
            text = text,
            size = size,
            allowHyphen = true,
            lineLimit = Int.MAX_VALUE,
            container = container,
            style = style,
            ignoreHeight = true,
        )
        if (natural != null) {
            val count = natural.lines.size.coerceAtLeast(1)
            val placedFits = placement(size, count, container, style, font, ignoreHeight = false)
            val placed = placedFits ?: placement(size, count, container, style, font, ignoreHeight = true)
                ?: return build(natural, container, style, fits = false)
            val spans = spansFor(count, placed, container, style, size)
            return build(
                Solution(
                    size = size,
                    lines = natural.lines,
                    pitch = placed.pitch,
                    capHeight = placed.capHeight,
                    anchor = placed.anchor,
                    spans = spans.toList(),
                    descent = placed.descent,
                ),
                container,
                style,
                fits = placedFits != null,
            )
        }
        // A single syllable wider than the frame has no break opportunity the breaker can use.
        // Break it by characters so it still stays inside the frame instead of spilling out.
        val single = placement(size, 1, container, style, font, ignoreHeight = true)
            ?: return build(
                Solution(
                    size = size,
                    lines = listOf(SolutionLine(0, 1, text.replace('\n', ' '), measurer.measureWidth(text, size, font))),
                    spans = listOf(TextSpan(box.left.toFloat(), box.right.toFloat())),
                ),
                container,
                style,
                fits = false,
            )
        val singleSpan = spansFor(1, single, container, style, size).first()
        val wrapped = wrapOverlongLines(text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }, size, font, singleSpan.width)
            .ifEmpty { listOf(text.trim()) }
        val placed = placement(size, wrapped.size, container, style, font, ignoreHeight = true) ?: single
        val spans = spansFor(wrapped.size, placed, container, style, size)
        val lines = wrapped.mapIndexed { index, line ->
            SolutionLine(index, index + 1, line, measurer.measureWidth(line, size, font))
        }
        return build(
            Solution(
                size = size,
                lines = lines,
                pitch = placed.pitch,
                capHeight = placed.capHeight,
                anchor = placed.anchor,
                spans = spans.toList(),
                descent = placed.descent,
            ),
            container,
            style,
            fits = false,
        )
    }

    /** Greedy character/word wrap used only when no break opportunity fits the container width. */
    private fun wrapOverlongLines(
        lines: List<String>,
        size: Float,
        font: FontSpec,
        maxWidth: Float,
    ): List<String> {
        val out = ArrayList<String>(lines.size)
        val limit = maxWidth.coerceAtLeast(1f)
        for (line in lines) {
            if (line.isEmpty()) continue
            if (measurer.measureWidth(line, size, font) <= limit + 0.01f) {
                out += line
                continue
            }
            var remaining = line
            var guard = 0
            while (remaining.isNotEmpty() && guard++ < 400) {
                var take = measurer.breakIndex(remaining, size, font, limit).coerceIn(1, remaining.length)
                if (take < remaining.length) {
                    val space = remaining.lastIndexOf(' ', take)
                    if (space > 0) take = space
                }
                val piece = remaining.substring(0, take).trimEnd()
                if (piece.isNotEmpty()) out += piece
                remaining = remaining.substring(take).trimStart()
            }
        }
        return out
    }

    /** Largest size that arrives at exactly [lines] lines inside the container. */
    private fun bestForLines(
        text: String,
        lines: Int,
        allowHyphen: Boolean,
        container: TextContainer,
        style: LayoutStyle,
        hardFloor: Float,
        topSize: Float,
        cacheFor: (Float) -> MeasureCache,
    ): Solution? {
        var best: Solution? = null
        var low = kotlin.math.ceil(hardFloor).toInt()
        var high = kotlin.math.floor(topSize).toInt()
        while (low <= high) {
            val middle = (low + high) / 2
            val attempt = attemptAt(
                text,
                middle.toFloat(),
                allowHyphen,
                lineLimit = lines,
                container = container,
                style = style,
                exactLines = lines,
                cache = cacheFor(middle.toFloat()),
            )
            if (attempt != null) {
                best = attempt
                low = middle + 1
            } else {
                high = middle - 1
            }
        }
        return best
    }

    /**
     * Text metrics for one block at one size. Each size is asked about every piece once and then
     * reused across the line counts the search tries, which is what keeps the search off the
     * measurer's back: shaping a line is the expensive part of laying text out.
     */
    private inner class MeasureCache(private val sizePx: Float, private val font: FontSpec) {
        private val cache = HashMap<Int, FloatArray>()

        fun widths(pieces: List<TextPiece>): FloatArray =
            cache.getOrPut(pieces.size * 31 + pieces.hashCode()) {
                FloatArray(pieces.size) { measurer.measureWidth(pieces[it].text, sizePx, font) }
            }

        fun space(): Float = cache.getOrPut(CacheKeys.SPACE_KEY) { floatArrayOf(measurer.measureWidth(" ", sizePx, font)) }[0]

        fun dash(): Float = cache.getOrPut(CacheKeys.DASH_KEY) { floatArrayOf(measurer.measureWidth("-", sizePx, font)) }[0]
    }

    private object CacheKeys {
        const val SPACE_KEY = -1
        const val DASH_KEY = -2
    }

    /** Wrapping at one size with one width, kept for callers that only want line breaking. */
    fun wrap(text: String, sizePx: Float, maxWidth: Float, font: FontSpec = FontSpec.Default): List<String> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        for (paragraph in text.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val trimmed = paragraph.trim()
            if (trimmed.isEmpty()) continue
            val pieces = VietnameseLineBreaker.pieces(trimmed, hyphenate = false)
            if (pieces.isEmpty()) continue
            val builder = LineBuilder(pieces, sizePx, font, MeasureCache(sizePx, font))
            val spans = Array(maxOf(1, pieces.size)) { TextSpan(0f, maxWidth) }
            val solved = builder.solve(spans, lineLimit = Int.MAX_VALUE)
            out += if (solved == null) {
                VietnameseLineBreaker.forceSplit(trimmed) { remaining ->
                    measurer.breakIndex(remaining, sizePx, font, maxWidth)
                }
            } else {
                solved.map { builder.text(it.start, it.end - 1) }
            }
        }
        if (out.isEmpty() && text.isNotBlank()) out += text.trim()
        return out
    }

    private data class SolutionLine(val start: Int, val end: Int, val text: String, val width: Float = 0f)

    private data class Solution(
        val size: Float,
        val lines: List<SolutionLine>,
        val pitch: Float = 0f,
        val capHeight: Float = 0f,
        val anchor: Float = 0f,
        val spans: List<TextSpan> = emptyList(),
        val descent: Float = 0f,
    )

    private data class Placement(val pitch: Float, val capHeight: Float, val anchor: Float, val descent: Float)

    private fun build(solution: Solution, container: TextContainer, style: LayoutStyle, fits: Boolean): TextLayout {
        val font = style.font
        val count = solution.lines.size.coerceAtLeast(1)
        val pitch = solution.pitch.takeIf { it > 0f } ?: measurer.lineHeight(solution.size, font)
        val capHeight = solution.capHeight.takeIf { it > 0f } ?: measurer.capHeight(solution.size, font)
        val descent = solution.descent.takeIf { it > 0f } ?: measurer.descent(solution.size, font)
        return TextLayout(
            lines = solution.lines.map { it.text },
            textSizePx = solution.size,
            lineHeightPx = pitch,
            blockHeightPx = pitch * count,
            box = container.bounds,
            padding = container.paddingPx,
            font = font,
            fits = fits,
            alignment = style.alignment,
            capHeightPx = capHeight,
            descentPx = descent,
            strokeReservePx = solution.size * style.strokeWidthFactor.coerceAtLeast(0f),
            anchorY = solution.anchor,
            lineSpans = solution.spans,
            container = container,
        )
    }

    private fun paddingFor(box: RectI, style: LayoutStyle): Float =
        maxOf(style.minPaddingPx, minOf(box.width, box.height) * style.paddingFactor)

    private fun placement(
        size: Float,
        count: Int,
        container: TextContainer,
        style: LayoutStyle,
        font: FontSpec,
        ignoreHeight: Boolean,
    ): Placement? {
        val box = container.bounds
        val capHeight = measurer.capHeight(size, font)
        val descent = measurer.descent(size, font)
        val stroke = size * style.strokeWidthFactor.coerceAtLeast(0f)
        val natural = measurer.lineHeight(size, font)
        val sourceScaled = if (style.sourceLinePitchPx > 0f && style.sourceTextSizePx > 0f) {
            style.sourceLinePitchPx * size / style.sourceTextSizePx
        } else {
            natural * style.lineSpacing
        }
        val pitch = sourceScaled.coerceIn(natural * 0.95f, natural * 1.85f)
        val band = (count - 1) * pitch + capHeight
        // The ink runs from the first cap top to the last descender, plus the outline drawn
        // around it. A box that only holds the line boxes cuts the descenders or the ring off.
        if (!ignoreHeight && maxOf(pitch * count, band + descent + 2f * stroke) > box.height + 0.5f) return null
        val wanted = style.capBandCenterYPx ?: box.centerY.toFloat()
        val minCenter = box.top + band / 2f + stroke
        val maxCenter = box.bottom - band / 2f - descent - stroke
        val anchor = if (minCenter > maxCenter) {
            (box.top + box.bottom - descent) / 2f
        } else {
            wanted.coerceIn(minCenter, maxCenter)
        }
        return Placement(pitch, capHeight, anchor, descent)
    }

    /** Per-line spans for a block of [count] lines, reduced by the outline drawn around it. */
    private fun spansFor(count: Int, placement: Placement, container: TextContainer, style: LayoutStyle, size: Float): Array<TextSpan> {
        val inset = size * style.strokeWidthFactor
        val blockTop = placement.anchor - ((count - 1) * placement.pitch + placement.capHeight) / 2f
        return Array(count) { index ->
            val glyphTop = blockTop + index * placement.pitch
            val glyphBottom = glyphTop + placement.capHeight + placement.descent
            val span = container.spanBetween(glyphTop, glyphBottom)
            TextSpan(span.left + inset, span.right - inset)
        }
    }

    private fun attemptAt(
        text: String,
        size: Float,
        allowHyphen: Boolean,
        lineLimit: Int,
        container: TextContainer,
        style: LayoutStyle,
        ignoreHeight: Boolean = false,
        exactLines: Int? = null,
        cache: MeasureCache? = null,
    ): Solution? {
        if (size <= 0f) return null
        val box = container.bounds
        val font = style.font
        val paragraphs = text.split('\n')
            .filter { it.isNotBlank() }
            .map {
                if (allowHyphen) {
                    VietnameseLineBreaker.pieces(it.trim(), hyphenate = true)
                } else {
                    VietnameseLineBreaker.pieces(it.trim())
                }
            }
            .filter { it.isNotEmpty() }
        if (paragraphs.isEmpty()) return null
        val totalPieces = paragraphs.sumOf { it.size }

        if (exactLines == null) {
            val limit = lineLimit.coerceAtMost(maxOf(1, totalPieces))
            val single = placement(size, 1, container, style, font, ignoreHeight) ?: return null
            val fitsHeight = if (ignoreHeight) limit else maxOf(1, kotlin.math.floor(box.height / single.pitch).toInt())
            val preferred = style.preferredLines.takeIf { it > 0 } ?: limit
            var assumed = minOf(limit, preferred).coerceAtLeast(1).coerceAtMost(fitsHeight)
            var solved: List<SolutionLine>? = null
            var iteration = 0
            while (iteration++ < SPAN_ITERATIONS) {
                val candidate = placement(size, assumed, container, style, font, ignoreHeight)
                if (candidate == null) {
                    if (assumed <= 1) return null
                    assumed -= 1
                    continue
                }
                val spans = spansFor(assumed, candidate, container, style, size)
                val lines = solve(paragraphs, size, font, spans, lineLimit, cache = cache) ?: return null
                if (lines.size > lineLimit) return null
                solved = lines
                if (lines.size == assumed) break
                assumed = lines.size.coerceAtLeast(1)
            }
            val lines = solved ?: return null
            return validated(lines, size, container, style, font, ignoreHeight)
        }

        val placement = placement(size, exactLines, container, style, font, ignoreHeight) ?: return null
        val spans = spansFor(exactLines, placement, container, style, size)
        val lines = solve(paragraphs, size, font, spans, exactLines, exact = true, cache = cache ?: MeasureCache(size, font)) ?: return null
        if (lines.size != exactLines) return null
        return validated(lines, size, container, style, font, ignoreHeight)
    }

    /** Accepts a solution only when every line really fits the span it will be drawn in. */
    private fun validated(
        lines: List<SolutionLine>,
        size: Float,
        container: TextContainer,
        style: LayoutStyle,
        font: FontSpec,
        ignoreHeight: Boolean,
    ): Solution? {
        val exact = placement(size, lines.size, container, style, font, ignoreHeight) ?: return null
        val blockTop = exact.anchor - ((lines.size - 1) * exact.pitch + exact.capHeight) / 2f
        val inset = size * style.strokeWidthFactor
        val spans = ArrayList<TextSpan>(lines.size)
        for ((index, line) in lines.withIndex()) {
            val glyphTop = blockTop + index * exact.pitch
            val glyphBottom = glyphTop + exact.capHeight + exact.descent
            val span = container.spanBetween(glyphTop, glyphBottom)
            val usable = TextSpan(span.left + inset, span.right - inset)
            if (usable.width < 1f || line.width > usable.width + 0.01f) return null
            spans += usable
        }
        return Solution(
            size = size,
            lines = lines,
            pitch = exact.pitch,
            capHeight = exact.capHeight,
            anchor = exact.anchor,
            spans = spans,
            descent = exact.descent,
        )
    }

    private fun solve(
        paragraphs: List<List<TextPiece>>,
        size: Float,
        font: FontSpec,
        spans: Array<TextSpan>,
        lineLimit: Int,
        exact: Boolean = false,
        cache: MeasureCache? = null,
    ): List<SolutionLine>? {
        val metrics = cache ?: MeasureCache(size, font)
        val lines = ArrayList<SolutionLine>()
        for ((index, paragraph) in paragraphs.withIndex()) {
            val builder = LineBuilder(paragraph, size, font, metrics)
            val last = index == paragraphs.lastIndex
            val budget = if (lineLimit == Int.MAX_VALUE) Int.MAX_VALUE else lineLimit - lines.size
            if (budget <= 0) return null
            val solved = if (exact && last) {
                // The last paragraph has to take the lines that are left, so the block ends up the
                // size that was asked for.
                builder.solve(spans, budget, offset = lines.size, exactLines = budget) ?: return null
            } else {
                builder.solve(spans, budget, offset = lines.size) ?: return null
            }
            lines += solved
            if (lineLimit != Int.MAX_VALUE && lines.size > lineLimit) return null
        }
        return lines
    }

    /**
     * Breaks one paragraph into lines by dynamic programming.
     *
     * State is (line, piece index); a transition is one line. The cost of a line is the square of
     * the share of its span it leaves empty, so a block that spreads its slack evenly beats one
     * that fills every line but the last. [offset] is the line index within the whole block, which
     * selects the span: the top and bottom lines of a bubble get less width than its waist.
     */
    private inner class LineBuilder(
        private val pieces: List<TextPiece>,
        private val sizePx: Float,
        private val font: FontSpec,
        cache: MeasureCache,
    ) {
        private val widths = cache.widths(pieces)
        private val spaceWidth = cache.space()
        private val dashWidth = cache.dash()
        private val cumulative = FloatArray(pieces.size + 1)

        init {
            var running = 0f
            for (index in pieces.indices) {
                running += widths[index] + leadingSeparator(index)
                cumulative[index + 1] = running
            }
        }

        private fun leadingSeparator(index: Int): Float = when {
            index == 0 -> 0f
            pieces[index].join == PieceJoin.SPACE -> spaceWidth
            pieces[index].join == PieceJoin.HYPHEN -> dashWidth
            else -> 0f
        }

        private fun insertedHyphenAfter(end: Int): Boolean =
            end < pieces.size - 1 && pieces[end + 1].join == PieceJoin.SOFT

        private fun keepsHyphenAfter(end: Int): Boolean =
            end < pieces.size - 1 && pieces[end + 1].join == PieceJoin.HYPHEN

        private fun width(start: Int, end: Int): Float {
            val base = cumulative[end + 1] - cumulative[start] - leadingSeparator(start)
            return if (insertedHyphenAfter(end) || keepsHyphenAfter(end)) base + dashWidth else base
        }

        fun text(start: Int, end: Int): String {
            val builder = StringBuilder()
            for (index in start..end) {
                if (index > start) {
                    when (pieces[index].join) {
                        PieceJoin.SPACE -> builder.append(' ')
                        PieceJoin.HYPHEN -> builder.append('-')
                        else -> Unit
                    }
                }
                builder.append(pieces[index].text)
            }
            if (insertedHyphenAfter(end) || keepsHyphenAfter(end)) builder.append('-')
            return builder.toString()
        }

        fun solve(
            spans: Array<TextSpan>,
            lineLimit: Int,
            offset: Int = 0,
            exactLines: Int? = null,
        ): List<SolutionLine>? {
            val count = pieces.size
            if (count == 0) return null
            val limit = lineLimit.coerceAtMost(count)
            if (limit <= 0) return null
            val inf = Float.MAX_VALUE
            val cost = Array(limit + 1) { FloatArray(count + 1) { inf } }
            val from = Array(limit + 1) { IntArray(count + 1) { -1 } }
            cost[0][0] = 0f
            for (line in 1..limit) {
                val span = spans.getOrElse(offset + line - 1) { spans.last() }
                val spanWidth = span.width
                if (spanWidth < 1f) continue
                for (end in 1..count) {
                    var best = inf
                    var bestStart = -1
                    // A line grows as its start moves left, so the first start that is too wide
                    // ends the search: every earlier one is wider still.
                    var start = end - 1
                    while (start >= 0) {
                        val lineWidth = width(start, end - 1)
                        if (lineWidth > spanWidth + 0.01f) break
                        if (cost[line - 1][start] != inf && (start == 0 || pieces[start - 1].canEndLine)) {
                            val candidate = cost[line - 1][start] + lineCost(start, end, line, spanWidth, lineWidth)
                            if (candidate < best) {
                                best = candidate
                                bestStart = start
                            }
                        }
                        start--
                    }
                    cost[line][end] = best
                    from[line][end] = bestStart
                }
            }
            var bestLines = -1
            var bestCost = inf
            if (exactLines != null) {
                val only = exactLines.coerceAtMost(limit)
                if (only > 0 && cost[only][count] < inf) {
                    bestLines = only
                    bestCost = cost[only][count]
                }
            } else {
                for (line in 1..limit) {
                    if (cost[line][count] < bestCost) {
                        bestCost = cost[line][count]
                        bestLines = line
                    }
                }
            }
            if (bestLines < 0) return null
            val lines = ArrayList<SolutionLine>(bestLines)
            var end = count
            var line = bestLines
            while (line > 0) {
                val start = from[line][end]
                if (start < 0) return null
                lines += SolutionLine(start, end, text(start, end - 1), width(start, end - 1))
                end = start
                line--
            }
            lines.reverse()
            return lines
        }

        private fun lineCost(start: Int, end: Int, line: Int, spanWidth: Float, lineWidth: Float): Float {
            val slack = ((spanWidth - lineWidth) / spanWidth).coerceIn(0f, 1f)
            val last = end == pieces.size
            var cost = slack * slack
            if (last) cost *= LAST_LINE_WEIGHT
            cost += LINE_COST
            val piecesInLine = end - start
            if (last && line > 1 && piecesInLine == 1) cost += WIDOW_PENALTY
            if (!last && line > 1 && piecesInLine == 1 && lineWidth < spanWidth * 0.55f) cost += INTERIOR_STUB_PENALTY
            if (!last && lineWidth < spanWidth * 0.35f) cost += 0.35f
            if (last && line > 1 && lineWidth < spanWidth * 0.45f) cost += SHORT_LAST_PENALTY
            if (piecesInLine == 1 && pieces[start].text.length == 1) cost += ORPHAN_PENALTY
            if (insertedHyphenAfter(end - 1)) cost += HYPHEN_PENALTY
            return cost
        }
    }
}
