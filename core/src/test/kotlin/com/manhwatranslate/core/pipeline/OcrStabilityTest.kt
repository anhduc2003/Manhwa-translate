package com.manhwatranslate.core.pipeline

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
import com.manhwatranslate.core.translate.TranslationProvider
import com.manhwatranslate.core.translate.TranslationService
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * The OCR scheduling and re-read rules an automatically translated page depends on: how many
 * tiles are read at once before the page's script is known, and which second opinion is allowed
 * to replace a region the first pass was unsure of.
 */
class OcrStabilityTest {

    /** Grainy page: no tile reads as a flat margin, so every tile goes through the recognizer. */
    private fun grainyPage(width: Int = 900, height: Int = 600): ArgbImage {
        val random = java.util.Random(11)
        return ArgbImage(width, height, IntArray(width * height) {
            val shade = 148 + random.nextInt(24)
            Colors.opaque(shade, shade, shade)
        })
    }

    /** Paper with one line of dark lettering, so the erase stage has something clean to remove. */
    private fun letteredPage(width: Int = 900, height: Int = 600): ArgbImage {
        val image = ArgbImage(width, height, IntArray(width * height) { Colors.opaque(250, 250, 250) })
        for (y in 250 until 290) {
            for (x in 300 until 600) {
                if ((x - 300) / 8 % 2 == 0) image.set(x, y, Colors.opaque(20, 20, 20))
            }
        }
        return image
    }

