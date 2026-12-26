package com.manhwatranslate.core.scan

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class SfxFilterTest {

    private fun bubblePage(): Pair<ArgbImage, TextRegion> {
        val image = ArgbImage.filled(1000, 600, Colors.opaque(245, 245, 245))
        for (y in 200 until 500) {
            for (x in 200 until 800) image.set(x, y, Colors.opaque(255, 255, 255))
        }
        for (y in 330 until 366) {
            for (x in 300 until 700) image.set(x, y, Colors.opaque(20, 20, 20))
        }
        val box = RectI(298, 328, 702, 368)
        return image to TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "I never thought it would end")),
            text = "I never thought it would end",
        )
    }

    private fun artworkPage(): Pair<ArgbImage, TextRegion> {
        val random = Random(5)
        val image = ArgbImage(1000, 600, IntArray(1000 * 600) { _ ->
            val shade = 40 + random.nextInt(140)
            Colors.opaque(shade, shade, shade)
        })
        val box = RectI(300, 220, 700, 320)
        return image to TextRegion(
            id = 1,
            box = box,
            lines = listOf(TextLine(box, "CRASH")),
            text = "CRASH!",
        )
    }

    @Test
    fun `dialogue inside a white bubble is kept`() {
        val (image, region) = bubblePage()
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)
        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `big display letters on busy artwork are treated as a sound effect`() {
        val (image, region) = artworkPage()
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)
        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a two word line on artwork is dialogue, not a sound effect`() {
        // High contrast artwork: the rule for a sound effect is a busy surround, and real splash
        // pages are exactly this busy around a shout balloon.
        val image = ArgbImage(1000, 600, IntArray(1000 * 600) { index ->
            val x = index % 1000
            val y = index / 1000
            if ((x / 6 + y / 6) % 2 == 0) Colors.opaque(10, 10, 10) else Colors.opaque(250, 250, 250)
        })
        // The letters sit on busy artwork, which is how a spiky shout balloon reads from outside
        // the box; two words with a sentence shape are still dialogue.
        val box = RectI(280, 200, 720, 340)
        val region = TextRegion(
            id = 4,
            box = box,
            lines = listOf(
                TextLine(RectI(box.left, 200, box.right, 268), "THEN"),
                TextLine(RectI(box.left, 272, box.right, 340), "FASTER..."),
            ),
            text = "THEN FASTER...",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)

        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a giant white effect on a black panel is kept as artwork`() {
        val image = ArgbImage.filled(1115, 1600, Colors.opaque(10, 10, 10))
        val box = RectI(386, 928, 540, 1174)
        val region = TextRegion(
            id = 8,
            box = box,
            lines = listOf(
                TextLine(RectI(box.left, box.top, box.right, box.centerY), "0"),
                TextLine(RectI(box.left, box.centerY, box.right, box.bottom), "N"),
            ),
            text = "0 N",
        )
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)
        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a small two character bubble shout is dialogue`() {
        val image = ArgbImage.filled(1115, 1600, Colors.opaque(250, 250, 250))
        val box = RectI(283, 611, 322, 678)
        val region = TextRegion(
            id = 9,
            box = box,
            lines = listOf(TextLine(box, "えっ")),
            text = "えっ",
        )
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)
        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    /**
     * KRAKOOM! as the corpus page draws it: 96px lettering turned 12 degrees on a flat glow. The
     * glow is uniform, so the old surround test read it as bubble paper and subtracted the points
     * the size had earned; the reading then came out as dialogue, got erased and redrawn as a
     * translated shout over the artwork.
     */
    @Test
    fun `a display effect drawn on a flat glow is a sound effect`() {
        val image = ArgbImage.filled(900, 1400, Colors.opaque(201, 129, 54))
        // The axis-aligned box of a 96px line turned 12 degrees is 649x223; the lettering is 91px.
        val box = RectI(125, 337, 774, 560)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "KRAKOOM!")),
            text = "KRAKOOM!",
            rotationDegrees = -12f,
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    /** The same page, read with the BAM below it in one block: two effects, not a sentence. */
    @Test
    fun `a display effect read together with a second one is still a sound effect`() {
        val image = ArgbImage.filled(900, 1400, Colors.opaque(201, 129, 54))
        val upper = RectI(125, 337, 774, 560)
        val lower = RectI(373, 605, 599, 767)
        val region = TextRegion(
            id = 0,
            box = upper.union(lower),
            lines = listOf(TextLine(upper, "KRAKOOM!"), TextLine(lower, "BAM")),
            text = "KRAKOOM! BAM",
            rotationDegrees = -12f,
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    /**
     * A big line in a dark bubble is still dialogue. The upright size of a turned reading is a
     * large share of the page, but it is a sentence: the display rule must not strip the words
     * that make it one.
     */
    @Test
    fun `a large sentence in a dark bubble is dialogue, not display lettering`() {
        val image = ArgbImage.filled(900, 700, Colors.opaque(24, 40, 56))
        val random = Random(11)
        for (y in 230 until 380) {
            for (x in 180 until 720) {
                val shade = 24 + random.nextInt(90)
                image.set(x, y, Colors.opaque(shade, shade + 20, shade + 30))
            }
        }
        val box = RectI(200, 250, 700, 355)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "Turn back now.")),
            text = "Turn back now.",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)

        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    /** A large shout in a white bubble: big lettering, but on bubble paper, so it is dialogue. */
    @Test
    fun `a large shout on bright bubble paper stays dialogue`() {
        val image = ArgbImage.filled(900, 800, Colors.opaque(238, 238, 238))
        for (y in 200 until 500) for (x in 200 until 760) image.set(x, y, Colors.opaque(255, 255, 255))
        val box = RectI(330, 300, 630, 370)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "WHAT?")),
            text = "WHAT?",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)

        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `turning the filter off never skips anything`() {
        val (image, region) = artworkPage()
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.OFF)
        assertFalse(analysis.isSoundEffect)
    }

    @Test
    fun `low sensitivity is stricter than high`() {
        val random = Random(9)
        val image = ArgbImage(1000, 400, IntArray(1000 * 400) { _ ->
            val shade = 120 + random.nextInt(30)
            Colors.opaque(shade, shade, shade)
        })
        val box = RectI(200, 150, 800, 220)
        val region = TextRegion(
            id = 2,
            box = box,
            lines = listOf(TextLine(box, "BOOM")),
            text = "BOOM",
        )
        val low = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)
        val high = SfxFilter.analyze(image, region, image.width, SfxSensitivity.HIGH)
        assertTrue(high.score >= low.score)
        assertTrue(!low.isSoundEffect || high.isSoundEffect)
    }

    @Test
    fun `a large shout inside a bubble is still dialogue`() {
        val image = ArgbImage.filled(1000, 800, Colors.opaque(240, 240, 240))
        for (y in 150 until 650) for (x in 150 until 850) image.set(x, y, Colors.opaque(255, 255, 255))
        for (y in 350 until 420) for (x in 300 until 700) image.set(x, y, Colors.opaque(15, 15, 15))
        val box = RectI(298, 348, 702, 422)
        val region = TextRegion(
            id = 3,
            box = box,
            lines = listOf(TextLine(box, "STOP RIGHT THERE!")),
            text = "STOP RIGHT THERE!",
        )
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)
        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a sentence hand lettered on artwork is dialogue, not a sound effect`() {
        val image = ArgbImage.filled(900, 700, Colors.opaque(150, 170, 200))
        val random = java.util.Random(3)
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                val shade = 110 + random.nextInt(90)
                image.set(x, y, Colors.opaque(shade, shade, shade))
            }
        }
        val box = RectI(120, 200, 520, 260)
        val region = TextRegion(
            id = 4,
            box = box,
            lines = listOf(TextLine(box, "Your drunk habit isn't nice.")),
            text = "Your drunk habit isn't nice.",
        )
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)
        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `short uppercase shout inside a spiky white bubble is kept as dialogue`() {
        // Reproduces "ACID?!" inside a spiky bubble: most of the surround is white bubble
        // interior, with thin black outline spikes crossing part of the band.
        val image = ArgbImage.filled(800, 600, Colors.opaque(255, 255, 255))
        val box = RectI(260, 240, 440, 310)
        // Draw dark spikes cutting through ~20% of the surround band.
        for (y in 230 until 320) {
            for (x in 250 until 450) {
                if (!box.contains(x, y) && (x + y) % 19 < 3) {
                    image.set(x, y, Colors.opaque(15, 15, 15))
                }
            }
        }
        val region = TextRegion(
            id = 5,
            box = box,
            lines = listOf(TextLine(box, "ACID?!")),
            text = "ACID?!",
        )
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)
        assertFalse(analysis.isSoundEffect, "spiky shout dropped as SFX: ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `short status label inside a dark UI panel is kept as dialogue`() {
        val image = ArgbImage.filled(800, 600, Colors.opaque(16, 48, 108))
        val box = RectI(120, 120, 260, 158)
        // Thin bright cyan border along the top edge of the box.
        for (x in 110 until 270) image.set(x, 115, Colors.opaque(90, 210, 255))
        val region = TextRegion(
            id = 6,
            box = box,
            lines = listOf(TextLine(box, "[ACTIVE]")),
            text = "[ACTIVE]",
        )
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)
        assertFalse(analysis.isSoundEffect, "UI label dropped as SFX: ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `short two-word dialogue headline inside white bubble is kept as dialogue`() {
        val image = ArgbImage.filled(1000, 800, Colors.opaque(255, 255, 255))
        for (y in 200 until 450) {
            for (x in 150 until 850) image.set(x, y, Colors.opaque(255, 255, 255))
        }
        val box = RectI(260, 290, 620, 355)
        for (y in box.top until box.bottom) {
            for (x in box.left until box.right) {
                if ((x - box.left) % 24 < 12) image.set(x, y, Colors.opaque(16, 16, 16))
            }
        }
        val region = TextRegion(
            id = 7,
            box = box,
            lines = listOf(TextLine(box, "ARE YOU...")),
            text = "ARE YOU...",
        )
        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)
        assertFalse(analysis.isSoundEffect, "short dialogue dropped as SFX: ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a short shout stays dialogue after its box was grown over the bubble`() {
        val image = ArgbImage.filled(720, 1600, Colors.opaque(238, 238, 238))
        for (y in 180 until 300) {
            for (x in 60 until 260) image.set(x, y, Colors.opaque(255, 255, 255))
        }
        val line = RectI(90, 200, 190, 237)
        // The box extender grew the region over the bubble's own paper: the shout is 37px tall and
        // the box 60. Measuring the box made a normal shout look like display lettering and the
        // line was skipped instead of translated.
        val region = TextRegion(
            id = 0,
            box = RectI(90, 200, 190, 260),
            lines = listOf(TextLine(line, "NO!")),
            text = "NO!",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)

        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a lone digit on dark artwork is a sound effect`() {
        // OCR read a bright diagonal highlight on clothing as "2". It is not a bubble line, and
        // painting it as dialogue erased a bar of the artwork.
        val image = ArgbImage.filled(1000, 600, Colors.opaque(70, 60, 50))
        val box = RectI(558, 404, 613, 430)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "2")),
            text = "2",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a single letter on a spiky white bubble is a sound effect`() {
        val image = ArgbImage.filled(800, 600, Colors.opaque(255, 255, 255))
        val box = RectI(260, 240, 320, 290)
        for (y in 230 until 300) {
            for (x in 250 until 330) {
                if (!box.contains(x, y) && (x + y) % 11 < 3) image.set(x, y, Colors.opaque(15, 15, 15))
            }
        }
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "V")),
            text = "V",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a lone digit on a white bubble border is a sound effect`() {
        val image = ArgbImage.filled(800, 600, Colors.opaque(255, 255, 255))
        val box = RectI(300, 300, 320, 314)
        for (y in 290 until 325) {
            for (x in 290 until 330) {
                if ((x + y) % 7 < 2) image.set(x, y, Colors.opaque(20, 20, 20))
            }
        }
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "4")),
            text = "4",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a large block of short garbage tokens on white is a sound effect`() {
        val image = ArgbImage.filled(900, 700, Colors.opaque(255, 255, 255))
        val box = RectI(300, 300, 556, 402)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "kal V U")),
            text = "kal V U",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a lone digit inside a white bubble is dialogue`() {
        val image = ArgbImage.filled(1000, 600, Colors.opaque(250, 250, 250))
        val box = RectI(558, 404, 613, 430)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "2")),
            text = "2",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.MEDIUM)

        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a short vowel-less OCR hallucination in a bubble is a sound effect`() {
        val image = ArgbImage.filled(1000, 600, Colors.opaque(250, 250, 250))
        val box = RectI(300, 280, 430, 320)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "Skz")),
            text = "Skz",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a short two-word OCR hallucination on busy artwork is a sound effect`() {
        val image = ArgbImage(1000, 600, IntArray(1000 * 600) { index ->
            val x = index % 1000
            val y = index / 1000
            if ((x / 6 + y / 6) % 2 == 0) Colors.opaque(10, 10, 10) else Colors.opaque(250, 250, 250)
        })
        val box = RectI(280, 200, 720, 300)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "LAiKI Ilu")),
            text = "LAiKI Ilu",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a two-digit OCR noise in a bubble is a sound effect`() {
        val image = ArgbImage.filled(1000, 600, Colors.opaque(250, 250, 250))
        val box = RectI(300, 280, 350, 310)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "00")),
            text = "00",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a vowel-less moan with punctuation is a sound effect`() {
        val image = ArgbImage.filled(1000, 600, Colors.opaque(250, 250, 250))
        val box = RectI(300, 280, 430, 320)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HNG!")),
            text = "HNG!",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)

        assertTrue(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }

    @Test
    fun `a short vowel-containing moan in a bubble stays dialogue`() {
        val image = ArgbImage.filled(1000, 600, Colors.opaque(250, 250, 250))
        val box = RectI(300, 280, 430, 320)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "Haa")),
            text = "Haa",
        )

        val analysis = SfxFilter.analyze(image, region, image.width, SfxSensitivity.LOW)

        assertFalse(analysis.isSoundEffect, "score ${analysis.score} ${analysis.reasons}")
    }
}
