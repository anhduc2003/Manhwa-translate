package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RegionGrouperTest {

    private fun whitePage(): ArgbImage = ArgbImage.filled(400, 600, Colors.opaque(252, 252, 252))

    private fun block(box: RectI, text: String, id: Int = 0) = TextRegion(
        id = id,
        box = box,
        lines = listOf(TextLine(box, text)),
        text = text,
    )

    @Test
    fun `two blocks of one bubble become a single region`() {
        val image = whitePage()
        val upper = block(RectI(80, 100, 300, 130), "TOI DA KHONG")
        val lower = block(RectI(60, 138, 320, 168), "NGHI RANG BUOC BUOC")
        val grouped = RegionGrouper.group(image, listOf(upper, lower))
        assertEquals(1, grouped.size)
        assertEquals(RectI(60, 100, 320, 168), grouped.first().box)
        assertEquals("TOI DA KHONG NGHI RANG BUOC BUOC", grouped.first().text)
        assertEquals(2, grouped.first().lines.size)
    }

    @Test
    fun `blocks separated by artwork stay apart`() {
        val image = whitePage()
        for (y in 168 until 200) {
            for (x in 0 until image.width) {
                val shade = if ((x + y) % 12 < 6) 20 else 240
                image.set(x, y, Colors.opaque(shade, shade, shade))
            }
        }
        val upper = block(RectI(80, 100, 300, 130), "TOI DA KHONG")
        val lower = block(RectI(60, 205, 320, 235), "NGHI RANG BUOC BUOC")
        val grouped = RegionGrouper.group(image, listOf(upper, lower))
        assertEquals(2, grouped.size)
    }

    @Test
    fun `side by side bubbles are not merged`() {
        val image = whitePage()
        val left = block(RectI(40, 200, 180, 260), "TRAI")
        val right = block(RectI(220, 200, 360, 260), "PHAI")
        val grouped = RegionGrouper.group(image, listOf(left, right))
        assertEquals(2, grouped.size)
    }

    @Test
    fun `a chain of lines in one bubble collapses to one region`() {
        val image = whitePage()
        val texts = listOf("MOT", "HAI", "BA", "BON")
        val regions = texts.mapIndexed { index, text ->
            val top = 100 + index * 40
            block(RectI(100, top, 300, top + 28), text, index)
        }
        val grouped = RegionGrouper.group(image, regions)
        assertTrue(grouped.size <= 2, "expected the lines to join, got ${grouped.size}")
        assertEquals("MOT HAI BA BON", grouped.first().text)
    }

    @Test
    fun `tight detector boxes whose own ink reaches into the gap still join`() {
        val image = whitePage()
        // The rows hugging each box are the lines' own ink: the descenders and the soft edge below
        // the upper line, the tips of the lower line's ascenders. A hand-drawn box leaves margin
        // enough for that to look like an empty gap; a detector's tight box does not, and on a real
        // page that kept every line of a bubble a separate block.
        for (y in 130..133) for (x in 80 until 300 step 4) image.set(x, y, Colors.opaque(60, 60, 60))
        for (y in 141..144) for (x in 60 until 320 step 4) image.set(x, y, Colors.opaque(60, 60, 60))
        val upper = block(RectI(80, 100, 300, 130), "WITH THIS SORT")
        val lower = block(RectI(60, 145, 320, 175), "OF EXPRESSION ON")

        val grouped = RegionGrouper.group(image, listOf(upper, lower))

        assertEquals(1, grouped.size, "two lines of one bubble were left as separate blocks")
        assertEquals("WITH THIS SORT OF EXPRESSION ON", grouped.first().text)
    }

    @Test
    fun `a bubble edge between two tight boxes still keeps them apart`() {
        val image = whitePage()
        for (y in 130..133) for (x in 80 until 300 step 4) image.set(x, y, Colors.opaque(60, 60, 60))
        for (y in 137..140) for (x in 60 until 320) image.set(x, y, Colors.opaque(20, 20, 20))
        for (y in 141..144) for (x in 60 until 320 step 4) image.set(x, y, Colors.opaque(60, 60, 60))
        val upper = block(RectI(80, 100, 300, 130), "WITH THIS SORT")
        val lower = block(RectI(60, 145, 320, 175), "OF EXPRESSION ON")

        val grouped = RegionGrouper.group(image, listOf(upper, lower))

        assertEquals(2, grouped.size, "a bubble wall in the gap was ignored")
    }

    @Test
    fun `a caption continued over artwork joins its next line`() {
        val image = whitePage()
        // Noisy drawing instead of bubble paper between the two lines.
        for (y in 128 until 142) {
            for (x in 0 until image.width) {
                val shade = if ((x * 7 + y * 3) % 40 < 18) 70 else 190
                image.set(x, y, Colors.opaque(shade, shade, shade))
            }
        }
        val upper = block(RectI(80, 100, 300, 128), "AND HE WANTED TO")
        val lower = block(RectI(78, 142, 306, 170), "TEST HIS NEW TECHNIQUE")

        val grouped = RegionGrouper.group(image, listOf(upper, lower))

        assertEquals(1, grouped.size, "a sentence broken over artwork stayed two fragments")
        assertEquals("AND HE WANTED TO TEST HIS NEW TECHNIQUE", grouped.first().text)
    }

    @Test
    fun `two finished sentences over artwork stay apart`() {
        val image = whitePage()
        for (y in 128 until 142) {
            for (x in 0 until image.width) {
                val shade = if ((x * 7 + y * 3) % 40 < 18) 70 else 190
                image.set(x, y, Colors.opaque(shade, shade, shade))
            }
        }
        val upper = block(RectI(80, 100, 300, 128), "I AM FINE.")
        val lower = block(RectI(78, 142, 306, 170), "LET US GO.")

        val grouped = RegionGrouper.group(image, listOf(upper, lower))

        assertEquals(2, grouped.size)
    }

    @Test
    fun `slanted and level bubbles next to each other stay apart`() {
        val image = whitePage()
        val slanted = block(RectI(60, 100, 220, 150), "THEN FASTER...").copy(rotationDegrees = -20f)
        val level = block(RectI(100, 165, 320, 220), "I HAVE TO CLOSE THE DISTANCE")
        val grouped = RegionGrouper.group(image, listOf(slanted, level))
        assertEquals(2, grouped.size, "slanted bubble must not merge with level bubble")
    }
}
