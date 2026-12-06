package com.manhwatranslate.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PageQueueTest {

    private fun page(index: Int, top: Int, visible: Boolean = false) =
        PageImage(index = index, src = "https://cdn/$index.jpg", width = 800, height = 1200, top = top, visible = visible)

    @Test
    fun `the strip in view is translated before the rest of the chapter`() {
        val ordered = PageQueue.order(
            listOf(
                page(0, top = 0),
                page(1, top = 1200),
                page(2, top = -600, visible = true),
                page(3, top = 2400),
            ),
        )
        assertEquals(listOf(2, 0, 1, 3), ordered.map { it.index })
    }

    @Test
    fun `off-screen strips below the viewport keep reading order`() {
        val ordered = PageQueue.order(
            listOf(page(5, top = 4800), page(4, top = 3600), page(3, top = 2400)),
        )
        assertEquals(listOf(3, 4, 5), ordered.map { it.index })
    }

    @Test
    fun `strips scrolled past wait for the end`() {
        val ordered = PageQueue.order(
            listOf(
                page(0, top = -2400),
                page(1, top = 1200),
                page(2, top = -1200, visible = true),
            ),
        )
        assertEquals(listOf(2, 1, 0), ordered.map { it.index })
    }

    @Test
    fun `an empty scan stays empty`() {
        assertEquals(emptyList<Int>(), PageQueue.order(emptyList()).map { it.index })
    }
}
