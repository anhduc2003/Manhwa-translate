package com.manhwatranslate.jcc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import coil.imageLoader
import coil.request.Disposable
import coil.request.ImageRequest
import coil.target.Target
import com.manhwatranslate.live.LiveScreenText

/** Compact 4x7 positioning grid used inside the floating assistant panel. */
class JccBoardGridView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val scaledDensity = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        1f,
        resources.displayMetrics,
    )
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 226, 232, 240)
        textAlign = Paint.Align.CENTER
    }

    private var comp: JccComp? = null
    private val gap = 2f * density
    private val labelWidth = 24f * density
    private val padding = 2f * density
    private val imageLoader = context.imageLoader
    private val iconBitmaps = HashMap<String, Bitmap?>()
    private val iconLoading = HashSet<String>()
    private val iconDisposables = ArrayList<Disposable>()
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val scrimPaint = Paint().apply { color = Color.argb(170, 0, 0, 0) }
    private val iconSrc = Rect()
    private val iconDst = RectF()
    private val clipPath = Path()

    fun setComp(comp: JccComp?) {
        if (this.comp == comp) return
        this.comp = comp
        invalidate()
    }

    override fun onDetachedFromWindow() {
        iconDisposables.forEach { runCatching { it.dispose() } }
        iconDisposables.clear()
        iconLoading.clear()
        super.onDetachedFromWindow()
    }

    private fun loadIcon(unit: JccCompUnit) {
        val asset = unit.iconAsset
        if (asset.isNotBlank()) {
            if (iconBitmaps.containsKey(asset)) return
            iconBitmaps[asset] = runCatching {
                context.assets.open(asset).use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            return
        }
        val url = unit.iconUrl
        if (url.isBlank() || iconBitmaps.containsKey(url) || !iconLoading.add(url)) return
        val target = object : Target {
            override fun onStart(placeholder: Drawable?) = Unit
            override fun onSuccess(result: Drawable) {
                iconBitmaps[url] = (result as? BitmapDrawable)?.bitmap
                iconLoading.remove(url)
                postInvalidate()
            }
            override fun onError(error: Drawable?) {
                iconBitmaps[url] = null
                iconLoading.remove(url)
                postInvalidate()
            }
        }
        val request = ImageRequest.Builder(context)
            .data(url)
            .allowHardware(false)
            .target(target)
            .build()
        runCatching { iconDisposables += imageLoader.enqueue(request) }
            .onFailure { iconLoading.remove(url) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val desiredHeight = (4 * 27f * density + 3 * gap + 2 * padding).toInt()
        setMeasuredDimension(
            resolveSize(width, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val current = comp ?: return
        val grid = JccBoard.grid(current)
        val availableWidth = width - labelWidth - padding * 2f
        val cellWidth = (availableWidth - gap * 6f) / 7f
        val rowHeight = (height - padding * 2f - gap * 3f) / 4f
        if (cellWidth <= 0f || rowHeight <= 0f) return

        labelPaint.textSize = 8f * scaledDensity
        val top = padding
        val labelX = padding + labelWidth / 2f - gap
        canvas.drawText("Trước", labelX, top + rowHeight + gap / 2f, labelPaint)
        canvas.drawText("Sau", labelX, top + rowHeight * 3 + gap * 2f + gap / 2f, labelPaint)

        for (row in 0 until JccBoard.ROWS) {
            for (col in 0 until JccBoard.COLS) {
                val unit = grid[row][col]
                val left = padding + labelWidth + col * (cellWidth + gap)
                val cellTop = padding + row * (rowHeight + gap)
                val right = left + cellWidth
                val bottom = cellTop + rowHeight
                val icon = unit?.let {
                    val key = it.iconAsset.ifBlank { it.iconUrl }
                    if (key.isBlank()) {
                        null
                    } else {
                        loadIcon(it)
                        iconBitmaps[key]
                    }
                }

                val fill = when {
                    unit == null -> Color.argb(70, 148, 163, 184)
                    unit.isCarry || unit.isSubCarry -> Color.argb(230, 92, 67, 20)
                    row <= 1 -> Color.argb(230, 30, 58, 95)
                    else -> Color.argb(230, 42, 50, 66)
                }
                cellPaint.color = fill
                val radius = 4f * density
                canvas.drawRoundRect(left, cellTop, right, bottom, radius, radius, cellPaint)
                if (icon != null) {
                    clipPath.reset()
                    clipPath.addRoundRect(left, cellTop, right, bottom, radius, radius, Path.Direction.CW)
                    val save = canvas.save()
                    canvas.clipPath(clipPath)
                    iconSrc.set(0, 0, icon.width, icon.height)
                    iconDst.set(left, cellTop, right, bottom)
                    canvas.drawBitmap(icon, iconSrc, iconDst, iconPaint)
                    canvas.drawRect(left, bottom - rowHeight * 0.44f, right, bottom, scrimPaint)
                    canvas.restoreToCount(save)
                }
                borderPaint.color = when {
                    unit == null -> Color.argb(80, 148, 163, 184)
                    unit.isCarry || unit.isSubCarry -> Color.rgb(255, 200, 87)
                    row <= 1 -> Color.rgb(96, 165, 250)
                    else -> Color.argb(130, 148, 163, 184)
                }
                canvas.drawRoundRect(left, cellTop, right, bottom, radius, radius, borderPaint)

                if (unit != null) {
                    val name = unit.display
                    val hasIcon = icon != null
                    var size = (if (hasIcon) 7f else 9f) * scaledDensity
                    textPaint.textSize = size
                    val maxWidth = cellWidth - 3f * density
                    while (size > 5.5f * scaledDensity && textPaint.measureText(name) > maxWidth) {
                        size -= 0.5f * scaledDensity
                        textPaint.textSize = size
                    }
                    val fitted = TextUtils.ellipsize(name, textPaint, maxWidth, TextUtils.TruncateAt.END).toString()
                    val baseline = if (hasIcon) {
                        bottom - 3.5f * density
                    } else {
                        cellTop + rowHeight / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
                    }
                    canvas.drawText(fitted, (left + right) / 2f, baseline, textPaint)
                }
            }
        }
    }
}

/**
 * Draggable, collapsible in-game panel for the Golden Spatula assistant. It shows the selected
 * comp, its 4x7 board, the carry/item plan, recommended augments and the live recommendation
 * when the game shows augment choices. Buttons let the player switch comp without leaving the game.
 */
class JccAssistantPanelView(
    context: Context,
    private val onPrevComp: () -> Unit,
    private val onNextComp: () -> Unit,
    private val onTogglePause: () -> Unit,
    private val onStop: () -> Unit,
    private val onDragBy: (dx: Float, dy: Float) -> Unit,
) : LinearLayout(context) {

    private val density = resources.displayMetrics.density
    private val scaledDensity = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        1f,
        resources.displayMetrics,
    )

    private val titleText: TextView
    private val pauseButton: TextView
    private val collapseButton: TextView
    private val body: LinearLayout
    private val compTitle: TextView
    private val statsText: TextView
    private val boardView: JccBoardGridView
    private val positionText: TextView
    private val augmentText: TextView
    private val detectedText: TextView
    private val suggestedText: TextView
    private val metaText: TextView

    private var lastRawX = 0f
    private var lastRawY = 0f

    init {
        orientation = VERTICAL
        setPadding(dp(8), dp(5), dp(8), dp(8))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            setColor(Color.argb(246, 12, 16, 26))
            setStroke(dp(1), Color.argb(150, 255, 255, 255))
        }
        elevation = 10f * density

        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val handle = TextView(context).apply {
            text = "⋮⋮"
            setTextColor(Color.argb(220, 255, 255, 255))
            textSize = 15f
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4))
            contentDescription = "Kéo để di chuyển bảng trợ lý"
            makeDraggable(this)
        }
        header.addView(handle, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        titleText = TextView(context).apply {
            text = "Trợ lý 金铲铲"
            setTextColor(Color.WHITE)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(4), dp(4))
            makeDraggable(this)
        }
        header.addView(titleText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        pauseButton = smallButton("⏸") { onTogglePause() }
        pauseButton.contentDescription = "Tạm dừng trợ lý"
        header.addView(pauseButton)
        collapseButton = smallButton("▾") { toggleCollapsed() }
        collapseButton.contentDescription = "Thu gọn bảng trợ lý"
        header.addView(collapseButton)
        val stopButton = smallButton("✕", Color.rgb(248, 113, 113)) { onStop() }
        stopButton.contentDescription = "Dừng trợ lý"
        header.addView(stopButton)
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        body = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, dp(2), 0, 0)
        }

        val compRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val prev = smallButton("◀") { onPrevComp() }
        prev.contentDescription = "Đội hình trước"
        compRow.addView(prev)
        compTitle = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        compRow.addView(compTitle, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val next = smallButton("▶") { onNextComp() }
        next.contentDescription = "Đội hình tiếp theo"
        compRow.addView(next)
        body.addView(compRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        statsText = infoText(10f, Color.argb(200, 226, 232, 240), 1)
        body.addView(statsText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        boardView = JccBoardGridView(context)
        body.addView(
            boardView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3)
            },
        )

        positionText = infoText(10.5f, Color.rgb(226, 232, 240), 3)
        body.addView(
            positionText,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )

        val augmentTitle = TextView(context).apply {
            text = "Lõi ưu tiên"
            setTextColor(Color.rgb(255, 200, 87))
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(5), 0, dp(1))
        }
        body.addView(augmentTitle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        augmentText = infoText(10.5f, Color.rgb(241, 245, 249), 4)
        body.addView(augmentText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        detectedText = infoText(10.5f, Color.rgb(134, 239, 172), 3)
        body.addView(
            detectedText,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(5)
            },
        )

        suggestedText = infoText(10f, Color.argb(210, 191, 219, 254), 2)
        body.addView(
            suggestedText,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            },
        )

        metaText = infoText(9f, Color.argb(160, 148, 163, 184), 1)
        body.addView(
            metaText,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(3)
            },
        )

        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun bind(
        comp: JccComp?,
        snapshot: JccMetaSnapshot?,
        analysis: JccInMatchAnalysis,
        paused: Boolean,
    ) {
        setPaused(paused)
        metaText.text = buildString {
            append("Meta S").append(snapshot?.season ?: 19)
            snapshot?.patch?.takeIf { it.isNotBlank() }?.let { append(" • ").append(it) }
            snapshot?.source?.takeIf { it.isNotBlank() }?.let { append(" • ").append(it) }
            if (paused) append(" • Tạm dừng")
        }
        if (comp == null) {
            titleText.text = "Trợ lý 金铲铲"
            compTitle.text = "Chưa có đội hình"
            statsText.text = "Đang tải dữ liệu meta…"
            boardView.setComp(null)
            positionText.text = ""
            augmentText.text = ""
            detectedText.text = analysis.statusText
            suggestedText.visibility = GONE
            return
        }

        val label = buildString {
            append(comp.tier).append(" • ").append(comp.name)
            if (comp.nameVi.isNotBlank() && comp.nameVi != comp.name) {
                append(" • ").append(comp.nameVi)
            }
        }
        compTitle.text = label
        titleText.text = "金铲铲 • ${comp.tier} ${comp.displayName}"
        statsText.text = JccText.statLine(comp)
        boardView.setComp(comp)

        val short = JccBoard.shortPositioning(comp)
        val carryLine = comp.units.firstOrNull { it.isCarry }?.let { unit ->
            val items = unit.items.joinToString(", ") { it.display }
            buildString {
                append("Chủ lực ").append(unit.display)
                if (items.isNotBlank()) append(": ").append(items)
            }
        }
        positionText.text = listOfNotNull(short.takeIf { it.isNotBlank() }, carryLine).joinToString("\n")

        val augmentLines = if (snapshot != null) {
            JccAdvice.augmentAdvice(comp, snapshot, analysis.stageLabel).take(3).mapIndexed { index, advice ->
                buildString {
                    append(index + 1).append(". ").append(advice.display)
                    if (advice.pickRate > 0.0) {
                        append(" (").append(String.format(java.util.Locale.US, "%.1f", advice.pickRate)).append("%)")
                    }
                }
            }
        } else {
            comp.augments.take(3).mapIndexed { index, advice ->
                "${index + 1}. ${advice.display}" + if (advice.pickRate > 0.0) {
                    " (" + String.format(java.util.Locale.US, "%.1f", advice.pickRate) + "%)"
                } else {
                    ""
                }
            }
        }
        augmentText.text = augmentLines.joinToString("\n").ifBlank { "Chưa có gợi ý lõi cho đội hình này." }

        if (analysis.augmentChoices.size >= 2) {
            val best = analysis.augmentChoices.first()
            detectedText.setTextColor(Color.rgb(255, 200, 87))
            detectedText.text = "Lõi nên chọn: ${best.display}\n${best.reason}"
        } else if (analysis.detectedCompUnits.isNotEmpty()) {
            detectedText.setTextColor(Color.rgb(134, 239, 172))
            detectedText.text = "Đã thấy: " + analysis.detectedCompUnits.joinToString(", ") { it.display }
        } else {
            detectedText.setTextColor(Color.rgb(148, 163, 184))
            detectedText.text = analysis.statusText
        }

        val otherSuggestions = analysis.suggestedComps
            .filter { it.id != comp.id }
            .take(2)
        if (otherSuggestions.isNotEmpty()) {
            suggestedText.visibility = VISIBLE
            suggestedText.text = "Gợi ý khác: " + otherSuggestions.joinToString(", ") { it.displayName }
        } else {
            suggestedText.visibility = GONE
        }
    }

    fun setPaused(paused: Boolean) {
        pauseButton.text = if (paused) "▶" else "⏸"
        pauseButton.contentDescription = if (paused) "Tiếp tục trợ lý" else "Tạm dừng trợ lý"
    }

    private fun toggleCollapsed() {
        if (body.visibility == VISIBLE) {
            body.visibility = GONE
            collapseButton.text = "▸"
            collapseButton.contentDescription = "Mở rộng bảng trợ lý"
        } else {
            body.visibility = VISIBLE
            collapseButton.text = "▾"
            collapseButton.contentDescription = "Thu gọn bảng trợ lý"
        }
        requestLayout()
    }

    private fun makeDraggable(view: View) {
        view.setOnTouchListener { v, event ->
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

    private fun smallButton(label: String, color: Int = Color.WHITE, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            setTextColor(color)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(5), dp(7), dp(5))
            setOnClickListener { onClick() }
        }

    private fun infoText(size: Float, color: Int, maxLines: Int): TextView =
        TextView(context).apply {
            setTextColor(color)
            textSize = size
            this.maxLines = maxLines
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(1).toFloat(), 1f)
        }

    private fun dp(value: Int): Int = (value * density).toInt()
}
