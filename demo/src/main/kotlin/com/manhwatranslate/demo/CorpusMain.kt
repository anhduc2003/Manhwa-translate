package com.manhwatranslate.demo

import com.manhwatranslate.core.geometry.RectI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.Paint
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Draws the synthetic page corpus used as ground truth for the whole on-page pipeline.
 *
 * Every page is drawn twice from the same script: once with its lettering, and once without it
 * while every bubble, panel, hatch and grain stays byte-for-byte in place. The second copy is the
 * answer a fill is scored against — what the artist's background would have looked like if the
 * words had never been put there.
 *
 * Each page also emits an OCR-file in the same shape `:demo:realPage` and `:demo:stageDump` accept
 * with `-Ptruth`, so a measurement can be pinned to the boxes the page actually drew instead of
 * depending on whichever letters the reader found that day.
 *
 * Nothing here is copyrighted: the pages are procedural, drawn from code with fixed seeds.
 *
 * Run with `./gradlew :demo:corpus -Pargs="out/corpus"`.
 */

private const val SEED = 20_261_219L

private data class TruthLine(val box: RectI, val text: String, val angle: Float = 0f)

private data class Page(val image: BufferedImage, val truth: List<TruthLine>)

private data class Scenario(
    val id: String,
    val width: Int,
    val height: Int,
    val styles: List<String>,
    val note: String,
    val detect: String,
    val erase: String,
    val fill: String,
    val layout: String,
    val render: String,
    val draw: (Canvas, Boolean) -> Unit,
)

fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val output = File(args.firstOrNull() ?: "out-corpus").apply { mkdirs() }
    val pagesDir = File(output, "pages").apply { mkdirs() }
    val truthDir = File(output, "truth").apply { mkdirs() }
    val cleanDir = File(output, "truth-clean").apply { mkdirs() }
    val scenarios = corpusScenarios()
    val manifestPages = ArrayList<JsonElement>()
    for (scenario in scenarios) {
        val page = Canvas(scenario.width, scenario.height, withText = true).render { canvas ->
            scenario.draw(canvas, true)
        }
        ImageIO.write(page.image, "png", File(pagesDir, "${scenario.id}.png"))
        val clean = Canvas(scenario.width, scenario.height, withText = false).render { canvas ->
            scenario.draw(canvas, false)
        }
        ImageIO.write(clean.image, "png", File(cleanDir, "${scenario.id}.png"))
        writeTruth(File(truthDir, "${scenario.id}.json"), scenario.width, scenario.height, page.truth)
        manifestPages += buildJsonObject {
            put("id", scenario.id)
            put("file", "pages/${scenario.id}.png")
            put("clean", "truth-clean/${scenario.id}.png")
            put("truth", "truth/${scenario.id}.json")
            put("width", scenario.width)
            put("height", scenario.height)
            putJsonArray("styles") { scenario.styles.forEach { style -> add(JsonPrimitive(style)) } }
            put("note", scenario.note)
            putJsonObject("expectations") {
                put("detect", scenario.detect)
                put("erase", scenario.erase)
                put("fill", scenario.fill)
                put("layout", scenario.layout)
                put("render", scenario.render)
            }
            put("truthBoxes", page.truth.size)
        }
        println(
            "%-22s %4dx%-5d boxes=%2d".format(scenario.id, scenario.width, scenario.height, page.truth.size),
        )
    }
    val translations = corpusTranslations()
    File(output, "translations.json").writeText(
        Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), buildJsonArray {
            translations.forEach { pair ->
                add(buildJsonArray { pair.forEach { value -> add(JsonPrimitive(value)) } })
            }
        }),
    )
    val manifest = buildJsonObject {
        put("generator", "demo CorpusMain")
        put("translations", "translations.json")
        put("seed", SEED)
        put("note", "Trang tổng hợp sinh bằng code, không chứa ảnh bản quyền. " +
            "pages/ là trang có chữ, truth-clean/ là cùng trang không chữ để đo vá nền, " +
            "truth/ là OCR ghim cho -Ptruth.")
        putJsonArray("pages") { manifestPages.forEach(::add) }
    }
    File(output, "manifest.json").writeText(
        Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), manifest),
    )
    println("Corpus: ${scenarios.size} trang -> ${output.absolutePath}")
}

private fun writeTruth(file: File, width: Int, height: Int, lines: List<TruthLine>) {
    val document = buildJsonObject {
        put("width", width)
        put("height", height)
        putJsonArray("boxes") {
            lines.forEach { line ->
                addJsonObject {
                    put("x0", line.box.left)
                    put("y0", line.box.top)
                    put("x1", line.box.right)
                    put("y1", line.box.bottom)
                    put("text", line.text)
                    put("score", 1.0f)
                    put("angle", line.angle)
                }
            }
        }
    }
    file.writeText(Json { prettyPrint = true }.encodeToString(JsonElement.serializer(), document))
}

/** A page under construction: the canvas plus every lettering box the script drew. */
private class Canvas(val width: Int, val height: Int, private val withText: Boolean) {
    private val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics: Graphics2D = image.createGraphics().apply {
        setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
    }
    private val truth = ArrayList<TruthLine>()

    fun render(block: (Canvas) -> Unit): Page {
        block(this)
        graphics.dispose()
        return Page(image, truth)
    }

    fun background(top: Int, bottom: Int) {
        graphics.paint = GradientPaint(0f, 0f, argb(top), 0f, height.toFloat(), argb(bottom))
        graphics.fillRect(0, 0, width, height)
    }

    fun flat(color: Int) {
        graphics.color = argb(color)
        graphics.fillRect(0, 0, width, height)
    }

    fun glow(cx: Int, cy: Int, radius: Int, color: Int) {
        val steps = 24
        for (step in steps downTo 1) {
            val alpha = (color ushr 24) * step / steps / 6
            graphics.color = Color(
                (color shr 16) and 0xFF,
                (color shr 8) and 0xFF,
                color and 0xFF,
                alpha,
            )
            val r = radius * step / steps
            graphics.fill(Ellipse2D.Float((cx - r).toFloat(), (cy - r).toFloat(), (r * 2).toFloat(), (r * 2).toFloat()))
        }
    }

    fun blobs(rect: RectI, seed: Long, colors: List<Int>, count: Int) {
        val random = Random(seed)
        val previous = graphics.clip
        graphics.clipRect(rect.left, rect.top, rect.width, rect.height)
        for (index in 0 until count) {
            val color = colors[random.nextInt(colors.size)]
            val w = 60 + random.nextInt(maxOf(40, rect.width / 2))
            val h = 50 + random.nextInt(maxOf(30, rect.height / 3))
            val x = rect.left + random.nextInt(maxOf(1, rect.width - w))
            val y = rect.top + random.nextInt(maxOf(1, rect.height - h))
            graphics.color = Color(
                (color shr 16) and 0xFF,
                (color shr 8) and 0xFF,
                color and 0xFF,
                (color ushr 24).coerceAtLeast(20),
            )
            graphics.fill(Ellipse2D.Float(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat()))
        }
        graphics.clip = previous
    }

    fun hatching(rect: RectI, color: Int, spacing: Int, stroke: Float, seed: Long) {
        val random = Random(seed)
        val previous = graphics.clip
        graphics.clipRect(rect.left, rect.top, rect.width, rect.height)
        graphics.color = argb(color)
        graphics.stroke = BasicStroke(stroke)
        var x = rect.left - rect.height
        while (x < rect.right) {
            val jitter = random.nextInt(7) - 3
            graphics.drawLine(x + jitter, rect.bottom, x + rect.height + jitter, rect.top)
            x += spacing
        }
        graphics.clip = previous
    }

    fun screentone(rect: RectI, color: Int, spacing: Int, radius: Float, seed: Long) {
        val random = Random(seed)
        val previous = graphics.clip
        graphics.clipRect(rect.left, rect.top, rect.width, rect.height)
        graphics.color = argb(color)
        var y = rect.top
        while (y < rect.bottom) {
            var x = rect.left + (if ((y / spacing) % 2 == 0) 0 else spacing / 2)
            while (x < rect.right) {
                val r = radius + random.nextInt(2) - 1
                graphics.fill(Ellipse2D.Float(x - r, y - r, r * 2, r * 2))
                x += spacing
            }
            y += spacing
        }
        graphics.clip = previous
    }

    fun panel(rect: RectI, fillTop: Int, fillBottom: Int, border: Int = 0xFF17171A.toInt(), borderWidth: Float = 5f) {
        graphics.paint = GradientPaint(
            rect.left.toFloat(), rect.top.toFloat(), argb(fillTop),
            rect.right.toFloat(), rect.bottom.toFloat(), argb(fillBottom),
        )
        graphics.fillRect(rect.left, rect.top, rect.width, rect.height)
        graphics.color = argb(border)
        graphics.stroke = BasicStroke(borderWidth)
        graphics.drawRect(rect.left, rect.top, rect.width - 1, rect.height - 1)
    }

