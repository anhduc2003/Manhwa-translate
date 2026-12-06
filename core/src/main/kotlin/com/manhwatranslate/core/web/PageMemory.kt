package com.manhwatranslate.core.web

/**
 * How much memory the web reader lets page work hold at once.
 *
 * A page is counted as the pixel buffers the pipeline keeps alive, not as the compressed image it
 * was decoded from. Reading a strip holds the decoded page, its erased copy, the slice being read,
 * that slice's erased copy and the buffer being rendered — and, while a band is being erased, the
 * mask and tile buffers built over it. Measured on a 8.5 MP webtoon strip, one page peaks at about
 * 32 bytes per pixel of used heap, [READING_COPIES] ARGB buffers of it live and the rest garbage a
 * decode leaves behind between collections.
 *
 * Counting megabytes rather than megapixels is what keeps a phone from starting five strips at
 * once: 8.5 MP sounds small next to a 512 MB heap, and one strip costs 260 MB of it. The reader
 * used to admit pages by megapixel count and was killed mid-chapter for it.
 */
object PageMemory {

    /** One ARGB_8888 pixel, the format every buffer in the pipeline shares. */
    const val BYTES_PER_PIXEL = 4L

    /**
     * ARGB buffers one page holds while it is decoded, read, erased and rendered: the page, its
     * erased copy, the buffer being rendered, the slice being read, that slice's erased copy and
     * one more for the mask and tile buffers a band builds.
     */
    const val READING_COPIES = 6L

    /** Buffers one page still holds while its translation waits for the network. */
    const val WAITING_COPIES = 3L

    /**
     * Share of the heap page work may take. The rest belongs to the WebView, the translated pages
     * kept for it, and the app itself.
     */
    const val HEAP_SHARE_PERCENT = 30L

    /**
     * Share of the heap the translated pages kept for the WebView may take, capped at
     * [MAX_CACHE_MB]: a chapter of twenty strips is 30–60 MB of JPEG after rendering.
     */
    const val CACHE_HEAP_SHARE_PERCENT = 12L
    const val MAX_CACHE_MB = 64

    const val MIN_BUDGET_MB = 48
    const val MIN_PAGE_PIXELS = 1_200_000

    /** Share of the heap kept free for the next WebView page, the cache and the rest of the app. */
    const val LIVE_RESERVE_PERCENT = 20L

    private const val MB = 1024L * 1024L

    /** What one page of [pixels] costs while it is being read. */
    fun readingMb(pixels: Int): Int = buffersMb(pixels, READING_COPIES)

    /** What one page of [pixels] still costs while its translation is on the network. */
    fun waitingMb(pixels: Int): Int = buffersMb(pixels, WAITING_COPIES)

    /**
     * The budget page work runs under: the policy's own limit, cut to the share of this device's
     * heap that page buffers may take.
     */
    fun budgetMb(policyMb: Int, heapBytes: Long): Int =
        minOf(policyMb, shareMb(heapBytes, HEAP_SHARE_PERCENT)).coerceAtLeast(MIN_BUDGET_MB)

    /**
     * The budget for the next page after looking at the heap that is actually free, not only its
     * ceiling. WebView pages and the translated-image cache sit outside the page budget, so a
     * fixed 30% can still be too much when the reader has been open for a while. A reserve is
     * kept for the next WebView decode and the app; pages wait or decode smaller instead of
     * running the process out of memory.
     */
    fun liveBudgetMb(policyMb: Int, heapBytes: Long, usedBytes: Long): Int {
        val freeMb = ((heapBytes - usedBytes).coerceAtLeast(0L)) / MB
        val reserveMb = (heapBytes.coerceAtLeast(0L) / MB * LIVE_RESERVE_PERCENT / 100)
            .coerceAtLeast(MIN_BUDGET_MB.toLong())
        val available = (freeMb - reserveMb).coerceAtLeast(MIN_BUDGET_MB.toLong()).toInt()
        return minOf(policyMb, available).coerceAtLeast(MIN_BUDGET_MB)
    }

    /**
     * The pixel count one page may be decoded at, so that a single page always fits [budgetMb] and
     * the caps the caller already applies (the setting, the policy, the reader's own ceiling) all
     * still hold.
     */
    fun pagePixels(caps: Int, budgetMb: Int): Int {
        val budgetPixels = budgetMb.coerceAtLeast(1).toLong() * MB /
            (BYTES_PER_PIXEL * READING_COPIES)
        return minOf(caps.toLong(), budgetPixels).toInt().coerceAtLeast(MIN_PAGE_PIXELS)
    }

    /** JPEG bytes of translated pages the reader may keep for the WebView. */
    fun cacheMb(heapBytes: Long): Int =
        minOf(MAX_CACHE_MB.toLong(), heapBytes.coerceAtLeast(0) * CACHE_HEAP_SHARE_PERCENT / 100 / MB)
            .toInt()
            .coerceAtLeast(8)

    private fun buffersMb(pixels: Int, copies: Long): Int {
        val bytes = pixels.coerceAtLeast(1).toLong() * BYTES_PER_PIXEL * copies
        return ((bytes + MB - 1) / MB).toInt().coerceAtLeast(1)
    }

    private fun shareMb(heapBytes: Long, percent: Long): Int =
        (heapBytes.coerceAtLeast(0) * percent / 100 / MB).toInt()
}
