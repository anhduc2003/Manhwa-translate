package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A lettering line drawn along a slant. The recognizer here behaves like the real ones: it only
 * reads a line that is level, so the slanted original produces nothing until the page is turned.
 */
class RotatedLetteringTest {

    private val width = 420
    private val height = 300

    /** A bar of [length] by [thickness] pixels, drawn [degrees] off level around the centre. */
    private fun page(degrees: Double, centerY: Double = height / 2.0): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(255, 255, 255))
        val radians = Math.toRadians(degrees)
        val cx = width / 2.0
        val cy = centerY
        for (step in -60..60) {
            val x = cx + step * 1.4 * cos(radians)
            val y = cy + step * 1.4 * sin(radians)
            for (thick in -4..4) {
                val px = (x - thick * sin(radians)).toInt()
                val py = (y + thick * cos(radians)).toInt()
                if (px in 0 until width && py in 0 until height) image.set(px, py, Colors.opaque(15, 15, 15))
            }
        }
        return image
    }

    /**
     * Reads a level line only, the way an OCR pass that expects a straight baseline behaves: a
     * wide, flat band of ink is read, a slanted one is not.
     */
    private object LevelRecognizer : TileRecognizer {
        override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
            val image = tile.image
            var minX = Int.MAX_VALUE
            var maxX = -1
            var minY = Int.MAX_VALUE
            var maxY = -1
            var dark = 0
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    if (Colors.luminance(image.get(x, y)) < 120f) {
                        dark++
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (dark < 300) return emptyList()
            val box = RectI(minX - 4, minY - 6, maxX + 4, maxY + 6)
            val flat = (maxY - minY) <= 40 && (maxX - minX) >= 100
            if (!flat) return emptyList()
            return listOf(
                TextRegion(
                    id = 0,
                    box = box,
                    lines = listOf(TextLine(box, "HELLO")),
                    text = "HELLO",
                ),
            )
        }
    }

    /** Behaves like the Android recognizer: boxes come back offset by the tile's own position. */
    private object OffsetAddingRecognizer : TileRecognizer {
        override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
            val image = tile.image
            var minY = Int.MAX_VALUE
            var maxY = -1
            var minX = Int.MAX_VALUE
            var maxX = -1
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    if (Colors.luminance(image.get(x, y)) < 120f) {
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                    }
                }
            }
            if (maxY < 0 || (maxY - minY) > 40 || (maxX - minX) < 100) return emptyList()
            val box = RectI(
                minX + tile.rect.left,
                minY + tile.rect.top,
                maxX + tile.rect.left,
                maxY + tile.rect.top,
            )
            return listOf(
                TextRegion(0, box, listOf(TextLine(box, "HELLO")), "HELLO"),
            )
        }
    }

    @Test
    fun `a region found in a turned tile lands on the page, not beside it`() {
        val compositor = CapturingCompositor()
        val pipeline = TranslationPipeline(
            recognizer = OffsetAddingRecognizer,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "XIN CHAO" }
                },
            ),
            measurer = com.manhwatranslate.core.layout.FakeMonospaceMeasurer(),
            compositor = compositor,
        )

        val result = runBlocking {
            pipeline.process(
                page(degrees = 20.0, centerY = 200.0),
                PipelineOptions(
                    script = SourceScript.LATIN,
                    rotationAngles = listOf(24f),
                    maxTileHeight = 180,
                    sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
                ),
            )
        }

        assertTrue(result.regions.isNotEmpty(), "the turned pass should have found the line")
        val region = result.regions.first()
        // The line sits at the middle of the second tile; a box that forgot the tile's own offset
        // lands a tile-height above it, which is how the phantom boxes appeared beside the page.
        assertTrue(
            kotlin.math.abs(region.box.centerY - 200) < 25,
            "region landed at ${region.box}, the line is at y=200",
        )
        assertTrue(
            kotlin.math.abs(region.box.centerX - width / 2) < 25,
            "region landed at ${region.box}, the line is at x=${width / 2}",
        )
    }

    private class CapturingCompositor : PageCompositor {
        val items = ArrayList<RenderItem>()
        override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
            this.items += items
            return page
        }
    }

    private fun pipeline(compositor: PageCompositor) = TranslationPipeline(
        recognizer = LevelRecognizer,
        translationService = TranslationService(
            object : TranslationProvider {
                override val id = "test"
                override val displayName = "Test"
                override suspend fun translate(
                    texts: List<String>,
                    sourceLanguage: SourceScript,
                    target: TranslationLanguage,
                ): List<String> = texts.map { "XIN CHAO" }
            },
        ),
        measurer = com.manhwatranslate.core.layout.FakeMonospaceMeasurer(),
        compositor = compositor,
    )

    @Test
    fun `lettering drawn along a slant is translated and drawn along the same slant`() {
        val compositor = CapturingCompositor()
        val result = runBlocking {
            pipeline(compositor).process(
                page(degrees = 20.0),
                PipelineOptions(
                    script = SourceScript.LATIN,
                    rotationAngles = listOf(-24f, 24f),
                    sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
                ),
            )
        }

        assertEquals(1, result.regions.size, "the slanted line should be found by a turned pass")
        val rotation = result.regions.first().rotationDegrees
        assertTrue(rotation > 0f, "clockwise down-right slant should have positive rotation, got $rotation")
        assertTrue(abs(rotation - 24f) < 1f, "rotation reported as $rotation")
        assertEquals(1, compositor.items.size)
        assertEquals(rotation, compositor.items.first().rotationDegrees)
    }

    @Test
    fun `tilted region lays out translation in its upright box rather than inflated rotated bounds`() {
        val compositor = CapturingCompositor()
        val result = runBlocking {
            pipeline(compositor).process(
                page(degrees = 20.0),
                PipelineOptions(
                    script = SourceScript.LATIN,
                    rotationAngles = listOf(-24f, 24f),
                    sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
                ),
            )
        }
        val region = result.regions.first()
        assertTrue(region.uprightWidthPx > 0 && region.uprightHeightPx > 0)
        assertTrue(
            region.uprightHeightPx < region.box.height,
            "upright height ${region.uprightHeightPx} should be tighter than axis-aligned ${region.box.height}",
        )
        assertTrue(compositor.items.first().layout.box.height <= region.uprightHeightPx + 4)
    }

    @Test
    fun `turning the retry off leaves the slanted line alone`() {
        val compositor = CapturingCompositor()
        val result = runBlocking {
            pipeline(compositor).process(
                page(degrees = 20.0),
                PipelineOptions(script = SourceScript.LATIN, rotationAngles = emptyList()),
            )
        }

        assertTrue(result.regions.isEmpty(), "a level-only pass must not invent a region")
        assertTrue(compositor.items.isEmpty())
    }

    @Test
    fun `level text is never hijacked by a tilted pass that merges neighbouring lines`() {
        val page = ArgbImage.filled(420, 300, Colors.opaque(14, 38, 96))
        val upper = RectI(80, 90, 340, 124)
        val lower = RectI(80, 140, 340, 174)
        for (y in upper.top until upper.bottom) {
            for (x in upper.left until upper.right) page.set(x, y, Colors.opaque(245, 248, 255))
        }
        for (y in lower.top until lower.bottom) {
            for (x in lower.left until lower.right) page.set(x, y, Colors.opaque(245, 248, 255))
        }
        for (x in 60 until 360) page.set(x, 132, Colors.opaque(90, 215, 255))

        val compositor = CapturingCompositor()
        val mergingRecognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                return if (tile.rect.left == 0 && tile.rect.top == 0 && tile.image.width == 420) {
                    listOf(
                        TextRegion(0, upper, listOf(TextLine(upper, "SKILL ACTIVATED")), "SKILL ACTIVATED"),
                        TextRegion(1, lower, listOf(TextLine(lower, "MOVEMENT INCREASED")), "MOVEMENT INCREASED"),
                    )
                } else {
                    val merged = RectI(40, 60, tile.image.width - 40, tile.image.height - 60)
                    listOf(
                        TextRegion(0, merged, listOf(TextLine(merged, "SKILL ACTIVATED MOVEMENT INCREASED")), "SKILL ACTIVATED MOVEMENT INCREASED"),
                    )
                }
            }
        }
        val pipeline = TranslationPipeline(
            recognizer = mergingRecognizer,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "DA DICH" }
                },
            ),
            measurer = com.manhwatranslate.core.layout.FakeMonospaceMeasurer(),
            compositor = compositor,
        )
        val result = runBlocking {
            pipeline.process(
                page,
                PipelineOptions(
                    script = SourceScript.LATIN,
                    rotationAngles = listOf(-20f, 20f),
                    sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
                ),
            )
        }
        assertEquals(2, result.regions.size)
        assertTrue(result.regions.all { it.rotationDegrees == 0f }, "level regions must stay at 0 degrees")
        assertTrue(Colors.blue(result.cleanedImage.get(210, 132)) > 200, "divider border must stay intact")
    }

    @Test
    fun `oriented mask ROI leaves bubble borders in axis-aligned corners intact`() {
        val page = ArgbImage.filled(300, 240, Colors.opaque(255, 255, 255))
        val box = RectI(80, 60, 220, 180)
        val cornerBorderX = 90
        val cornerBorderY = 70
        for (x in 85 until 110) page.set(x, cornerBorderY, Colors.opaque(15, 15, 15))
        for (y in 114 until 126) {
            for (x in 115 until 185) page.set(x, y, Colors.opaque(15, 15, 15))
        }
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "ACID?!")),
            text = "ACID?!",
            rotationDegrees = -24f,
            uprightWidthPx = 120,
            uprightHeightPx = 30,
        )
        val mask = requireNotNull(com.manhwatranslate.core.erase.TextMaskBuilder().build(page, region))
        assertTrue(
            !mask.at(cornerBorderX - mask.left, cornerBorderY - mask.top),
            "bubble outline in rotated corner must not be inside oriented ROI",
        )
    }

    @Test
    fun `short level two-character dialogue is not hijacked by a tilted merge`() {
        val page = ArgbImage.filled(420, 300, Colors.opaque(255, 255, 255))
        val first = RectI(120, 80, 200, 120)
        val second = RectI(120, 140, 220, 180)
        for (y in first.top until first.bottom) for (x in first.left until first.right) page.set(x, y, Colors.opaque(20, 20, 20))
        for (y in second.top until second.bottom) for (x in second.left until second.right) page.set(x, y, Colors.opaque(20, 20, 20))

        val compositor = CapturingCompositor()
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                return if (tile.rect.left == 0 && tile.rect.top == 0 && tile.image.width == 420) {
                    listOf(TextRegion(0, first, listOf(TextLine(first, "뭐야")), "뭐야", SourceScript.KOREAN))
                } else {
                    val merged = RectI(90, 60, tile.image.width - 90, tile.image.height - 60)
                    listOf(
                        TextRegion(
                            0,
                            merged,
                            listOf(TextLine(first, "뭐야"), TextLine(second, "이게 뭐야")),
                            "뭐야 이게 뭐야",
                            SourceScript.KOREAN,
                        ),
                    )
                }
            }
        }
        val pipeline = TranslationPipeline(
            recognizer = recognizer,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "GÌ VẬY" }
                },
            ),
            measurer = com.manhwatranslate.core.layout.FakeMonospaceMeasurer(),
            compositor = compositor,
        )
        val result = runBlocking {
            pipeline.process(
                page,
                PipelineOptions(
                    script = SourceScript.AUTO,
                    rotationAngles = listOf(-20f, 20f),
                    sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
                ),
            )
        }
        assertTrue(result.regions.all { it.rotationDegrees == 0f }, "short level bubble must stay at 0°, got ${result.regions}")
    }
}
