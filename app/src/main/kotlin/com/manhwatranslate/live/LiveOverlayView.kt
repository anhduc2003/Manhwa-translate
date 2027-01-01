package com.manhwatranslate.live

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * Full-screen, non-touchable overlay that paints translated blocks over the captured game.
 * The window itself is marked FLAG_SECURE by the service so MediaProjection never captures the
 * overlay back into the next OCR frame.
 *
 * Plates animate instead of popping: new translations fade/scale in, moved boxes slide to their
 * new position, and removed/old-screen plates fade out briefly. Layouts are cached across
 * frames so a 3fps OCR update does not rebuild text on every redraw.
 */
class LiveOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        1f,
        resources.displayMetrics,
    )
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(BACKGROUND_ALPHA, 9, 13, 22)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(BORDER_ALPHA, 255, 255, 255)
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }
    private val padding = 5f * density
    private val margin = 4f * density
    private val cornerRadius = 8f * density
    private val maxTextSize = 22f * scaledDensity
    private val minTextSize = 12f * scaledDensity

    private var blocks: List<LiveBlock> = emptyList()
    private var captureWidth = 0
    private var captureHeight = 0
    private var needsSync = true
    private val plates = LinkedHashMap<String, Plate>()
    private val layoutCache = object : LinkedHashMap<String, CachedLayout>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedLayout>?): Boolean =
            size > MAX_LAYOUT_CACHE_ENTRIES
    }

    fun setBlocks(blocks: List<LiveBlock>, captureWidth: Int, captureHeight: Int) {
        if (this.blocks == blocks && this.captureWidth == captureWidth && this.captureHeight == captureHeight) return
        this.blocks = blocks
        this.captureWidth = captureWidth
        this.captureHeight = captureHeight
        needsSync = true
        if (width > 0 && height > 0) syncPlates(SystemClock.uptimeMillis())
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutCache.clear()
        needsSync = true
        if (w > 0 && h > 0 && (blocks.isNotEmpty() || plates.isNotEmpty())) {
            syncPlates(SystemClock.uptimeMillis())
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return
        val now = SystemClock.uptimeMillis()
        if (needsSync) syncPlates(now) else advance(now)
        if (plates.isEmpty()) return

        for (plate in plates.values) {
            if (plate.alpha <= 0.001f) continue
            val rect = plate.rect
            val alpha = plate.alpha.coerceIn(0f, 1f)
            backgroundPaint.alpha = (BACKGROUND_ALPHA * alpha).roundToInt().coerceIn(0, 255)
            borderPaint.alpha = (BORDER_ALPHA * alpha).roundToInt().coerceIn(0, 255)
            textPaint.alpha = (255f * alpha).roundToInt().coerceIn(0, 255)

            val centerX = rect.centerX()
            val centerY = rect.centerY()
            canvas.save()
            if (plate.scale != 1f) {
                canvas.translate(centerX, centerY)
                canvas.scale(plate.scale, plate.scale)
                canvas.translate(-centerX, -centerY)
            }
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, backgroundPaint)
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, borderPaint)

            val layoutLeft = rect.left + (rect.width() - plate.layout.width) / 2f
            val layoutTop = rect.top + (rect.height() - plate.layout.height) / 2f
            canvas.clipRect(rect)
            canvas.translate(layoutLeft, layoutTop)
            textPaint.textSize = plate.textSize
            plate.layout.draw(canvas)
            canvas.restore()
        }
        if (hasActiveAnimations(now)) postInvalidateOnAnimation()
    }

    private fun syncPlates(now: Long) {
        needsSync = false
        if (width <= 0 || height <= 0) return
        advance(now)
        if (blocks.isEmpty()) {
            for (plate in plates.values) {
                if (!plate.fadingOut) startFadeOut(plate, now)
            }
            return
        }

        val seen = HashSet<String>(blocks.size * 2)
        val occurrences = HashMap<String, Int>()
        for (block in blocks) {
            val translated = block.translatedText.trim()
            if (translated.isEmpty() || translated == block.sourceText.trim()) continue
            val baseKey = LiveScreenText.cacheKey(block.sourceText) + "|" + translated
            val occurrence = occurrences[baseKey] ?: 0
            occurrences[baseKey] = occurrence + 1
            val key = "$baseKey#$occurrence"
            seen += key

            val geometry = geometryFor(block, translated)
            val existing = plates[key]
            if (existing == null) {
                val plate = Plate(key, geometry.layout, geometry.textSize)
                plate.rect.set(geometry.rect)
                plate.fromRect.set(geometry.rect)
                plate.toRect.set(geometry.rect)
                plate.alpha = 0f
                plate.fromAlpha = 0f
                plate.toAlpha = 1f
                plate.scale = APPEAR_SCALE
                plate.fromScale = APPEAR_SCALE
                plate.toScale = 1f
                plate.startTime = now
                plate.duration = IN_MS
                plates[key] = plate
            } else {
                existing.layout = geometry.layout
                existing.textSize = geometry.textSize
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
        for (plate in plates.values) {
            if (plate.key !in seen && !plate.fadingOut) startFadeOut(plate, now)
        }
    }

    private fun geometryFor(block: LiveBlock, translated: String): PlateGeometry {
        val sourceWidth = if (captureWidth > 0) captureWidth else width
        val sourceHeight = if (captureHeight > 0) captureHeight else height
        val box = LiveScreenText.scaleBox(block.box, sourceWidth, sourceHeight, width, height)
        val maxContentWidth = (width - 2f * margin).coerceAtLeast(1f)
        // Vietnamese is usually longer than the English/game label it replaces. Give the
        // text some extra width and let the dark plate grow to the full layout height so no
        // word is ever clipped, which was why "Cài đặt phát lại" appeared as "Cài đặt phát".
        val desiredWidth = (box.width * 1.2f).roundToInt().coerceAtLeast(box.width)
        val contentWidth = minOf(desiredWidth.toFloat(), maxContentWidth).coerceAtLeast(1f)
        val innerWidth = (contentWidth - padding * 2f).toInt().coerceAtLeast(1)
        val baseSize = (box.height * 0.7f).coerceIn(minTextSize, maxTextSize)
        val cached = layoutFor(translated, innerWidth, baseSize)
        val contentHeight = maxOf(box.height.toFloat(), cached.layout.height + padding * 2f)
            .coerceAtMost((height - 2f * margin).coerceAtLeast(1f))

        val centerX = (box.left + box.right) / 2f
        val centerY = (box.top + box.bottom) / 2f
        val left = (centerX - contentWidth / 2f)
            .coerceIn(margin, (width - margin - contentWidth).coerceAtLeast(margin))
        val top = (centerY - contentHeight / 2f)
            .coerceIn(margin, (height - margin - contentHeight).coerceAtLeast(margin))
        return PlateGeometry(
            rect = RectF(left, top, left + contentWidth, top + contentHeight),
            layout = cached.layout,
            textSize = cached.textSize,
        )
    }

    private fun advance(now: Long) {
        if (plates.isEmpty()) return
        val iterator = plates.values.iterator()
        while (iterator.hasNext()) {
            val plate = iterator.next()
            if (plate.duration <= 0L) {
                plate.rect.set(plate.toRect)
                plate.alpha = plate.toAlpha
                plate.scale = plate.toScale
                if (plate.fadingOut && plate.toAlpha <= 0f) iterator.remove()
                continue
            }
            val elapsed = (now - plate.startTime).coerceAtLeast(0L)
            val progress = (elapsed.toFloat() / plate.duration.toFloat()).coerceIn(0f, 1f)
            val eased = easeOutCubic(progress)
            plate.rect.set(
                lerp(plate.fromRect.left, plate.toRect.left, eased),
                lerp(plate.fromRect.top, plate.toRect.top, eased),
                lerp(plate.fromRect.right, plate.toRect.right, eased),
                lerp(plate.fromRect.bottom, plate.toRect.bottom, eased),
            )
            plate.alpha = lerp(plate.fromAlpha, plate.toAlpha, eased)
            plate.scale = lerp(plate.fromScale, plate.toScale, eased)
            if (progress >= 1f && plate.fadingOut) iterator.remove()
        }
    }

    private fun startFadeOut(plate: Plate, now: Long) {
        plate.fromRect.set(plate.rect)
        plate.toRect.set(plate.rect)
        plate.fromAlpha = plate.alpha
        plate.toAlpha = 0f
        plate.fromScale = plate.scale
        plate.toScale = FADE_SCALE
        plate.startTime = now
        plate.duration = OUT_MS
        plate.fadingOut = true
    }

    private fun hasActiveAnimations(now: Long): Boolean {
        for (plate in plates.values) {
            if (now < plate.startTime + plate.duration) return true
        }
        return false
    }

    private fun layoutFor(text: String, width: Int, baseSize: Float): CachedLayout {
        val key = "$text|$width|$baseSize"
        layoutCache[key]?.let { return it }
        var size = baseSize
        var layout = buildLayout(text, size, width)
        val compactHeight = maxOf(baseSize * 1.2f, minTextSize * 2.4f)
        while (layout.height > compactHeight && size > minTextSize) {
            size = (size * 0.9f).coerceAtLeast(minTextSize)
            layout = buildLayout(text, size, width)
        }
        val result = CachedLayout(layout, size)
        layoutCache[key] = result
        return result
    }

    private fun buildLayout(text: String, size: Float, width: Int): StaticLayout {
        textPaint.textSize = size
        return StaticLayout.Builder.obtain(text, 0, text.length, textPaint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.04f)
            .setMaxLines(5)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    private fun easeOutCubic(t: Float): Float {
        val inverse = 1f - t
        return 1f - inverse * inverse * inverse
    }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction

    private class CachedLayout(
        val layout: StaticLayout,
        val textSize: Float,
    )

    private class PlateGeometry(
        val rect: RectF,
        val layout: StaticLayout,
        val textSize: Float,
    )

    private class Plate(
        val key: String,
        var layout: StaticLayout,
        var textSize: Float,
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
        const val BACKGROUND_ALPHA = 224
        const val BORDER_ALPHA = 96
        const val IN_MS = 200L
        const val MOVE_MS = 160L
        const val OUT_MS = 120L
        const val APPEAR_SCALE = 0.96f
        const val FADE_SCALE = 0.98f
        const val MAX_LAYOUT_CACHE_ENTRIES = 256
    }
}

/**
 * Small draggable control strip shown above the game. It is the one touchable overlay window;
 * the translation overlay itself never consumes touches.
 */
class LiveControlView(
    context: Context,
    onTogglePause: () -> Unit,
    onStop: () -> Unit,
    onDragBy: (dx: Float, dy: Float) -> Unit,
) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private val pauseButton: TextView
    private var lastRawX = 0f
    private var lastRawY = 0f

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(5), dp(6), dp(5))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 18f * density
            setColor(Color.argb(238, 14, 18, 28))
            setStroke(dp(1), Color.argb(120, 255, 255, 255))
        }
        elevation = 8f * density

        val handle = TextView(context).apply {
            text = "⋮⋮"
            setTextColor(Color.argb(210, 255, 255, 255))
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(5), dp(7), dp(5))
            contentDescription = "Kéo để di chuyển thanh điều khiển"
            setOnClickListener { }
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - lastRawX
                        val dy = event.rawY - lastRawY
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                        onDragBy(dx, dy)
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        v.performClick()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> true
                    else -> false
                }
            }
        }
        addView(handle, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        pauseButton = actionButton(
            label = "Tạm dừng",
            color = Color.rgb(43, 94, 232),
            onClick = onTogglePause,
        )
        addView(
            pauseButton,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            },
        )

        val stopButton = actionButton(
            label = "Dừng",
            color = Color.rgb(211, 58, 66),
            onClick = onStop,
        )
        addView(
            stopButton,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(4)
            },
        )
    }

    fun setPaused(paused: Boolean) {
        pauseButton.text = if (paused) "Tiếp tục" else "Tạm dừng"
        pauseButton.contentDescription = if (paused) "Tiếp tục dịch màn hình" else "Tạm dừng dịch màn hình"
    }

    private fun actionButton(label: String, color: Int, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 13f * density
                setColor(color)
            }
            setOnClickListener { onClick() }
        }

    private fun dp(value: Int): Int = (value * density).toInt()
}