    private fun pipeline(recognizer: TileRecognizer): TranslationPipeline = TranslationPipeline(
        recognizer = recognizer,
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
    fun `a page whose script never locks still reads its tiles in parallel`() = runBlocking {
        val running = AtomicInteger(0)
        val peak = AtomicInteger(0)
        val reads = AtomicInteger(0)
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                reads.incrementAndGet()
                val now = running.incrementAndGet()
                peak.accumulateAndGet(now) { first, second -> maxOf(first, second) }
                try {
                    delay(40)
                    val at = RectI(tile.rect.left + 20, tile.rect.top + 30, tile.rect.left + 500, tile.rect.top + 70)
                    return listOf(
                        TextRegion(
                            id = 0,
                            box = at,
                            lines = listOf(TextLine(at, "HELLO THERE FRIEND")),
                            text = "HELLO THERE FRIEND",
                            // An AUTO answer never names a script, so nothing on this page can lock
                            // one; the reader must not wait for a lock that never comes.
                            script = SourceScript.AUTO,
                        ),
                    )
                } finally {
                    running.decrementAndGet()
                }
            }
        }
        pipeline(recognizer).process(
            grainyPage(),
            PipelineOptions(
                script = SourceScript.AUTO,
                maxTileHeight = 200,
                rotationAngles = emptyList(),
                maxConcurrentOcrTiles = 2,
            ),
        )
        assertTrue(reads.get() > 3, "expected a page of several tiles, saw ${reads.get()} reads")
        assertTrue(peak.get() >= 2, "expected overlapping tile reads, peak concurrency was ${peak.get()}")
    }

    private fun rereadingPipeline(
        first: TextRegion,
        second: TextRegion,
        calls: AtomicInteger,
    ): TranslationPipeline {
        val recognizer = object : TileRecognizer {
            override suspend fun recognize(tile: ImageTile, script: SourceScript): List<TextRegion> {
                val index = calls.incrementAndGet()
                return listOf(if (index == 1) first else second)
            }
        }
        return pipeline(recognizer)
    }

    @Test
    fun `a re-read that grabbed the next line is refused`() = runBlocking {
        val box = RectI(300, 250, 600, 290)
        val first = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO THERE MY FRIEND")),
            text = "HELLO THERE MY FRIEND",
            script = SourceScript.LATIN,
            confidence = 0.30f,
        )
        // The padded crop is everything the second pass was allowed to look at; answering with all
        // of it means it read the line above or below as well.
        val reread = TextRegion(
            id = 0,
            box = RectI(280, 230, 620, 310),
            lines = listOf(TextLine(RectI(280, 230, 620, 310), "HELLO THERE MY FRIEND AGAIN")),
            text = "HELLO THERE MY FRIEND AGAIN",
            script = SourceScript.LATIN,
            confidence = 0.95f,
        )
        val calls = AtomicInteger(0)
        val result = rereadingPipeline(first, reread, calls).process(
            letteredPage(),
            PipelineOptions(script = SourceScript.LATIN, rotationAngles = emptyList()),
        )
        assertEquals(2, calls.get(), "the low-confidence region should have been re-read once")
        val kept = result.regions.single()
        assertEquals("HELLO THERE MY FRIEND", kept.text)
        assertTrue(kept.box.height < 72, "the merged box was accepted: ${kept.box}")
    }

    @Test
    fun `a re-read that dropped most of the text is refused`() = runBlocking {
        val box = RectI(300, 250, 600, 290)
        val first = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "I NEVER THOUGHT IT WOULD END")),
            text = "I NEVER THOUGHT IT WOULD END",
            script = SourceScript.LATIN,
            confidence = 0.30f,
        )
        // The crop was padded, so a confident answer that kept five of the twenty-one letters read
        // the part of the line it could see and lost the rest. It is not a better reading.
        val reread = TextRegion(
            id = 0,
            box = RectI(300, 250, 600, 290),
            lines = listOf(TextLine(RectI(300, 250, 600, 290), "WOULD")),
            text = "WOULD",
            script = SourceScript.LATIN,
            confidence = 0.95f,
        )
        val calls = AtomicInteger(0)
        val result = rereadingPipeline(first, reread, calls).process(
            letteredPage(),
            PipelineOptions(script = SourceScript.LATIN, rotationAngles = emptyList()),
        )
        assertEquals(2, calls.get(), "the low-confidence region should have been re-read once")
        assertEquals("I NEVER THOUGHT IT WOULD END", result.regions.single().text)
    }

    @Test
    fun `a re-read that found the whole line is accepted`() = runBlocking {
        val box = RectI(300, 250, 600, 290)
        val first = TextRegion(
            id = 0,
            box = box,
            lines = listOf(TextLine(box, "HELLO THERE")),
            text = "HELLO THERE",
            script = SourceScript.LATIN,
            confidence = 0.30f,
        )
        val reread = TextRegion(
            id = 0,
            box = RectI(295, 245, 605, 295),
            lines = listOf(TextLine(RectI(295, 245, 605, 295), "HELLO THERE MY FRIEND")),
            text = "HELLO THERE MY FRIEND",
            script = SourceScript.LATIN,
            confidence = 0.92f,
        )
        val calls = AtomicInteger(0)
        val result = rereadingPipeline(first, reread, calls).process(
            letteredPage(),
            PipelineOptions(script = SourceScript.LATIN, rotationAngles = emptyList()),
        )
        val kept = result.regions.single()
        assertEquals("HELLO THERE MY FRIEND", kept.text)
        assertTrue(
            kept.box.left < 320 && kept.box.top < 270,
            "the re-read box is not where it was found: ${kept.box}",
        )
    }

    @Test
    fun `a multi-line low-confidence region is not replaced by a single-line re-read`() = runBlocking {
        val first = TextRegion(
            id = 0,
            box = RectI(300, 250, 600, 330),
            lines = listOf(
                TextLine(RectI(300, 250, 600, 286), "KEEP GOING"),
                TextLine(RectI(300, 292, 600, 330), "AT THAT PACE"),
            ),
            text = "KEEP GOING AT THAT PACE",
            script = SourceScript.LATIN,
            confidence = 0.30f,
        )
        val reread = TextRegion(
            id = 0,
            box = RectI(300, 292, 600, 330),
            lines = listOf(TextLine(RectI(300, 292, 600, 330), "AT THAT PACE")),
            text = "AT THAT PACE",
            script = SourceScript.LATIN,
            confidence = 0.95f,
        )
        val calls = AtomicInteger(0)
        val result = rereadingPipeline(first, reread, calls).process(
            letteredPage(),
            PipelineOptions(script = SourceScript.LATIN, rotationAngles = emptyList()),
        )
        assertEquals(1, calls.get(), "a multi-line region must not be re-read as one line")
        val kept = result.regions.single()
        assertEquals("KEEP GOING AT THAT PACE", kept.text)
        assertEquals(2, kept.lines.size)
    }
}
