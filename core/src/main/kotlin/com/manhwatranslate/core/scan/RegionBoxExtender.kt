package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextRegion
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Grows a detected text box over lettering that OCR left just outside it.
 *
 * A tight detector box can stop at the first line of a column or at the top of a caption, leaving
 * the last glyphs outside the region. The eraser then has no reason to touch them and they stay on
 * the page below the translation. The page itself still says where the lettering ends: scan past
 * the box while rows carry the same ink as the detected lines, and stop at a blank gap, a bubble
 * wall, or the extension limit.
 */
object RegionBoxExtender {

    private const val RING = 4
    private const val BLANK_ROWS = 24
    private const val MAX_EXTEND_PX = 64

    fun extend(image: ArgbImage, region: TextRegion): TextRegion {
        if (region.rotationDegrees != 0f || region.lines.isEmpty()) return region
        // A two-kana shout is already a complete block; growing it over nearby art turns a small
        // bubble into a sound effect. A short kanji caption is different: its second glyph is
        // exactly the tail this stage exists to recover.
        if (region.letterCount < 3 && region.text.all { isKana(it) }) return region
        val box = region.box.clamped(image.width, image.height) ?: return region
        if (box.width < 8 || box.height < 8) return region

        val paper = ringLuminance(image, box) ?: return region
        val ink = lineLuminance(image, region) ?: return region
        if (abs(ink - paper) < 24f) return region
        val darkInk = ink < paper
        val threshold = max(24f, abs(ink - paper) * 0.25f)
        // A column's next glyph is a real line further down, but a horizontal line's tail is only
        // its own descenders: scanning a line height below it walked over the next line of the
        // bubble, and the grown box then erased both lines and laid the first one out as tall as
        // the two of them together. A square single-glyph box counts as a column.
        val lineHeight = medianLineHeight(region)
        val column = lineHeight >= medianLineWidth(region)
        val bottomReach = if (column) {
            min(MAX_EXTEND_PX, max(48, lineHeight * 2))
        } else {
            // A horizontal line's descenders reach a pixel or two below a tight OCR box. Scanning
            // further walks straight into the next line when the leading is tight, and the grown
            // box then masks the top of that line as if it were this line's tail.
            min(2, max(1, lineHeight / 10))
        }
        val topReach = if (column) max(8, min(24, lineHeight / 2)) else min(2, max(1, lineHeight / 10))
        val blankRows = if (column) BLANK_ROWS else 2

        val bottom = scan(
            image = image,
            box = box,
            from = box.bottom,
            to = min(image.height, box.bottom + bottomReach),
            step = 1,
            paper = paper,
            darkInk = darkInk,
            threshold = threshold,
            blankRows = blankRows,
        )
        val top = scan(
            image = image,
            box = box,
            from = box.top - 1,
            to = max(0, box.top - topReach),
            step = -1,
            paper = paper,
            darkInk = darkInk,
            threshold = threshold,
            blankRows = blankRows,
        )
        // A long horizontal line already spans its text; reaching sideways from it walks into
        // avatars and artwork beside the card, which are the same ink colour as the letters.
        val wideLine = !column && box.width > lineHeight * 4
        val horizontalReach = if (wideLine) 0 else min(MAX_EXTEND_PX, max(24, lineHeight * 2))
        val horizontalBlank = max(4, min(16, lineHeight / 3))
        val left = if (column) box.left else scanHorizontal(
            image = image,
            box = box,
            from = box.left - 1,
            to = max(0, box.left - horizontalReach),
            step = -1,
            paper = paper,
            darkInk = darkInk,
            threshold = threshold,
            blankRows = horizontalBlank,
        )
        val right = if (column) box.right else scanHorizontal(
            image = image,
            box = box,
            from = box.right,
            to = min(image.width, box.right + horizontalReach),
            step = 1,
            paper = paper,
            darkInk = darkInk,
            threshold = threshold,
            blankRows = horizontalBlank,
        )
        if (bottom == box.bottom && top == box.top && left == box.left && right == box.right) return region
        val extended = RectI(left, top, right, bottom)
        return region.copy(
            box = extended,
            uprightWidthPx = if (region.rotationDegrees != 0f) extended.width else 0,
            uprightHeightPx = if (region.rotationDegrees != 0f) extended.height else 0,
        )
    }

