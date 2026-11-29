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
    fun `slanted and level bubbles next to each other stay apart`() {
        val image = whitePage()
        val slanted = block(RectI(60, 100, 220, 150), "THEN FASTER...").copy(rotationDegrees = -20f)
        val level = block(RectI(100, 165, 320, 220), "I HAVE TO CLOSE THE DISTANCE")
        val grouped = RegionGrouper.group(image, listOf(slanted, level))
        assertEquals(2, grouped.size, "slanted bubble must not merge with level bubble")
    }

    @Test
    fun `outer note beside a curved speech bubble border never merges with inner dialogue`() {
        val image = whitePage()
        // Draw an oval speech bubble centered at (200, 260), radii (120, 80).
        for (deg in 0 until 3600) {
            val rad = Math.toRadians(deg / 10.0)
            val cx = (200 + 120 * kotlin.math.cos(rad)).toInt()
            val cy = (260 + 80 * kotlin.math.sin(rad)).toInt()
            for (dy in -1..1) for (dx in -1..1) {
                image.set(cx + dx, cy + dy, Colors.opaque(15, 15, 15))
            }
        }
        val outerNote = block(RectI(40, 155, 195, 190), "Yeah, right~ hehe")
        val innerDialogue = block(RectI(115, 192, 285, 222), "...WERE YOU ACTING?")
        val grouped = RegionGrouper.group(image, listOf(outerNote, innerDialogue))
        assertEquals(2, grouped.size, "outer note across curved oval border must stay separate")
    }

    @Test
    fun `outer note on darker artwork near bubble corner never merges with white bubble dialogue`() {
        val image = whitePage()
        for (y in 230 until 400) {
            for (x in 220 until 390) image.set(x, y, Colors.opaque(135, 130, 125))
        }
        val bubbleLine = block(RectI(80, 210, 210, 245), "IT~ HEHE")
        val outsideNote = block(RectI(200, 238, 340, 272), "I surprised you, didn't I?")
        val grouped = RegionGrouper.group(image, listOf(bubbleLine, outsideNote))
        assertEquals(2, grouped.size, "outer note on darker artwork must stay separate from white bubble")
    }
}
