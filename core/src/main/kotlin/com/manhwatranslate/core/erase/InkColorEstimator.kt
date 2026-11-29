package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine

object InkColorEstimator {

    fun forLine(image: ArgbImage, mask: TextMask, line: TextLine): Int {
        val primary = mask.inkArgb
        val secondary = mask.secondaryInkArgb
        if (primary == 0 || secondary == 0) return primary
        val bounds = line.box.intersection(RectI(mask.left, mask.top, mask.right, mask.bottom)) ?: return primary
        var primaryPixels = 0
        var secondaryPixels = 0
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                if (!mask.at(x - mask.left, y - mask.top)) continue
                val pixel = image.get(x, y)
                val primaryDistance = Colors.distance(pixel, primary)
                val secondaryDistance = Colors.distance(pixel, secondary)
                if (minOf(primaryDistance, secondaryDistance) > 80f) continue
                if (secondaryDistance < primaryDistance) secondaryPixels++ else primaryPixels++
            }
        }
        return if (secondaryPixels > primaryPixels) secondary else primary
    }
}
