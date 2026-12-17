package com.manhwatranslate.core.scan

import com.manhwatranslate.core.colorize.GrayscaleGate
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.ComicModePreference
import com.manhwatranslate.core.model.ComicModeSource
import com.manhwatranslate.core.model.ComicPagePlan
import com.manhwatranslate.core.model.ComicProfiles
import com.manhwatranslate.core.model.SourceScript
import kotlin.math.roundToInt

/**
 * Picks manga or manhwa for one page when the reader asked the app to decide.
 *
 * The two reference pages are unambiguous: a Japanese manga page measured 0% coloured pixels and
 * an aspect of 1.43, while a coloured webtoon strip measured 31.5% coloured pixels and an aspect of
 * 22.27. The detector uses those axes, plus the OCR script when it is already known. It is
 * conservative: a page that carries colour is treated as manhwa unless the caller explicitly says
 * it is a manga page, and a page that cannot be classified keeps the caller's fallback mode.
 */
object ComicModeDetector {

    /** Below this, the page keeps the fallback mode rather than a weak guess. */
    const val CONFIDENCE_FLOOR = 0.70f

    /** A page at least this tall relative to its width is a continuous webtoon strip. */
    const val STRIP_ASPECT = 5.0f

    /** A page no taller than this is a paged comic rather than a strip. */
    const val PAGE_ASPECT = 3.2f

    /** Mean saturation (0..255) that makes an already-coloured page. */
    const val COLOURED_MEAN = 45f

    /** Share of strongly saturated pixels that makes an already-coloured page. */
    const val COLOURED_VIVID_SHARE = 0.04f

    fun resolve(
        page: ArgbImage,
        preference: ComicModePreference?,
        fallback: ComicMode = ComicMode.MANHWA,
        scriptHint: SourceScript = SourceScript.AUTO,
    ): ComicPagePlan {
        if (preference == null) {
            return plan(fallback, 1f, ComicModeSource.USER, listOf("giữ chế độ người đọc đã chọn"))
        }
        preference.fixedMode?.let { mode ->
            return plan(mode, 1f, ComicModeSource.USER, listOf("người đọc chọn ${mode.shortLabel}"))
        }

        val gate = GrayscaleGate.measure(page)
        // A slightly yellowed scan is still a black-and-white page. GrayscaleGate's own threshold
        // exists for deciding whether to recolor artwork, not for deciding whether a page is a
        // manga, so look for genuinely saturated pixels and a strong mean chroma instead.
        val strongColour = GrayscaleGate.measure(
            page,
            GrayscaleGate.Options(vividSaturation = 50),
        )
        val aspect = page.height.toFloat() / page.width.toFloat().coerceAtLeast(1f)
        val coloured = strongColour.vividShare > COLOURED_VIVID_SHARE || gate.meanSaturation > COLOURED_MEAN
        val strip = aspect >= STRIP_ASPECT
        val paged = aspect <= PAGE_ASPECT
        val japanese = scriptHint == SourceScript.JAPANESE
        val koreanOrChinese = scriptHint == SourceScript.KOREAN || scriptHint == SourceScript.CHINESE
        val reasons = ArrayList<String>()
        reasons += "màu ${(strongColour.vividShare * 100f).roundToInt()}% mạnh " +
            "(saturation ${gate.meanSaturation.roundToInt()}/255)"
        reasons += "tỉ lệ cao/rộng ${"%.2f".format(aspect)}"
        if (scriptHint != SourceScript.AUTO) reasons += "script ${scriptHint.shortLabel}"

        val mode: ComicMode
        val confidence: Float
        when {
            strip -> {
                mode = ComicMode.MANHWA
                confidence = 0.94f
                reasons += "dải dọc liên tục"
            }
            japanese && paged -> {
                mode = ComicMode.MANGA
                confidence = if (coloured) 0.76f else 0.93f
                reasons += if (coloured) "trang màu nhưng chữ Nhật" else "trang giấy đen trắng, chữ Nhật"
            }
            koreanOrChinese && paged -> {
                mode = ComicMode.MANHWA
                confidence = if (coloured) 0.84f else 0.78f
                reasons += "chữ Hàn/Trung, bố cục trang ngang"
            }
            !coloured && paged -> {
                mode = ComicMode.MANGA
                confidence = 0.84f
                reasons += "trang giấy đen trắng, bố cục trang"
            }
            coloured -> {
                mode = ComicMode.MANHWA
                confidence = 0.82f
                reasons += "trang đã có màu"
            }
            else -> {
                mode = fallback
                confidence = 0.55f
                reasons += "không đủ tín hiệu, giữ ${fallback.shortLabel}"
            }
        }
        if (confidence < CONFIDENCE_FLOOR) {
            reasons += "dưới ngưỡng tin cậy, dùng ${fallback.shortLabel}"
            return plan(fallback, confidence, ComicModeSource.AUTO, reasons)
        }
        return plan(mode, confidence, ComicModeSource.AUTO, reasons)
    }

    /** A plan for a mode the caller already resolved, used by reports and by re-rendering. */
    fun planFor(mode: ComicMode): ComicPagePlan =
        plan(mode, 1f, ComicModeSource.USER, listOf("chế độ đã chọn"))

    private fun plan(
        mode: ComicMode,
        confidence: Float,
        source: ComicModeSource,
        reasons: List<String>,
    ): ComicPagePlan = ComicPagePlan(
        mode = mode,
        profile = ComicProfiles.of(mode),
        confidence = confidence,
        source = source,
        reasons = reasons,
    )
}