    fun grain(shape: java.awt.Shape, seed: Long, count: Int, strength: Int = 8) {
        val random = Random(seed)
        val bounds = shape.bounds2D
        val previous = graphics.clip
        graphics.clip(shape)
        for (index in 0 until count) {
            val x = bounds.x + random.nextDouble() * bounds.width
            val y = bounds.y + random.nextDouble() * bounds.height
            val delta = random.nextInt(strength * 2 + 1) - strength
            val value = (128 + delta).coerceIn(0, 255)
            graphics.color = Color(value, value, value, 26)
            graphics.fillRect(x.toInt(), y.toInt(), 1 + random.nextInt(2), 1)
        }
        graphics.clip = previous
    }

    /**
     * Draws a speech bubble: the tail first so the body covers its seam, the paper, then the
     * outline. [paint] carries flat or gradient paper; [scallops] bumps the rim for a cloud bubble.
     */
    fun bubble(
        rect: RectI,
        paint: Paint,
        border: Int,
        borderWidth: Float,
        tail: RectI? = null,
        scallops: Int = 0,
        grainSeed: Long? = null,
    ) {
        val shape = Ellipse2D.Float(
            rect.left.toFloat(), rect.top.toFloat(), rect.width.toFloat(), rect.height.toFloat(),
        )
        if (tail != null) {
            val path = Path2D.Float()
            val anchorLeft = rect.centerX - rect.width * 0.13f
            val anchorRight = rect.centerX + rect.width * 0.13f
            path.moveTo(anchorLeft.toDouble(), (rect.bottom - rect.height * 0.12).toDouble())
            path.lineTo(tail.centerX.toDouble(), tail.centerY.toDouble())
            path.lineTo(anchorRight.toDouble(), (rect.bottom - rect.height * 0.12).toDouble())
            path.closePath()
            graphics.paint = paint
            graphics.fill(path)
            graphics.color = argb(border)
            graphics.stroke = BasicStroke(borderWidth)
            graphics.draw(path)
        }
        if (scallops > 0) {
            val radius = minOf(rect.width, rect.height) * 0.11f
            for (index in 0 until scallops) {
                val angle = Math.PI * 2 * index / scallops
                val cx = rect.centerX + cos(angle) * (rect.width / 2.0 - radius * 0.35)
                val cy = rect.centerY + sin(angle) * (rect.height / 2.0 - radius * 0.35)
                graphics.paint = paint
                graphics.fill(Ellipse2D.Float(
                    (cx - radius).toFloat(), (cy - radius).toFloat(), radius * 2, radius * 2,
                ))
                graphics.color = argb(border)
                graphics.stroke = BasicStroke(borderWidth)
                graphics.draw(Ellipse2D.Float(
                    (cx - radius).toFloat(), (cy - radius).toFloat(), radius * 2, radius * 2,
                ))
            }
        }
        graphics.paint = paint
        graphics.fill(shape)
        if (grainSeed != null) {
            grain(shape, grainSeed, (rect.width * rect.height / 26).coerceIn(400, 9000))
        }
        graphics.color = argb(border)
        graphics.stroke = BasicStroke(borderWidth)
        graphics.draw(shape)
    }

    fun plate(rect: RectI, fill: Int, border: Int, borderWidth: Float, rounded: Float = 8f) {
        val shape = RoundRectangle2D.Float(
            rect.left.toFloat(), rect.top.toFloat(), rect.width.toFloat(), rect.height.toFloat(),
            rounded, rounded,
        )
        graphics.color = argb(fill)
        graphics.fill(shape)
        graphics.color = argb(border)
        graphics.stroke = BasicStroke(borderWidth)
        graphics.draw(shape)
    }

