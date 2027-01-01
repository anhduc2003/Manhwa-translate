package com.manhwatranslate.live

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.SourceLanguage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TranslationLanguage
import kotlin.math.max
import kotlin.math.roundToInt

/** One text block read from a captured frame, in capture-pixel coordinates. */
data class LiveOcrBlock(
    val text: String,
    val box: RectI,
)

/** A translated block ready to be drawn over the captured screen. */
data class LiveBlock(
    val sourceText: String,
    val translatedText: String,
    val box: RectI,
)

data class LiveScreenState(
    val running: Boolean = false,
    val paused: Boolean = false,
    val status: String = "Chưa bật",
    val blockCount: Int = 0,
) {
    companion object {
        val Idle = LiveScreenState()
    }
}

/**
 * Pure text and geometry helpers shared by the OCR reader, the translator and the overlay.
 * Keeping them free of Android types makes the noise rules and scaling testable on the JVM.
 */
object LiveScreenText {

    private val whitespace = Regex("\\s+")
    private val vietnameseMarks = "ăâđêôơưàảãáạằẳẵắặầẩẫấậèẻẽéẹềểễếệìỉĩíịòỏõóọồổỗốộờởỡớợùủũúụừửữứựỳỷỹýỵĂÂĐÊÔƠƯÀẢÃÁẠẰẲẴẮẶẦẨẪẤẬÈẺẼÉẸỀỂỄẾỆÌỈĨÍỊÒỎÕÓỌỒỔỖỐỘỜỞỠỚỢÙỦŨÚỤỪỬỮỨỰỲỶỸÝỴ"

    fun clean(raw: String): String = raw.replace(whitespace, " ").trim()

    /**
     * Short labels ("E", "×", "1") are key prompts or numbers, not prose. A block needs at
     * least two letters and two characters to be worth sending through translation.
     */
    fun isTranslatable(text: String): Boolean {
        val cleaned = clean(text)
        if (cleaned.length < 2) return false
        return cleaned.count { it.isLetter() } >= 2
    }

    /** Avoids covering an already-Vietnamese screen with a copy of itself. */
    fun looksLikeTarget(text: String, target: TranslationLanguage): Boolean {
        if (target != TranslationLanguage.VIETNAMESE) return false
        return text.any { it in vietnameseMarks }
    }

    /**
     * Chooses the ML Kit recognizer and the source script sent to translation. A concrete
     * live-screen pick wins; Auto follows the app's script hint, and Latin is the safe default
     * because it is the only recognizer that also reads numbers and common game UI labels.
     */
    fun scriptFor(language: SourceLanguage, hint: SourceScript): SourceScript = when {
        !language.script.isAuto -> language.script
        !hint.isAuto -> hint
        else -> SourceScript.LATIN
    }

    fun filterBlocks(
        blocks: List<LiveOcrBlock>,
        captureWidth: Int,
        captureHeight: Int,
        target: TranslationLanguage,
    ): List<LiveOcrBlock> {
        if (captureWidth <= 0 || captureHeight <= 0) return emptyList()
        val filtered = ArrayList<LiveOcrBlock>(blocks.size)
        for (block in blocks) {
            val text = clean(block.text)
            if (!isTranslatable(text)) continue
            if (looksLikeTarget(text, target)) continue
            val box = block.box.clamped(captureWidth, captureHeight) ?: continue
            if (box.width < MIN_BOX_SIDE || box.height < MIN_BOX_SIDE) continue
            filtered += LiveOcrBlock(text = text, box = box)
        }
        return filtered
    }

