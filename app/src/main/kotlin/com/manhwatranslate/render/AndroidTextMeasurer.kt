package com.manhwatranslate.render

import android.annotation.SuppressLint
import android.content.res.AssetManager
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import com.manhwatranslate.core.layout.FontFamilyKind
import com.manhwatranslate.core.layout.FontSpec
import com.manhwatranslate.core.layout.FontWeightLevel
import com.manhwatranslate.core.layout.ManhwaFonts
import com.manhwatranslate.core.layout.TextMeasurer

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class AndroidTextMeasurer(
    private val assets: AssetManager? = null,
) : TextMeasurer {

    private class CachedPaint(val paint: Paint) {
        var metrics: Paint.FontMetrics? = null
        var capHeight: Float = Float.NaN
    }

    private val styleEpoch = AtomicInteger(0)
    private val threadPaints = object : ThreadLocal<Pair<Int, HashMap<Long, CachedPaint>>>() {
        override fun initialValue(): Pair<Int, HashMap<Long, CachedPaint>> = styleEpoch.get() to HashMap()
    }
    private val threadBounds = object : ThreadLocal<android.graphics.Rect>() {
        override fun initialValue(): android.graphics.Rect = android.graphics.Rect()
    }
    private val typefaces = ConcurrentHashMap<String, Typeface>()
    private val assetTypefaces = ConcurrentHashMap<String, Typeface>()

    /** A font the user imported, used when the style asks for [FontFamilyKind.CUSTOM]. */
    @Volatile
    var customTypeface: Typeface? = null
        private set

    /** A face the reader picked from the pack that ships with the app. */
    @Volatile
    var bundledTypeface: Typeface? = null
        private set

    fun setBundledTypeface(typeface: Typeface?) {
        bundledTypeface = typeface
        typefaces.clear()
        styleEpoch.incrementAndGet()
    }

    fun setCustomTypeface(typeface: Typeface?) {
        customTypeface = typeface
        typefaces.clear()
        styleEpoch.incrementAndGet()
    }

    private fun threadPaintMap(): HashMap<Long, CachedPaint> {
        val currentEpoch = styleEpoch.get()
        val existing = threadPaints.get()
        if (existing != null && existing.first == currentEpoch) return existing.second
        val fresh = HashMap<Long, CachedPaint>()
        threadPaints.set(currentEpoch to fresh)
        return fresh
    }

    fun typefaceFor(font: FontSpec): Typeface {
        val key = "${font.family}-${font.weight}-${font.italic}-${font.customFacePath.orEmpty()}"
        typefaces[key]?.let { return it }
        val style = if (font.italic) Typeface.ITALIC else Typeface.NORMAL
        val customAsset = font.customFacePath?.let { path ->
            assets?.let { manager ->
                assetTypefaces[path] ?: runCatching {
                    Typeface.createFromAsset(manager, path)
                }.getOrNull()?.also { assetTypefaces.putIfAbsent(path, it) }
            }
        }
        val created = if (customAsset != null) {
            applyTypefaceStyle(customAsset, font, style)
        } else {
            val base = when (font.family) {
                FontFamilyKind.CUSTOM ->
                    bundledTypeface ?: customTypeface ?: manhwa(font) ?: Typeface.SANS_SERIF
                FontFamilyKind.MONOSPACE -> Typeface.create("monospace", style)
                else -> manhwa(font) ?: Typeface.create(systemFamily(font.family), style)
            }
            applyTypefaceStyle(base, font, style)
        }
        return typefaces.putIfAbsent(key, created) ?: created
    }

    // Typeface.create(Typeface, int) takes NORMAL|BOLD|ITALIC as a bit set; lint only recognises
    // the named constants and rejects the OR that builds BOLD_ITALIC, which is what a bold italic
    // face on API 24..27 needs.
    @SuppressLint("WrongConstant")
    private fun applyTypefaceStyle(base: Typeface, font: FontSpec, style: Int): Typeface =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(base, font.weight.androidWeight, font.italic)
        } else {
            val bold = font.weight.androidWeight >= FontWeightLevel.BOLD.androidWeight
            Typeface.create(base, if (bold) style or Typeface.BOLD else style)
        }

    fun needsFakeBold(font: FontSpec): Boolean {
        if (font.weight.androidWeight < FontWeightLevel.BOLD.androidWeight) return false
        if (font.customFacePath != null) return true
        if (font.family == FontFamilyKind.SERIF || font.family == FontFamilyKind.CONDENSED || font.family == FontFamilyKind.CUSTOM) {
            return true
        }
        return font.family == FontFamilyKind.SANS && font.weight == FontWeightLevel.BLACK && font.italic
    }

    fun needsFakeItalic(font: FontSpec): Boolean {
        if (!font.italic) return false
        val customPath = font.customFacePath
        if (customPath != null) {
            val lower = customPath.lowercase()
            return !lower.contains("italic") && !lower.contains("oblique")
        }
        return font.family == FontFamilyKind.CONDENSED || font.family == FontFamilyKind.CUSTOM
    }

    /** The bundled manhwa face for [font], or null when the family has none. */
    private fun manhwa(font: FontSpec): Typeface? {
        val path = ManhwaFonts.assetFor(font.family, font.weight, font.italic) ?: return null
        val manager = assets ?: return null
        return assetTypefaces[path] ?: runCatching {
            Typeface.createFromAsset(manager, path)
        }.getOrNull()?.also { assetTypefaces.putIfAbsent(path, it) }
    }

    private fun systemFamily(family: FontFamilyKind): String = when (family) {
        FontFamilyKind.SERIF -> "serif"
        FontFamilyKind.CONDENSED -> "sans-serif-condensed"
        FontFamilyKind.MONOSPACE -> "monospace"
        else -> "sans-serif"
    }

    fun newPaint(sizePx: Float, font: FontSpec): Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        textSize = sizePx
        typeface = typefaceFor(font)
        letterSpacing = font.tracking
        isSubpixelText = true
        isFakeBoldText = needsFakeBold(font)
        textSkewX = if (needsFakeItalic(font)) -0.2f else 0f
    }

    private fun cachedPaint(sizePx: Float, font: FontSpec): CachedPaint {
        var hash = sizePx.toBits().toLong()
        hash = hash * 31L + font.tracking.toRawBits().toLong()
        hash = hash * 31L + font.family.ordinal.toLong()
        hash = hash * 31L + font.weight.ordinal.toLong()
        hash = hash * 31L + (if (font.italic) 1L else 0L)
        hash = hash * 31L + (font.customFacePath?.hashCode()?.toLong() ?: 0L)
        return threadPaintMap().getOrPut(hash) { CachedPaint(newPaint(sizePx, font)) }
    }

    private fun paint(sizePx: Float, font: FontSpec): Paint = cachedPaint(sizePx, font).paint

    private fun metrics(sizePx: Float, font: FontSpec): Paint.FontMetrics {
        val entry = cachedPaint(sizePx, font)
        return entry.metrics ?: entry.paint.fontMetrics.also { entry.metrics = it }
    }

    override fun measureWidth(text: String, sizePx: Float, font: FontSpec): Float =
        paint(sizePx, font).measureText(text)

    override fun lineHeight(sizePx: Float, font: FontSpec): Float {
        val metrics = metrics(sizePx, font)
        return metrics.descent - metrics.ascent + metrics.leading
    }

    override fun capHeight(sizePx: Float, font: FontSpec): Float {
        val entry = cachedPaint(sizePx, font)
        if (!entry.capHeight.isNaN()) return entry.capHeight
        val bounds = threadBounds.get() ?: android.graphics.Rect()
        bounds.setEmpty()
        entry.paint.getTextBounds("H", 0, 1, bounds)
        return bounds.height().toFloat().also { entry.capHeight = it }
    }

    override fun descent(sizePx: Float, font: FontSpec): Float =
        metrics(sizePx, font).descent

    override fun breakIndex(text: String, sizePx: Float, font: FontSpec, maxWidth: Float): Int {
        if (text.isEmpty() || maxWidth <= 0f) return 1
        val count = paint(sizePx, font).breakText(text, true, maxWidth, null)
        return count.coerceIn(1, text.length)
    }
}
