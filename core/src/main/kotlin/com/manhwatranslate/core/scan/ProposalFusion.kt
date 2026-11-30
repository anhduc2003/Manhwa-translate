package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI

/**
 * Reconciles what the detectors of a page answered into the proposals the reader is handed.
 *
 * Two detectors look at every page: one names bubbles, the other names lettering pixels, and the
 * optional page detector names text blocks as well. Their answers overlap, disagree, and sometimes
 * describe the same lettering at two different sizes.
 */
object ProposalFusion {

    /**
     * One answer per place.
     *
     * A turned proposal wins the spot it covers, because it carries the slant a level box cannot
     * express. A line of lettering inside a bubble is reported as that bubble: the reader takes a
     * bubble as one block, and the layout can only lay a translation out inside the bubble's own
     * box — handing it the line's box draws the sentence into a strip one line tall, which is a
     * bubble translated in pieces rather than a bubble translated.
     */
    fun fuse(proposals: List<TextProposal>, bubbles: List<RectI>): List<TextProposal> {
        val kept = ArrayList<TextProposal>(proposals.size)
        for (proposal in proposals.filter { it.isTurned }.sortedByDescending { it.box.area }) {
            if (kept.any { sameSpot(it.box, proposal.box) }) continue
            kept += proposal
        }
        val level = ArrayList<TextProposal>()
        for (proposal in proposals) {
            if (proposal.isTurned) continue
            if (kept.any { covers(it.box, proposal.box) }) continue
            val bubble = bubbles.firstOrNull { candidate -> covers(candidate, proposal.box) }
            level += proposal.copy(bubble = proposal.bubble ?: bubble)
        }
        kept += mergeLevel(level)
        return kept
    }

    /**
     * Merges level proposals that describe the same place, keeping whichever bubble was attached:
     * a line that already belongs to a bubble stays with it however its box grows.
     */
    private fun mergeLevel(proposals: List<TextProposal>): List<TextProposal> {
        val merged = ArrayList<TextProposal>(proposals.size)
        for (proposal in proposals) {
            var current = proposal
            var index = merged.size - 1
            while (index >= 0) {
                val other = merged[index]
                val shared = current.box.intersection(other.box)?.area ?: 0L
                val smaller = minOf(current.box.area, other.box.area).coerceAtLeast(1L)
                if (shared > 0L && shared.toFloat() / smaller.toFloat() >= 0.35f) {
                    current = current.copy(
                        box = current.box.union(other.box),
                        bubble = current.bubble ?: other.bubble,
                    )
                    merged.removeAt(index)
                }
                index--
            }
            merged += current
        }
        return merged
    }

    /** True when the two boxes describe the same lettering seen twice. */
    private fun sameSpot(a: RectI, b: RectI): Boolean {
        val shared = a.intersection(b)?.area ?: return false
        val smaller = minOf(a.area, b.area).coerceAtLeast(1L)
        return shared.toFloat() / smaller.toFloat() >= 0.55f
    }

    /** True when [inner] sits mostly inside [outer]. */
    private fun covers(outer: RectI, inner: RectI): Boolean {
        val shared = outer.intersection(inner)?.area ?: return false
        val area = inner.area.coerceAtLeast(1L)
        return shared.toFloat() / area.toFloat() >= 0.6f
    }
}
