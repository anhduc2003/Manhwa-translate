package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.erase.BackgroundFiller
import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.erase.TextMask
import com.manhwatranslate.core.erase.TextMaskBuilder
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

class TranslationPipelineTest {

    private val box = RectI(300, 250, 700, 320)

    /** Grainy bubble with letter-like bars, so surface fill and diffusion differ. */
    private fun grainyBubble(): ArgbImage {
        val random = java.util.Random(7)
        val image = ArgbImage(900, 600, IntArray(900 * 600) {
            val shade = 130 + random.nextInt(50)
            Colors.opaque(shade, shade, shade)
        })
        for (y in box.top until box.bottom) {
            for (x in box.left until box.right) {
                if ((x - box.left) / 8 % 2 == 0) image.set(x, y, Colors.opaque(15, 15, 15))
            }
        }
        return image
    }

    private fun pipeline(
        ocr: TileRecognizer? = null,
        detector: TextDetector? = null,
        compositor: PageCompositor? = null,
    ): TranslationPipeline = TranslationPipeline(
        textDetector = detector,
        recognizer = ocr ?: object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = listOf(
                TextRegion(
                    id = 0,
                    box = box,
                    lines = listOf(
                        TextLine(RectI(box.left, box.top, box.right, box.top + 35), "HELLO THERE"),
                        TextLine(RectI(box.left, box.top + 35, box.right, box.bottom), "OLD FRIEND"),
                    ),
                    text = "HELLO THERE OLD FRIEND",
                ),
            )
        },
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
        measurer = FakeMonospaceMeasurer(),
        compositor = compositor ?: object : PageCompositor {
            override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
        },
    )

    @Test
    fun `erase mode from options reaches the eraser`() {
        val solid = runPipeline(EraseMode.SOLID)
        val diffusion = runPipeline(EraseMode.DIFFUSION)
        val solidSpread = interiorSpread(solid)
        val diffusionSpread = interiorSpread(diffusion)
        println("SOLID spread=$solidSpread DIFFUSION spread=$diffusionSpread")
        assertTrue(solidSpread < 12f, "surface fill should leave a smooth patch, spread was $solidSpread")
        assertTrue(
            diffusionSpread > solidSpread * 1.5f,
            "diffusion should carry the grain in, spreads were $solidSpread and $diffusionSpread",
        )
    }

    @Test
    fun `the drawn size follows the size measured on the page`() {
        val pipeline = pipeline()
        val options = PipelineOptions(script = SourceScript.LATIN)
        val loud = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO")),
            text = "HELLO",
            originalTextSizePx = 46f,
        )
        val whispered = loud.copy(id = 1, originalTextSizePx = 13f)

        val loudLayout = pipeline.layoutFor(loud, "XIN CHAO", options)
        val whisperedLayout = pipeline.layoutFor(whispered, "XIN CHAO", options)

        assertTrue(
            loudLayout.textSizePx > whisperedLayout.textSizePx * 1.5f,
            "a 46px original drew at ${loudLayout.textSizePx} and a 13px one at ${whisperedLayout.textSizePx}",
        )
    }

    @Test
    fun `a page of mixed sizes draws each block at its own size`() {
        // A page sets its dialogue at one size and its whispers and shouts at others. Pulling every
        // block toward the page's median is what drew an 18px whisper at 24px and a 46px shout at
        // 29px, so the block's own measurement is what the translation is drawn at.
        val pipeline = pipeline()
        val options = PipelineOptions(script = SourceScript.LATIN)
        val loud = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO")),
            text = "HELLO",
            originalTextSizePx = 46f,
        )
        val whispered = loud.copy(id = 1, originalTextSizePx = 13f)

        val loudLayout = pipeline.layoutFor(loud, "XIN CHAO", options, cleaned = null, pageLetteringPx = 24f)
        val whisperedLayout = pipeline.layoutFor(whispered, "XIN CHAO", options, cleaned = null, pageLetteringPx = 24f)

        assertTrue(
            loudLayout.textSizePx >= 40f,
            "a 46px original on a 24px page drew at ${loudLayout.textSizePx}",
        )
        assertTrue(
            whisperedLayout.textSizePx <= 16f,
            "a 13px original on a 24px page drew at ${whisperedLayout.textSizePx}",
        )
    }

    @Test
    fun `a measurement far from the page is pulled back to it`() {
        // A box the scan stage grew over two lines reads twice the lettering; that is the box being
        // wrong, not the artist drawing one bubble four times the size of the rest of the page.
        val pipeline = pipeline()
        val options = PipelineOptions(script = SourceScript.LATIN)
        val outlier = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO")),
            text = "HELLO",
            originalTextSizePx = 90f,
        )
        val layout = pipeline.layoutFor(outlier, "XIN CHAO", options, cleaned = null, pageLetteringPx = 24f)
        assertTrue(
            layout.textSizePx <= 24f * 2f * 1.08f + 0.5f,
            "a 90px measurement on a 24px page drew at ${layout.textSizePx}",
        )
    }

    @Test
    fun `a block with no measurement takes the page's size`() {
        val pipeline = pipeline()
        val options = PipelineOptions(script = SourceScript.LATIN)
        val unmeasured = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO")),
            text = "HELLO",
            originalTextSizePx = 0f,
        )
        val layout = pipeline.layoutFor(unmeasured, "XIN CHAO", options, cleaned = null, pageLetteringPx = 24f)
        assertTrue(
            layout.textSizePx in 20f..27f,
            "a block with no measurement on a 24px page drew at ${layout.textSizePx}",
        )
    }

    @Test
    fun `auto script is decided on the first text tile and reused for the rest of the page`() {
        val scripts = ArrayList<SourceScript>()
        val ocr = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                scripts += script
                val at = RectI(tile.rect.left + 10, tile.rect.top + 10, tile.rect.left + 300, tile.rect.top + 60)
                return listOf(
                    TextRegion(
                        id = 0,
                        box = at,
                        lines = listOf(TextLine(at, "HELLO THERE FRIEND")),
                        text = "HELLO THERE FRIEND",
                        script = SourceScript.LATIN,
                    ),
                )
            }
        }
        runBlocking {
            pipeline(ocr).process(
                grainyBubble(),
                PipelineOptions(script = SourceScript.AUTO, maxTileHeight = 200),
            )
        }
        assertTrue(scripts.size > 2, "expected several tiles, saw ${scripts.size} reads")
        assertEquals(SourceScript.AUTO, scripts.first())
        assertEquals(listOf(SourceScript.LATIN), scripts.drop(1).distinct())
    }

    @Test
    fun `a low-confidence region is read again from its own crop`() {
        val note = RectI(340, 320, 620, 360)
        val ocr = object : TileRecognizer {
            // Recognizers report page coordinates: they add the tile origin to their own boxes.
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                val fromCrop = tile.rect.width < 900
                val text = if (fromCrop) "I SURPRISED YOU" else "OSDINS"
                val confidence = if (fromCrop) 0.95f else 0.5f
                return listOf(
                    TextRegion(
                        id = 0,
                        box = note,
                        lines = listOf(TextLine(note, text)),
                        text = text,
                        script = SourceScript.LATIN,
                        confidence = confidence,
                    ),
                )
            }
        }
        val result = runBlocking {
            pipeline(ocr).process(grainyBubble(), PipelineOptions(script = SourceScript.LATIN, maxTileHeight = 900))
        }
        assertEquals(listOf("I SURPRISED YOU"), result.regions.map { it.text })
        assertTrue(
            result.regions.single().box.contains(note),
            "the re-read must stay where the text is, was ${result.regions.single().box}",
        )
    }

    @Test
    fun `an area read again comes back in page coordinates and as an erased crop of its size`() {
        val area = RectI(250, 200, 750, 380)
        val ocr = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                val at = RectI(tile.rect.left + 40, tile.rect.top + 40, tile.rect.left + 300, tile.rect.top + 90)
                return listOf(TextRegion(id = 0, box = at, lines = listOf(TextLine(at, "HELLO THERE FRIEND")), text = "HELLO THERE FRIEND", script = SourceScript.LATIN))
            }
        }
        val reading = runBlocking {
            pipeline(ocr).readArea(grainyBubble(), area, PipelineOptions(script = SourceScript.LATIN))
        }
        assertEquals(area.width, reading.cleaned.width)
        assertEquals(area.height, reading.cleaned.height)
        assertEquals(area.left + 40, reading.regions.single().box.left)
        assertEquals(area.top + 40, reading.regions.single().box.top)
    }

    @Test
    fun `tilted passes run only on tiles the detector finds lettering in`() {
        val widths = ArrayList<Int>()
        val ocr = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                widths += tile.rect.width
                val at = RectI(tile.rect.left + 10, tile.rect.top + 10, tile.rect.left + 300, tile.rect.top + 60)
                return listOf(
                    TextRegion(
                        id = 0,
                        box = at,
                        lines = listOf(TextLine(at, "HELLO THERE FRIEND")),
                        text = "HELLO THERE FRIEND",
                        script = SourceScript.LATIN,
                    ),
                )
            }
        }
        val options = PipelineOptions(script = SourceScript.LATIN, maxTileHeight = 200, rotationAngles = listOf(20f))
        val blind = object : TextDetector {
            override fun detect(image: ArgbImage): List<RectI> = emptyList()
        }

        runBlocking { pipeline(ocr).process(grainyBubble(), options) }
        assertTrue(widths.any { it != 900 }, "without a detector the tilted passes should run")

        widths.clear()
        runBlocking { pipeline(ocr, blind).process(grainyBubble(), options.copy(detectMissedText = true)) }
        assertEquals(setOf(900), widths.toSet())
    }

    private fun interiorSpread(image: ArgbImage): Float {
        val inner = box.expanded(-4)
        val values = ArrayList<Float>()
        for (y in inner.top until inner.bottom) {
            for (x in inner.left until inner.right) values.add(Colors.luminance(image.get(x, y)))
        }
        val mean = values.average().toFloat()
        val variance = values.sumOf { val d = it - mean; (d * d).toDouble() } / values.size
        return sqrt(variance).toFloat()
    }

    private fun runPipeline(mode: EraseMode): ArgbImage = runBlocking {
        pipeline().process(
            grainyBubble(),
            PipelineOptions(script = SourceScript.LATIN, eraseMode = mode),
        ).cleanedImage
    }

    @Test
    fun `a very tall page is processed in bands without losing a region`() {
        val pageHeight = 4000
        val pageWidth = 900
        val image = ArgbImage.filled(pageWidth, pageHeight, Colors.opaque(250, 250, 250))
        val boxes = (0 until 8).map { index ->
            val top = 260 + index * 460
            RectI(120, top, 700, top + 40)
        }
        for (box in boxes) {
            for (y in box.top until box.bottom) {
                for (x in box.left until box.right) image.set(x, y, Colors.opaque(15, 15, 15))
            }
        }
        val pipeline = TranslationPipeline(
            recognizer = DarkBlocks,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "DONG $it" }
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
        )
        val result = runBlocking {
            System.setProperty("erase.debug","1")
            pipeline.process(
                image,
                PipelineOptions(
                    script = SourceScript.LATIN,
                    maxTileHeight = 700,
                    maxBandHeight = 900,
                ),
            )
        }
        assertEquals(pageHeight, result.image.height)
        result.regions.forEach { r ->
            println("RES region=${r.id} box=${r.box} corner=${Colors.luminance(result.cleanedImage.get(r.box.left + 4, r.box.top + 4))} center=${Colors.luminance(result.cleanedImage.get(r.box.centerX, r.box.centerY))}")
        }
        assertEquals(boxes.size, result.regions.size, "every block should survive the band seams")
        assertEquals(boxes.size, result.translations.size)
        result.regions.forEachIndexed { index, region ->
            assertEquals(boxes[index].top, region.box.top, "region $index moved")
            assertTrue(
                Colors.luminance(result.cleanedImage.get(region.box.left + 4, region.box.top + 4)) > 150f,
                "region $index was not erased",
            )
        }
    }

    @Test
    fun `lettering that cannot be masked is left as drawn and never written over`() {
        // A builder that declines every mask stands in for the page the fill could not read: the
        // strokes are there and nothing may be painted over them.
        val page = grainyBubble()
        val drawn = ArrayList<RenderItem>()
        val pipeline = TranslationPipeline(
            recognizer = object : TileRecognizer {
                override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = listOf(
                    TextRegion(
                        id = 0,
                        box = box,
                        lines = listOf(TextLine(box, "HELLO THERE FRIEND")),
                        text = "HELLO THERE FRIEND",
                        script = SourceScript.LATIN,
                    ),
                )
            },
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "XIN CHAO BAN HIEN" }
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
                    drawn += items
                    return page
                }
            },
            maskBuilder = TextMaskBuilder(TextMaskBuilder.Options(minCoverage = 1f)),
        )

        val result = runBlocking { pipeline.process(page, PipelineOptions(script = SourceScript.LATIN)) }

        assertEquals(1, result.unerased.size, "the region whose mask could not be built is reported")
        assertTrue(result.regions.isEmpty(), "it is not translated either")
        assertTrue(drawn.isEmpty(), "nothing may be drawn over lettering that is still on the page")
        assertTrue(result.image.pixels.contentEquals(page.pixels), "the page stays exactly as the artist drew it")
        assertTrue(
            result.warnings.any { it == "Giữ nguyên 1 vùng chưa xoá được chữ gốc" },
            "the report tells the reader how many blocks are still in the original language: ${result.warnings}",
        )
    }

    /**
     * A box that landed on a dark rule running through a shaded field. What gets read as lettering
     * is the rule itself, and its mask is many times the box: filling it laid one flat colour over
     * a gradient the page had. The page keeps its drawing instead.
     */
    @Test
    fun `lettering that spreads far past its own box is the background, not text`() {
        val page = ArgbImage.filled(400, 300, Colors.opaque(40, 77, 145))
        for (y in 100 until 200) {
            for (x in 196 until 204) page.set(x, y, Colors.opaque(6, 8, 14))
        }
        val box = RectI(196, 140, 204, 156)
        val drawn = ArrayList<RenderItem>()
        val pipeline = TranslationPipeline(
            recognizer = object : TileRecognizer {
                override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = listOf(
                    TextRegion(
                        id = 0,
                        box = box,
                        lines = listOf(TextLine(box, "1")),
                        text = "1",
                        script = SourceScript.LATIN,
                    ),
                )
            },
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "MOT" }
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
                    drawn += items
                    return page
                }
            },
        )

        val result = runBlocking { pipeline.process(page, PipelineOptions(script = SourceScript.LATIN)) }

        assertEquals(1, result.unerased.size, "the mis-read box is reported instead of painted")
        assertTrue(drawn.isEmpty(), "nothing is drawn over a box that was never lettering")
        assertTrue(result.image.pixels.contentEquals(page.pixels), "the rule and the field keep their pixels")
    }

    @Test
    fun `a mask that covers a negligible share of its box is not a mask`() {
        val page = grainyBubble()
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO THERE")),
            text = "HELLO THERE",
        )
        assertTrue(TextMaskBuilder().build(page, region) != null, "the grainy caption is lettering")
        assertTrue(
            TextMaskBuilder(TextMaskBuilder.Options(minCoverage = 1f)).build(page, region) == null,
            "a builder told to require full coverage declines it",
        )
    }

    @Test
    fun `a container that cannot hold the source box falls back to the box`() {
        val page = ArgbImage.filled(600, 400, Colors.opaque(250, 250, 250))
        // Walls a sliver: a dark frame inside the lettering box, narrower than the box itself.
        val frame = RectI(240, 150, 400, 250)
        for (x in frame.left until frame.right) {
            page.set(x, frame.top, Colors.opaque(10, 10, 10))
            page.set(x, frame.bottom - 1, Colors.opaque(10, 10, 10))
        }
        for (y in frame.top until frame.bottom) {
            page.set(frame.left, y, Colors.opaque(10, 10, 10))
            page.set(frame.right - 1, y, Colors.opaque(10, 10, 10))
        }
        val region = TextRegion(
            id = 0,
            box = RectI(120, 120, 500, 290),
            lines = listOf(TextLine(RectI(120, 120, 500, 160), "HELLO THERE FRIEND")),
            text = "HELLO THERE FRIEND",
            script = SourceScript.LATIN,
        )
        val layout = pipeline().layoutFor(
            region,
            "Cánh cổng này đã đóng suốt trăm năm rồi, chưa một ai quay về còn sống cả.",
            PipelineOptions(script = SourceScript.LATIN),
            page,
        )
        println("layout box=${layout.box} frame=$frame text=${layout.textSizePx}")
        assertTrue(
            layout.box.width > frame.width,
            "the block used the frame's sliver (${layout.box}) instead of the source box",
        )
    }

    /**
     * A banded page must reach the backend in one call. A long webtoon strip is cut into several
     * bands, and one round trip per band is what made cloud translation feel slow.
     */
    @Test
    fun `a banded page is translated in a single backend call`() {
        val pageHeight = 4000
        val pageWidth = 900
        val image = ArgbImage.filled(pageWidth, pageHeight, Colors.opaque(250, 250, 250))
        val boxes = (0 until 8).map { index ->
            val top = 260 + index * 460
            RectI(120, top, 700, top + 40)
        }
        for (box in boxes) {
            for (y in box.top until box.bottom) {
                for (x in box.left until box.right) image.set(x, y, Colors.opaque(15, 15, 15))
            }
        }
        var calls = 0
        val pipeline = TranslationPipeline(
            recognizer = DarkBlocks,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> {
                        calls++
                        return texts.map { "DONG $it" }
                    }
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
        )
        val result = runBlocking {
            System.setProperty("erase.debug","1")
            pipeline.process(
                image,
                PipelineOptions(
                    script = SourceScript.LATIN,
                    maxTileHeight = 700,
                    maxBandHeight = 900,
                ),
            )
        }
        assertEquals(1, calls, "the whole page should reach the backend in one call")
        assertEquals(boxes.size, result.regions.size)
        assertEquals(boxes.size, result.translations.size)
        assertTrue(result.translations.all { it.translatedText.startsWith("DONG ") })
    }

    @Test
    fun `a bubble straddling a band seam is erased and drawn cleanly on both sides`() {
        val pageWidth = 720
        val pageHeight = 2000
        val image = ArgbImage.filled(pageWidth, pageHeight, Colors.opaque(252, 252, 252))
        // Two-line speech bubble straddling forced band boundary y = 1000 (centerY = 985 in band 1,
        // bottom line = 1020..1060 in band 2).
        val line1 = RectI(220, 910, 500, 950)
        val line2 = RectI(220, 1020, 500, 1060)
        val bubbleBox = RectI(216, 906, 504, 1064)
        for (line in listOf(line1, line2)) {
            for (y in line.top until line.bottom) {
                for (x in line.left until line.right) image.set(x, y, Colors.opaque(16, 16, 16))
            }
        }
        val regionRecognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                if (tile.rect.top > 900 || tile.rect.bottom < 1070) return emptyList()
                return listOf(
                    TextRegion(
                        id = 0,
                        box = bubbleBox,
                        lines = listOf(TextLine(line1, "ABOUT"), TextLine(line2, "WHAT?")),
                        text = "ABOUT WHAT?",
                        script = SourceScript.LATIN,
                    ),
                )
            }
        }
        val paintCompositor = object : PageCompositor {
            override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage {
                val out = page.copy()
                for (item in items) {
                    val b = item.layout.box
                    for (y in b.top.coerceAtLeast(0) until b.bottom.coerceAtMost(out.height)) {
                        for (x in b.left.coerceAtLeast(0) until b.right.coerceAtMost(out.width)) {
                            out.set(x, y, Colors.opaque(20, 80, 220))
                        }
                    }
                }
                return out
            }
        }
        val seamPipeline = TranslationPipeline(
            recognizer = regionRecognizer,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "VE CAI GI CO?" }
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = paintCompositor,
        )
        val result = runBlocking {
            seamPipeline.process(
                image,
                PipelineOptions(
                    script = SourceScript.LATIN,
                    maxTileHeight = 1400,
                    maxBandHeight = 1000,
                    bandSearchPx = 0,
                    sfxSensitivity = com.manhwatranslate.core.scan.SfxSensitivity.OFF,
                ),
            )
        }
        assertTrue(
            Colors.luminance(result.cleanedImage.get(360, 1040)) > 200f,
            "bottom line below band seam must be completely erased",
        )
        assertTrue(
            Colors.blue(result.image.get(360, 930)) > 180 &&
                Colors.blue(result.image.get(360, 1040)) > 180,
            "translation must be rendered continuously on both sides of the band seam",
        )
    }

    @Test
    fun `a broken recognizer falls back to the backup`() {
        val page = ArgbImage.filled(600, 600, Colors.opaque(250, 250, 250))
        val box = RectI(120, 100, 320, 120)
        for (y in box.top until box.bottom) {
            for (x in box.left until box.right) page.set(x, y, Colors.opaque(20, 20, 20))
        }
        val broken = object : TileRecognizer {
            override suspend fun recognize(
                tile: ImageTile,
                script: SourceScript,
            ): List<TextRegion> = throw IllegalStateException("Lỗi dịch HTTP 404")
        }
        val working = object : TileRecognizer {
            override suspend fun recognize(
                tile: ImageTile,
                script: SourceScript,
            ): List<TextRegion> = listOf(
                TextRegion(
                    id = 0,
                    box = box,
                    lines = listOf(TextLine(box, "HELLO THERE MY FRIEND")),
                    text = "HELLO THERE MY FRIEND",
                ),
            )
        }
        val pipeline = TranslationPipeline(
            recognizer = broken,
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "DONG $it" }
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
            backupRecognizer = working,
        )
        val result = runBlocking {
            System.setProperty("erase.debug","1")
            pipeline.process(page, PipelineOptions(script = SourceScript.LATIN, maxTileHeight = 1800))
        }
        assertEquals(
            1,
            result.regions.size,
            "backup failed: warnings=${result.warnings} skipped=${result.skipped.size}",
        )
        assertTrue(result.warnings.any { it.contains("chuyển sang đọc chữ trên máy") })
    }

    @Test
    fun `a page the first pass misses is scanned again with smaller tiles`() {
        val page = ArgbImage.filled(600, 2000, Colors.opaque(250, 250, 250))
        val band = RectI(120, 100, 320, 120)
        for (y in band.top until band.bottom) {
            for (x in band.left until band.right) page.set(x, y, Colors.opaque(20, 20, 20))
        }
        val pipeline = TranslationPipeline(
            recognizer = object : TileRecognizer {
                override suspend fun recognize(
                    tile: ImageTile,
                    script: SourceScript,
                ): List<TextRegion> = if (tile.image.height in 700..1000) {
                    listOf(
                        TextRegion(
                            id = 0,
                            box = band,
                            lines = listOf(TextLine(band, "SMALL PRINT")),
                            text = "SMALL PRINT",
                        ),
                    )
                } else {
                    emptyList()
                }
            },
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts.map { "DONG $it" }
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
        )
        val result = runBlocking {
            System.setProperty("erase.debug","1")
            pipeline.process(
                page,
                PipelineOptions(script = SourceScript.LATIN, maxTileHeight = 1800),
            )
        }
        assertEquals(
            1,
            result.regions.size,
            "retry should find it; warnings=${result.warnings} skipped=${result.skipped.size}",
        )
    }

    @Test
    fun `a flat tile is not sent to the recognizer`() {
        val seen = ArrayList<Int>()
        val pipeline = TranslationPipeline(
            recognizer = object : TileRecognizer {
                override suspend fun recognize(
                    tile: ImageTile,
                    script: SourceScript,
                ): List<TextRegion> {
                    seen += tile.rect.top
                    return emptyList()
                }
            },
            translationService = TranslationService(
                object : TranslationProvider {
                    override val id = "test"
                    override val displayName = "Test"
                    override suspend fun translate(
                        texts: List<String>,
                        sourceLanguage: SourceScript,
                        target: TranslationLanguage,
                    ): List<String> = texts
                },
            ),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
        )
        val page = ArgbImage.filled(600, 3000, Colors.opaque(250, 250, 250))
        runBlocking {
            System.setProperty("erase.debug","1")
            pipeline.process(
                page,
                PipelineOptions(script = SourceScript.LATIN, maxTileHeight = 700),
            )
        }
        assertTrue(seen.isEmpty(), "an empty margin has no lettering to recognize")
    }

    /** Finds the dark blocks in whatever slice it is handed, like a real recognizer would. */
    @Test
    fun `translation starts before the erase pass finishes`() = runBlocking {
        val translationStarted = CountDownLatch(1)
        val releaseTranslation = CountDownLatch(1)
        val eraseStarted = CountDownLatch(1)
        val releaseErase = CountDownLatch(1)
        val provider = object : TranslationProvider {
            override val id = "slow"
            override val displayName = "Slow"
            override suspend fun translate(
                texts: List<String>,
                sourceLanguage: SourceScript,
                target: TranslationLanguage,
            ): List<String> {
                translationStarted.countDown()
                releaseTranslation.await(5, TimeUnit.SECONDS)
                return texts.map { "XIN CHAO" }
            }
        }
        val filler = object : BackgroundFiller {
            override fun fill(crop: ArgbImage, mask: TextMask): ArgbImage {
                eraseStarted.countDown()
                releaseErase.await(5, TimeUnit.SECONDS)
                return crop
            }
        }
        val pipeline = TranslationPipeline(
            recognizer = object : TileRecognizer {
                override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = listOf(
                    TextRegion(
                        id = 0,
                        box = box,
                        lines = listOf(TextLine(box, "HELLO THERE OLD FRIEND")),
                        text = "HELLO THERE OLD FRIEND",
                        script = SourceScript.LATIN,
                    ),
                )
            },
            translationService = TranslationService(provider),
            measurer = FakeMonospaceMeasurer(),
            compositor = object : PageCompositor {
                override fun compose(page: ArgbImage, items: List<RenderItem>): ArgbImage = page
            },
            backgroundFiller = filler,
            overlapTranslationWithErase = true,
        )
        val job = launch(Dispatchers.Default) {
            pipeline.process(
                grainyBubble(),
                PipelineOptions(script = SourceScript.LATIN, eraseMode = EraseMode.MODEL),
            )
        }
        try {
            assertTrue(eraseStarted.await(5, TimeUnit.SECONDS), "the erase pass never started")
            assertTrue(
                translationStarted.await(1, TimeUnit.SECONDS),
                "the translation waited for the erase pass instead of overlapping it",
            )
        } finally {
            releaseErase.countDown()
            releaseTranslation.countDown()
        }
        withTimeout(10_000) { job.join() }
    }

    private object DarkBlocks : TileRecognizer {        override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
            val found = ArrayList<TextRegion>()
            var currentTop = -1
            var currentBottom = -1
            var left = Int.MAX_VALUE
            var right = -1
            for (y in 0 until tile.image.height) {
                var darkRow = false
                for (x in 0 until tile.image.width) {
                    if (Colors.luminance(tile.image.get(x, y)) < 100f) {
                        darkRow = true
                        left = minOf(left, x)
                        right = maxOf(right, x + 1)
                    }
                }
                if (darkRow) {
                    if (currentTop < 0) currentTop = y
                    currentBottom = y + 1
                } else if (currentTop >= 0) {
                    found += blockOf(left, currentTop, right, currentBottom, found.size)
                    currentTop = -1
                    left = Int.MAX_VALUE
                    right = -1
                }
            }
            if (currentTop >= 0) found += blockOf(left, currentTop, right, currentBottom, found.size)
            return found.map { it.copy(box = it.box.translated(tile.rect.left, tile.rect.top)) }
        }

        private fun blockOf(left: Int, top: Int, right: Int, bottom: Int, index: Int): TextRegion {
            val box = RectI(left, top, right, bottom)
            return TextRegion(
                id = index,
                box = box,
                lines = listOf(TextLine(box, "TEXT BLOCK $index")),
                text = "TEXT BLOCK $index",
            )
        }
    }

    @Test
    fun `contained fragment inside grouped bubble is merged instead of overlapping`() = runBlocking {
        val image = ArgbImage.filled(360, 260, Colors.opaque(255, 255, 255))
        val ink = Colors.opaque(14, 14, 14)
        for (y in 44 until 68) {
            for (x in 55 until 295) if ((x - 55) % 10 < 5) image.set(x, y, ink)
        }
        for (y in 86 until 110) {
            for (x in 64 until 126) if ((x - 64) % 10 < 5) image.set(x, y, ink)
            for (x in 154 until 286) if ((x - 154) % 10 < 5) image.set(x, y, ink)
        }
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> = listOf(
                TextRegion(
                    id = 0,
                    box = RectI(50, 40, 300, 70),
                    lines = listOf(TextLine(RectI(50, 40, 300, 70), "SUCKING MY TITS")),
                    text = "SUCKING MY TITS",
                ),
                TextRegion(
                    id = 1,
                    box = RectI(150, 84, 290, 114),
                    lines = listOf(TextLine(RectI(150, 84, 290, 114), "THAT")),
                    text = "THAT",
                ),
                TextRegion(
                    id = 2,
                    box = RectI(60, 84, 130, 114),
                    lines = listOf(TextLine(RectI(60, 84, 130, 114), "LIKE")),
                    text = "LIKE",
                    rotationDegrees = 12f,
                ),
            )
        }
        val result = pipeline(ocr = recognizer).process(image, PipelineOptions())
        assertEquals(1, result.regions.size, "contained tilted fragment must merge into the bubble region")
        assertTrue(result.regions.first().text.contains("LIKE"))
    }
}