    private fun scan(
        image: ArgbImage,
        box: RectI,
        from: Int,
        to: Int,
        step: Int,
        paper: Float,
        darkInk: Boolean,
        threshold: Float,
        blankRows: Int,
    ): Int {
        if (from == to) return from
        val left = box.left.coerceIn(0, image.width)
        val right = box.right.coerceIn(left, image.width)
        val width = right - left
        if (width < 4) return from
        var edge = if (step > 0) from else from + 1
        var blank = 0
        var y = from
        while (if (step > 0) y < to else y > to) {
            var inkPixels = 0
            for (x in left until right) {
                val lum = Colors.luminance(image.get(x, y))
                val onInk = if (darkInk) lum < paper - threshold else lum > paper + threshold
                if (onInk) inkPixels++
            }
            val share = inkPixels.toFloat() / width
            // A bubble wall or a panel border crosses the whole row; lettering does not.
            if (share > 0.85f) break
            if (inkPixels >= max(2, width / 40)) {
                edge = if (step > 0) y + 1 else y
                blank = 0
            } else {
                blank++
                if (blank >= blankRows) break
            }
            y += step
        }
        return edge
    }

    private fun scanHorizontal(
        image: ArgbImage,
        box: RectI,
        from: Int,
        to: Int,
        step: Int,
        paper: Float,
        darkInk: Boolean,
        threshold: Float,
        blankRows: Int,
    ): Int {
        if (from == to) return from
        val top = box.top.coerceIn(0, image.height)
        val bottom = box.bottom.coerceIn(top, image.height)
        val height = bottom - top
        if (height < 4) return from
        var edge = if (step > 0) from else from + 1
        var blank = 0
        var x = from
        while (if (step > 0) x < to else x > to) {
            var inkPixels = 0
            for (y in top until bottom) {
                val lum = Colors.luminance(image.get(x, y))
                val onInk = if (darkInk) lum < paper - threshold else lum > paper + threshold
                if (onInk) inkPixels++
            }
            val share = inkPixels.toFloat() / height
            if (share > 0.85f) break
            if (inkPixels >= max(2, height / 30)) {
                edge = if (step > 0) x + 1 else x
                blank = 0
            } else {
                blank++
                if (blank >= blankRows) break
            }
            x += step
        }
        return edge
    }

    private fun ringLuminance(image: ArgbImage, box: RectI): Float? {
        val outer = box.expanded(RING).clamped(image.width, image.height) ?: return null
        val values = ArrayList<Float>((outer.width * outer.height - box.width * box.height).coerceAtLeast(0))
        for (y in outer.top until outer.bottom) {
            for (x in outer.left until outer.right) {
                if (box.contains(x, y)) continue
                values += Colors.luminance(image.get(x, y))
            }
        }
        if (values.size < 16) return null
        values.sort()
        return values[values.size / 2]
    }

    private fun lineLuminance(image: ArgbImage, region: TextRegion): Float? {
        val values = ArrayList<Float>()
        for (line in region.lines) {
            val rect = line.box.clamped(image.width, image.height) ?: continue
            for (y in rect.top until rect.bottom) {
                for (x in rect.left until rect.right) values += Colors.luminance(image.get(x, y))
            }
        }
        if (values.size < 16) return null
        values.sort()
        // The line box is mostly paper; its median is the paper colour, not the ink. Take the end
        // of the distribution that is furthest from the paper so black-on-white and white-on-dark
        // lettering both report their actual ink.
        val low = values[(values.size * 0.01f).toInt().coerceIn(0, values.lastIndex)]
        val high = values[(values.size * 0.99f).toInt().coerceIn(0, values.lastIndex)]
        val paper = values[values.size / 2]
        return if (abs(low - paper) >= abs(high - paper)) low else high
    }

    private fun isKana(character: Char): Boolean =
        character in '\u3040'..'\u309F' ||
            character in '\u30A0'..'\u30FF' ||
            character in '\uFF66'..'\uFF9D' ||
            character == 'ー' || character == '・' || character == '〜' || character == '～' ||
            character.isWhitespace() || character in "。、！？…「」『』（）()!?.,".toSet()

    private fun medianLineHeight(region: TextRegion): Int {
        val heights = region.lines.map { it.box.height.coerceAtLeast(1) }.sorted()
        return heights[heights.size / 2]
    }

    private fun medianLineWidth(region: TextRegion): Int {
        val widths = region.lines.map { it.box.width.coerceAtLeast(1) }.sorted()
        return widths[widths.size / 2]
    }
}
