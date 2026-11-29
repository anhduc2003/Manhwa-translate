package com.manhwatranslate.core.pipeline

import com.manhwatranslate.core.erase.EraseMode
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.layout.BubbleLayoutAnalyzer
import com.manhwatranslate.core.layout.FakeMonospaceMeasurer
import com.manhwatranslate.core.layout.TextLayout
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.SourceScript
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationLanguage
import com.manhwatranslate.core.render.PageCompositor
import com.manhwatranslate.core.render.RenderItem
import com.manhwatranslate.core.scan.ImageTile
import com.manhwatranslate.core.scan.TextDetector
import com.manhwatranslate.core.scan.TextProposal
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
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

    private fun pipeline(ocr: TileRecognizer? = null, detector: TextDetector? = null): TranslationPipeline = TranslationPipeline(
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
        compositor = object : PageCompositor {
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
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                val local = RectI(note.left - tile.rect.left, note.top - tile.rect.top, note.right - tile.rect.left, note.bottom - tile.rect.top)
                val fromCrop = tile.rect.width < 900
                val text = if (fromCrop) "I SURPRISED YOU" else "OSDINS"
                val confidence = if (fromCrop) 0.95f else 0.5f
                return listOf(
                    TextRegion(
                        id = 0,
                        box = local,
                        lines = listOf(TextLine(local, text)),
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
            override fun detect(image: ArgbImage): List<TextProposal> = emptyList()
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

    /** Flat white page, so both regions fall back to plain rectangular containers. */
    private fun whitePage(width: Int, height: Int): ArgbImage =
        ArgbImage(width, height, IntArray(width * height) { Colors.opaque(250, 250, 250) })

    /** White elliptical bubble on a dark page, erased of lettering, so the interior can be found. */
    private fun bubblePage(bounds: RectI, width: Int = 400, height: Int = 400): ArgbImage {
        val image = ArgbImage.filled(width, height, Colors.opaque(10, 10, 10))
        for (y in bounds.top until bounds.bottom) {
            for (x in bounds.left until bounds.right) {
                val dx = (x - bounds.centerX) / (bounds.width / 2f)
                val dy = (y - bounds.centerY) / (bounds.height / 2f)
                if (dx * dx + dy * dy <= 1f) image.set(x, y, Colors.opaque(250, 250, 250))
            }
        }
        return image
    }

    /** The band a translation is kept inside: the lettering's height plus 30% on both sides. */
    private fun bandOf(region: TextRegion): ClosedFloatingPointRange<Float> {
        val center = (region.lines.minOf { it.box.top } + region.lines.maxOf { it.box.bottom }) / 2f
        val half = region.uprightBox().height * 0.65f
        return (center - half)..(center + half)
    }

    @Test
    fun `a translation the band can hold stays inside the original lettering's band`() {
        val measurer = FakeMonospaceMeasurer()
        val pipeline = pipeline()
        val options = PipelineOptions(script = SourceScript.LATIN)
        val cleaned = bubblePage(RectI(120, 40, 280, 260))
        val lettering = RectI(170, 80, 230, 110)
        val region = TextRegion(
            id = 0,
            box = lettering,
            lines = (0 until 3).map { index ->
                TextLine(
                    RectI(lettering.left, lettering.top + index * 10, lettering.right, lettering.top + (index + 1) * 10),
                    "LINE $index",
                )
            },
            text = "LINE 0 LINE 1 LINE 2",
            originalTextSizePx = 24f,
        )
        val container = BubbleLayoutAnalyzer.interior(cleaned, lettering, lettering)
        val band = bandOf(region)
        println(
            "BAND container=${container.bounds} band=$band " +
                "found=${container.foundOutline}",
        )
        assertTrue(container.bounds.top < band.start && container.bounds.bottom > band.endInclusive)

        val layout = pipeline.layoutFor(region, "Nguoi ta khong the chay thoat khoi cua nay dau", options, cleaned)
        val firstCap = layout.baselineFor(0) - layout.capHeightPx
        val lastBaseline = layout.baselineFor(layout.lines.lastIndex)
        println("BAND fitted size=${layout.textSizePx} lines=${layout.lines.size} caps=[$firstCap,$lastBaseline]")
        assertTrue(layout.fits, "the band should hold this translation at a readable size")
        assertTrue(
            firstCap >= band.start - 0.5f && lastBaseline <= band.endInclusive + 0.5f,
            "block cap band [$firstCap,$lastBaseline] left the lettering band $band",
        )

        val longText = "Nguoi nghi minh co the chay thoat khoi ta sao. Dung mo toi chuyen do nua. ".repeat(3)
        val longLayout = pipeline.layoutFor(region, longText, options, cleaned)
        val longBottom = longLayout.baselineFor(longLayout.lines.lastIndex)
        println("BAND long size=${longLayout.textSizePx} lines=${longLayout.lines.size} lastBaseline=$longBottom")
        assertTrue(
            longBottom > band.endInclusive,
            "a translation the band cannot hold should still use the bubble, stayed at $longBottom",
        )
    }

    @Test
    fun `two regions of one bubble are drawn at one shared size`() {
        val measurer = FakeMonospaceMeasurer()
        val pipeline = pipeline()
        val options = PipelineOptions(script = SourceScript.LATIN)
        val cleaned = bubblePage(RectI(100, 60, 300, 340))
        val topBox = RectI(150, 125, 250, 180)
        val restBox = RectI(130, 200, 270, 280)
        val regions = listOf(
            TextRegion(
                id = 0,
                box = topBox,
                lines = listOf(TextLine(topBox, "NGAC")),
                text = "NGAC",
                originalTextSizePx = 40f,
            ),
            TextRegion(
                id = 1,
                box = restBox,
                lines = listOf(
                    TextLine(RectI(restBox.left, restBox.top, restBox.right, restBox.top + 40), "NHIEN"),
                    TextLine(RectI(restBox.left, restBox.top + 40, restBox.right, restBox.bottom), "HEHE"),
                ),
                text = "NHIEN HEHE",
                originalTextSizePx = 24f,
            ),
        )
        val translations = listOf(
            RegionTranslation(0, "NGAC", "Ngạc hả?"),
            RegionTranslation(1, "NHIEN HEHE", "Nhiên, he he"),
        )
        val own = regions.mapIndexed { index, region ->
            pipeline.layoutFor(region, translations[index].translatedText, options, cleaned)
        }
        println(
            "SIZES own=${own.map { it.textSizePx }} " +
                "containers=${own.map { it.container?.bounds }} " +
                "spans=${own.map { layout -> layout.lineSpans.map { it.width } }}",
        )
        assertTrue(
            kotlin.math.abs(own[0].textSizePx - own[1].textSizePx) > 2f,
            "the test needs two regions of one bubble laid at clearly different sizes, got ${own.map { it.textSizePx }}",
        )

        val layouts = pipeline.layoutsFor(cleaned, regions, translations, options)
        println("SIZES shared=${layouts.map { it.textSizePx }}")
        assertEquals(
            layouts[0].textSizePx,
            layouts[1].textSizePx,
            0.5f,
            "two blocks of one bubble must be set at one size",
        )
    }

    private fun drawnRect(layout: TextLayout, measurer: FakeMonospaceMeasurer): RectI =
        layout.drawnRect(layout.lines.map { measurer.measureWidth(it, layout.textSizePx, layout.font) })

    @Test
    fun `two overlapping regions are not drawn over each other`() {
        val measurer = FakeMonospaceMeasurer()
        val pipeline = pipeline()
        val options = PipelineOptions(script = SourceScript.LATIN)
        val cleaned = whitePage(600, 500)
        val firstBox = RectI(40, 80, 420, 280)
        val secondBox = RectI(100, 100, 480, 300)
        val regions = listOf(
            TextRegion(
                id = 0,
                box = firstBox,
                lines = listOf(TextLine(firstBox, "CANH CONG NAY DA DONG SUOT TRAM NAM ROI")),
                text = "CANH CONG NAY DA DONG SUOT TRAM NAM ROI",
                originalTextSizePx = 24f,
            ),
            TextRegion(
                id = 1,
                box = secondBox,
                lines = listOf(TextLine(secondBox, "CHUA AI QUAY VE CON SONG CA")),
                text = "CHUA AI QUAY VE CON SONG CA",
                originalTextSizePx = 24f,
            ),
        )
        val translations = listOf(
            RegionTranslation(0, regions[0].text, "Cánh cổng này đã đóng suốt trăm năm rồi"),
            RegionTranslation(1, regions[1].text, "Chưa ai quay về còn sống cả"),
        )

        val plainRects = listOf(
            drawnRect(pipeline.layoutFor(regions[0], translations[0].translatedText, options, cleaned), measurer),
            drawnRect(pipeline.layoutFor(regions[1], translations[1].translatedText, options, cleaned), measurer),
        )
        assertTrue(
            plainRects[0].intersects(plainRects[1]),
            "the test needs two regions whose blocks would collide, got $plainRects",
        )

        val layouts = pipeline.layoutsFor(cleaned, regions, translations, options)
        assertEquals(2, layouts.size)
        val rects = layouts.map { drawnRect(it, measurer) }
        assertFalse(rects[0].intersects(rects[1]), "drawn blocks overlap: $rects")
        layouts.forEachIndexed { index, layout ->
            val bounds = layout.container?.bounds
            assertTrue(
                bounds == null || (
                    rects[index].left >= bounds.left && rects[index].right <= bounds.right &&
                        rects[index].top >= bounds.top && rects[index].bottom <= bounds.bottom
                    ),
                "block $index left its container: ${rects[index]} vs $bounds",
            )
        }
    }

    @Test
    fun `the layout reserves room for the outline the compositor will draw`() {
        val measurer = FakeMonospaceMeasurer()
        val pipeline = pipeline()
        val options = PipelineOptions(script = SourceScript.LATIN)
        val region = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO THERE OLD FRIEND")),
            text = "HELLO THERE OLD FRIEND",
            originalTextSizePx = 24f,
            strokeWidthFactor = 0.3f,
        )

        val layout = pipeline.layoutFor(region, "Cánh cổng này đã đóng suốt trăm năm rồi", options)
        val inset = layout.textSizePx * 0.3f
        layout.lines.forEachIndexed { index, line ->
            val span = layout.lineSpans[index]
            val width = measurer.measureWidth(line, layout.textSizePx, layout.font)
            assertTrue(
                width <= span.width - 2 * inset + 0.5f,
                "line '$line' fills its span to the edge, leaving no room for the 0.3 outline",
            )
        }
    }

    @Test
    fun `textSizeScale enlarges text when autoSizeFromOriginal is enabled and disabling it uses roomier size`() {
        val pipeline = pipeline()
        val bubble = RectI(80, 80, 360, 280)
        val region = TextRegion(
            id = 0,
            box = bubble,
            lines = listOf(TextLine(RectI(120, 160, 320, 185), "HELLO")),
            text = "HELLO",
            originalTextSizePx = 22f,
        )
        val normal = pipeline.layoutFor(region, "Xin chào", PipelineOptions(script = SourceScript.LATIN))
        val scaledUp = pipeline.layoutFor(
            region,
            "Xin chào",
            PipelineOptions(
                script = SourceScript.LATIN,
                render = com.manhwatranslate.core.render.RenderStyle(textSizeScale = 1.6f),
            ),
        )
        assertTrue(
            scaledUp.textSizePx > normal.textSizePx + 4f,
            "textSizeScale=1.6 (${scaledUp.textSizePx}) should be clearly larger than 1.0 (${normal.textSizePx})",
        )

        val autoOff = pipeline.layoutFor(
            region,
            "Xin chào",
            PipelineOptions(
                script = SourceScript.LATIN,
                render = com.manhwatranslate.core.render.RenderStyle(autoSizeFromOriginal = false),
            ),
        )
        assertTrue(
            autoOff.textSizePx > normal.textSizePx + 6f,
            "autoSizeFromOriginal=false (${autoOff.textSizePx}) should expand past ${normal.textSizePx}",
        )
    }
}