    /**
     * A display title the way manhwa draws them: a gradient running through the glyphs, a hard
     * outline and a shadow thrown to one side. It exercises the render palette's gradient,
     * outline and shadow decisions and the mask builder's outline coverage at once.
     */
    fun styledTitle(rect: RectI, text: String, size: Float, angle: Float = 0f) {
        val face = Font(Font.SANS_SERIF, Font.BOLD, size.toInt()).deriveFont(size)
        graphics.font = face
        val metrics = graphics.fontMetrics
        val glyphs = face.createGlyphVector(graphics.fontRenderContext, text)
        val visual = glyphs.visualBounds
        val left = rect.centerX - visual.width.toFloat() / 2f - visual.x.toFloat()
        val baseline = rect.centerY + (metrics.ascent - metrics.descent) / 2f
        val shape = glyphs.getOutline(left, baseline)
        val previous = graphics.transform
        if (angle != 0f) {
            graphics.rotate(Math.toRadians(angle.toDouble()), rect.centerX.toDouble(), rect.centerY.toDouble())
        }
        val offset = size * 0.10f
        val cast = AffineTransform.getTranslateInstance(offset.toDouble(), offset.toDouble())
            .createTransformedShape(shape)
        graphics.color = Color(0x2B, 0x2B, 0x33, 34)
        for (step in 6 downTo 1) {
            graphics.stroke = BasicStroke(step * 2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            graphics.draw(cast)
        }
        graphics.color = Color(0x2B, 0x2B, 0x33, 120)
        graphics.fill(cast)
        graphics.color = Color(0x10, 0x10, 0x14)
        graphics.stroke = BasicStroke(size * 0.055f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        graphics.draw(shape)
        graphics.paint = GradientPaint(
            0f, baseline - metrics.ascent, argb(0xFFFFE28A.toInt()),
            0f, baseline + metrics.descent, argb(0xFFFF7A2E.toInt()),
        )
        graphics.fill(shape)
        if (angle != 0f) graphics.transform = previous
        val box = RectI(
            (left + visual.x).toInt(),
            (baseline + visual.y).toInt(),
            (left + visual.x + visual.width).toInt() + 1,
            (baseline + visual.y + visual.height).toInt() + 1,
        )
        val turned = if (angle == 0f) box else rotatedBounds(box, rect.centerX, rect.centerY, angle)
        truth += TruthLine(turned, text, angle)
    }

    fun solid(rect: RectI, color: Int) {
        graphics.color = argb(color)
        graphics.fillRect(rect.left, rect.top, rect.width, rect.height)
    }

    /**
     * Drawn lettering with a known box. Every line is centred in [rect] (or left/right aligned),
     * turned by [angle] around the block centre, and its glyph outline becomes the truth box.
     */
    fun text(
        rect: RectI,
        lines: List<String>,
        size: Float,
        color: Color,
        font: Font = Font(Font.SANS_SERIF, Font.BOLD, size.toInt()),
        leading: Float = 1.18f,
        angle: Float = 0f,
        truthAngle: Float = angle,
        strokeWidth: Float = 0f,
        strokeColor: Color? = null,
        align: Align = Align.CENTER,
        record: Boolean = true,
    ) {
        val face = font.deriveFont(size)
        graphics.font = face
        val metrics = graphics.fontMetrics
        val lineHeight = metrics.height * leading
        val blockHeight = lineHeight * lines.size
        var cursor = rect.top + (rect.height - blockHeight) / 2f
        for (line in lines) {
            val glyphs = face.createGlyphVector(graphics.fontRenderContext, line)
            val visual = glyphs.visualBounds
            val advance = metrics.stringWidth(line).toFloat()
            val left = when (align) {
                Align.CENTER -> rect.centerX - advance / 2f
                Align.LEFT -> rect.left.toFloat()
                Align.RIGHT -> rect.right - advance
            }
            val baseline = cursor + metrics.ascent
            val previous = graphics.transform
            if (angle != 0f) {
                graphics.rotate(Math.toRadians(angle.toDouble()), rect.centerX.toDouble(), rect.centerY.toDouble())
            }
            if (withText) {
                val outline = glyphs.getOutline(left, baseline)
                if (strokeWidth > 0f && strokeColor != null) {
                    graphics.color = strokeColor
                    graphics.stroke = BasicStroke(strokeWidth, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                    graphics.draw(outline)
                }
                graphics.color = color
                graphics.fill(outline)
            }
            if (angle != 0f) graphics.transform = previous
            if (record && withText) {
                val box = RectI(
                    (left + visual.x).toInt(),
                    (baseline + visual.y).toInt(),
                    (left + visual.x + visual.width).toInt() + 1,
                    (baseline + visual.y + visual.height).toInt() + 1,
                )
                val turned = if (truthAngle == 0f) box else rotatedBounds(box, rect.centerX, rect.centerY, truthAngle)
                truth += TruthLine(turned, line, truthAngle)
            }
            cursor += lineHeight
        }
    }

}

private enum class Align { CENTER, LEFT, RIGHT }

private fun rotatedBounds(box: RectI, cx: Int, cy: Int, degrees: Float): RectI {
    val radians = Math.toRadians(degrees.toDouble())
    val cosA = cos(radians)
    val sinA = sin(radians)
    var minX = Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    for (pair in listOf(box.left to box.top, box.right to box.top, box.right to box.bottom, box.left to box.bottom)) {
        val dx = pair.first - cx
        val dy = pair.second - cy
        val x = cx + dx * cosA - dy * sinA
        val y = cy + dx * sinA + dy * cosA
        minX = minOf(minX, x)
        minY = minOf(minY, y)
        maxX = maxOf(maxX, x)
        maxY = maxOf(maxY, y)
    }
    return RectI(minX.toInt(), minY.toInt(), maxX.toInt() + 1, maxY.toInt() + 1)
}

private fun argb(value: Int): Color = Color(value, true)

private fun vertical(top: Int, bottom: Int, y0: Float, y1: Float): Paint =
    GradientPaint(0f, y0, argb(top), 0f, y1, argb(bottom))

private fun horizontal(left: Int, right: Int, x0: Float, x1: Float): Paint =
    GradientPaint(x0, 0f, argb(left), x1, 0f, argb(right))

private fun radial(centre: Int, edge: Int, rect: RectI): Paint =
    GradientPaint(
        rect.centerX.toFloat(), rect.centerY.toFloat(), argb(centre),
        rect.left.toFloat(), rect.top.toFloat(), argb(edge),
    )


private fun corpusTranslations(): List<List<String>> = listOf(
    listOf("I never thought it would end like this.", "Tôi chưa từng nghĩ mọi chuyện lại kết thúc như thế này."),
    listOf("Give me the sword and I'll let you live.", "Đưa thanh kiếm đây, ta sẽ để ngươi sống."),
    listOf("The gate has been closed for a hundred years.", "Cánh cổng này đã đóng suốt một trăm năm."),
    listOf("No one has come back alive.", "Chưa một ai quay về còn sống cả."),
    listOf("You think you can run from me?", "Ngươi nghĩ mình có thể chạy thoát khỏi ta sao?"),
    listOf("Psst… over here.", "Suỵt… ở đây này."),
    listOf("WHOOSH", "VÚT"),
    listOf("Chapter 12", "Chương 12"),
    listOf("The seal broke", "Phong ấn đã vỡ"),
    listOf("at midnight.", "vào lúc nửa đêm."),
    listOf("Something came through it.", "Có thứ gì đó đã chui qua."),
    listOf("I should have", "Lẽ ra tôi"),
    listOf("stayed home.", "nên ở nhà."),
    listOf("The gate has been", "Cánh cổng đã"),
    listOf("closed for a", "đóng suốt"),
    listOf("hundred years.", "một trăm năm."),
    listOf("07", "07"),
    listOf("Three years later,", "Ba năm sau,"),
    listOf("the seal finally", "phong ấn cuối cùng"),
    listOf("broke open.", "cũng vỡ."),
    listOf("The sword you are holding", "Thanh kiếm ngươi đang cầm"),
    listOf("belongs to the fallen king.", "là của vị vua đã mất."),
    listOf("Every soldier in this city", "Mọi binh lính trong thành phố này"),
    listOf("is looking for it. We have", "đều đang tìm nó. Chúng ta phải"),
    listOf("to leave before dawn.", "rời đi trước bình minh."),
    listOf("Hold on to me.", "Bám chặt lấy ta."),
    listOf("KRAKOOM!", "RẦM!"),
    listOf("BAM", "BỐP"),
    listOf("Not again…", "Lại nữa rồi…"),
    listOf("Run!", "Chạy đi!"),
    listOf("The wall gave way.", "Bức tường đã sụp."),
    listOf("The wall gave way", "Bức tường đã sụp."),
    listOf("Nobody leaves.", "Không ai được rời đi."),
    listOf("Nobodyleaves.", "Không ai được rời đi."),
    listOf("Chapter 7 — The quiet room", "Chương 7 — Căn phòng tĩnh lặng"),
    listOf("He is not breathing.", "Anh ta không còn thở."),
    listOf("Call the healer. Quickly.", "Gọi người chữa trị. Mau lên."),
    listOf("We have to move before dawn.", "Chúng ta phải đi trước bình minh."),
    listOf("The others are waiting.", "Những người khác đang chờ."),
    listOf("Do not make a sound.", "Đừng phát ra tiếng động."),
    listOf("You heard him.", "Ngươi đã nghe rồi."),
    listOf("Nobody leaves.", "Không ai được rời đi."),
    listOf("The corridor was empty, and the lamp had gone out.", "Hành lang trống rỗng, và ngọn đèn đã tắt."),
    listOf("The colour drains", "Màu sắc rút cạn"),
    listOf("from everything", "khỏi mọi thứ"),
    listOf("it touches.", "nó chạm vào."),
    listOf("Even the light", "Ngay cả ánh sáng"),
    listOf("is going grey.", "cũng đang xám lại."),
    listOf("Keep walking.", "Cứ bước tiếp."),
    listOf("Don't look back.", "Đừng ngoảnh lại."),
    listOf("3 years later", "3 năm sau"),
    listOf("The gate was sealed from the inside.", "Cánh cổng đã bị niêm phong từ bên trong."),
    listOf("Who sealed it?", "Ai đã niêm phong nó?"),
    listOf("The king did,", "Nhà vua,"),
    listOf("before he died.", "trước khi chết."),
    listOf("No one has opened it since. The village grew quiet.", "Chưa ai mở nó kể từ đó. Ngôi làng chìm vào im lặng."),
    listOf("And the road north disappeared.", "Và con đường phía bắc biến mất."),
    listOf("Turn back now.", "Quay lại ngay."),
    listOf("It's already", "Đã quá"),
    listOf("too late.", "muộn rồi."),
    listOf("The door was never locked.", "Cánh cửa chưa từng bị khoá."),
    listOf("You came back.", "Ngươi đã trở về."),
    listOf("Why?", "Tại sao?"),
    listOf("I had no", "Ta không có"),
    listOf("choice.", "lựa chọn."),
    listOf("Then stay.", "Vậy thì ở lại."),
    listOf("For how long?", "Trong bao lâu?"),
    listOf("Forever.", "Mãi mãi."),
    listOf("You are late.", "Ngươi đến muộn."),
    listOf("The ritual has begun.", "Nghi lễ đã bắt đầu."),
    listOf("Then we start now.", "Vậy thì bắt đầu ngay."),
    listOf("The flame went out.", "Ngọn lửa đã tắt."),
    listOf("And the room began to fall.", "Và căn phòng bắt đầu sụp đổ."),
    listOf("Where is he?", "Anh ta đâu?"),
    listOf("Gone.", "Đi rồi."),
    listOf("Since when?", "Từ khi nào?"),
    listOf("Last night.", "Đêm qua."),
    listOf("Did you see him leave?", "Ngươi có thấy anh ta rời đi không?"),
    listOf("No one did.", "Không ai thấy."),
    listOf("Then we wait.", "Vậy thì chờ."),
    listOf("We don't have time.", "Chúng ta không có thời gian."),
    listOf("He'll come back.", "Anh ấy sẽ trở lại."),
    listOf("You hope.", "Ngươi hy vọng thế."),
    listOf("Welcome back, hunter.", "Chào mừng trở lại, thợ săn."),
    listOf("Your rank has changed to S.", "Thứ hạng của bạn đã đổi thành S."),
    listOf("Quest: survive", "Nhiệm vụ: sống sót"),
    listOf("Accept", "Chấp nhận"),
    listOf("Warning: the gate is unstable.", "Cảnh báo: cổng đang bất ổn."),
    listOf("The city is burning.", "Thành phố đang cháy."),
    listOf("We have to move", "Chúng ta phải đi"),
    listOf("before the sun rises.", "trước khi mặt trời mọc."),
    listOf("Do not look back.", "Đừng ngoảnh lại."),
    listOf("Chapter 13", "Chương 13"),
    listOf("FALLEN KING", "VỊ VUA GỤC NGÃ"),
    listOf("The throne was", "Ngai vàng đã"),
    listOf("already empty.", "trống rỗng từ lâu."),
    listOf("Nobody remembered the king's name.", "Không ai còn nhớ tên nhà vua."),
    listOf("Only the crown stayed.", "Chỉ còn lại chiếc vương miện."),
)

private fun corpusScenarios(): List<Scenario> = listOf(
    Scenario(
        id = "webtoon-colour",
        width = 800,
        height = 2200,
        styles = listOf("webtoon", "colour", "vertical"),
        note = "Truyện màu dọc kiểu webtoon: nền teal-indigo, bong bóng trắng viền dày, một bong bóng navy chữ trắng, một tiếng động nhỏ.",
        detect = "5 khối thoại và 1 tiếng động nhỏ; không gộp hai bong bóng khác nhau.",
        erase = "Xoá sạch chữ đen trên trắng và chữ trắng trên navy, không ăn viền bong bóng.",
        fill = "Nền trắng phẳng và navy phẳng phải giữ đúng màu, không ô vuông.",
        layout = "Chữ Việt dài hơn tiếng Anh vẫn nằm trong bong bóng, cỡ chữ không tụt dưới 14px.",
        render = "Chữ trắng trên navy phải có viền tối; chữ đen trên trắng không cần viền.",
    ) { canvas, withText ->
        canvas.background(0xFF0D3B4F.toInt(), 0xFF1B1B3A.toInt())
        canvas.glow(160, 240, 300, 0x6623C4B8)
        canvas.glow(660, 900, 340, 0x553B4FD8)
        canvas.glow(240, 1700, 380, 0x554B2E7A)
        canvas.hatching(RectI(0, 0, 800, 900), 0x22FFFFFF, 26, 1.5f, SEED + 1)
        canvas.blobs(RectI(0, 900, 800, 1400), SEED + 2, listOf(0x3335E0C0, 0x334FB4FF, 0x22FFFFFF), 12)
        canvas.bubble(
            rect = RectI(90, 150, 520, 430),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF4F6FB.toInt(), 150f, 430f),
            border = 0xFF101418.toInt(),
            borderWidth = 5f,
            tail = RectI(230, 400, 330, 470),
        )
        canvas.text(
            RectI(120, 180, 490, 400),
            listOf("I never thought it", "would end like this."),
            30f,
            argb(0xFF101010.toInt()),
        )
        canvas.bubble(
            rect = RectI(470, 500, 740, 730),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFEFF3F8.toInt(), 500f, 730f),
            border = 0xFF101418.toInt(),
            borderWidth = 4f,
            tail = RectI(380, 600, 470, 690),
        )
        canvas.text(
            RectI(495, 530, 715, 700),
            listOf("Give me the sword", "and I'll let you live."),
            26f,
            argb(0xFF101010.toInt()),
        )
        canvas.bubble(
            rect = RectI(80, 820, 500, 1110),
            paint = GradientPaint(80f, 820f, argb(0xFFDDEBFF.toInt()), 500f, 1110f, argb(0xFFB9D2F2.toInt())),
            border = 0xFF2C3E58.toInt(),
            borderWidth = 3.5f,
            tail = RectI(360, 1060, 460, 1140),
            grainSeed = SEED + 3,
        )
        canvas.text(
            RectI(110, 850, 470, 1080),
            listOf("The gate has been closed", "for a hundred years.", "No one has come back alive."),
            24f,
            argb(0xFF16233A.toInt()),
            leading = 1.25f,
        )
        canvas.bubble(
            rect = RectI(430, 1230, 740, 1470),
            paint = vertical(0xFF141A2E.toInt(), 0xFF232C46.toInt(), 1230f, 1470f),
            border = 0xFF070A10.toInt(),
            borderWidth = 4f,
        )
        canvas.text(
            RectI(455, 1260, 715, 1440),
            listOf("You think you can", "run from me?"),
            27f,
            argb(0xFFF7F7F7.toInt()),
        )
        canvas.text(
            RectI(70, 1190, 400, 1320),
            listOf("WHOOSH"),
            40f,
            argb(0xFF9FE8FF.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 40),
            angle = -8f,
            strokeWidth = 5f,
            strokeColor = argb(0xFF0B2436.toInt()),
        )
        canvas.bubble(
            rect = RectI(120, 1560, 560, 1820),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF6F7FA.toInt(), 1560f, 1820f),
            border = 0xFF101418.toInt(),
            borderWidth = 4.5f,
            tail = RectI(250, 1780, 360, 1860),
        )
        canvas.text(
            RectI(145, 1585, 535, 1800),
            listOf("Psst… over here."),
            24f,
            argb(0xFF101010.toInt()),
        )
        canvas.text(
            RectI(690, 2060, 760, 2120),
            listOf("12"),
            20f,
            argb(0xFFB8C2D0.toInt()),
            font = Font(Font.SANS_SERIF, Font.PLAIN, 20),
            align = Align.RIGHT,
        )
    },
    Scenario(
        id = "manga-bw",
        width = 1000,
        height = 1500,
        styles = listOf("manga", "greyscale", "screentone"),
        note = "Manga trắng đen: screentone, khung panel đen, caption đen chữ trắng, bong bóng trắng viền đen, số trang.",
        detect = "4 bong bóng, 1 caption, 1 số trang; số trang phải bị bỏ qua, không dịch.",
        erase = "Screentone quanh bong bóng không được ăn vào; mask không tràn qua viền panel.",
        fill = "Bong bóng trắng phải phẳng tuyệt đối, không lộ vệt xám của screentone.",
        layout = "Câu dài 3 dòng phải vừa lòng bong bóng, không tràn viền.",
        render = "Chữ đen, không viền thừa trên bong bóng trắng.",
    ) { canvas, withText ->
        canvas.flat(0xFFF5F3EC.toInt())
        canvas.panel(RectI(30, 30, 970, 560), 0xFFF7F5EF.toInt(), 0xFFE7E4DA.toInt())
        canvas.screentone(RectI(40, 40, 960, 550), 0x33202020, 7, 1.6f, SEED + 10)
        canvas.hatching(RectI(40, 360, 960, 550), 0x22202020, 14, 1.2f, SEED + 11)
        canvas.panel(RectI(30, 600, 970, 1120), 0xFFF2F0E9.toInt(), 0xFFE5E2D8.toInt())
        canvas.screentone(RectI(40, 610, 620, 1110), 0x2A181818, 9, 1.4f, SEED + 12)
        canvas.panel(RectI(30, 1160, 970, 1460), 0xFFF7F5EF.toInt(), 0xFFE7E4DA.toInt())
        canvas.hatching(RectI(40, 1170, 960, 1450), 0x1E181818, 20, 1f, SEED + 13)
        canvas.plate(RectI(60, 60, 330, 130), 0xFF141416.toInt(), 0xFF141416.toInt(), 1f, rounded = 4f)
        canvas.text(
            RectI(72, 68, 318, 122),
            listOf("Chapter 12"),
            24f,
            argb(0xFFF5F5F5.toInt()),
            font = Font(Font.SERIF, Font.BOLD, 24),
            align = Align.LEFT,
        )
        canvas.bubble(
            rect = RectI(90, 170, 520, 400),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF8F8F8.toInt(), 170f, 400f),
            border = 0xFF111111.toInt(),
            borderWidth = 4f,
            tail = RectI(210, 360, 300, 430),
        )
        canvas.text(
            RectI(115, 195, 495, 380),
            listOf("The seal broke", "at midnight."),
            28f,
            argb(0xFF0E0E0E.toInt()),
            font = Font(Font.SERIF, Font.BOLD, 28),
        )
        canvas.bubble(
            rect = RectI(560, 190, 930, 470),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF7F7F7.toInt(), 190f, 470f),
            border = 0xFF111111.toInt(),
            borderWidth = 4f,
            tail = RectI(480, 380, 570, 460),
        )
        canvas.text(
            RectI(585, 215, 905, 450),
            listOf("Something came", "through it."),
            30f,
            argb(0xFF0E0E0E.toInt()),
            font = Font(Font.SERIF, Font.BOLD, 30),
        )
        canvas.bubble(
            rect = RectI(70, 640, 470, 880),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF8F8F8.toInt(), 640f, 880f),
            border = 0xFF111111.toInt(),
            borderWidth = 4f,
            scallops = 12,
        )
        canvas.text(
            RectI(100, 665, 440, 855),
            listOf("I should have", "stayed home."),
            26f,
            argb(0xFF121212.toInt()),
            font = Font(Font.SERIF, Font.ITALIC, 26),
        )
        canvas.bubble(
            rect = RectI(520, 660, 900, 900),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF7F7F7.toInt(), 660f, 900f),
            border = 0xFF111111.toInt(),
            borderWidth = 4f,
            tail = RectI(480, 820, 550, 900),
        )
        canvas.text(
            RectI(545, 685, 875, 875),
            listOf("The gate has been", "closed for a", "hundred years."),
            25f,
            argb(0xFF0E0E0E.toInt()),
            font = Font(Font.SERIF, Font.BOLD, 25),
            leading = 1.22f,
        )
        canvas.bubble(
            rect = RectI(120, 1190, 620, 1420),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF9F9F9.toInt(), 1190f, 1420f),
            border = 0xFF111111.toInt(),
            borderWidth = 4f,
        )
        canvas.text(
            RectI(145, 1215, 595, 1395),
            listOf("No one has come back alive."),
            26f,
            argb(0xFF0E0E0E.toInt()),
            font = Font(Font.SERIF, Font.BOLD, 26),
        )
        canvas.text(
            RectI(880, 1390, 960, 1445),
            listOf("07"),
            22f,
            argb(0xFF303030.toInt()),
            font = Font(Font.SERIF, Font.PLAIN, 22),
            align = Align.RIGHT,
        )
    },
    Scenario(
        id = "manhwa-pale",
        width = 900,
        height = 1600,
        styles = listOf("manhwa", "colour", "pale"),
        note = "Manhwa màu nhạt: nền pastel sáng, bong bóng kem viền xám rất nhạt, chữ dài nhiều dòng.",
        detect = "3 khối thoại; bong bóng viền nhạt vẫn phải được nhận.",
        erase = "Mask phải bắt được chữ trên nền kem, không ăn viền nhạt.",
        fill = "Nền kem và gradient pastel phải giữ được sắc, không bị tẩy trắng.",
        layout = "Bản dịch tiếng Việt dài hơn phải xuống dòng đúng, không tràn.",
        render = "Màu mực nâu-đen giữ nguyên, không tự đổi thành đen tuyền.",
    ) { canvas, withText ->
        canvas.background(0xFFF7E9DC.toInt(), 0xFFE7DCF0.toInt())
        canvas.glow(220, 300, 280, 0x55FFD8B0)
        canvas.glow(700, 900, 320, 0x44C8B8F0)
        canvas.glow(300, 1400, 300, 0x44B0D8E8)
        canvas.hatching(RectI(0, 0, 900, 600), 0x18B09070, 32, 1f, SEED + 20)
        canvas.bubble(
            rect = RectI(70, 140, 560, 460),
            paint = vertical(0xFFFDF8EE.toInt(), 0xFFF6EFE2.toInt(), 140f, 460f),
            border = 0xFFCFC4B4.toInt(),
            borderWidth = 3f,
            tail = RectI(220, 420, 320, 500),
        )
        canvas.text(
            RectI(95, 165, 535, 435),
            listOf("Three years later,", "the seal finally", "broke open."),
            28f,
            argb(0xFF2A2430.toInt()),
            leading = 1.24f,
        )
        canvas.bubble(
            rect = RectI(430, 600, 850, 900),
            paint = vertical(0xFFFBF6EC.toInt(), 0xFFF2EADB.toInt(), 600f, 900f),
            border = 0xFFC8BCAA.toInt(),
            borderWidth = 3f,
            tail = RectI(380, 800, 460, 880),
        )
        canvas.text(
            RectI(455, 625, 825, 875),
            listOf("The sword you are holding", "belongs to the fallen king."),
            25f,
            argb(0xFF2E2832.toInt()),
            leading = 1.25f,
        )
        canvas.bubble(
            rect = RectI(100, 980, 700, 1330),
            paint = horizontal(0xFFFDF9F0.toInt(), 0xFFF4EDDF.toInt(), 100f, 700f),
            border = 0xFFD2C7B6.toInt(),
            borderWidth = 3f,
            tail = RectI(500, 1280, 620, 1360),
        )
        canvas.text(
            RectI(125, 1005, 675, 1305),
            listOf("Every soldier in this city", "is looking for it. We have", "to leave before dawn."),
            25f,
            argb(0xFF2A2430.toInt()),
            leading = 1.26f,
        )
        canvas.text(
            RectI(600, 1420, 860, 1520),
            listOf("Hold on to me."),
            22f,
            argb(0xFFF0E6D8.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 22),
            strokeWidth = 4f,
            strokeColor = argb(0xFF5A4E44.toInt()),
        )
    },
    Scenario(
        id = "sfx-heavy",
        width = 900,
        height = 1400,
        styles = listOf("webtoon", "sfx", "action"),
        note = "Trang nhiều tiếng động: hai SFX lớn xoay trên nền đỏ-cam, một bong bóng thoại nhỏ.",
        detect = "2 SFX phải bị nhận là SOUND_EFFECT và bỏ qua; chỉ 1 khối thoại được dịch.",
        erase = "Không xoá SFX; nếu xoá thì lộ khoảng trống lớn trên nền vẽ.",
        fill = "Vùng thoại nhỏ trên nền cam phải giữ được gradient.",
        layout = "Chỉ còn một khối chữ cần đặt; không đặt chữ đè lên SFX.",
        render = "Không vẽ bản dịch lên SFX; chữ thoại phải tương phản với nền cam.",
    ) { canvas, withText ->
        canvas.background(0xFF7A1B10.toInt(), 0xFF2A0A08.toInt())
        canvas.glow(450, 520, 460, 0x88FFB347.toInt())
        canvas.glow(120, 1200, 300, 0x66FF5A2A.toInt())
        val random = Random(SEED + 30)
        canvas.graphics.color = argb(0x33FFE0B0)
        canvas.graphics.stroke = BasicStroke(2f)
        for (index in 0 until 70) {
            val angle = random.nextDouble() * Math.PI * 2
            val x0 = 450 + cos(angle) * 120
            val y0 = 520 + sin(angle) * 120
            val x1 = 450 + cos(angle) * 700
            val y1 = 520 + sin(angle) * 700
            canvas.graphics.drawLine(x0.toInt(), y0.toInt(), x1.toInt(), y1.toInt())
        }
        canvas.text(
            RectI(100, 300, 800, 620),
            listOf("KRAKOOM!"),
            120f,
            argb(0xFFFFF3D6.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 120),
            angle = -12f,
            strokeWidth = 12f,
            strokeColor = argb(0xFF1A0705.toInt()),
        )
        canvas.text(
            RectI(520, 700, 880, 940),
            listOf("BAM"),
            92f,
            argb(0xFFFFD34A.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 92),
            angle = 9f,
            strokeWidth = 9f,
            strokeColor = argb(0xFF2A0A02.toInt()),
        )
        canvas.bubble(
            rect = RectI(70, 950, 410, 1210),
            paint = vertical(0xFFFFF8EE.toInt(), 0xFFF3E6D2.toInt(), 950f, 1210f),
            border = 0xFF3A1A12.toInt(),
            borderWidth = 4f,
            tail = RectI(300, 1170, 390, 1250),
        )
        canvas.text(
            RectI(95, 975, 385, 1185),
            listOf("Not again…", "Run!"),
            30f,
            argb(0xFF2A120C.toInt()),
        )
        canvas.text(
            RectI(40, 1220, 520, 1320),
            listOf("The wall gave way."),
            26f,
            argb(0xFFF3E2C8.toInt()),
            font = Font(Font.SERIF, Font.ITALIC, 26),
            strokeWidth = 4f,
            strokeColor = argb(0xFF2A0A06.toInt()),
        )
    },
    Scenario(
        id = "small-thin",
        width = 900,
        height = 1400,
        styles = listOf("manhwa", "small-text", "low-contrast"),
        note = "Chữ nhỏ nét mảnh: 5 dòng 13px và một caption 11px, mực xám trên giấy gần trắng.",
        detect = "Phải đọc được 5 dòng 13px và caption 11px; chữ nhỏ không được gộp thành một khối.",
        erase = "Mask phải bắt nét mảnh 1-2px, không để lại bóng chữ; không ăn nền xám.",
        fill = "Nền xám nhạt phải giữ đúng độ sáng sau khi vá.",
        layout = "Cỡ chữ gốc ~13px nên bản dịch không được phóng quá lớn; phải vừa 5 dòng.",
        render = "Nét mảnh, không viền dày; màu mực xám phải giữ.",
    ) { canvas, withText ->
        canvas.background(0xFFF2F3F5.toInt(), 0xFFE4E7EC.toInt())
        canvas.hatching(RectI(0, 0, 900, 1400), 0x0E404040, 22, 1f, SEED + 40)
        canvas.plate(RectI(80, 70, 520, 120), 0xFFE9EBEF.toInt(), 0xFFC9CDD4.toInt(), 1.5f, rounded = 6f)
        canvas.text(
            RectI(92, 78, 508, 114),
            listOf("Chapter 7 — The quiet room"),
            11f,
            argb(0xFF50555E.toInt()),
            font = Font(Font.SANS_SERIF, Font.PLAIN, 11),
            align = Align.LEFT,
        )
        canvas.bubble(
            rect = RectI(80, 180, 620, 640),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF8F9FA.toInt(), 180f, 640f),
            border = 0xFF8A8F98.toInt(),
            borderWidth = 2.5f,
            tail = RectI(250, 610, 340, 680),
        )
        canvas.text(
            RectI(110, 205, 590, 615),
            listOf("He is not breathing.", "Call the healer. Quickly.", "We have to move before dawn.", "The others are waiting.", "Do not make a sound."),
            14f,
            argb(0xFF3A3E44.toInt()),
            font = Font(Font.SANS_SERIF, Font.PLAIN, 14),
            leading = 1.32f,
        )
        canvas.bubble(
            rect = RectI(480, 760, 840, 1010),
            paint = vertical(0xFFEDEFF2.toInt(), 0xFFE2E5EA.toInt(), 760f, 1010f),
            border = 0xFFB9BEC6.toInt(),
            borderWidth = 2.5f,
            tail = RectI(420, 930, 500, 1010),
        )
        canvas.text(
            RectI(505, 785, 815, 985),
            listOf("You heard him.", "Nobody leaves."),
            13f,
            argb(0xFF555A62.toInt()),
            font = Font(Font.SERIF, Font.PLAIN, 13),
            leading = 1.3f,
        )
        canvas.text(
            RectI(100, 1100, 800, 1180),
            listOf("The corridor was empty, and the lamp had gone out."),
            15f,
            argb(0xFF44484F.toInt()),
            font = Font(Font.SERIF, Font.ITALIC, 15),
        )
    },
    Scenario(
        id = "tinted-gradient",
        width = 900,
        height = 1400,
        styles = listOf("manhwa", "gradient", "grain"),
        note = "Bong bóng nền gradient/tint có hạt: hồng-tím dọc, xanh lam ngang, highlight giữa.",
        detect = "3 bong bóng gradient phải tách đúng, không gộp theo nền.",
        erase = "Mask phải bắt chữ trên nền có hạt; không đọc hạt thành mực.",
        fill = "Gradient và hạt phải được tái tạo; không banding, không ô vuông, không mất tint.",
        layout = "Chữ tối trên gradient phải giữ canh giữa; chữ trắng trên xanh phải đủ tương phản.",
        render = "Màu mực gốc giữ nguyên; không tự thêm viền trắng trên nền sáng.",
    ) { canvas, withText ->
        canvas.background(0xFFEADFF5.toInt(), 0xFFD7E4F0.toInt())
        canvas.blobs(RectI(0, 0, 900, 1400), SEED + 50, listOf(0x33E8B8D8, 0x33B8D8F0, 0x22FFFFFF), 14)
        canvas.bubble(
            rect = RectI(90, 150, 620, 560),
            paint = vertical(0xFFF7D6E2.toInt(), 0xFFC9B4E8.toInt(), 150f, 560f),
            border = 0xFF3A2A40.toInt(),
            borderWidth = 4f,
            tail = RectI(300, 520, 400, 610),
            grainSeed = SEED + 51,
        )
        canvas.text(
            RectI(120, 180, 590, 530),
            listOf("The colour drains", "from everything", "it touches."),
            29f,
            argb(0xFF241A2C.toInt()),
            leading = 1.22f,
        )
        canvas.bubble(
            rect = RectI(470, 650, 840, 900),
            paint = vertical(0xFFEAF1FF.toInt(), 0xFFB9C7DE.toInt(), 650f, 900f),
            border = 0xFF2E3A50.toInt(),
            borderWidth = 3.5f,
            grainSeed = SEED + 52,
        )
        canvas.text(
            RectI(495, 675, 815, 875),
            listOf("Even the light", "is going grey."),
            24f,
            argb(0xFFF7FAFF.toInt()),
            leading = 1.24f,
        )
        canvas.bubble(
            rect = RectI(100, 960, 500, 1230),
            paint = radial(0xFFFFFFFF.toInt(), 0xFFD8E0EA.toInt(), RectI(100, 960, 500, 1230)),
            border = 0xFF44505E.toInt(),
            borderWidth = 3.5f,
            tail = RectI(380, 1190, 480, 1270),
        )
        canvas.text(
            RectI(125, 985, 475, 1205),
            listOf("Keep walking.", "Don't look back."),
            22f,
            argb(0xFF1B2028.toInt()),
        )
    },
    Scenario(
        id = "caption-plates",
        width = 1000,
        height = 1500,
        styles = listOf("manhwa", "caption", "plates"),
        note = "Caption plate: hộp đen chữ trắng, hộp trắng viền đen, dải tường thuật xám; xen 2 bong bóng.",
        detect = "Plate phải được đo và dùng làm khung, không lấy cả panel làm khung chữ.",
        erase = "Chỉ xoá trong plate; viền plate và nét vẽ quanh đó phải còn.",
        fill = "Màu plate phẳng phải khớp tuyệt đối; không ăn viền plate.",
        layout = "Chữ trong plate hẹp phải xuống dòng theo đúng bề rộng plate.",
        render = "Chữ trắng trên plate đen, chữ đen trên plate trắng; không đảo màu.",
    ) { canvas, withText ->
        canvas.background(0xFFDDE3EA.toInt(), 0xFFB7C3D2.toInt())
        canvas.panel(RectI(40, 260, 960, 760), 0xFFCBD6E2.toInt(), 0xFF9FB0C2.toInt())
        canvas.hatching(RectI(50, 270, 950, 750), 0x22405060, 18, 1.2f, SEED + 60)
        canvas.panel(RectI(40, 800, 960, 1200), 0xFFE4E9EF.toInt(), 0xFFA8B6C6.toInt())
        canvas.plate(RectI(70, 60, 360, 140), 0xFF15171C.toInt(), 0xFF15171C.toInt(), 1f, rounded = 3f)
        canvas.text(
            RectI(84, 72, 346, 130),
            listOf("3 years later"),
            26f,
            argb(0xFFF2F2F2.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 26),
            align = Align.LEFT,
        )
        canvas.plate(RectI(70, 180, 560, 240), 0xFFF7F7F4.toInt(), 0xFF20242A.toInt(), 2.5f, rounded = 3f)
        canvas.text(
            RectI(84, 190, 546, 232),
            listOf("The gate was sealed from the inside."),
            21f,
            argb(0xFF20242A.toInt()),
            font = Font(Font.SERIF, Font.PLAIN, 21),
            align = Align.LEFT,
        )
        canvas.bubble(
            rect = RectI(560, 300, 900, 560),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF8F8F8.toInt(), 300f, 560f),
            border = 0xFF1A1E24.toInt(),
            borderWidth = 4f,
            tail = RectI(500, 480, 580, 560),
        )
        canvas.text(
            RectI(585, 325, 875, 535),
            listOf("Who sealed it?"),
            27f,
            argb(0xFF14171C.toInt()),
        )
        canvas.bubble(
            rect = RectI(100, 320, 500, 600),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF7F7F7.toInt(), 320f, 600f),
            border = 0xFF1A1E24.toInt(),
            borderWidth = 4f,
            tail = RectI(300, 580, 400, 650),
        )
        canvas.text(
            RectI(125, 345, 475, 575),
            listOf("The king did,", "before he died."),
            25f,
            argb(0xFF14171C.toInt()),
            leading = 1.24f,
        )
        canvas.plate(RectI(90, 840, 910, 940), 0xFF3A414B.toInt(), 0xFF232932.toInt(), 2f, rounded = 3f)
        canvas.text(
            RectI(104, 852, 896, 928),
            listOf("No one has opened it since. The village grew quiet."),
            22f,
            argb(0xFFF0F2F5.toInt()),
            font = Font(Font.SERIF, Font.ITALIC, 22),
        )
        canvas.text(
            RectI(120, 1020, 900, 1120),
            listOf("And the road north disappeared."),
            24f,
            argb(0xFF1A1E24.toInt()),
            font = Font(Font.SERIF, Font.ITALIC, 24),
        )
    },
    Scenario(
        id = "rotated-text",
        width = 900,
        height = 1400,
        styles = listOf("manhwa", "rotated", "slanted"),
        note = "Chữ xoay: hai bong bóng chữ nghiêng -14° và +9°, một caption nghiêng -6°.",
        detect = "Chữ xoay phải được đọc (hoặc đánh dấu thiếu) và box phải bao đúng glyph, không phình cả panel.",
        erase = "Mask phải xoá hết glyph xoay, không để lại góc chữ; không ăn viền bong bóng.",
        fill = "Vá nền dưới chữ xoay phải phẳng, không lộ hình bậc thang.",
        layout = "Bản dịch phải giữ góc xoay của từng dòng, không dựng thẳng đứng.",
        render = "Nét chữ xoay phải vẽ đúng góc và đúng tâm khung.",
    ) { canvas, withText ->
        canvas.background(0xFF1E2A38.toInt(), 0xFF101720.toInt())
        canvas.blobs(RectI(0, 0, 900, 1400), SEED + 70, listOf(0x332E4A66, 0x224A6A88, 0x22FFFFFF), 14)
        canvas.bubble(
            rect = RectI(100, 180, 620, 520),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF2F4F8.toInt(), 180f, 520f),
            border = 0xFF10161E.toInt(),
            borderWidth = 4f,
            tail = RectI(300, 480, 400, 560),
        )
        canvas.text(
            RectI(130, 210, 590, 490),
            listOf("Turn back now."),
            40f,
            argb(0xFF101010.toInt()),
            angle = -14f,
        )
        canvas.bubble(
            rect = RectI(380, 640, 840, 960),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF5F6F9.toInt(), 640f, 960f),
            border = 0xFF10161E.toInt(),
            borderWidth = 4f,
            tail = RectI(320, 880, 400, 960),
        )
        canvas.text(
            RectI(405, 670, 815, 930),
            listOf("It's already", "too late."),
            32f,
            argb(0xFF101010.toInt()),
            angle = 9f,
            leading = 1.2f,
        )
        canvas.text(
            RectI(80, 1060, 760, 1160),
            listOf("The door was never locked."),
            26f,
            argb(0xFFE8EEF6.toInt()),
            font = Font(Font.SERIF, Font.ITALIC, 26),
            angle = -6f,
            strokeWidth = 3f,
            strokeColor = argb(0xFF0A1018.toInt()),
        )
    },
    Scenario(
        id = "tangent-bubbles",
        width = 900,
        height = 1400,
        styles = listOf("manhwa", "overlap", "tangent"),
        note = "Bong bóng dính nhau: hai ellipse chồng lấn, một bong bóng sát viền panel, hai bong bóng cách nhau 4px.",
        detect = "Hai bong bóng chồng lấn phải tách thành 2 khối, không gộp một câu; bong bóng sát panel không lấn panel.",
        erase = "Xoá đúng chữ trong từng bong bóng, không xoá phần chồng lấn của bong bóng kia.",
        fill = "Vùng chồng lấn phải giữ viền cong của cả hai bong bóng.",
        layout = "Mỗi khối một câu, không trộn hai người nói.",
        render = "Không vẽ chữ đè lên viền bong bóng bên cạnh.",
    ) { canvas, withText ->
        canvas.background(0xFFE8E2D8.toInt(), 0xFFD2C8BA.toInt())
        canvas.panel(RectI(40, 780, 860, 1360), 0xFFDDD6CA.toInt(), 0xFF9A9082.toInt())
        canvas.hatching(RectI(50, 790, 850, 1350), 0x22403020, 24, 1f, SEED + 80)
        canvas.bubble(
            rect = RectI(90, 160, 520, 500),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF6F6F4.toInt(), 160f, 500f),
            border = 0xFF161616.toInt(),
            borderWidth = 4f,
            tail = RectI(330, 460, 430, 540),
        )
        canvas.text(
            RectI(115, 185, 495, 475),
            listOf("You came back.", "Why?"),
            28f,
            argb(0xFF111111.toInt()),
        )
        canvas.bubble(
            rect = RectI(430, 320, 830, 660),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF4F4F2.toInt(), 320f, 660f),
            border = 0xFF161616.toInt(),
            borderWidth = 4f,
            tail = RectI(700, 620, 800, 700),
        )
        canvas.text(
            RectI(455, 345, 805, 635),
            listOf("I had no", "choice."),
            30f,
            argb(0xFF111111.toInt()),
        )
        canvas.bubble(
            rect = RectI(600, 820, 850, 1080),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF7F7F5.toInt(), 820f, 1080f),
            border = 0xFF161616.toInt(),
            borderWidth = 4f,
            tail = RectI(540, 1020, 620, 1100),
        )
        canvas.text(
            RectI(620, 845, 830, 1055),
            listOf("Then stay."),
            26f,
            argb(0xFF111111.toInt()),
        )
        canvas.bubble(
            rect = RectI(110, 1120, 400, 1300),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF7F7F5.toInt(), 1120f, 1300f),
            border = 0xFF161616.toInt(),
            borderWidth = 3.5f,
        )
        canvas.text(
            RectI(130, 1140, 380, 1280),
            listOf("For how long?"),
            22f,
            argb(0xFF111111.toInt()),
        )
        canvas.bubble(
            rect = RectI(110, 1304, 400, 1348),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF7F7F5.toInt(), 1304f, 1348f),
            border = 0xFF161616.toInt(),
            borderWidth = 2.5f,
        )
        canvas.text(
            RectI(120, 1310, 390, 1342),
            listOf("Forever."),
            16f,
            argb(0xFF111111.toInt()),
        )
    },
    Scenario(
        id = "dark-bubbles",
        width = 900,
        height = 1400,
        styles = listOf("manhwa", "dark", "inverted"),
        note = "Bong bóng tối: đen tuyền, navy, và chữ trắng có viền đen nằm thẳng trên nền vẽ tối.",
        detect = "3 khối chữ trắng trên nền tối phải được nhận; không bỏ sót vì tương phản ngược.",
        erase = "Mask phải bắt chữ trắng (đảo chiều), không ăn nền đen và không ăn viền sáng.",
        fill = "Nền đen/navy phải giữ đúng màu và gradient; không lộ vệt xám.",
        layout = "Bản dịch tiếng Việt trên bong bóng tối phải vừa và canh giữa.",
        render = "Chữ trắng có viền tối phải giữ viền; không tự đổi sang chữ đen.",
    ) { canvas, withText ->
        canvas.background(0xFF2A2F38.toInt(), 0xFF121620.toInt())
        canvas.hatching(RectI(0, 0, 900, 1400), 0x22304050, 30, 1.2f, SEED + 90)
        canvas.bubble(
            rect = RectI(90, 150, 520, 470),
            paint = vertical(0xFF0C0E14.toInt(), 0xFF171B24.toInt(), 150f, 470f),
            border = 0xFF3E4654.toInt(),
            borderWidth = 3f,
            tail = RectI(300, 430, 400, 510),
        )
        canvas.text(
            RectI(115, 175, 495, 445),
            listOf("You are late.", "The ritual has begun."),
            27f,
            argb(0xFFF8F8F8.toInt()),
            leading = 1.24f,
        )
        canvas.bubble(
            rect = RectI(430, 560, 840, 800),
            paint = vertical(0xFF101C34.toInt(), 0xFF1E2C4C.toInt(), 560f, 800f),
            border = 0xFF5A6A88.toInt(),
            borderWidth = 3f,
            grainSeed = SEED + 91,
        )
        canvas.text(
            RectI(455, 585, 815, 775),
            listOf("Then we start now."),
            28f,
            argb(0xFFF4F7FF.toInt()),
        )
        canvas.text(
            RectI(80, 900, 800, 1080),
            listOf("The flame went out."),
            44f,
            argb(0xFFF2E6C8.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 44),
            strokeWidth = 7f,
            strokeColor = argb(0xFF0A0A0C.toInt()),
        )
        canvas.text(
            RectI(100, 1120, 800, 1240),
            listOf("And the room began to fall."),
            30f,
            argb(0xFFD8E0F0.toInt()),
            font = Font(Font.SERIF, Font.BOLD, 30),
            strokeWidth = 5f,
            strokeColor = argb(0xFF080A10.toInt()),
        )
    },
    Scenario(
        id = "many-bubbles",
        width = 1000,
        height = 1600,
        styles = listOf("manhwa", "dense", "grid"),
        note = "Nhiều bong bóng nhỏ: 8 bong bóng lưới 2 cột, chữ ngắn, cộng một cặp chồng lấn.",
        detect = "8-9 khối riêng biệt; không gộp bong bóng khác cột; không bỏ sót bong bóng nhỏ.",
        erase = "Mỗi bong bóng xoá đúng chữ của mình, không tràn sang bong bóng bên.",
        fill = "Nền trắng phẳng; không ô vuông ở bong bóng nhỏ.",
        layout = "Câu ngắn phải canh giữa, không phóng chữ quá cỡ bong bóng.",
        render = "Chữ được vẽ đúng tâm từng bong bóng.",
    ) { canvas, withText ->
        canvas.background(0xFFF0EEE8.toInt(), 0xFFE0DDD4.toInt())
        canvas.hatching(RectI(0, 0, 1000, 1600), 0x14403830, 34, 1f, SEED + 100)
        val bubbles = listOf(
            RectI(60, 100, 380, 330) to listOf("Where is he?"),
            RectI(620, 100, 940, 330) to listOf("Gone."),
            RectI(60, 380, 380, 610) to listOf("Since when?"),
            RectI(620, 380, 940, 610) to listOf("Last night."),
            RectI(60, 660, 380, 890) to listOf("Did you see him leave?"),
            RectI(620, 660, 940, 890) to listOf("No one did."),
            RectI(60, 940, 380, 1170) to listOf("Then we wait."),
            RectI(620, 940, 940, 1170) to listOf("We don't have time."),
            RectI(180, 1250, 500, 1480) to listOf("He'll come back."),
            RectI(420, 1320, 760, 1550) to listOf("You hope."),
        )
        bubbles.forEachIndexed { index, (rect, lines) ->
            canvas.bubble(
                rect = rect,
                paint = vertical(0xFFFFFFFF.toInt(), 0xFFF8F8F6.toInt(), rect.top.toFloat(), rect.bottom.toFloat()),
                border = 0xFF191919.toInt(),
                borderWidth = if (index < 8) 3.5f else 3f,
                tail = if (index % 3 == 0) RectI(rect.centerX - 40, rect.bottom - 20, rect.centerX + 40, rect.bottom + 50) else null,
            )
            canvas.text(
                rect.expanded(-22),
                lines,
                if (index == 4) 20f else 22f,
                argb(0xFF121212.toInt()),
                leading = 1.2f,
            )
        }
    },
    Scenario(
        id = "ui-panel",
        width = 900,
        height = 1500,
        styles = listOf("webtoon", "ui", "tilted"),
        note = "Panel UI nghiêng -8°: các dòng chữ trên dải sáng/tối, một nút màu; chữ nghiêng theo panel.",
        detect = "Chữ trên panel nghiêng phải được đọc; box không được phình cả panel.",
        erase = "Mask phải xoá chữ trên dải sáng, không ăn viền panel và nút.",
        fill = "Dải sáng/tối phải giữ đúng màu và cạnh; không thành một khối phẳng.",
        layout = "Chữ phải nằm trong dải, không tràn ra ngoài panel.",
        render = "Chữ trắng trên nút màu phải giữ màu, không bị viền đen dày.",
    ) { canvas, withText ->
        canvas.background(0xFF1A2230.toInt(), 0xFF2E3A4C.toInt())
        canvas.glow(700, 300, 320, 0x5560A0D0)
        canvas.glow(200, 1100, 300, 0x55406080)
        val panel = RectI(70, 200, 830, 1200)
        val angle = -8f
        val previous = canvas.graphics.transform
        canvas.graphics.rotate(Math.toRadians(angle.toDouble()), 450.0, 700.0)
        canvas.plate(panel, 0xFFE8ECF2.toInt(), 0xFF9AA6B8.toInt(), 4f, rounded = 26f)
        canvas.solid(RectI(100, 300, 800, 380), 0xFFF6F8FB.toInt())
        canvas.solid(RectI(100, 600, 800, 680), 0xFFDCE3EE.toInt())
        canvas.plate(RectI(520, 900, 790, 1010), 0xFF3B6FD8.toInt(), 0xFF2A4FA0.toInt(), 2f, rounded = 18f)
        canvas.text(
            RectI(120, 310, 780, 370),
            listOf("Welcome back, hunter."),
            20f,
            argb(0xFF1A2028.toInt()),
            truthAngle = -8f,
            font = Font(Font.SANS_SERIF, Font.PLAIN, 20),
            align = Align.LEFT,
        )
        canvas.text(
            RectI(120, 610, 780, 670),
            listOf("Your rank has changed to S."),
            19f,
            argb(0xFF2A3444.toInt()),
            truthAngle = -8f,
            font = Font(Font.SANS_SERIF, Font.PLAIN, 19),
            align = Align.LEFT,
        )
        canvas.text(
            RectI(140, 920, 500, 990),
            listOf("Quest: survive"),
            20f,
            argb(0xFF1A2028.toInt()),
            truthAngle = -8f,
            font = Font(Font.SANS_SERIF, Font.BOLD, 20),
            align = Align.LEFT,
        )
        canvas.text(
            RectI(540, 920, 780, 990),
            listOf("Accept"),
            20f,
            argb(0xFFF4F8FF.toInt()),
            truthAngle = -8f,
            font = Font(Font.SANS_SERIF, Font.BOLD, 20),
        )
        canvas.text(
            RectI(120, 1050, 780, 1130),
            listOf("Warning: the gate is unstable."),
            18f,
            argb(0xFF8A3030.toInt()),
            truthAngle = -8f,
            font = Font(Font.SANS_SERIF, Font.PLAIN, 18),
            align = Align.LEFT,
        )
        canvas.graphics.transform = previous
    },
    Scenario(
        id = "lettering-over-art",
        width = 900,
        height = 1400,
        styles = listOf("webtoon", "text-on-art", "textured"),
        note = "Chữ nằm thẳng trên nền vẽ (không bong bóng): chữ trắng viền đen trên nền tối, chữ vàng trên nền sọc.",
        detect = "Chữ trên nền vẽ phải được nhận và không bị coi là SFX; box bám glyph.",
        erase = "Mask phải xoá glyph nhưng giữ nét vẽ dưới chữ; không khoét cả mảng nền.",
        fill = "Vá nền phải nối được sọc/nét vẽ, không thành ô màu phẳng.",
        layout = "Chữ đặt lại trên nền vẽ phải có viền tương phản, không chìm.",
        render = "Viền chữ trắng phải đủ dày để đọc trên nền vẽ, không ăn mất nét nền.",
    ) { canvas, withText ->
        canvas.background(0xFF243040.toInt(), 0xFF3A2A20.toInt())
        canvas.blobs(RectI(0, 0, 900, 1400), SEED + 110, listOf(0x33486078, 0x33504030, 0x22FFFFFF), 16)
        canvas.hatching(RectI(0, 850, 900, 1400), 0x33403020, 16, 2f, SEED + 111)
        canvas.text(
            RectI(90, 260, 820, 460),
            listOf("The city is burning."),
            40f,
            argb(0xFFF8F8F8.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 40),
            strokeWidth = 7f,
            strokeColor = argb(0xFF0A0A0C.toInt()),
        )
        canvas.text(
            RectI(100, 520, 800, 700),
            listOf("We have to move", "before the sun rises."),
            30f,
            argb(0xFFF2E8D0.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 30),
            leading = 1.24f,
            strokeWidth = 5f,
            strokeColor = argb(0xFF14100C.toInt()),
        )
        canvas.text(
            RectI(90, 980, 820, 1180),
            listOf("Do not look back."),
            34f,
            argb(0xFFFFD34A.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 34),
            strokeWidth = 6f,
            strokeColor = argb(0xFF20140A.toInt()),
        )
        canvas.hatching(RectI(0, 1180, 900, 1400), 0x22FFFFFF, 10, 1f, SEED + 112)
    },
    Scenario(
        id = "styled-title",
        width = 900,
        height = 1400,
        styles = listOf("manhwa", "title", "gradient", "shadow"),
        note = "Tiêu đề lớn: chữ gradient vàng-cam, viền đen dày, bóng đổ; kèm một bong bóng và caption.",
        detect = "Tiêu đề và câu thoại phải được tách; box bám glyph, không lấy cả mảng nền.",
        erase = "Mask phải phủ cả viền đen lẫn bóng đổ nhưng không ăn nền tranh.",
        fill = "Nền dưới tiêu đề phải giữ được gradient nền và không lộ bóng chữ.",
        layout = "Tiêu đề giữ cỡ lớn; câu thoại vừa bong bóng; không tràn.",
        render = "Giữ gradient mực, viền và bóng; bóng phải co theo cỡ chữ đã vẽ.",
    ) { canvas, withText ->
        canvas.background(0xFF24343C.toInt(), 0xFF10181C.toInt())
        canvas.blobs(RectI(0, 0, 900, 1400), SEED + 120, listOf(0x33406070, 0x33504A3A, 0x22FFFFFF), 14)
        canvas.hatching(RectI(0, 900, 900, 1400), 0x22405050, 26, 1.2f, SEED + 121)
        canvas.plate(RectI(60, 60, 300, 128), 0xFF15171C.toInt(), 0xFF15171C.toInt(), 1f, rounded = 3f)
        canvas.text(
            RectI(72, 70, 288, 120),
            listOf("Chapter 13"),
            24f,
            argb(0xFFF2F2F2.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 24),
            align = Align.LEFT,
        )
        canvas.styledTitle(RectI(80, 280, 820, 470), "FALLEN KING", 74f, angle = -4f)
        canvas.bubble(
            rect = RectI(120, 560, 560, 860),
            paint = vertical(0xFFFFFFFF.toInt(), 0xFFF4F6FA.toInt(), 560f, 860f),
            border = 0xFF101418.toInt(),
            borderWidth = 4f,
            tail = RectI(300, 820, 400, 900),
        )
        canvas.text(
            RectI(145, 585, 535, 835),
            listOf("The throne was", "already empty."),
            28f,
            argb(0xFF101010.toInt()),
            leading = 1.24f,
        )
        canvas.text(
            RectI(180, 980, 760, 1060),
            listOf("Nobody remembered the king's name."),
            26f,
            argb(0xFFE8E2D2.toInt()),
            font = Font(Font.SERIF, Font.ITALIC, 26),
            strokeWidth = 3f,
            strokeColor = argb(0xFF14100C.toInt()),
        )
        canvas.text(
            RectI(300, 1120, 640, 1200),
            listOf("Only the crown stayed."),
            30f,
            argb(0xFFF2E6C8.toInt()),
            font = Font(Font.SANS_SERIF, Font.BOLD, 30),
            strokeWidth = 4f,
            strokeColor = argb(0xFF0A0A0C.toInt()),
        )
    },
)
