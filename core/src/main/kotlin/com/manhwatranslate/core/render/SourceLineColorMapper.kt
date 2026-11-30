package com.manhwatranslate.core.render

import com.manhwatranslate.core.image.Colors
import kotlin.math.roundToInt

object SourceLineColorMapper {

    /** Source lines closer than this are one colour; the difference is the estimator's noise. */
    private const val SAME_COLOR_DISTANCE = 60f

    fun map(sourceColors: List<Int>, targetLineCount: Int): List<Int> {
        if (sourceColors.isEmpty() || targetLineCount <= 0) return emptyList()
        if (targetLineCount == 1) return listOf(sourceColors[sourceColors.size / 2])
        if (sourceColors.size == 1) return List(targetLineCount) { sourceColors.single() }
        val mapped = List(targetLineCount) { targetIndex ->
            val sourceIndex = (targetIndex.toFloat() * (sourceColors.lastIndex) / targetLineCount.minus(1))
                .roundToInt()
            sourceColors[sourceIndex]
        }
        val uniform = mapped.all { first -> mapped.all { Colors.distance(first, it) < SAME_COLOR_DISTANCE } }
        return if (uniform) List(targetLineCount) { sourceColors[sourceColors.size / 2] } else mapped
    }
}
