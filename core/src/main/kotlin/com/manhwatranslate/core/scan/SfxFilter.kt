package com.manhwatranslate.core.scan

import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.ComicMode
import com.manhwatranslate.core.model.TextRegion

enum class SfxSensitivity(val threshold: Int) {
    OFF(Int.MAX_VALUE),
    LOW(5),
    MEDIUM(4),
    HIGH(3),
}

data class SfxAnalysis(
    val isSoundEffect: Boolean,
    val score: Int,
    val reasons: List<String> = emptyList(),
)

/**
 * Tells dialogue apart from sound effects ("CRASH!", "BAM") so scanslation does not erase and
 * translate artwork lettering. Dialogue lives in a bubble: small letters on a quiet, uniform
 * surround. Sound effects are big display type drawn straight onto the artwork, so the area
 * around them is busy and their letters are large relative to the page.
 */
object SfxFilter {

    fun analyze(
        image: ArgbImage,
        region: TextRegion,
        pageWidth: Int,
        sensitivity: SfxSensitivity = SfxSensitivity.MEDIUM,
        mode: ComicMode = ComicMode.MANHWA,
    ): SfxAnalysis {
        if (sensitivity == SfxSensitivity.OFF) return SfxAnalysis(false, 0)
        val reasons = ArrayList<String>()
        var score = 0
        val letters = region.text.count { it.isLetter() }

        // Japanese prose has no spaces, so the old "one word" test read a whole tategaki column as
        // a single shout. Kana or kanji in a run of several characters is dialogue; the katakana
        // lexicon below is what remains available for the actual effects.
        val japaneseProse = mode == ComicMode.MANGA && letters >= 5 && region.text.any { character ->
            character in '\u3040'..'\u309F' || character in '\u3400'..'\u9FFF'
        }
        if (japaneseProse) {
            reasons += "câu thoại tiếng Nhật có kana/kanji"
            return SfxAnalysis(false, 0, reasons)
        }

        // The stages before this one may have grown the region box over a descender or over the
        // bubble's own paper, so the glyph's size has to come from the lines: measuring the box
        // made a normal bubble shout ("NO!") look like display lettering and it was skipped
        // instead of translated. A vertical column's glyph size is the column's width — its height
        // is the whole sentence, which is what the old division by letter count approximated.
        val lineHeight = if (region.lines.isEmpty()) region.box.height else medianLineHeight(region)
        val lineWidth = if (region.lines.isEmpty()) region.box.width else medianLineWidth(region)
        val vertical = lineHeight > lineWidth * 1.4f
        val glyphHeight = if (vertical) lineWidth.toFloat() else lineHeight.toFloat()
        val relativeHeight = glyphHeight / pageWidth.toFloat()
        if (relativeHeight > 0.055f) {
            score += 2
            reasons += "chữ quá lớn so với trang"
        } else if (relativeHeight > 0.04f) {
            score += 1
            reasons += "chữ lớn"
        }
        // White-on-black effects and giant hand-drawn kana have a quiet surround too: the black
        // panel behind them looks like uniform paper. A single glyph several percent of the page
        // wide is artwork, not a bubble line, even when that test would otherwise subtract points.
        if (letters <= 2 && relativeHeight > 0.06f) {
            reasons += "một ký tự hiển thị lớn trên tranh"
            return SfxAnalysis(true, maxOf(score, sensitivity.threshold), reasons)
        }

        val surround = surroundStats(image, region)
        when {
            surround.dominantShare >= 0.58f -> {
                // Mostly uniform bubble paper or UI panel around the text even if spiky outlines
                // or glowing borders cross part of the band.
                score -= 2
                reasons += "nền quanh chữ đồng nhất (bong bóng/khung)"
            }
            surround.stdDev > 52f -> {
                score += 2
                reasons += "vùng quanh là hình vẽ, không phải bong bóng"
            }
            surround.stdDev > 26f -> {
                score += 1
                reasons += "nền quanh chữ có hình"
            }
            surround.stdDev < 8f -> {
                score -= 2
                reasons += "nền quanh chữ trơn đều (bong bóng)"
            }
        }

        // A short onomatopoeia painted on the artwork is the case the lexicon is for. Inside a
        // clean bubble the same word is dialogue and must keep the generic test's decision.
        val onomatopoeia = SfxLexicon.match(region.text, mode)
        if (onomatopoeia != null && (surround.dominantShare < 0.55f || surround.stdDev > 26f)) {
            score += 3
            reasons += "từ tượng thanh trên nền tranh: $onomatopoeia"
        }

        if (letters <= 5) {
            score += 1
            reasons += "quá ít ký tự"
        }
        val aspect = region.box.width.toFloat() / region.box.height.toFloat().coerceAtLeast(1f)
        if (aspect > 5f && region.lines.size == 1) {
            score += 1
            reasons += "một dòng kéo dài"
        }
        if (region.lines.size == 1 && !region.text.contains(' ') && letters <= 10) {
            score += 1
            reasons += "một từ đơn"
        }

        // A sound effect is one shout: "BAM", "CRASH". Two words with a sentence shape are
        // dialogue even when the letters are large and the bubble is drawn on the artwork, which
        // is exactly what a spiky speech balloon looks like from the outside.
        val words = region.text.split(' ').count { word -> word.any { it.isLetter() } }
        val hasSentenceCue = region.text.contains("...") || region.text.endsWith("?") || region.text.endsWith("!")
        if ((words >= 2 && letters >= 8) || (words >= 2 && letters >= 5 && (hasSentenceCue || surround.dominantShare >= 0.42f))) {
            reasons += "câu thoại, không phải hiệu ứng"
            return SfxAnalysis(false, 0, reasons)
        }
        if (words >= 3 && letters >= 12) {
            reasons += "câu thoại, không phải hiệu ứng"
            return SfxAnalysis(false, 0, reasons)
        }
        return SfxAnalysis(score >= sensitivity.threshold, score, reasons)
    }

