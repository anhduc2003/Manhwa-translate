package com.manhwatranslate.demo

import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.TextMeasurer
import java.awt.Font
import java.awt.font.FontRenderContext
import java.awt.font.LineMetrics
import java.awt.font.TextLayout

class AwtTextMeasurer(private val fontDir: java.io.File? = DEFAULT_FONT_DIR) : TextMeasurer {
    private val context = FontRenderContext(null, true, true)
    private val cache = HashMap<Long, Font>()
    private val assets = HashMap<String, Font?>()

    /** Loads the same files the app ships, so a preview here is a preview of the app. */
    private fun assetFont(path: String): Font? {
        val dir = fontDir ?: return null
        return assets.getOrPut(path) {
            // Assets are addressed from the font root: "fonts/library/X.ttf" is <dir>/library/X.ttf.
            val file = java.io.File(dir, path.removePrefix("fonts/"))
            if (!file.isFile) return@getOrPut null
            runCatching {
                java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, file)
            }.getOrNull()
        }
    }

    companion object {
        val DEFAULT_FONT_DIR = java.io.File("app/src/main/assets/fonts")
    }

    fun font(sizePx: Float, spec: FontSpec): Font {
        val family = when (spec.family) {
            FontFamilyKind.SERIF -> Font.SERIF
            FontFamilyKind.MONOSPACE -> Font.MONOSPACED
            FontFamilyKind.CONDENSED -> Font.SANS_SERIF
            FontFamilyKind.CUSTOM -> Font.SANS_SERIF
            FontFamilyKind.SANS -> Font.SANS_SERIF
        }
        val style = when {
            spec.weight == FontWeightLevel.REGULAR || spec.weight == FontWeightLevel.THIN -> Font.PLAIN
            else -> Font.BOLD
        } or if (spec.italic) Font.ITALIC else Font.PLAIN
        val key = "$sizePx|${spec.family}|${spec.weight}|${spec.italic}|${spec.tracking}|${spec.customFacePath}"
            .hashCode().toLong()
        return cache.getOrPut(key) {
            // A pinned or swapped face wins, exactly as the Android renderer resolves it.
            val manhwa = spec.customFacePath?.let { assetFont(it) }
                ?: com.manhwatranslate.core.layout.ManhwaFonts
                    .assetFor(spec.family, spec.weight, spec.italic)
                    ?.let { assetFont(it) }
            // The style travels with the face: a swapped or pinned file is still drawn at the
            // weight and slant the page was matched to, which is what the Android renderer does
            // with a fake bold and a skew. Deriving only the size drew every preview upright and
            // regular, so a preview could not show the style the app would actually draw.
            val base = manhwa?.deriveFont(style, sizePx) ?: Font(family, style, 12).deriveFont(sizePx)
            if (spec.tracking == 0f) {
                base
            } else {
                val attributes = java.util.HashMap<java.awt.font.TextAttribute, Any>(base.getAttributes())
                attributes[java.awt.font.TextAttribute.TRACKING] = spec.tracking
                base.deriveFont(attributes)
            }
        }
    }

    fun font(sizePx: Float, bold: Boolean): Font =
        font(sizePx, FontSpec(weight = if (bold) FontWeightLevel.BOLD else FontWeightLevel.REGULAR))

    /**
     * Advance width, matching what `Paint.measureText` gives on Android. The visual bounds of a
     * line drop its side bearings and count a space as nothing, which would make the layout think
     * a line is narrower than it draws.
     */
    override fun measureWidth(text: String, sizePx: Float, font: FontSpec): Float {
        if (text.isEmpty()) return 0f
        return font(sizePx, font).getStringBounds(text, context).width.toFloat()
    }

    override fun lineHeight(sizePx: Float, font: FontSpec): Float {
        val metrics: LineMetrics = font(sizePx, font).getLineMetrics("Ag", context)
        return metrics.ascent + metrics.descent + metrics.leading
    }

    override fun capHeight(sizePx: Float, font: FontSpec): Float =
        font(sizePx, font).createGlyphVector(context, "H").visualBounds.height.toFloat()

    override fun descent(sizePx: Float, font: FontSpec): Float =
        font(sizePx, font).getLineMetrics("Ag", context).descent

    override fun breakIndex(text: String, sizePx: Float, font: FontSpec, maxWidth: Float): Int {
        if (text.isEmpty() || maxWidth <= 0f) return 1
        var low = 1
        var high = text.length
        var best = 1
        val awtFont = font(sizePx, font)
        while (low <= high) {
            val mid = (low + high) / 2
            val width = awtFont.getStringBounds(text.substring(0, mid), context).width.toFloat()
            if (width <= maxWidth) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
    }
}
