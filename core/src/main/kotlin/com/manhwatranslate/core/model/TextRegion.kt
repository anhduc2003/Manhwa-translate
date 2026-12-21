package com.manhwatranslate.core.model

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.layout.LetteringStyle
import kotlinx.serialization.Serializable

/** One element of a recognised line, when the OCR backend reports them (ML Kit does). */
@Serializable
data class TextPart(
    val box: RectI,
    val text: String,
)

/** A single recognized text line inside a region. */
@Serializable
data class TextLine(
    val box: RectI,
    val text: String,
    val originalTextColorArgb: Int = 0,
    /**
     * Element boxes inside this line. They let the ruby filter tell small furigana set beside a
     * kanji from the kanji itself instead of treating the whole column as one string.
     */
    val parts: List<TextPart> = emptyList(),
)

/** A furigana/ruby run that belongs to the artwork, not to the sentence being translated. */
@Serializable
data class RubySpan(
    val box: RectI,
    val text: String,
)

/** What a detected block is, after classification. */
@Serializable
enum class RegionKind {
    DIALOGUE,
    CAPTION,
    SOUND_EFFECT,
    CREDIT,
    PAGE_NUMBER,
    WATERMARK,
    UI,
}

/** How the lettering in a block runs. */
@Serializable
enum class LetteringOrientation {
    UNKNOWN,
    HORIZONTAL,
    VERTICAL,
}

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
     * How heavy the original lettering is, as its stroke thickness over the line pitch it is set
     * on. The page's median of this is what decides the weight every block is drawn at, because a
     * chapter is set in one or two faces and a per-block threshold flips between them on
     * measurement noise. Zero when the block was not measured.
     */
    val strokeRatio: Float = 0f,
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
    /** What the classifier decided this block is. */
    val kind: RegionKind = RegionKind.DIALOGUE,
    /** Whether the source lettering runs vertically or horizontally. */
    val orientation: LetteringOrientation = LetteringOrientation.UNKNOWN,
    /** Ruby/furigana found beside the main lettering; kept in the erase area, not translated. */
    val ruby: List<RubySpan> = emptyList(),
    /** A caption plate or bubble interior found around the lettering, when the page showed one. */
    val plate: RectI? = null,
) {
    val lineBoxes: List<RectI> get() = lines.map { it.box }

    /** Every pixel box the eraser must cover: the translated lines and the ruby beside them. */
    val eraseBoxes: List<RectI>
        get() = if (ruby.isEmpty()) lineBoxes else lineBoxes + ruby.map { it.box }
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
        // Every box on the region moves with it: a plate left in the source coordinate space
        // becomes the container the translation is laid out in, and the block is then drawn at
        // the plate's old place — on the artwork, with nothing erased under it.
        lines = lines.map { line ->
            line.copy(
                box = line.box.translated(dx, dy),
                parts = line.parts.map { it.copy(box = it.box.translated(dx, dy)) },
            )
        },
        ruby = ruby.map { it.copy(box = it.box.translated(dx, dy)) },
        plate = plate?.translated(dx, dy),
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
    /** The mode/profile the page resolved to, for diagnostics and a re-render. */
    val comicPlan: ComicPagePlan? = null,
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
