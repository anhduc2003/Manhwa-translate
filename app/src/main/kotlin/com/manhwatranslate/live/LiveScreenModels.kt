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

    /** Stable signature of the visible text and layout; unchanged frames skip translation. */
    fun fingerprint(blocks: List<LiveOcrBlock>, captureWidth: Int, captureHeight: Int): String =
        buildString {
            append(captureWidth).append('x').append(captureHeight)
            for (block in blocks) {
                append('|')
                append(block.text)
                append('@')
                append(block.box.left).append(',')
                append(block.box.top).append(',')
                append(block.box.right).append(',')
                append(block.box.bottom)
            }
        }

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
