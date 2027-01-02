package com.manhwatranslate.jcc

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import com.manhwatranslate.live.LiveScreenText
import kotlin.math.roundToInt

/**
 * Full-screen, non-touchable overlay for the in-match assistant. It paints a coloured pick badge
 * over each detected augment choice (gold for the best choice for the selected comp, blue for a
 * solid alternative, grey for a lower-priority choice) and a subtle green outline around
 * champions that belong to the selected comp.
 */
class JccAssistantOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        1f,
        resources.displayMetrics,
    )
    private val margin = 4f * density
    private val corner = 8f * density
    private val pad = 6f * density

    private val platePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(236, 9, 13, 22)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.argb(235, 74, 222, 128)
    }

    private var analysis: JccInMatchAnalysis = JccInMatchAnalysis.Empty
    private var captureWidth = 0
    private var captureHeight = 0
    private var needsSync = true
    private val badges = LinkedHashMap<String, AnimatedBadge>()

    fun setAnalysis(analysis: JccInMatchAnalysis, captureWidth: Int, captureHeight: Int) {
        if (this.analysis == analysis && this.captureWidth == captureWidth && this.captureHeight == captureHeight) return
        this.analysis = analysis
        this.captureWidth = captureWidth
        this.captureHeight = captureHeight
        needsSync = true
        if (width > 0 && height > 0) syncBadges(SystemClock.uptimeMillis())
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        needsSync = true
        if (w > 0 && h > 0 && (analysis.augmentChoices.isNotEmpty() || badges.isNotEmpty())) {
            syncBadges(SystemClock.uptimeMillis())
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val now = SystemClock.uptimeMillis()
        if (needsSync) syncBadges(now) else advance(now)

        val choices = analysis.augmentChoices
        if (choices.size < 2) {
            drawCompOutlines(canvas)
            drawShopBadges(canvas)
        }
        drawBadges(canvas)
        if (hasActiveAnimations(now)) postInvalidateOnAnimation()
    }

    private fun drawCompOutlines(canvas: Canvas) {
        if (captureWidth <= 0 || captureHeight <= 0) return
        for (match in analysis.detectedCompUnits) {
            if (match.box.area <= 0L) continue
            val box = LiveScreenText.scaleBox(match.box, captureWidth, captureHeight, width, height)
            val rect = RectF(
                box.left - 3f * density,
                box.top - 3f * density,
                box.right + 3f * density,
                box.bottom + 3f * density,
            )
            canvas.drawRoundRect(rect, corner, corner, outlinePaint)
        }
    }

    private fun drawShopBadges(canvas: Canvas) {
        if (captureWidth <= 0 || captureHeight <= 0 || analysis.isAugmentScreen) return
        if (analysis.shopOffers.isEmpty()) return
        for (offer in analysis.shopOffers) {
            if (offer.box.area <= 0L) continue
            val box = LiveScreenText.scaleBox(offer.box, captureWidth, captureHeight, width, height)
            val color = if (offer.priority <= 2) Color.rgb(255, 200, 87) else Color.rgb(74, 222, 128)
            val label = "MUA" + offer.roleLabel.takeIf { it.isNotBlank() }?.let { " • " + it.uppercase() }.orEmpty()
            labelPaint.textSize = 9f * scaledDensity
            namePaint.textSize = 11f * scaledDensity
            labelPaint.color = color
            namePaint.color = Color.WHITE
            val maxWidth = (width - 2f * margin).coerceAtLeast(1f)
            val labelWidth = labelPaint.measureText(label)
            val nameWidth = namePaint.measureText(offer.display)
            val plateWidth = minOf(maxWidth, maxOf(96f * density, maxOf(labelWidth, nameWidth) + pad * 2f + 6f * density))
            val plateHeight = pad * 2f + 9f * scaledDensity * 1.1f + 11f * scaledDensity * 1.1f + 2f * density
            val centerX = (box.left + box.right) / 2f
            val left = (centerX - plateWidth / 2f).coerceIn(margin, (width - margin - plateWidth).coerceAtLeast(margin))
            var top = box.top - plateHeight - 3f * density
            if (top < margin) top = box.bottom + 3f * density
            top = top.coerceIn(margin, (height - margin - plateHeight).coerceAtLeast(margin))
            val rect = RectF(left, top, left + plateWidth, top + plateHeight)
            platePaint.alpha = 236
            borderPaint.color = color
            borderPaint.alpha = 255
            canvas.drawRoundRect(rect, corner, corner, platePaint)
            canvas.drawRoundRect(rect, corner, corner, borderPaint)
            val innerWidth = (rect.width() - pad * 2f).coerceAtLeast(1f)
            val fittedLabel = TextUtils.ellipsize(label, labelPaint, innerWidth, TextUtils.TruncateAt.END).toString()
            val fittedName = TextUtils.ellipsize(offer.display, namePaint, innerWidth, TextUtils.TruncateAt.END).toString()
            val cx = rect.centerX()
            val labelY = rect.top + pad + labelPaint.textSize * 0.95f
            val nameY = labelY + namePaint.textSize + 2f * density
            canvas.drawText(fittedLabel, cx, labelY, labelPaint)
            canvas.drawText(fittedName, cx, nameY, namePaint)
        }
    }

    private fun drawBadges(canvas: Canvas) {
        for (badge in badges.values) {
            if (badge.alpha <= 0.001f) continue
            val rect = badge.rect
            val alpha = badge.alpha.coerceIn(0f, 1f)
            platePaint.alpha = (236f * alpha).roundToInt().coerceIn(0, 255)
            borderPaint.color = badge.color
            borderPaint.alpha = (255f * alpha).roundToInt().coerceIn(0, 255)
            labelPaint.color = badge.color
            labelPaint.alpha = (255f * alpha).roundToInt().coerceIn(0, 255)
            namePaint.alpha = (255f * alpha).roundToInt().coerceIn(0, 255)

            val cx = rect.centerX()
            val cy = rect.centerY()
            canvas.save()
            if (badge.scale != 1f) {
                canvas.translate(cx, cy)
                canvas.scale(badge.scale, badge.scale)
                canvas.translate(-cx, -cy)
            }
            canvas.drawRoundRect(rect, corner, corner, platePaint)
            canvas.drawRoundRect(rect, corner, corner, borderPaint)

            val innerWidth = (rect.width() - pad * 2f).coerceAtLeast(1f)
            labelPaint.textSize = 10f * scaledDensity
            namePaint.textSize = 12f * scaledDensity
            val label = TextUtils.ellipsize(
                badge.label,
                labelPaint,
                innerWidth,
                TextUtils.TruncateAt.END,
            ).toString()
            val name = TextUtils.ellipsize(
                badge.name,
                namePaint,
                innerWidth,
                TextUtils.TruncateAt.END,
            ).toString()
            val labelY = rect.top + pad + labelPaint.textSize * 0.95f
            val nameY = labelY + namePaint.textSize + 2f * density
            canvas.drawText(label, cx, labelY, labelPaint)
            canvas.drawText(name, cx, nameY, namePaint)
            canvas.restore()
        }
    }

    private fun syncBadges(now: Long) {
        needsSync = false
        if (width <= 0 || height <= 0) return
        advance(now)
        val choices = if (analysis.augmentChoices.size >= 2) analysis.augmentChoices else emptyList()
        val seen = HashSet<String>()
        for (choice in choices) {
            val key = JccText.normalize(choice.augmentName)
            if (!seen.add(key)) continue
            val geometry = geometryFor(choice)
            val existing = badges[key]
            if (existing == null) {
                val badge = AnimatedBadge(key, geometry.label, geometry.name, geometry.color)
                badge.rect.set(geometry.rect)
                badge.fromRect.set(geometry.rect)
                badge.toRect.set(geometry.rect)
                badge.alpha = 0f
                badge.fromAlpha = 0f
                badge.toAlpha = 1f
                badge.scale = APPEAR_SCALE
                badge.fromScale = APPEAR_SCALE
                badge.toScale = 1f
                badge.startTime = now
                badge.duration = IN_MS
                badges[key] = badge
            } else {
                existing.label = geometry.label
                existing.name = geometry.name
                existing.color = geometry.color
                val rectChanged = existing.toRect != geometry.rect
                val reviving = existing.fadingOut || existing.toAlpha < 1f
                if (rectChanged) {
                    existing.fromRect.set(existing.rect)
                    existing.toRect.set(geometry.rect)
                    existing.fromAlpha = existing.alpha
                    existing.toAlpha = 1f
                    existing.fromScale = existing.scale
                    existing.toScale = 1f
                    existing.startTime = now
                    existing.duration = MOVE_MS
                    existing.fadingOut = false
                } else if (reviving) {
                    existing.fromRect.set(existing.rect)
                    existing.toRect.set(geometry.rect)
                    existing.fromAlpha = existing.alpha
                    existing.toAlpha = 1f
                    existing.fromScale = existing.scale
                    existing.toScale = 1f
                    existing.startTime = now
                    existing.duration = if (existing.alpha <= 0.01f) IN_MS else MOVE_MS
                    existing.fadingOut = false
                }
            }
        }
        for (badge in badges.values) {
            if (badge.key !in seen && !badge.fadingOut) {
                badge.fromRect.set(badge.rect)
                badge.toRect.set(badge.rect)
                badge.fromAlpha = badge.alpha
                badge.toAlpha = 0f
                badge.fromScale = badge.scale
                badge.toScale = FADE_SCALE
                badge.startTime = now
                badge.duration = OUT_MS
                badge.fadingOut = true
            }
        }
    }

    private data class BadgeGeometry(
        val rect: RectF,
        val label: String,
        val name: String,
        val color: Int,
    )

    private fun geometryFor(choice: JccAugmentChoice): BadgeGeometry {
        val box = if (captureWidth > 0 && captureHeight > 0) {
            LiveScreenText.scaleBox(choice.box, captureWidth, captureHeight, width, height)
        } else {
            choice.box
        }
        val color = when (choice.level) {
            JccPickLevel.FIRST -> Color.rgb(255, 200, 87)
            JccPickLevel.GOOD -> Color.rgb(96, 165, 250)
            JccPickLevel.SITUATIONAL -> Color.rgb(148, 163, 184)
        }
        val label = when (choice.level) {
            JccPickLevel.FIRST -> "ƯU TIÊN"
            JccPickLevel.GOOD -> "ỔN"
            JccPickLevel.SITUATIONAL -> "CÂN NHẮC"
        }
        labelPaint.textSize = 10f * scaledDensity
        namePaint.textSize = 12f * scaledDensity
        val maxWidth = (width - 2f * margin).coerceAtLeast(1f)
        val desired = maxOf(box.width * 1.15f, 118f * density)
        val contentWidth = minOf(maxWidth, desired).coerceAtLeast(1f)
        val innerWidth = (contentWidth - pad * 2f).coerceAtLeast(1f)
        val labelWidth = labelPaint.measureText(label)
        val nameWidth = namePaint.measureText(choice.display)
        val neededWidth = maxOf(labelWidth, nameWidth) + pad * 2f + 6f * density
        val plateWidth = minOf(maxWidth, maxOf(contentWidth, neededWidth)).coerceAtLeast(1f)
        val plateHeight = pad * 2f + 10f * scaledDensity * 1.1f + 12f * scaledDensity * 1.1f + 2f * density
        val centerX = (box.left + box.right) / 2f
        val left = (centerX - plateWidth / 2f).coerceIn(margin, (width - margin - plateWidth).coerceAtLeast(margin))
        var top = box.top - plateHeight - 4f * density
        if (top < margin) top = box.bottom + 4f * density
        top = top.coerceIn(margin, (height - margin - plateHeight).coerceAtLeast(margin))
        return BadgeGeometry(
            rect = RectF(left, top, left + plateWidth, top + plateHeight),
            label = label,
            name = choice.display,
            color = color,
        )
    }

    private fun advance(now: Long) {
        if (badges.isEmpty()) return
        val iterator = badges.values.iterator()
        while (iterator.hasNext()) {
            val badge = iterator.next()
            if (badge.duration <= 0L) {
                badge.rect.set(badge.toRect)
                badge.alpha = badge.toAlpha
                badge.scale = badge.toScale
                if (badge.fadingOut && badge.toAlpha <= 0f) iterator.remove()
                continue
            }
            val elapsed = (now - badge.startTime).coerceAtLeast(0L)
            val progress = (elapsed.toFloat() / badge.duration.toFloat()).coerceIn(0f, 1f)
            val eased = easeOutCubic(progress)
            badge.rect.set(
                lerp(badge.fromRect.left, badge.toRect.left, eased),
                lerp(badge.fromRect.top, badge.toRect.top, eased),
                lerp(badge.fromRect.right, badge.toRect.right, eased),
                lerp(badge.fromRect.bottom, badge.toRect.bottom, eased),
            )
            badge.alpha = lerp(badge.fromAlpha, badge.toAlpha, eased)
            badge.scale = lerp(badge.fromScale, badge.toScale, eased)
            if (progress >= 1f && badge.fadingOut) iterator.remove()
        }
    }

    private fun hasActiveAnimations(now: Long): Boolean =
        badges.values.any { now < it.startTime + it.duration }

    private fun easeOutCubic(t: Float): Float {
        val inverse = 1f - t
        return 1f - inverse * inverse * inverse
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction

    private class AnimatedBadge(
        val key: String,
        var label: String,
        var name: String,
        var color: Int,
    ) {
        val rect = RectF()
        val fromRect = RectF()
        val toRect = RectF()
        var alpha = 0f
        var fromAlpha = 0f
        var toAlpha = 1f
        var scale = 1f
        var fromScale = 1f
        var toScale = 1f
        var startTime = 0L
        var duration = 0L
        var fadingOut = false
    }

    private companion object {
        const val IN_MS = 180L
        const val MOVE_MS = 140L
        const val OUT_MS = 120L
        const val APPEAR_SCALE = 0.96f
        const val FADE_SCALE = 0.98f
    }
}
