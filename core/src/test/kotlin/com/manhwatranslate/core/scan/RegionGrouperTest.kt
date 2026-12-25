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
    fun `a panel cut keeps two bubbles in different rows apart`() {
        val image = whitePage()
        val upper = block(RectI(100, 80, 140, 300), "ファルムス")
        val lower = block(RectI(100, 500, 140, 800), "アンタ等")
        val grouped = RegionGrouper.group(
            image,
            listOf(upper, lower),
            RegionGrouper.Options(verticalColumns = true, horizontalCuts = listOf(480)),
        )
        assertEquals(2, grouped.size, grouped.joinToString())
    }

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
    fun `a bubble with wide leading joins into one region`() {
        val image = whitePage()
        // Leading of 28px above 30px lettering is 0.93x the line height: the usual manhwa bubble
        // is set looser than the 0.9x the grouper used to accept, so one bubble arrived as one
        // block per line and every line was translated as a sentence of its own.
        val upper = block(RectI(80, 100, 300, 130), "TOI DA KHONG")
        val lower = block(RectI(60, 158, 320, 188), "NGHI RANG BUOC")
        val grouped = RegionGrouper.group(image, listOf(upper, lower))
        assertEquals(1, grouped.size, "wide leading split one bubble: ${grouped.size}")
        assertEquals("TOI DA KHONG NGHI RANG BUOC", grouped.first().text)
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
    fun `a touching word fragment on the same row joins its line`() {
        val image = whitePage()
        val line = block(RectI(80, 100, 300, 130), "TOI DA KHONG", 0)
        val fragment = block(RectI(300, 100, 340, 130), "NGHI", 1)
        val grouped = RegionGrouper.group(image, listOf(line, fragment))
        assertEquals(1, grouped.size, grouped.joinToString())
        assertEquals("TOI DA KHONG NGHI", grouped.first().text)
    }

    @Test
    fun `a numeric fragment is not folded into the dialogue`() {
        val image = whitePage()
        val line = block(RectI(80, 100, 300, 130), "MY PEACEFUL DAYS", 0)
        val number = block(RectI(300, 100, 330, 130), "7006", 1)
        val grouped = RegionGrouper.group(image, listOf(line, number))
        assertEquals(2, grouped.size, grouped.joinToString())
    }

    @Test
    fun `a word already inside a multi-line block is dropped`() {
        val image = whitePage()
        val block = TextRegion(
            id = 0,
            box = RectI(80, 100, 320, 190),
            lines = listOf(
                TextLine(RectI(80, 100, 320, 130), "STILL, IF I CUT IN"),
                TextLine(RectI(80, 138, 320, 168), "ALL OF A SUDDEN"),
            ),
            text = "STILL, IF I CUT IN ALL OF A SUDDEN",
        )
        val duplicate = block(RectI(90, 102, 150, 128), "STILL", 1)
        val grouped = RegionGrouper.group(image, listOf(block, duplicate))
        assertEquals(1, grouped.size, grouped.joinToString())
        assertEquals("STILL, IF I CUT IN ALL OF A SUDDEN", grouped.first().text)
    }

    @Test
    fun `a contained word fragment joins its line in reading order`() {
        val image = whitePage()
        val block = TextRegion(
            id = 0,
            box = RectI(80, 100, 300, 190),
            lines = listOf(
                TextLine(RectI(80, 100, 300, 130), "EVEN IF YOU SAY THAT"),
                TextLine(RectI(80, 138, 280, 168), "ISN'T THAT CRAZY"),
                TextLine(RectI(80, 176, 300, 190), "DO WHEN YOU WERE SOBER?"),
            ),
            text = "EVEN IF YOU SAY THAT ISN'T THAT CRAZY DO WHEN YOU WERE SOBER?",
        )
        val fragment = block(RectI(280, 138, 320, 168), "TO", 1)
        val grouped = RegionGrouper.group(image, listOf(block, fragment))
        assertEquals(1, grouped.size, grouped.joinToString())
        assertEquals(
            "EVEN IF YOU SAY THAT ISN'T THAT CRAZY TO DO WHEN YOU WERE SOBER?",
            grouped.first().text,
        )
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
    fun `accented capitals whose ink reaches the gap still join`() {
        val image = whitePage()
        // Spanish lettering is set in all caps, and its accents (Á, É, Í, Ó, Ú, Ñ) and the tail of
        // Q reach past a tight detector box into the gap. A few percent of ink made the band look
        // like artwork, so one bubble became one region per line and every line was translated as
        // a sentence of its own.
        for (y in 130..143) {
            for (x in 80 until 300 step 9) {
                if ((x + y) % 2 == 0) image.set(x, y, Colors.opaque(35, 35, 35))
            }
        }
        val upper = block(RectI(80, 100, 300, 130), "AUN ASÍ, CON ESTE")
        val lower = block(RectI(80, 144, 300, 174), "TALENTO Y UN BUEN")

        val grouped = RegionGrouper.group(image, listOf(upper, lower))

        assertEquals(1, grouped.size, "accent ink in the gap split one bubble into fragments")
        assertEquals("AUN ASÍ, CON ESTE TALENTO Y UN BUEN", grouped.first().text)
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
    fun `a display-size sound effect stays out of the dialogue region`() {
        val image = whitePage()
        val first = block(RectI(80, 100, 300, 124), "TOI DA")
        val second = block(RectI(80, 130, 300, 154), "KHONG")
        val sfx = block(RectI(220, 180, 360, 260), "BAM")

        val grouped = RegionGrouper.group(image, listOf(first, second, sfx))

        assertEquals(2, grouped.size, "the sound effect was folded into the dialogue: ${grouped.map { it.text }}")
        val dialogue = grouped.first { it.box.height < 60 }
        assertEquals("TOI DA KHONG", dialogue.text)
        assertEquals("BAM", grouped.first { it.box.height >= 60 }.text)
    }

    @Test
    fun `manhwa mode keeps side by side columns apart`() {
        val image = whitePage()
        val left = block(RectI(240, 120, 270, 300), "い")
        val right = block(RectI(284, 120, 314, 300), "あ")
        val grouped = RegionGrouper.group(
            image,
            listOf(left, right),
            RegionGrouper.Options(verticalColumns = false),
        )
        assertEquals(2, grouped.size)
    }

    @Test
    fun `japanese columns are joined from right to left`() {
        val image = whitePage()
        val left = block(RectI(240, 120, 270, 300), "い")
        val right = block(RectI(284, 120, 314, 300), "あ")
        val grouped = RegionGrouper.group(image, listOf(left, right))
        assertEquals(1, grouped.size)
        assertEquals("あい", grouped.first().text)
        assertEquals(RectI(240, 120, 314, 300), grouped.first().box)
    }

    @Test
    fun `a thin bubble wall between two blocks keeps them apart`() {
        val image = whitePage()
        // Two stacked bubbles leave their outlines in the gap. A curved outline covers only part
        // of the gap's width on any one row, so counting dark pixels let the pair through as
        // "paper with a few stray pixels" and both bubbles became one translated sentence.
        for (y in 137..138) for (x in 80 until 212) image.set(x, y, Colors.opaque(20, 20, 20))
        val upper = block(RectI(80, 100, 300, 130), "I CAN'T")
        val lower = block(RectI(80, 148, 300, 178), "HAVE MY STUDENT")

        val grouped = RegionGrouper.group(image, listOf(upper, lower))

        assertEquals(2, grouped.size, "a bubble wall in the gap was ignored")
    }

    @Test
    fun `a line on artwork does not join a bubble line across a flat band`() {
        val image = whitePage()
        for (y in 130 until 150) {
            for (x in 0 until image.width) image.set(x, y, Colors.opaque(128, 128, 128))
        }
        for (y in 150 until 200) {
            for (x in 0 until image.width) image.set(x, y, Colors.opaque(0, 0, 0))
        }
        val upper = block(RectI(80, 100, 300, 130), "DAD SAID THAT")
        val lower = block(RectI(80, 160, 300, 190), "WHY ARE THEY LAUGHING")
        val grouped = RegionGrouper.group(image, listOf(upper, lower))
        assertEquals(2, grouped.size, grouped.joinToString())
    }
}
