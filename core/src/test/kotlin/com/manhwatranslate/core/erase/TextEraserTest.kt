package com.manhwatranslate.core.erase

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TextEraserTest {

    private val builder = TextMaskBuilder()

    private fun bubblePage(): ArgbImage {
        val image = ArgbImage.filled(200, 120, Colors.opaque(250, 250, 250))
        for (y in 40 until 76) {
            for (x in 30 until 170) {
                image.set(x, y, Colors.opaque(12, 12, 12))
            }
        }
        return image
    }

    private fun region(box: RectI = RectI(29, 39, 171, 77)) = TextRegion(
        id = 0,
        box = box,
        lines = listOf(TextLine(box.expanded(-1), "block")),
        text = "block",
    )

    @Test
    fun `solid mode removes every dark pixel inside the bubble`() {
        val image = bubblePage()
        val mask = requireNotNull(builder.build(image, region()))
        val stats = TextEraser(EraseOptions(mode = EraseMode.SOLID)).erase(image, mask)
        assertTrue(stats.pixelsErased > 0)
        for (y in 40 until 76) {
            for (x in 30 until 170) {
                assertTrue(Colors.luminance(image.get(x, y)) > 200f, "pixel ($x,$y) still dark")
            }
        }
    }

    @Test
    fun `solid mode leaves no faint silhouette of the letters on flat paper`() {
        val image = ArgbImage.filled(200, 120, Colors.opaque(255, 255, 255))
        for (y in 34 until 82) {
            for (x in 24 until 176) image.set(x, y, Colors.opaque(253, 253, 253))
        }
        for (y in 40 until 76) {
            for (x in 30 until 170) image.set(x, y, Colors.opaque(12, 12, 12))
        }
        val mask = requireNotNull(builder.build(image, region()))
        TextEraser(EraseOptions(mode = EraseMode.SOLID)).erase(image, mask)
        for (y in 38 until 78) {
            for (x in 28 until 172) {
                assertEquals(Colors.opaque(255, 255, 255), image.get(x, y), "pixel ($x,$y) is off paper")
            }
        }
    }

    /** Largest colour distance from the page paper in the band just outside the mask. */
    private fun haloWorst(
        image: ArgbImage,
        original: ArgbImage,
        mask: TextMask,
        paper: Int,
        reach: Int = 5,
    ): Float {
        var worst = 0f
        for (y in mask.top until mask.top + mask.height) {
            for (x in mask.left until mask.left + mask.width) {
                if (x < 0 || y < 0 || x >= image.width || y >= image.height) continue
                if (mask.at(x - mask.left, y - mask.top)) continue
                var nearMask = false
                for (dy in -reach..reach) {
                    if (nearMask) break
                    for (dx in -reach..reach) {
                        val nx = x - mask.left + dx
                        val ny = y - mask.top + dy
                        if (nx < 0 || ny < 0 || nx >= mask.width || ny >= mask.height) continue
                        if (mask.at(nx, ny)) {
                            nearMask = true
                            break
                        }
                    }
                }
                if (!nearMask) continue
                // Only pixels that were the bubble's own paper: the page outside the bubble is
                // allowed to be a different colour, and measuring it would only measure the page.
                if (Colors.distance(original.get(x, y), paper) > 8f) continue
                val distance = Colors.distance(image.get(x, y), paper)
                if (distance > worst) worst = distance
            }
        }
        return worst
    }

    @Test
    fun `a white bubble on a painted page keeps no grey halo around the letters`() {
        // The page travels from dark to light, the bubble's own paper does not: the halo around the
        // letters is inside the bubble, so the bubble's paper is what decides whether it can be
        // painted flat. Measured over the whole crop, the travelling page always says no and the
        // halo stays as a grey band inside the white bubble.
        val image = ArgbImage(240, 140, IntArray(240 * 140) { index ->
            val x = index % 240
            val tone = (40 + x).coerceAtMost(255)
            Colors.opaque(tone, tone, tone)
        })
        for (y in 46 until 94) {
            for (x in 66 until 174) image.set(x, y, Colors.opaque(252, 252, 252))
        }
        for (y in 54 until 86) {
            for (x in 72 until 168) image.set(x, y, Colors.opaque(20, 20, 22))
        }
        val box = RectI(70, 52, 170, 88)
        val mask = requireNotNull(builder.build(image, region(box)))
        val original = image.copy()
        TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)

        val worst = haloWorst(image, original, mask, Colors.opaque(252, 252, 252))
        assertTrue(worst <= 6, "the bubble kept a halo around the letters: $worst levels off its paper")
    }

    /** Tone travel of the pixels just outside the mask, which only the halo flattening repaints. */
    private fun haloSpread(image: ArgbImage, mask: TextMask, reach: Int = 5): Int {
        var low = Int.MAX_VALUE
        var high = -Int.MAX_VALUE
        for (y in mask.top until mask.top + mask.height) {
            for (x in mask.left until mask.left + mask.width) {
                if (x < 0 || y < 0 || x >= image.width || y >= image.height) continue
                if (mask.at(x - mask.left, y - mask.top)) continue
                var nearMask = false
                for (dy in -reach..reach) {
                    if (nearMask) break
                    for (dx in -reach..reach) {
                        val nx = x - mask.left + dx
                        val ny = y - mask.top + dy
                        if (nx < 0 || ny < 0 || nx >= mask.width || ny >= mask.height) continue
                        if (mask.at(nx, ny)) {
                            nearMask = true
                            break
                        }
                    }
                }
                if (!nearMask) continue
                val tone = Colors.luminance(image.get(x, y)).toInt()
                if (tone < low) low = tone
                if (tone > high) high = tone
            }
        }
        return if (high < low) 0 else high - low
    }

    @Test
    fun `a gradient under the letters keeps travelling in the halo band`() {
        // FIL-01's case: a page that travels under the letters. The band just outside the mask is
        // the halo's own ground, and painting it one colour would band the gradient the fill was
        // following, so the ring's travel is what has to survive the erase.
        val image = ArgbImage(240, 140, IntArray(240 * 140) { index ->
            val x = index % 240
            val tone = 150 + x / 2
            Colors.opaque(tone, tone, tone)
        })
        for (y in 56 until 84) {
            for (x in 60 until 180) image.set(x, y, Colors.opaque(24, 24, 26))
        }
        val box = RectI(56, 52, 184, 88)
        val mask = requireNotNull(builder.build(image, region(box)))
        TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)

        val spread = haloSpread(image, mask)
        assertTrue(spread >= 4, "the halo band was flattened over a travelling page: spread $spread")
    }

    @Test
    fun `auto mode chooses solid for flat bubbles`() {
        val image = bubblePage()
        val mask = requireNotNull(builder.build(image, region()))
        val stats = TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)
        assertEquals(EraseMode.SOLID, stats.mode)
    }

    @Test
    fun `auto mode copies patches on textured backgrounds`() {
        // Paper that varies from pixel to pixel has structure of its own. A surface fill would lay
        // one colour over it and a diffusion fill would smooth it away; copying the page's own
        // patches is the only fill that keeps what was there, so AUTO takes it first.
        val random = java.util.Random(11)
        val image = ArgbImage(200, 120, IntArray(200 * 120) { _ ->
            val shade = 90 + random.nextInt(90)
            Colors.opaque(shade, shade, shade)
        })
        val mask = requireNotNull(builder.build(image, region()))
        val stats = TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)
        assertEquals(EraseMode.PATCH, stats.mode)
    }

    @Test
    fun `auto mode falls back to diffusion when the patch budget is spent`() {
        val random = java.util.Random(11)
        val image = ArgbImage(200, 120, IntArray(200 * 120) { _ ->
            val shade = 90 + random.nextInt(90)
            Colors.opaque(shade, shade, shade)
        })
        val mask = requireNotNull(builder.build(image, region()))
        val stats = TextEraser(EraseOptions(mode = EraseMode.AUTO, patchBudgetMillis = -1L))
            .erase(image, mask)
        assertEquals(EraseMode.DIFFUSION, stats.mode, "a page out of patch budget still gets filled")
    }

    @Test
    fun `diffusion keeps the gradient running through the erased letters`() {
        val image = ArgbImage(240, 120, IntArray(240 * 120) { index ->
            val x = index % 240
            val shade = 100 + x * 60 / 240
            Colors.opaque(shade, shade, shade)
        })
        for (y in 40 until 76) {
            for (x in 60 until 180) {
                image.set(x, y, Colors.opaque(20, 20, 20))
            }
        }
        val textBox = RectI(58, 39, 182, 77)
        val mask = requireNotNull(builder.build(image, region(textBox)))
        TextEraser(EraseOptions(mode = EraseMode.DIFFUSION)).erase(image, mask)

        val left = Colors.red(image.get(80, 58))
        val right = Colors.red(image.get(160, 58))
        val expectedLeft = 100 + 80 * 60 / 240
        val expectedRight = 100 + 160 * 60 / 240
        assertTrue(right > left + 15, "gradient lost inside the fill: $left -> $right")
        assertTrue(kotlin.math.abs(left - expectedLeft) < 20, "left fill $left vs $expectedLeft")
        assertTrue(kotlin.math.abs(right - expectedRight) < 20, "right fill $right vs $expectedRight")
    }

    private fun gradientPage(): ArgbImage {
        val image = ArgbImage(240, 120, IntArray(240 * 120) { index ->
            val x = index % 240
            val shade = 100 + x * 60 / 240
            Colors.opaque(shade, shade, shade)
        })
        for (y in 40 until 76) {
            for (x in 60 until 180) {
                image.set(x, y, Colors.opaque(20, 20, 20))
            }
        }
        return image
    }

    @Test
    fun `matching the background carries the bubble's gradient through the fill`() {
        val image = gradientPage()
        val mask = requireNotNull(builder.build(image, region(RectI(58, 39, 182, 77))))
        TextEraser(EraseOptions(mode = EraseMode.SOLID, matchBackground = true)).erase(image, mask)

        val left = Colors.red(image.get(80, 58))
        val right = Colors.red(image.get(160, 58))
        assertTrue(right > left + 12, "the fill flattened the bubble's own gradient: $left -> $right")
    }

    @Test
    fun `without background matching the fill is the region's one flat colour`() {
        val image = gradientPage()
        val mask = requireNotNull(builder.build(image, region(RectI(58, 39, 182, 77))))
        TextEraser(EraseOptions(mode = EraseMode.SOLID, matchBackground = false)).erase(image, mask)

        val left = image.get(80, 58)
        val right = image.get(160, 58)
        assertEquals(left, right, "a fill that does not match the bubble paints one colour")
        assertEquals(mask.backgroundArgb, left, "and that colour is the paper measured for the region")
    }

    @Test
    fun `erasing outside the mask never happens`() {
        val image = bubblePage()
        val mask = requireNotNull(builder.build(image, region()))
        val untouched = Colors.opaque(0, 0, 0)
        image.set(2, 2, untouched)
        TextEraser(EraseOptions(mode = EraseMode.SOLID)).erase(image, mask)
        assertEquals(untouched, image.get(2, 2))
    }

    @Test
    fun `solid mode leaves no ghost silhouette even when crop crosses contrasting margin`() {
        val image = ArgbImage.filled(240, 140, Colors.opaque(220, 220, 226))
        // Pure white bubble in the centre; text inside sits close to the border.
        for (y in 20 until 120) {
            for (x in 30 until 210) image.set(x, y, Colors.opaque(255, 255, 255))
        }
        for (y in 52 until 84) {
            for (x in 50 until 190) image.set(x, y, Colors.opaque(16, 16, 16))
        }
        val box = RectI(48, 50, 192, 86)
        val mask = requireNotNull(builder.build(image, region(box)))
        TextEraser(EraseOptions(mode = EraseMode.SOLID)).erase(image, mask)
        val center = image.get(120, 68)
        assertTrue(
            Colors.distance(center, Colors.opaque(255, 255, 255)) <= 3f,
            "ghost silhouette remained at center: r=${Colors.red(center)} g=${Colors.green(center)} b=${Colors.blue(center)}",
        )
    }

    @Test
    fun `auto mode switches to diffusion on a sharp split background`() {
        val image = ArgbImage(240, 140, IntArray(240 * 140) { index ->
            val x = index % 240
            if (x < 120) Colors.opaque(248, 248, 248) else Colors.opaque(70, 75, 85)
        })
        for (y in 52 until 84) {
            for (x in 70 until 170) image.set(x, y, Colors.opaque(180, 40, 40))
        }
        val box = RectI(68, 50, 172, 86)
        val mask = requireNotNull(builder.build(image, region(box)))
        val stats = TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)
        assertEquals(EraseMode.DIFFUSION, stats.mode)
        assertTrue(Colors.luminance(image.get(90, 68)) > 200f, "light half became dark")
        assertTrue(Colors.luminance(image.get(150, 68)) < 120f, "dark half became light")
    }

    @Test
    fun `fuzzy dark rim around a tight white thought bubble is preserved`() {
        val image = ArgbImage.filled(240, 140, Colors.opaque(255, 255, 255))
        // Thick fuzzy dark rim surrounding a white oval interior.
        for (y in 20 until 120) {
            for (x in 30 until 210) {
                val dx = (x - 120) / 86f
                val dy = (y - 70) / 46f
                val r = dx * dx + dy * dy
                if (r in 0.78f..1.05f) image.set(x, y, Colors.opaque(18, 18, 20))
            }
        }
        // Black lettering inside the tight white interior.
        val textBox = RectI(75, 55, 165, 85)
        for (y in 60 until 80) {
            for (x in 80 until 160) image.set(x, y, Colors.opaque(14, 14, 14))
        }
        val mask = requireNotNull(builder.build(image, region(textBox)))
        TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)
        assertTrue(Colors.luminance(image.get(120, 70)) > 230f, "lettering inside oval was not erased")
        assertTrue(Colors.luminance(image.get(36, 70)) < 50f, "fuzzy left rim was eaten away")
        assertTrue(Colors.luminance(image.get(204, 70)) < 50f, "fuzzy right rim was eaten away")
    }

    @Test
    fun `model mode applies neural filler when output agrees with paper colour`() {
        val image = ArgbImage.filled(200, 120, Colors.opaque(220, 210, 200))
        for (y in 45 until 75) {
            for (x in 60 until 140) image.set(x, y, Colors.opaque(15, 15, 15))
        }
        val mask = requireNotNull(builder.build(image, region(RectI(58, 44, 142, 76))))
        val filler = object : BackgroundFiller {
            override fun fill(crop: ArgbImage, mask: TextMask): ArgbImage =
                ArgbImage.filled(crop.width, crop.height, Colors.opaque(221, 211, 201))
        }
        val stats = TextEraser(EraseOptions(mode = EraseMode.MODEL), filler = filler).erase(image, mask)
        assertEquals(EraseMode.MODEL, stats.mode)
        assertTrue(Colors.distance(image.get(100, 60), Colors.opaque(221, 211, 201)) < 8f)
    }

    @Test
    fun `model mode falls back cleanly when neural filler returns null`() {
        val image = bubblePage()
        val mask = requireNotNull(builder.build(image, region()))
        val failingFiller = object : BackgroundFiller {
            override fun fill(crop: ArgbImage, mask: TextMask): ArgbImage? = null
        }
        val stats = TextEraser(EraseOptions(mode = EraseMode.MODEL), filler = failingFiller).erase(image, mask)
        assertEquals(EraseMode.SOLID, stats.mode)
        assertTrue(Colors.luminance(image.get(100, 58)) > 220f)
    }

    @Test
    fun `a coloured plate whose crop catches page is filled solid rather than diffused`() {
        // A caption plate on a page: the crop reaches a strip of page beside the plate, which is not
        // paper for this region. The fitted surface is exact on the plate (a flat one), but an error
        // measured over that strip called the surface fifty levels wrong and sent the region to the
        // diffusion fill, which left a soft letter-shaped smudge on the plate.
        val plate = Colors.opaque(48, 40, 32)
        val image = ArgbImage.filled(420, 200, Colors.opaque(255, 232, 176))
        for (y in 44 until 160) for (x in 30 until 400) image.set(x, y, plate)
        val ink = Colors.opaque(254, 224, 96)
        for (y in 98 until 122) for (x in 64 until 380) image.set(x, y, ink)
        val box = RectI(60, 94, 384, 126)

        val mask = requireNotNull(builder.build(image, region(box)))
        val stats = TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)

        assertEquals(EraseMode.SOLID, stats.mode, "one colour of plate is not a travelling background")
        val filled = image.get(200, 110)
        assertTrue(
            Colors.distance(filled, plate) <= 4f,
            "the fill is not the plate colour: #%08X vs #%08X".format(filled, plate),
        )
    }

    @Test
    fun `a barely shaded plate keeps the surface fill instead of being smoothed`() {
        // The plate shades eight levels across, which a quadratic follows exactly. Comparing one
        // channel with another read that as twenty-four levels of tone travel and took the
        // diffusion path, which smooths the shading into one tone.
        val left = Colors.opaque(48, 40, 32)
        val right = Colors.opaque(56, 46, 38)
        val image = ArgbImage(240, 140, IntArray(240 * 140) { index ->
            val t = (index % 240 - 30).coerceIn(0, 180) / 180f
            Colors.opaque(
                (48 + 8 * t).toInt(),
                (40 + 6 * t).toInt(),
                (32 + 6 * t).toInt(),
            )
        })
        for (y in 40 until 140) for (x in 0 until 30) image.set(x, y, Colors.opaque(250, 250, 250))
        for (y in 60 until 88) for (x in 70 until 170) image.set(x, y, Colors.opaque(250, 226, 120))
        val box = RectI(66, 56, 174, 92)

        val mask = requireNotNull(builder.build(image, region(box)))
        val stats = TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)

        assertEquals(EraseMode.SOLID, stats.mode, "an eight-level shade is the surface's own case")
        val expected = left
        assertTrue(Colors.distance(image.get(80, 74), expected) <= 10f, "the fill lost the plate's shading")
        assertTrue(Colors.distance(image.get(160, 74), right) <= 10f, "the fill lost the plate's shading")
    }

    @Test
    fun `a flat bubble next to another line is filled solid without copying its ink`() {
        val image = ArgbImage.filled(240, 160, Colors.opaque(254, 254, 254))
        val ink = Colors.opaque(12, 12, 12)
        val width = 180
        val height = 60
        val left = 30
        val top = 30
        val data = ByteArray(width * height)
        for (stem in 0 until 6) {
            val x0 = 40 + stem * 26
            for (y in 40 until 68) {
                for (x in x0 until x0 + 8) {
                    image.set(x, y, ink)
                    data[(y - top) * width + (x - left)] = 1
                }
            }
        }
        // The next line sits inside the ring around the mask, as it does on a tightly set bubble.
        for (y in 74 until 96) {
            for (x in 40 until 200) image.set(x, y, ink)
        }
        val mask = TextMask(
            left = left,
            top = top,
            width = width,
            height = height,
            data = data,
            backgroundArgb = Colors.opaque(254, 254, 254),
            backgroundContrast = 0f,
            inkArgb = ink,
            surfaceError = 0f,
            inkColours = listOf(ink),
        )

        val stats = TextEraser(EraseOptions(mode = EraseMode.AUTO)).erase(image, mask)

        assertEquals(EraseMode.SOLID, stats.mode)
        for (y in 40 until 68) {
            for (x in 40 until 200) {
                if (data[(y - top) * width + (x - left)].toInt() == 0) continue
                assertTrue(
                    Colors.luminance(image.get(x, y)) > 245f,
                    "masked pixel ($x,$y) kept a grey speckle: ${image.get(x, y)}",
                )
            }
        }
        assertEquals(ink, image.get(100, 80), "the next line outside the mask must stay untouched")
    }

}
