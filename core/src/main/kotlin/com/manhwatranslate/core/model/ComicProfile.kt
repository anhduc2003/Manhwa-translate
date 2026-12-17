package com.manhwatranslate.core.model

import com.manhwatranslate.core.erase.EraseMode
import kotlinx.serialization.Serializable

/**
 * What the reader asks the app to do before a page is opened: let the page decide its own kind, or
 * keep the kind they picked. Unlike [ComicMode], this is a preference, not a page's resolved mode;
 * the pipeline resolves it once per page and passes the answer to every stage.
 */
@Serializable
enum class ComicModePreference(
    val label: String,
    val shortLabel: String,
    val description: String,
) {
    AUTO(
        "Tự động nhận diện",
        "Tự động",
        "Tự nhận manga hay manhwa theo màu, tỉ lệ trang và loại chữ trên ảnh.",
    ),
    MANHWA(
        "Manhwa / Webtoon",
        "Manhwa",
        "Truyện Hàn/Trung, khung ngang, đọc trên xuống. Ưu tiên nhận diện chữ Latinh/Hàn.",
    ),
    MANGA(
        "Manga / Truyện Nhật",
        "Manga",
        "Truyện Nhật, đọc phải sang trái, thoại thường xếp cột dọc. Ưu tiên nhận diện tiếng Nhật.",
    ),
    ;

    val fixedMode: ComicMode?
        get() = when (this) {
            AUTO -> null
            MANHWA -> ComicMode.MANHWA
            MANGA -> ComicMode.MANGA
        }
}

/** How a page is read, independent of the language printed on it. */
enum class ReadingDirection { RIGHT_TO_LEFT, LEFT_TO_RIGHT }

/**
 * The behaviour that differs between manga and manhwa. The pipeline resolves the profile once for a
 * page and every stage reads it; no stage guesses from a boolean of its own.
 *
 * The fields are deliberately policy-shaped rather than algorithm-shaped: a profile says whether
 * panels are analysed, whether ruby is filtered, whether a plate is looked for, and which erase
 * strategy is preferred. The algorithms live in their own objects and can be tuned without moving
 * the mode boundary.
 */
data class ComicProfile(
    val mode: ComicMode,
    val reading: ReadingDirection,
    /** Japanese tategaki columns that are read right to left inside one bubble. */
    val verticalColumns: Boolean,
    /** Split the page into panels before ordering text. */
    val panelLayout: Boolean,
    /** Remove furigana/ruby from the text that is translated. */
    val rubyFilter: Boolean,
    /** Look for caption plates and bubbles around text. */
    val plateDetection: Boolean,
    /** Keep sound effects drawn on the artwork instead of erasing/translating them. */
    val keepSoundEffects: Boolean,
    /** Preferred fill when the reader left the erase mode on AUTO; null keeps the page default. */
    val preferredEraseMode: EraseMode?,
    /** Clips the erase mask to the plate/bubble instead of the whole detected box. */
    val bubbleBoundedErase: Boolean,
    /** Upper bound for the layout's preferred line count. */
    val maxPreferredLines: Int,
    /** Smallest readable translation size for this kind of page. */
    val minTextSizePx: Float,
) {
    val rightToLeft: Boolean get() = reading == ReadingDirection.RIGHT_TO_LEFT
}

object ComicProfiles {

    fun of(mode: ComicMode): ComicProfile = when (mode) {
        ComicMode.MANGA -> ComicProfile(
            mode = mode,
            reading = ReadingDirection.RIGHT_TO_LEFT,
            verticalColumns = true,
            panelLayout = true,
            rubyFilter = true,
            plateDetection = true,
            keepSoundEffects = true,
            preferredEraseMode = EraseMode.SOLID,
            bubbleBoundedErase = true,
            maxPreferredLines = 8,
            minTextSizePx = 11f,
        )
        ComicMode.MANHWA -> ComicProfile(
            mode = mode,
            reading = ReadingDirection.LEFT_TO_RIGHT,
            verticalColumns = false,
            panelLayout = false,
            rubyFilter = false,
            plateDetection = true,
            keepSoundEffects = true,
            preferredEraseMode = null,
            bubbleBoundedErase = false,
            maxPreferredLines = 6,
            minTextSizePx = 11f,
        )
    }
}

/** Why a page ended up in its mode, for the report and for the reader's override prompt. */
enum class ComicModeSource { USER, AUTO }

/**
 * The per-page decision every stage shares. [mode] is concrete even when the preference was AUTO;
 * [confidence] below [ComicModeDetector.CONFIDENCE_FLOOR] means the fallback was used.
 */
data class ComicPagePlan(
    val mode: ComicMode,
    val profile: ComicProfile,
    val confidence: Float,
    val source: ComicModeSource,
    val reasons: List<String> = emptyList(),
) {
    val isAuto: Boolean get() = source == ComicModeSource.AUTO
}
