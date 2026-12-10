package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextRegion

/** A duplicated multi-selection: the new regions, their translations and the ids to select. */
data class DuplicatedSelection(
    val regions: List<TextRegion>,
    val translations: List<RegionTranslation>,
    val newIds: Set<Int>,
)

/**
 * Rubber-band ("marquee") selection for the canvas editor: a box dragged across the page catches
 * every lettering block it touches, the caught blocks move as one group, and a batch of blocks can
 * be duplicated or reframed in a single step.
 */
object SelectionMarquee {

    /** Every region the dragged box touches, in page order. */
    fun regionsTouched(regions: List<TextRegion>, marquee: RectI): Set<Int> {
        if (marquee.isEmpty) return emptySet()
        return regions.filter { marquee.intersects(it.box) }.map { it.id }.toSet()
    }

    /** The rectangle that encloses a whole selection, which is the box the canvas draws around it. */
    fun boundsOf(regions: List<TextRegion>, ids: Set<Int>): RectI? =
        regions.asSequence()
            .filter { it.id in ids }
            .map { it.box }
            .reduceOrNull { a, b -> a.union(b) }

    /**
     * Clamps a group drag so no member leaves the page, returning one delta shared by the group.
     * A member that is already partly outside cannot drag the rest further out, and locked blocks
     * do not constrain their neighbours.
     */
    fun clampDelta(
        regions: List<TextRegion>,
        ids: Set<Int>,
        dx: Int,
        dy: Int,
        pageWidth: Int,
        pageHeight: Int,
    ): Pair<Int, Int> {
        val boxes = regions
            .asSequence()
            .filter { it.id in ids && it.styleOverride?.locked != true }
            .map { it.box }
            .toList()
        if (boxes.isEmpty()) return 0 to 0
        val minLeft = boxes.minOf { it.left }
        val maxRight = boxes.maxOf { it.right }
        val minTop = boxes.minOf { it.top }
        val maxBottom = boxes.maxOf { it.bottom }
        val minDx = -minLeft
        val maxDx = (pageWidth - maxRight).coerceAtLeast(minDx)
        val minDy = -minTop
        val maxDy = (pageHeight - maxBottom).coerceAtLeast(minDy)
        return dx.coerceIn(minDx, maxDx) to dy.coerceIn(minDy, maxDy)
    }

    /**
     * Moves every unlocked region in [ids] by one shared delta clamped to the page, so the group
     * keeps its internal spacing instead of piling up on the edge one block at a time.
     */
    fun moveGroup(
        regions: List<TextRegion>,
        ids: Set<Int>,
        dx: Int,
        dy: Int,
        pageWidth: Int,
        pageHeight: Int,
    ): List<TextRegion> {
        val (groupDx, groupDy) = clampDelta(regions, ids, dx, dy, pageWidth, pageHeight)
        if (groupDx == 0 && groupDy == 0) return regions
        return regions.map { region ->
            if (region.id in ids && region.styleOverride?.locked != true) {
                region.translated(groupDx, groupDy)
            } else {
                region
            }
        }
    }

    /**
     * Duplicates every region in [ids] with fresh ids, offset so the copies sit visibly on top of
     * the originals, and copies each block's translation with it.
     */
    fun duplicateGroup(
        regions: List<TextRegion>,
        translations: List<RegionTranslation>,
        ids: Set<Int>,
        pageWidth: Int,
        pageHeight: Int,
        offsetPx: Int = 24,
    ): DuplicatedSelection {
        var nextId = (regions.maxOfOrNull { it.id } ?: -1) + 1
        val copies = ArrayList<TextRegion>(ids.size)
        val copiedTranslations = ArrayList<RegionTranslation>(ids.size)
        for (region in regions) {
            if (region.id !in ids) continue
            val translation = translations.firstOrNull { it.regionId == region.id }
            val (copy, copyTranslation) = TextEditOperations.duplicateRegion(
                region = region,
                translation = translation,
                newId = nextId,
                pageWidth = pageWidth,
                pageHeight = pageHeight,
                offsetPx = offsetPx,
            )
            copies += copy
            copiedTranslations += copyTranslation
            nextId++
        }
        return DuplicatedSelection(
            regions = regions + copies,
            translations = translations + copiedTranslations,
            newIds = copies.map { it.id }.toSet(),
        )
    }

    /**
     * Reframes one region to a freely drawn box: the source-text frame can be cropped to any area
     * of the page, at any size and aspect, and the OCR lines inside it are scaled with it.
     */
    fun cropFrame(
        region: TextRegion,
        frame: RectI,
        pageWidth: Int,
        pageHeight: Int,
        minSizePx: Int = 12,
    ): TextRegion {
        val left = frame.left.coerceIn(0, (pageWidth - minSizePx).coerceAtLeast(0))
        val top = frame.top.coerceIn(0, (pageHeight - minSizePx).coerceAtLeast(0))
        val right = frame.right.coerceAtLeast(left + minSizePx).coerceAtMost(pageWidth)
        val bottom = frame.bottom.coerceAtLeast(top + minSizePx).coerceAtMost(pageHeight)
        return TextEditOperations.resizeRegion(region, RectI(left, top, right, bottom), pageWidth, pageHeight)
    }
}
