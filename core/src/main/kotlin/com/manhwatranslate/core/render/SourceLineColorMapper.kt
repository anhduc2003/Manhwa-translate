package com.manhwatranslate.core.render

import kotlin.math.roundToInt

object SourceLineColorMapper {

    fun map(sourceColors: List<Int>, targetLineCount: Int): List<Int> {
        if (sourceColors.isEmpty() || targetLineCount <= 0) return emptyList()
        if (targetLineCount == 1) return listOf(sourceColors[sourceColors.size / 2])
        if (sourceColors.size == 1) return List(targetLineCount) { sourceColors.single() }
        return List(targetLineCount) { targetIndex ->
            val sourceIndex = (targetIndex.toFloat() * (sourceColors.lastIndex) / targetLineCount.minus(1))
                .roundToInt()
            sourceColors[sourceIndex]
        }
    }
}
