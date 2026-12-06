package com.manhwatranslate.web

/**
 * The order a scan's strips enter the pipeline. A chapter page usually holds the whole episode at
 * once, and the first thing the reader wants is the strip already on screen; DOM order is only a
 * proxy for that because sites insert lazy strips, virtualize rows and append banners. The strip
 * in view therefore goes first, then the ones below it from the nearest down, and everything the
 * reader has already scrolled past waits for the end.
 */
object PageQueue {

    fun order(images: List<PageImage>): List<PageImage> =
        images.sortedWith(
            compareBy<PageImage> { rank(it) }
                .thenBy { it.index },
        )

    /**
     * Smaller is sooner. A visible strip ranks below every off-screen one; then come strips below
     * the viewport in reading order, and last the strips above it.
     */
    private fun rank(image: PageImage): Long = when {
        image.visible -> image.top.toLong()
        image.top >= 0 -> VISIBLE_BASE + image.top
        else -> ABOVE_BASE + image.top
    }

    private const val VISIBLE_BASE = 1_000_000L
    private const val ABOVE_BASE = 2_000_000L
}
