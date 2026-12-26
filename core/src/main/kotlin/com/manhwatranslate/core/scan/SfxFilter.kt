package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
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

    /** Share of the surround one quantised colour must cover to count as the paper behind text. */
    private const val PAPER_SHARE = 0.58f
    /** A bubble's paper is bright; a glow, a shaded panel or artwork around text is not. */
    private const val PAPER_LUMINANCE = 170f
    /** Glyph height, as a share of the page width, at which lettering is display type. */
    private const val DISPLAY_HEIGHT = 0.07f

    /** Short Latin strings that are real words/abbreviations even without a vowel. */
    private val VOWELLESS_ALLOWED = setOf(
        "TV", "MR", "DR", "ST", "VS", "HP", "MP", "XP", "SP", "KO", "VIP", "NPC", "GM", "UI", "AI", "IQ", "GG",
    )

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
        // A turned reading's box is the axis-aligned corner of the line, wider and much taller than
        // the lettering drawn at that angle: a 96px line at 12 degrees measures 223px tall. Sizing
        // the letters from that box made display lettering look like a page-filling paragraph and
        // a normal line look like a shout, so the turn is undone first.
        val (uprightWidth, uprightHeight) = if (region.rotationDegrees != 0f) {
            OcrGeometry.uprightSize(RectI(0, 0, lineWidth, lineHeight), region.rotationDegrees)
        } else {
            lineWidth to lineHeight
        }
        val vertical = uprightHeight > uprightWidth * 1.4f
        val glyphHeight = (if (vertical) uprightWidth else uprightHeight).toFloat()
        val relativeHeight = glyphHeight / pageWidth.toFloat()
        if (relativeHeight > 0.055f) {
            score += 2
            reasons += "chữ quá lớn so với trang"
        } else if (relativeHeight > 0.04f) {
            score += 1
            reasons += "chữ lớn"
        }

        val words = region.text.split(' ').count { word -> word.any { it.isLetter() } }
        val surround = surroundStats(image, region)
        // Display lettering is drawn on the artwork: a uniform glow, shaded panel or splash page
        // reads as "quiet paper" to the surround test, so the size points were subtracted and a
        // shout as tall as a sixth of the page came out as dialogue and was painted over. Two
        // signals separate it from a bubble line: the letters fill a large share of the page, and
        // the text is a word or two of capitals rather than a sentence. Bubble paper is bright, so
        // a big shout inside a white bubble keeps its dialogue reading.
        val bubblePaper = surround.dominantShare >= PAPER_SHARE &&
            Colors.luminance(surround.dominantArgb) >= PAPER_LUMINANCE
        val hasSentenceCue = region.text.contains("...") || region.text.endsWith("?") || region.text.endsWith("!")
        val latinOnly = region.text.any { it in 'A'..'Z' || it in 'a'..'z' } &&
            region.text.none { it.isLetter() && it !in 'A'..'Z' && it !in 'a'..'z' }
        // A lone digit read off a drawing is a highlight or a painted mark, not a bubble line:
        // OCR turns a bright diagonal stroke on clothing into "1" or "2". Keeping it as dialogue
        // paints a bar over the artwork and leaves the stroke half gone. A digit in a clean white
        // bubble stays dialogue; a digit on busy art or a bubble border does not.
        val digitOnly = region.text.any { it.isDigit() } && region.text.none { it.isLetter() }
        val zeroRun = region.text.trim().length >= 2 && region.text.trim().all { it == '0' }
        if (digitOnly && (
                zeroRun ||
                    (surround.stdDev > 26f && region.box.width >= 12) ||
                    (region.box.width > region.box.height &&
                        !bubblePaper && Colors.luminance(surround.dominantArgb) < 140f) ||
                    (region.box.height > region.box.width * 3 && region.box.width <= 24)
                )
        ) {
            reasons += "số đơn trên nền tranh"
            return SfxAnalysis(true, maxOf(score, SfxSensitivity.HIGH.threshold), reasons)
        }
        // A short Latin string with no vowel is a recogniser reading a moan or a painted effect
        // ("HNNNG", "Skz", "k"), not a word. A real short shout carries a vowel ("NO!", "WHAT?");
        // known vowel-less abbreviations are allowlisted.
        val vowelLessNoise = latinOnly && letters in 1..5 && words <= 2 &&
            region.text.none { it.lowercaseChar() in "aeiouy" } &&
            region.text.trim().uppercase() !in VOWELLESS_ALLOWED
        if (vowelLessNoise) {
            reasons += "chữ ngắn không có nguyên âm (nhiễu OCR/hiệu ứng)"
            return SfxAnalysis(true, maxOf(score, SfxSensitivity.HIGH.threshold), reasons)
        }
        // One or two letters on a busy surround are a misread stroke of the drawing, not a line of
        // dialogue. A real short shout carries its punctuation ("NO!", "ACID?!"), and a clean
        // bubble has a quiet surround; both keep the dialogue reading.
        val shortArt = letters in 1..2 && !hasSentenceCue && (!bubblePaper || surround.stdDev > 26f)
        if (shortArt) {
            reasons += "chữ ngắn trên nền tranh"
            return SfxAnalysis(true, maxOf(score, SfxSensitivity.HIGH.threshold), reasons)
        }
        // Two short tokens on busy artwork with no sentence punctuation are usually the recogniser
        // reading a painted effect ("LAiKI Ilu"), not a line of dialogue. The odd internal capitals
        // are the tell: a real two-word shout is either all caps or normal sentence case, and a
        // real line carries its punctuation ("THEN FASTER...").
        val oddCaps = region.text.split(Regex("\\s+")).any { word ->
            val wordLetters = word.filter(Char::isLetter)
            wordLetters.length >= 3 &&
                wordLetters.drop(1).count { it.isUpperCase() } >= 2 &&
                wordLetters.any { it.isLowerCase() }
        }
        val busyArtShort = !bubblePaper && surround.stdDev > 52f &&
            words <= 2 && letters <= 8 && !hasSentenceCue && oddCaps
        if (busyArtShort) {
            reasons += "cụm chữ ngắn trên nền tranh (nhiễu OCR/hiệu ứng)"
            return SfxAnalysis(true, maxOf(score, SfxSensitivity.HIGH.threshold), reasons)
        }
        // A large block of a few short tokens with no sentence punctuation is artwork lettering
        // ("kal V U"), not a line of dialogue, even when the page behind it is white.
        val displayArt = relativeHeight >= DISPLAY_HEIGHT && letters <= 6 && words >= 3 && !hasSentenceCue
        if (displayArt) {
            reasons += "chữ hiển thị lớn trên tranh"
            return SfxAnalysis(true, maxOf(score, SfxSensitivity.HIGH.threshold), reasons)
        }
        val capsOnly = region.text.any { it.isLetter() } && region.text.none { it.isLowerCase() }
        val hugeBubbleDisplay = relativeHeight >= 0.12f && words <= 2 && letters <= 6 && !hasSentenceCue
        val displayType = (letters <= 2 && relativeHeight > 0.06f) ||
            (relativeHeight >= DISPLAY_HEIGHT && words <= 2 && capsOnly) ||
            (relativeHeight >= DISPLAY_HEIGHT && words <= 2 && letters <= 6 && !hasSentenceCue && !bubblePaper) ||
            hugeBubbleDisplay
        if (displayType && (!bubblePaper || hugeBubbleDisplay)) {
            reasons += "chữ hiển thị lớn trên tranh"
            // A definite reading, so the reported score does not depend on the setting: mixing the
            // threshold into it made the low setting report a higher score than the high one.
            return SfxAnalysis(true, maxOf(score, SfxSensitivity.HIGH.threshold), reasons)
        }
        when {
            surround.dominantShare >= PAPER_SHARE -> {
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

    private data class SurroundStats(val stdDev: Float, val dominantShare: Float, val dominantArgb: Int)

    /** Standard deviation and dominant-paper coverage in a band just outside the text box. */
    private fun surroundStats(image: ArgbImage, region: TextRegion): SurroundStats {
        val band = (region.box.width / 40).coerceIn(4, 10)
        val outer = region.box.expanded(band).clamped(image.width, image.height)
            ?: return SurroundStats(0f, 1f, Colors.opaque(255, 255, 255))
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
        if (count < 24) return SurroundStats(0f, 1f, Colors.opaque(255, 255, 255))
        val mean = sum / count
        val variance = sumSquares / count - mean * mean
        val stdDev = if (variance <= 0.0) 0f else kotlin.math.sqrt(variance).toFloat()
        val dominant = counts.maxByOrNull { it.value }?.key ?: 0
        val dominantShare = (counts[dominant] ?: 0).toFloat() / count.toFloat()
        // The bucket's centre colour, so the caller can ask how bright the paper is.
        val dominantArgb = Colors.opaque(
            ((dominant shr 8 and 0xF) shl 4) + 8,
            ((dominant shr 4 and 0xF) shl 4) + 8,
            ((dominant and 0xF) shl 4) + 8,
        )
        return SurroundStats(stdDev, dominantShare, dominantArgb)
    }

    private fun medianLineHeight(region: TextRegion): Int =
        region.lines.map { it.box.height.coerceAtLeast(1) }.sorted()[region.lines.size / 2]

    private fun medianLineWidth(region: TextRegion): Int =
        region.lines.map { it.box.width.coerceAtLeast(1) }.sorted()[region.lines.size / 2]
}
