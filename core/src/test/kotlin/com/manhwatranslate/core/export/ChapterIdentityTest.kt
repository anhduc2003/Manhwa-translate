package com.manhwatranslate.core.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

class ChapterIdentityTest {

    @Test
    fun `an OmegaScans title supplies the series and chapter`() {
        val identity = ChapterNaming.from(
            url = "https://omegascans.org/series/a-hard-scrub-until-you-quiver/chapter-4",
            pageTitle = "A Hard Scrub Until You Quiver - Chapter 4 | OmegaScans",
        )
        assertEquals("A Hard Scrub Until You Quiver", identity.series)
        assertEquals("4", identity.chapter)
        assertEquals("A Hard Scrub Until You Quiver - Chương 4", identity.displayName)
        assertEquals("A Hard Scrub Until You Quiver - Chương 4", identity.fileStem)
    }

    @Test
    fun `a Vietnamese URL supplies a readable fallback series and chapter`() {
        val identity = ChapterNaming.from(
            url = "https://sayhentai.cx/truyen-chinh-phat-milf-o-the-gioi-khac/chuong-144",
        )
        assertEquals("Truyen Chinh Phat Milf O The Gioi Khac", identity.series)
        assertEquals("144", identity.chapter)
        assertEquals("Truyen Chinh Phat Milf O The Gioi Khac - Chương 144", identity.displayName)
    }

    @Test
    fun `decimal chapters and a subtitle are kept`() {
        val identity = ChapterNaming.from(
            url = "https://example.test/series/name/chapter-122.6",
            pageTitle = "Series Name - Chapter 122.6: The Return",
        )
        assertEquals("Series Name", identity.series)
        assertEquals("122.6", identity.chapter)
        assertEquals("The Return", identity.chapterTitle)
        assertEquals("Series Name - Chương 122.6 - The Return", identity.displayName)
    }

    @Test
    fun `a site separator before the chapter does not hide it`() {
        val identity = ChapterNaming.from(
            url = "https://example.test/series/name/chapter-4",
            pageTitle = "Series Name | Chapter 4",
        )
        assertEquals("Series Name", identity.series)
        assertEquals("4", identity.chapter)
    }

    @Test
    fun `a generic chapter title falls back to the URL instead of the site name`() {
        val identity = ChapterNaming.from(
            url = "https://example.test/series/name/chapter-4",
            pageTitle = "Chapter 4 | Example Reader",
        )
        assertEquals("Name", identity.series)
        assertEquals("4", identity.chapter)
    }

    @Test
    fun `the archive stem removes path and reserved characters`() {
        val identity = ChapterIdentity(series = "A/B: C?", chapter = "4")
        assertFalse(identity.fileStem.contains('/'))
        assertFalse(identity.fileStem.contains(':'))
        assertFalse(identity.fileStem.contains('?'))
        assertTrue(identity.fileStem.startsWith("A-B- C"))
    }

    @Test
    fun `the ZIP writer keeps page order and writes the manifest after the images`() {
        val output = ByteArrayOutputStream()
        ChapterZipWriter.write(
            output = output,
            identity = ChapterIdentity("Series", "4"),
            pages = listOf(
                ChapterZipPage("001.jpg", byteArrayOf(1, 2, 3)),
                ChapterZipPage("002.jpg", byteArrayOf(4, 5)),
            ),
            metadataJson = "{}",
            readme = "hello",
            folder = "chapter 4",
            compressionLevel = java.util.zip.Deflater.NO_COMPRESSION,
        )
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        assertEquals(listOf("chapter 4/001.jpg", "chapter 4/002.jpg", "chapter 4/metadata.json", "chapter 4/README.txt"), entries.keys.toList())
        assertEquals(listOf<Byte>(1, 2, 3), entries.getValue("chapter 4/001.jpg").toList())
        assertEquals("hello", entries.getValue("chapter 4/README.txt").toString(Charsets.UTF_8))
    }
}
