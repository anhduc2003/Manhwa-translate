package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RegionSplitterTest {

    private val paper = Colors.opaque(252, 252, 252)
    private val ink = Colors.opaque(20, 20, 20)

    private fun line(left: Int, top: Int, right: Int, bottom: Int, text: String) =
        TextLine(RectI(left, top, right, bottom), text)

    private fun region(
        vararg lines: TextLine,
        rotationDegrees: Float = 0f,
        uprightWidthPx: Int = 0,
        uprightHeightPx: Int = 0,
    ): TextRegion {
        val box = lines.map { it.box }.reduce { left, right -> left.union(right) }
        return TextRegion(
            id = 0,
            box = box,
            lines = lines.toList(),
            text = lines.joinToString(" ") { it.text },
            rotationDegrees = rotationDegrees,
            uprightWidthPx = uprightWidthPx,
            uprightHeightPx = uprightHeightPx,
        )
    }

    private fun page(width: Int = 1080, height: Int = 2050): ArgbImage =
        ArgbImage.filled(width, height, paper)

    /** Draws a bubble outline: a horizontal stroke across [left]..[right] at [y]. */
    private fun ArgbImage.outline(left: Int, right: Int, y: Int, thickness: Int = 3) {
        for (row in y until y + thickness) {
            for (x in left until right) set(x, row, ink)
        }
    }

    /**
     * The page the user reported: a big bubble with four lines and a small bubble just below it,
     * read as one six-line block. The two bubbles sit 156px apart on a page whose lines are 52px
     * tall, while the lines inside each bubble are 5-8px apart.
     */
    @Test
    fun `the reported double bubble is cut into two regions`() {
        val double = region(
            line(381, 856, 563, 910, "I CAN'T"),
            line(236, 915, 712, 970, "HAVE MY STUDENT"),
            line(254, 976, 697, 1027, "GETTING HIMSELF"),
            line(286, 1034, 658, 1085, "INTO TROUBLE."),
            line(572, 1241, 822, 1293, "DON'T YOU"),
            line(573, 1301, 825, 1350, "THINK SO?"),
        )
        val split = RegionSplitter.split(page(), listOf(double))
        assertEquals(2, split.size)
        assertEquals("I CAN'T HAVE MY STUDENT GETTING HIMSELF INTO TROUBLE.", split[0].text)
        assertEquals("DON'T YOU THINK SO?", split[1].text)
        assertEquals(RectI(236, 856, 712, 1085), split[0].box)
        assertEquals(RectI(572, 1241, 825, 1350), split[1].box)
    }

    /** A panel border with no stroke in the gap: the ground jumps from white page to shaded panel. */
    @Test
    fun `lines are cut where the page turns into a shaded panel`() {
        val image = page()
        for (y in 44 until 100) {
            for (x in 0 until 1080) image.set(x, y, Colors.opaque(150, 130, 135))
        }
        val double = region(
            line(96, 20, 404, 40, "ABOVE"),
            line(96, 48, 404, 68, "BELOW"),
        )
        assertEquals(2, RegionSplitter.split(image, listOf(double)).size)
    }

    /** Two bubbles that touch, so the gap alone cannot separate them: the edge in the band does. */
    @Test
    fun `bubbles that touch are cut at the edge between them`() {
        val image = page()
        image.outline(210, 720, 300)
        val double = region(
            line(210, 120, 700, 168, "I CAN'T"),
            line(210, 178, 706, 226, "HAVE MY STUDENT"),
            line(254, 236, 700, 284, "GETTING HIMSELF"),
            line(287, 292, 660, 300, "INTO TROUBLE."),
            line(572, 320, 820, 368, "DON'T YOU"),
            line(572, 378, 820, 426, "THINK SO?"),
        )
        val split = RegionSplitter.split(image, listOf(double))
        assertEquals(2, split.size)
        assertEquals("I CAN'T HAVE MY STUDENT GETTING HIMSELF INTO TROUBLE.", split[0].text)
        assertEquals("DON'T YOU THINK SO?", split[1].text)
    }

    @Test
    fun `wide leading inside one bubble does not cut it`() {
        // 28px of leading above 30px lettering is 0.93x the line height. The splitter used to cut
        // it because its threshold (0.85) was below the grouper's, so a bubble the grouper had
        // just put back together was sliced into one region per line.
        val single = region(
            line(96, 120, 404, 150, "TOI DA KHONG"),
            line(96, 178, 404, 208, "NGHI BUOC"),
        )
        val split = RegionSplitter.split(page(), listOf(single))
        assertEquals(1, split.size, "0.93x leading was cut: ${split.map { it.text }}")
    }

    @Test
    fun `lines of a single bubble stay together`() {
        val single = region(
            line(96, 120, 404, 152, "TOI DA KHONG"),
            line(96, 158, 404, 190, "NGHI BUOC"),
            line(96, 196, 396, 228, "BUOC DI"),
        )
        val split = RegionSplitter.split(page(), listOf(single))
        assertEquals(1, split.size)
        assertEquals(3, split.first().lines.size)
    }

    @Test
    fun `a region with one line is left alone`() {
        val one = region(line(96, 120, 404, 160, "MOT DONG"))
        assertEquals(1, RegionSplitter.split(page(), listOf(one)).size)
    }

    @Test
    fun `a wide gap starts a new bubble even without an outline`() {
        val wide = region(
            line(96, 120, 404, 160, "MOT"),
            line(96, 340, 404, 380, "HAI"),
        )
        val split = RegionSplitter.split(page(), listOf(wide))
        assertEquals(2, split.size)
        assertEquals(listOf("MOT", "HAI"), split.map { it.text })
    }

    @Test
    fun `lettering on dark artwork is not split`() {
        val image = ArgbImage.filled(1080, 2050, Colors.opaque(18, 18, 22))
        val caption = region(
            line(96, 120, 404, 160, "ON THAT DAY"),
            line(96, 172, 404, 212, "A THOUGHT"),
        )
        assertEquals(1, RegionSplitter.split(image, listOf(caption)).size)
    }

    @Test
    fun `three stacked bubbles are cut into three regions`() {
        val image = page()
        image.outline(96, 404, 196)
        image.outline(96, 404, 272)
        val triple = region(
            line(96, 120, 404, 196, "MOT"),
            line(96, 208, 404, 272, "HAI"),
            line(96, 284, 404, 348, "BA"),
        )
        val split = RegionSplitter.split(image, listOf(triple))
        assertEquals(3, split.size)
        assertTrue(split.all { it.lines.size == 1 })
        assertEquals(listOf("MOT", "HAI", "BA"), split.map { it.text })
    }

    /** Lines whose boxes sit outside the region's box cannot be trusted against the image. */
    @Test
    fun `lines that do not fit their region box are left alone`() {
        val lines = arrayOf(
            line(96, 120, 404, 160, "MOT"),
            line(96, 340, 404, 380, "HAI"),
        )
        val mismatched = TextRegion(
            id = 0,
            box = RectI(0, 0, 200, 200),
            lines = lines.toList(),
            text = "MOT HAI",
        )
        assertEquals(1, RegionSplitter.split(page(), listOf(mismatched)).size)
    }

    @Test
    fun `stacked dark UI frames separated by a glowing border are split`() {
        val image = ArgbImage.filled(1080, 600, Colors.opaque(14, 38, 96))
        // Bright cyan frame border between two dark blue status lines.
        for (row in 210 until 214) {
            for (x in 150 until 900) image.set(x, row, Colors.opaque(90, 215, 255))
        }
        val stacked = region(
            line(180, 150, 860, 198, "[SKILL: SPRINT WAS ACTIVATED.]"),
            line(180, 224, 860, 272, "[YOUR MOVEMENT WILL INCREASE BY 30%.]"),
        )
        val split = RegionSplitter.split(image, listOf(stacked))
        assertEquals(2, split.size, "dark UI frames should split at the glowing divider")
    }

    /**
     * Japanese columns sit side by side, so their boxes share a top and a bottom. The stacked
     * bubble splitter would see a meaningless negative gap and could still cut on paper colour,
     * leaving one column of the sentence translated on its own.
     */
    @Test
    fun `parallel Japanese columns stay in one region`() {
        val columns = region(
            line(300, 140, 326, 420, "なにか"),
            line(270, 138, 296, 424, "あったの"),
            line(240, 142, 266, 418, "アンタ"),
        )
        assertEquals(1, RegionSplitter.split(page(), listOf(columns)).size)
    }

    @Test
    fun `a split turned region gets its own upright size, not the merged one`() {
        val turned = region(
            line(96, 120, 404, 160, "MOT"),
            line(96, 340, 404, 380, "HAI"),
            rotationDegrees = -10f,
            uprightWidthPx = 900,
            uprightHeightPx = 700,
        )
        val split = RegionSplitter.split(page(), listOf(turned))
        assertEquals(2, split.size)
        split.forEach {
            assertEquals(it.box.width, it.uprightWidthPx)
            assertEquals(it.box.height, it.uprightHeightPx)
        }
    }

    @Test
    fun `sparse ink in the gap does not cut one bubble`() {
        val image = page()
        // Accents and the tails of tall capitals reach into the gap of tightly set lettering. They
        // are not a bubble wall: a wall is a stroke that runs across the gap, not a dotted row.
        for (y in 168..171) {
            for (x in 96 until 404 step 2) image.set(x, y, ink)
        }
        val single = region(
            line(96, 120, 404, 164, "AUN ASÍ"),
            line(96, 178, 404, 222, "CON ESTE"),
        )

        assertEquals(1, RegionSplitter.split(image, listOf(single)).size)
    }

    @Test
    fun `display title lines on a painted gradient stay one region`() {
        // A chapter title sits on a painted gradient whose colour changes from line to line. The
        // shift is the artwork, not a panel border: cutting it split the title into fragments,
        // erased the first two lines with the normal paper model and left their outlines behind.
        val image = ArgbImage(
            720,
            400,
            IntArray(720 * 400) { index ->
                val y = index / 720
                val t = y / 399f
                Colors.opaque(255, (150 + 80 * t).toInt(), (170 + 70 * t).toInt())
            },
        )
        val title = region(
            line(120, 100, 610, 170, "I MIGHT BE THE FIRST"),
            line(80, 178, 640, 248, "GUY TO EVER SLEEP WITH"),
            line(200, 256, 520, 326, "NAYOUNG...?"),
        )
        val split = RegionSplitter.split(image, listOf(title))
        assertEquals(1, split.size, "title lines were split: ${split.map { it.text }}")
        assertEquals("I MIGHT BE THE FIRST GUY TO EVER SLEEP WITH NAYOUNG...?", split[0].text)
    }
}