    /**
     * ML Kit often splits one wrapped title or dialogue sentence into separate line blocks
     * ("Anti-Harassment and Interactive Groups" + "Settings"). Rejoin only lines that sit
     * tightly together, have the same height and align horizontally, so a title and its smaller
     * subtitle or two stacked buttons stay separate.
     */
    fun mergeWrappedBlocks(
        blocks: List<LiveOcrBlock>,
        captureWidth: Int,
        captureHeight: Int,
    ): List<LiveOcrBlock> {
        if (blocks.size < 2) return blocks
        val sorted = blocks.sortedWith(compareBy<LiveOcrBlock> { it.box.top }.thenBy { it.box.left })
        val merged = ArrayList<LiveOcrBlock>(sorted.size)
        for (block in sorted) {
            val previous = merged.lastOrNull()
            if (previous != null && isWrappedContinuation(previous.box, block.box)) {
                val union = previous.box.union(block.box).clamped(captureWidth, captureHeight)
                    ?: previous.box.union(block.box)
                merged[merged.lastIndex] = LiveOcrBlock(
                    text = clean(previous.text + " " + block.text),
                    box = union,
                )
            } else {
                merged += block
            }
        }
        return merged
    }

    private fun isWrappedContinuation(above: RectI, below: RectI): Boolean {
        val minHeight = minOf(above.height, below.height).coerceAtLeast(1)
        val maxHeight = maxOf(above.height, below.height).coerceAtLeast(1)
        if (maxHeight > minHeight * 1.28f) return false
        // Tight line boxes may touch or overlap by a couple of pixels; side-by-side columns
        // overlap by most of their height and must not be joined.
        val verticalOverlap = minOf(above.bottom, below.bottom) - maxOf(above.top, below.top)
        if (verticalOverlap > (minHeight * 0.25f).toInt()) return false
        val gap = maxOf(0, below.top - above.bottom)
        if (gap > maxOf(3, (minHeight * 0.4f).toInt())) return false
        val overlap = minOf(above.right, below.right) - maxOf(above.left, below.left)
        val minWidth = minOf(above.width, below.width).coerceAtLeast(1)
        if (overlap.toFloat() / minWidth.toFloat() < 0.55f) return false
        val maxWidth = maxOf(above.width, below.width).coerceAtLeast(1)
        val leftAligned = kotlin.math.abs(above.left - below.left) <= maxWidth * 0.22f
        val centerAligned = kotlin.math.abs(above.centerX - below.centerX) <= maxWidth * 0.22f
        return leftAligned || centerAligned
    }

    /**
     * OCR/cache key that ignores case, extra spacing and trailing punctuation. Games and
     * launchers often repaint a label with slightly different punctuation between frames; the
     * same words must still hit the same translation instead of flickering.
     */
    fun cacheKey(text: String): String =
        clean(text).lowercase().trimEnd('.', '!', '?', ':', ';', ',')

    /**
     * Stable signature of the visible text only. Box jitter or a small movement must reuse the
     * existing translation and just move its plate; only a real change in visible words should
     * trigger new translation work.
     */
    fun fingerprint(blocks: List<LiveOcrBlock>): String =
        blocks.joinToString("\u001F") { cacheKey(it.text) }

    /** Caps the captured long side while preserving aspect ratio for faster OCR. */
    fun captureSize(width: Int, height: Int, maxSide: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 1 to 1
        val longSide = maxOf(width, height)
        if (maxSide <= 0 || longSide <= maxSide) return width to height
        val scale = maxSide.toFloat() / longSide.toFloat()
        return (width * scale).roundToInt().coerceAtLeast(1) to
            (height * scale).roundToInt().coerceAtLeast(1)
    }

    fun scaleBox(
        box: RectI,
        captureWidth: Int,
        captureHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
    ): RectI {
        if (captureWidth <= 0 || captureHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) return box
        val scaleX = viewWidth.toFloat() / captureWidth.toFloat()
        val scaleY = viewHeight.toFloat() / captureHeight.toFloat()
        val left = (box.left * scaleX).roundToInt().coerceIn(0, max(0, viewWidth - 1))
        val top = (box.top * scaleY).roundToInt().coerceIn(0, max(0, viewHeight - 1))
        val right = (box.right * scaleX).roundToInt().coerceIn(left + 1, viewWidth)
        val bottom = (box.bottom * scaleY).roundToInt().coerceIn(top + 1, viewHeight)
        return RectI(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
        )
    }

    private const val MIN_BOX_SIDE = 6
}
