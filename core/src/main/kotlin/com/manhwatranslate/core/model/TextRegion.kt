package com.manhwatranslate.core.model

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.layout.LetteringStyle
import kotlinx.serialization.Serializable

/** A single recognized text line inside a region. */
@Serializable
data class TextLine(
    val box: RectI,
    val text: String,
    val originalTextColorArgb: Int = 0,
)

/** A detected block of text (a speech bubble, a caption box, a sound effect). */
@Serializable
data class TextRegion(
    val id: Int,
    val box: RectI,
    val lines: List<TextLine> = emptyList(),
    val text: String = lines.joinToString(" ") { it.text }.trim(),
    val script: SourceScript = SourceScript.AUTO,
    val confidence: Float? = null,
    val font: FontSpec = FontSpec.Default,
    /**
     * Size the original lettering was measured at, in pixels. The translation aims for this size
     * instead of filling the bubble, so a whispered line stays small and a shout stays large.
     */
    val originalTextSizePx: Float = 0f,
    /**
     * How far the lettering is turned on the page, in degrees clockwise. Lettering drawn at an
     * angle is invisible to an OCR pass that expects a level line, so the page is read again at a
     * few angles and the ones that come back carry the angle they were found at.
     */
    val rotationDegrees: Float = 0f,
    /**
     * Width and height of the lettering before it was levelled. A turned line needs a box sized
     * for the line itself rather than its inflated axis-aligned bounding box. Zero means level.
     */
    val uprightWidthPx: Int = 0,
    val uprightHeightPx: Int = 0,
    /** Measured ink colour of the original lettering (0 when unknown). */
    val originalTextColorArgb: Int = 0,
    /**
     * Outline weight, as a share of the drawn text size, measured from how thick the original
     * strokes were. Zero means the caller keeps its own setting.
     */
    val strokeWidthFactor: Float = 0f,
    /**
     * How the original lettering was drawn — fill colour, gradient, outline ring and drop shadow —
     * measured from the artwork. Null when the page did not say.
     */
    val lettering: LetteringStyle? = null,
    /**
     * Rotation each line adds to the block, in degrees, measured from that line's own ink. A
     * curved shout or a slanted caption keeps the shape of its source lines this way.
     */
    val lineAnglesDegrees: List<Float> = emptyList(),
    /** Manual canvas editor overrides for typography, color, alignment, visibility, and lock. */
    val styleOverride: RegionStyleOverride? = null,
) {
    val lineBoxes: List<RectI> get() = lines.map { it.box }
    val isBlank: Boolean get() = text.isBlank()
    val letterCount: Int get() = text.count { it.isLetterOrDigit() }

    /** The box the translation is laid out in, with the page tilt undone. */
    fun uprightBox(): RectI {
        if (rotationDegrees == 0f || uprightWidthPx <= 0 || uprightHeightPx <= 0) return box
        val left = box.centerX - uprightWidthPx / 2
        val top = box.centerY - uprightHeightPx / 2
        return RectI(left, top, left + uprightWidthPx, top + uprightHeightPx)
    }

    fun withId(newId: Int): TextRegion = copy(id = newId)

    fun translated(dx: Int, dy: Int): TextRegion = copy(
        box = box.translated(dx, dy),
        lines = lines.map { it.copy(box = it.box.translated(dx, dy)) },
    )

    /** Rotation for one line of the block: its own measured angle, or none when it is level. */
    fun lineRotation(lineIndex: Int): Float = lineAnglesDegrees.getOrNull(lineIndex) ?: 0f
}

@Serializable
data class RegionTranslation(
    val regionId: Int,
    val sourceText: String,
    val translatedText: String,
    val status: TranslationStatus = TranslationStatus.DONE,
    val note: String? = null,
) {
    val isEmpty: Boolean get() = translatedText.isBlank()
}

@Serializable
enum class TranslationStatus { DONE, SKIPPED, FAILED, EDITED }

/** Result of running detection + erase + translate + render over one page. */
data class PageProcessingResult(
    val image: com.manhwatranslate.core.image.ArgbImage,
    val cleanedImage: com.manhwatranslate.core.image.ArgbImage,
    val regions: List<TextRegion>,
    val translations: List<RegionTranslation>,
    val skipped: List<TextRegion> = emptyList(),
    /**
     * Regions left exactly as the artist drew them because their lettering could not be erased.
     *
     * A translation is never drawn over source lettering: the block would be unreadable and the
     * page would look like the app scribbled on it. These regions carry no translation, and the
     * report tells the reader how many were kept.
     */
    val unerased: List<TextRegion> = emptyList(),
    val warnings: List<String> = emptyList(),
    val elapsedMillis: Long = 0L,
    /**
     * Page paper each region's mask still covers, by region id: page the fill is about to paint with
     * the region's paper. Empty means every region's mask was free of page.
     */
    val pagePixelsInMask: Map<Int, Int> = emptyMap(),
)

enum class PipelineStage {
    PREPARING,
    DETECTING,
    ERASING,
    TRANSLATING,
    RENDERING,
    DONE,
    FAILED,
}

data class PipelineProgress(
    val stage: PipelineStage,
    val fraction: Float,
    val message: String,
) {
    companion object {
        fun of(stage: PipelineStage, fraction: Float, message: String = ""): PipelineProgress =
            PipelineProgress(stage, fraction.coerceIn(0f, 1f), message)
    }
}
