package com.manhwatranslate.demo

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.planImage
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextRegion
import java.io.File
import javax.imageio.ImageIO

/**
 * What a detector-first read costs on a real strip: find the lettering windows with the bundled
 * DBNet graph, then read only the crops it proposed.
 *
 * The reader's current path reads every pixel of the strip through OCR. If this finds the same
 * lettering in a fraction of the time, the web profile should read through proposals instead.
 */
fun main(args: Array<String>) {
    System.setProperty("java.awt.headless", "true")
    val files = args.filter { it.endsWith(".jpg") || it.endsWith(".png") }
    val onnx = File("app/src/main/assets/onnx")
    val ocr = DesktopPaddleOcr(
        onnx.resolve("tiny_det.onnx").toPath(),
        listOf(onnx.resolve("small_rec.onnx"), File("models/small_rec.onnx")).first { it.isFile }.toPath(),
        onnx.resolve("small_rec_dict.json").toPath(),
    )
    val maxPixels = 6_500_000
    for (name in files) {
        val file = File(name)
        val bytes = file.readBytes()
        val bounds = ImageIO.createImageInputStream(bytes.inputStream()).use { input ->
            val reader = ImageIO.getImageReaders(input).next()
            reader.input = input
            reader.getWidth(0) to reader.getHeight(0)
        }
        val plan = planImage(bounds.first, bounds.second, maxPixels)
        val source = ImageIO.read(bytes.inputStream()).toArgbImage()
        val page = if (plan.width != source.width || plan.height != source.height) {
            val scaled = java.awt.image.BufferedImage(plan.width, plan.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
            val g = scaled.createGraphics()
            g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.drawImage(source.toBufferedImage(), 0, 0, plan.width, plan.height, null)
            g.dispose()
            scaled.toArgbImage()
        } else {
            source
        }

        val detectBegan = System.nanoTime()
        val proposals = detectWindows(ocr, page)
        val detectMs = (System.nanoTime() - detectBegan) / 1_000_000

        val readBegan = System.nanoTime()
        var read = 0
        var letters = 0
        val texts = ArrayList<String>()
        for (box in proposals) {
            val crop = box.expanded(8).clamped(page.width, page.height) ?: continue
            if (crop.width < 16 || crop.height < 16) continue
            val regions: List<TextRegion> = ocr.read(page.crop(crop), SourceScript.LATIN)
            if (regions.isEmpty()) continue
            read += 1
            letters += regions.sumOf { it.letterCount }
            regions.maxByOrNull { it.letterCount }?.let { texts += it.text.take(40) }
        }
        val readMs = (System.nanoTime() - readBegan) / 1_000_000
        println(
            "$name ${page.width}x${page.height} proposals=${proposals.size} read=$read " +
                "letters=$letters detect=${detectMs}ms read=${readMs}ms total=${detectMs + readMs}ms",
        )
        texts.take(6).forEach { println("  \"$it\"") }
    }
    ocr.close()
}

/** Detects lines in overlapping 960-tall windows, the size DBNet's fixed input can resolve. */
private fun detectWindows(ocr: DesktopPaddleOcr, page: ArgbImage): List<RectI> {
    val windowHeight = maxOf(page.width, 960).coerceAtMost(page.height)
    if (page.height <= windowHeight) return ocr.detectLines(page)
    val stride = (windowHeight * 3) / 4
    val found = ArrayList<RectI>()
    var top = 0
    while (top < page.height) {
        val bottom = (top + windowHeight).coerceAtMost(page.height)
        val slice = if (top == 0 && bottom == page.height) page else page.crop(RectI(0, top, page.width, bottom))
        ocr.detectLines(slice).forEach { found += it.translated(0, top) }
        if (bottom >= page.height) break
        top += stride
    }
    return merge(found)
}

/** One box per line: a line seen in two overlapping windows is kept once. */
private fun merge(boxes: List<RectI>): List<RectI> {
    val sorted = boxes.sortedWith(compareBy({ it.top }, { it.left })).toMutableList()
    val kept = ArrayList<RectI>()
    for (box in sorted) {
        val index = kept.indexOfFirst { other -> intersection(other, box) > 0.6f * minOf(other.area, box.area) }
        if (index >= 0) {
            val other = kept[index]
            kept[index] = RectI(
                minOf(other.left, box.left),
                minOf(other.top, box.top),
                maxOf(other.right, box.right),
                maxOf(other.bottom, box.bottom),
            )
        } else {
            kept += box
        }
    }
    return kept
}

private fun intersection(a: RectI, b: RectI): Long {
    val width = (minOf(a.right, b.right) - maxOf(a.left, b.left)).coerceAtLeast(0)
    val height = (minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)).coerceAtLeast(0)
    return width.toLong() * height.toLong()
}
