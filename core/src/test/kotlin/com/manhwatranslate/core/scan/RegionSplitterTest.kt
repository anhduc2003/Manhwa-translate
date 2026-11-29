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

    private fun region(vararg lines: TextLine): TextRegion {
        val box = lines.map { it.box }.reduce { left, right -> left.union(right) }
        return TextRegion(
            id = 0,
            box = box,
            lines = lines.toList(),
            text = lines.joinToString(" ") { it.text },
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

    @Test
    fun `outer note touching a curved bubble top border is split from inner dialogue`() {
        val image = page(600, 500)
        // Curved oval bubble centered at (300, 270), radii (150, 90).
        for (deg in 0 until 3600) {
            val rad = Math.toRadians(deg / 10.0)
            val cx = (300 + 150 * kotlin.math.cos(rad)).toInt()
            val cy = (270 + 90 * kotlin.math.sin(rad)).toInt()
            for (dy in -1..1) for (dx in -1..1) {
                image.set(cx + dx, cy + dy, ink)
            }
        }
        val merged = region(
            line(90, 155, 290, 190, "Yeah, right~ hehe"),
            line(195, 195, 405, 230, "...WERE YOU ACTING?"),
            line(185, 236, 415, 270, "YOU WERE THE SAME AS USUAL."),
        )
        val split = RegionSplitter.split(image, listOf(merged))
        assertEquals(2, split.size, "outer curved note should split from inside bubble: $split")
        assertEquals("Yeah, right~ hehe", split[0].text)
        assertEquals("...WERE YOU ACTING? YOU WERE THE SAME AS USUAL.", split[1].text)
    }

    @Test
    fun `side-by-side outer note at bubble corner splits cleanly without interleaving`() {
        val image = page(600, 500)
        // Grey artwork behind outer bottom-right note.
        for (y in 210 until 350) {
            for (x in 310 until 540) image.set(x, y, Colors.opaque(140, 136, 132))
        }
        // White speech bubble oval centered at (210, 200), radii (120, 75).
        for (deg in 0 until 3600) {
            val rad = Math.toRadians(deg / 10.0)
            val cx = (210 + 120 * kotlin.math.cos(rad)).toInt()
            val cy = (200 + 75 * kotlin.math.sin(rad)).toInt()
            for (dy in -1..1) for (dx in -1..1) {
                image.set(cx + dx, cy + dy, ink)
            }
        }
        val merged = region(
            line(130, 150, 290, 182, "THAT WAS INSANE,"),
            line(135, 188, 285, 220, "IT~ HEHE"),
            line(320, 212, 460, 240, "I surprised"),
            line(320, 244, 470, 272, "you, didn't I?"),
        )
        val split = RegionSplitter.split(image, listOf(merged))
        assertEquals(2, split.size, "side-by-side outer note should split into its own region: $split")
        assertEquals("THAT WAS INSANE, IT~ HEHE", split[0].text)
        assertEquals("I surprised you, didn't I?", split[1].text)
    }

    @Test
    fun `thin 1px grey oval arc touching a dark panel border still splits outer note cleanly`() {
        val image = page(600, 500)
        val greyBorder = Colors.opaque(115, 115, 115)
        // Thin 1px antialiased oval centered at (300, 270), radii (150, 90), touching a dark panel below.
        for (deg in 0 until 3600) {
            val rad = Math.toRadians(deg / 10.0)
            val cx = (300 + 150 * kotlin.math.cos(rad)).toInt()
            val cy = (270 + 90 * kotlin.math.sin(rad)).toInt()
            image.set(cx, cy, greyBorder)
        }
        // Dark panel interior and horizontal border touching bottom half of the bubble.
        for (y in 280 until 500) {
            for (x in 0 until 600) {
                val dist = kotlin.math.hypot((x - 300) / 150.0, (y - 270) / 90.0)
                if (dist > 1.0) image.set(x, y, Colors.opaque(70, 72, 78))
            }
        }
        val merged = region(
            line(90, 155, 290, 190, "Yeah, right~ hehe"),
            line(195, 195, 405, 230, "...WERE YOU ACTING?"),
            line(185, 236, 415, 270, "YOU WERE THE SAME AS USUAL."),
        )
        val split = RegionSplitter.split(image, listOf(merged))
        assertEquals(2, split.size, "1px grey oval touching dark panel should split outer note: $split")
    }

    @Test
    fun `horizontal and diagonal ridge separates bubble from outer note even when border touches complex dark artwork`() {
        val image = page(600, 500)
        // Paint messy dark artwork (many runs per row) connected straight into the bottom of a speech bubble!
        for (y in 240 until 450) {
            for (x in 150 until 480) {
                if ((x + y) % 5 < 2) image.set(x, y, ink)
            }
        }
        // Clear white interior for bubble on top-left and light grey wall behind outer note on bottom-right.
        for (y in 120 until 290) {
            for (x in 100 until 320) {
                val d = kotlin.math.hypot((x - 210) / 110.0, (y - 205) / 85.0)
                if (d < 0.96) image.set(x, y, paper)
                else if (d <= 1.03) image.set(x, y, ink)
            }
        }
        val boxInner = RectI(135, 190, 285, 225)
        val boxOuter = RectI(322, 200, 440, 232)
        assertEquals(true, BubbleBoundary.separated(image, boxInner, boxOuter, 25))
    }

    @Test
    fun `tightly stacked bold lines inside one white bubble are never falsely split`() {
        val image = page(500, 400)
        // Paint thick horizontal ink bars filling the bottoms/tops of two normal lines inside one bubble.
        for (y in 120 until 148) {
            for (x in 120 until 320 step 8) {
                for (dx in 0 until 5) image.set(x + dx, y, ink)
            }
        }
        for (y in 154 until 182) {
            for (x in 120 until 320 step 8) {
                for (dx in 0 until 5) image.set(x + dx, y, ink)
            }
        }
        val stacked = region(
            line(120, 120, 320, 148, "THAT WAS"),
            line(120, 154, 320, 182, "INSANE, WASN'T"),
        )
        val split = RegionSplitter.split(image, listOf(stacked))
        assertEquals(1, split.size, "normal lines inside one white bubble must stay together")
    }
}
