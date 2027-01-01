package com.manhwatranslate.live

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
 */
class LiveOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        1f,
        resources.displayMetrics,
    )
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(224, 9, 13, 22)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.argb(96, 255, 255, 255)
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.LEFT
    }
    private val padding = 5f * density
    private val margin = 4f * density
    private val cornerRadius = 8f * density
    private val maxTextSize = 20f * scaledDensity
    private val minTextSize = 11f * scaledDensity

    private var blocks: List<LiveBlock> = emptyList()
    private var captureWidth = 0
    private var captureHeight = 0
    private val layoutCache = HashMap<String, StaticLayout>()

    fun setBlocks(blocks: List<LiveBlock>, captureWidth: Int, captureHeight: Int) {
        if (this.blocks == blocks && this.captureWidth == captureWidth && this.captureHeight == captureHeight) return
        this.blocks = blocks
        this.captureWidth = captureWidth
        this.captureHeight = captureHeight
        layoutCache.clear()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        layoutCache.clear()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (blocks.isEmpty() || width <= 0 || height <= 0) return
        val sourceWidth = if (captureWidth > 0) captureWidth else width
        val sourceHeight = if (captureHeight > 0) captureHeight else height
        val maxContentWidth = (width - 2f * margin).coerceAtLeast(1f)
        for (block in blocks) {
            val translated = block.translatedText.trim()
            if (translated.isEmpty() || translated == block.sourceText.trim()) continue
            val box = LiveScreenText.scaleBox(block.box, sourceWidth, sourceHeight, width, height)

            // Vietnamese is usually longer than the English/game label it replaces. Give the
            // text some extra width and let the dark plate grow to the full layout height so no
            // word is ever clipped, which was why "Cài đặt phát lại" appeared as "Cài đặt phát".
            val desiredWidth = (box.width * 1.2f).roundToInt().coerceAtLeast(box.width)
            val contentWidth = minOf(desiredWidth.toFloat(), maxContentWidth).coerceAtLeast(1f)
            val innerWidth = (contentWidth - padding * 2f).toInt().coerceAtLeast(1)
            val baseSize = (box.height * 0.62f).coerceIn(minTextSize, maxTextSize)
            val layout = layoutFor(translated, innerWidth, baseSize)
            val contentHeight = maxOf(box.height.toFloat(), layout.height + padding * 2f)
                .coerceAtMost((height - 2f * margin).coerceAtLeast(1f))

            val centerX = (box.left + box.right) / 2f
            val centerY = (box.top + box.bottom) / 2f
            val left = (centerX - contentWidth / 2f)
                .coerceIn(margin, (width - margin - contentWidth).coerceAtLeast(margin))
            val top = (centerY - contentHeight / 2f)
                .coerceIn(margin, (height - margin - contentHeight).coerceAtLeast(margin))
            val rect = RectF(left, top, left + contentWidth, top + contentHeight)
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, backgroundPaint)
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, borderPaint)

            val layoutLeft = left + (contentWidth - layout.width) / 2f
            val layoutTop = top + (contentHeight - layout.height) / 2f
            canvas.save()
            canvas.clipRect(rect)
            canvas.translate(layoutLeft, layoutTop)
            layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun layoutFor(text: String, width: Int, baseSize: Float): StaticLayout {
        val key = "$text|$width|${baseSize.toInt()}"
        layoutCache[key]?.let { return it }
        var size = baseSize
        var layout = buildLayout(text, size, width)
        val compactHeight = maxOf(baseSize * 1.2f, minTextSize * 2.4f)
        while (layout.height > compactHeight && size > minTextSize) {
            size = (size * 0.9f).coerceAtLeast(minTextSize)
            layout = buildLayout(text, size, width)
        }
        layoutCache[key] = layout
        return layout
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