    private data class SurroundStats(val stdDev: Float, val dominantShare: Float)

    /** Standard deviation and dominant-paper coverage in a band just outside the text box. */
    private fun surroundStats(image: ArgbImage, region: TextRegion): SurroundStats {
        val band = (region.box.width / 40).coerceIn(4, 10)
        val outer = region.box.expanded(band).clamped(image.width, image.height) ?: return SurroundStats(0f, 1f)
        val inner = region.box.expanded(-1)
        var sum = 0.0
        var sumSquares = 0.0
        var count = 0
        val counts = HashMap<Int, Int>()
        val step = 2
        for (y in outer.top until outer.bottom step step) {
            for (x in outer.left until outer.right step step) {
                if (inner.width > 0 && inner.height > 0 && inner.contains(x, y)) continue
                val pixel = image.get(x, y)
                val luminance = Colors.luminance(pixel).toDouble()
                sum += luminance
                sumSquares += luminance * luminance
                // Coarse 4-bit quantization (16 levels per channel) groups clean paper/panel tones
                // while separating spikes and busy artwork.
                val key = ((Colors.red(pixel) shr 4) shl 8) or
                    ((Colors.green(pixel) shr 4) shl 4) or
                    (Colors.blue(pixel) shr 4)
                counts[key] = (counts[key] ?: 0) + 1
                count++
            }
        }
        if (count < 24) return SurroundStats(0f, 1f)
        val mean = sum / count
        val variance = sumSquares / count - mean * mean
        val stdDev = if (variance <= 0.0) 0f else kotlin.math.sqrt(variance).toFloat()
        val maxBucket = counts.values.maxOrNull() ?: 0
        val dominantShare = maxBucket.toFloat() / count.toFloat()
        return SurroundStats(stdDev, dominantShare)
    }

    private fun medianLineHeight(region: TextRegion): Int =
        region.lines.map { it.box.height.coerceAtLeast(1) }.sorted()[region.lines.size / 2]

    private fun medianLineWidth(region: TextRegion): Int =
        region.lines.map { it.box.width.coerceAtLeast(1) }.sorted()[region.lines.size / 2]
}
