package com.manhwatranslate.core.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebChapterIndexTest {

    @Test
    fun `the same chapter keeps one key whatever the tracking, fragment or slash`() {
        val a = "https://Manga18.me/manga/the-ace/chapter-3?utm_source=tg&style=1#top"
        val b = "https://manga18.me/manga/the-ace/chapter-3?style=1"
        assertEquals(WebChapterIndex.normalizeUrl(b), WebChapterIndex.normalizeUrl(a))
        assertEquals(WebChapterIndex.keyOf(a), WebChapterIndex.keyOf(b))
        assertNotEquals(
            WebChapterIndex.keyOf(b),
            WebChapterIndex.keyOf("https://manga18.me/manga/the-ace/chapter-4?style=1"),
        )
    }

    @Test
    fun `chapter and series are read off the URL`() {
        val url = "https://manga18.me/manga/the-ace/chapter-3"
        assertEquals(3.0, WebChapterIndex.chapterNumber(url))
        assertEquals("https://manga18.me/manga/the-ace", WebChapterIndex.seriesKey(url))
        assertEquals(
            WebChapterIndex.seriesKey(url),
            WebChapterIndex.seriesKey("https://manga18.me/manga/the-ace/chapter-4"),
        )
        assertTrue(WebChapterIndex.looksLikeChapter(url))
        assertFalse(WebChapterIndex.looksLikeChapter("https://manga18.me/manga/the-ace"))
        assertNull(WebChapterIndex.chapterNumber("https://manga18.me/manga/the-ace"))
    }

    @Test
    fun `the next chapter is the closest higher number in the same series`() {
        val current = "https://manga18.me/manga/the-ace/chapter-3"
        val links = listOf(
            WebChapterIndex.ChapterLink("https://manga18.me/manga/the-ace/chapter-10", "Chapter 10"),
            WebChapterIndex.ChapterLink("https://manga18.me/manga/the-ace/chapter-2", "Chapter 2"),
            WebChapterIndex.ChapterLink("https://manga18.me/manga/the-ace/chapter-4", "Chapter 4"),
            WebChapterIndex.ChapterLink("https://manga18.me/manga/other/chapter-4", "Chapter 4"),
            WebChapterIndex.ChapterLink("https://ads.example.com/chapter-4", "Chapter 4"),
        )
        assertEquals(
            "https://manga18.me/manga/the-ace/chapter-4",
            WebChapterIndex.pickNextChapter(current, links)?.url,
        )
    }

    @Test
    fun `the last chapter does not fall back to the previous one`() {
        val current = "https://manga18fx.com/manga/milf-hunting-in-another-world-raw/chapter-147"
        val links = listOf(
            WebChapterIndex.ChapterLink("https://manga18fx.com/manga/milf-hunting-in-another-world-raw/chapter-146", "", classes = "navi-change-chapter-btn-prev a-h mycover"),
            WebChapterIndex.ChapterLink("https://manga18fx.com/manga/milf-hunting-in-another-world-raw", "MILF Hunting In Another World Raw", rel = "nofollow"),
            WebChapterIndex.ChapterLink("https://manga18fx.com/manga/other-series/chapter-7", "Chapter 7", classes = "btn-link"),
        )

        assertNull(WebChapterIndex.pickNextChapter(current, links))
    }

    @Test
    fun `a Spanish chapter URL is read like an English one`() {
        val url = "https://lectormanga.example/ver/el-ace/capitulo-12"
        assertEquals(12.0, WebChapterIndex.chapterNumber(url))
        assertTrue(WebChapterIndex.looksLikeChapter(url))
        assertEquals(
            WebChapterIndex.seriesKey(url),
            WebChapterIndex.seriesKey("https://lectormanga.example/ver/el-ace/capitulo-13"),
        )
        assertEquals(
            "https://lectormanga.example/ver/el-ace/capitulo-13",
            WebChapterIndex.pickNextChapter(
                url,
                listOf(
                    WebChapterIndex.ChapterLink(url, "Capítulo 12"),
                    WebChapterIndex.ChapterLink("https://lectormanga.example/ver/el-ace/capitulo-13", "Capítulo 13"),
                ),
            )?.url,
        )
    }

    @Test
    fun `a site that labels next without a number is still followed`() {
        val current = "https://example.test/read/series/3"
        val links = listOf(
            WebChapterIndex.ChapterLink("https://example.test/read/series/3", "3"),
            WebChapterIndex.ChapterLink("https://example.test/read/series/4", "Đọc tiếp »", rel = "next"),
        )
        assertEquals(
            "https://example.test/read/series/4",
            WebChapterIndex.pickNextChapter(current, links)?.url,
        )
    }

    @Test
    fun `chapter strips are read from lazy attributes and the widest srcset`() {
        val html = """
            <div class="chapter">
              <img src="/images/logo.png">
              <img class='p1' data-src='https://img.example/chapters/9/3/1-111.jpg' src='https://img.example/chapters/9/3/tiny.jpg'>
              <img src="https://img.example/chapters/9/3/2-111.jpg">
              <img data-srcset="/chapter/3/800.jpg 800w, /chapter/3/1600.jpg 1600w" src="/chapter/3/small.jpg">
              <img src="https://img.example/avatar/user.png">
              <img src="data:image/gif;base64,R0lGOD">
              <img data-src="https://img.example/chapters/9/3/1-111.jpg">
            </div>
        """.trimIndent()
        val urls = WebChapterIndex.imageUrls(html, "https://site.example/manga/x/chapter-3")
        assertEquals(
            listOf(
                "https://img.example/chapters/9/3/1-111.jpg",
                "https://img.example/chapters/9/3/2-111.jpg",
                "https://site.example/chapter/3/1600.jpg",
            ),
            urls,
        )
    }

    @Test
    fun `a page that only carries the strips in JSON still yields them`() {
        val html = """<script>var chapter_images = ["https://img.example/chapters/9/3/41-777.jpg","https://img.example/chapters/9/3/42-777.jpg"];</script>"""
        assertEquals(
            listOf(
                "https://img.example/chapters/9/3/41-777.jpg",
                "https://img.example/chapters/9/3/42-777.jpg",
            ),
            WebChapterIndex.imageUrls(html, "https://site.example/manga/x/chapter-3"),
        )
    }

    @Test
    fun `anchors on the page become next-chapter candidates`() {
        val html = """
            <div class="chapter-nav">
              <a class="btn prev" href="/manga/the-ace/chapter-2">Chapter 2</a>
              <a class="btn next" href="/manga/the-ace/chapter-4">Next</a>
              <a href="/manga/the-ace">Back to list</a>
            </div>
        """.trimIndent()
        val links = WebChapterIndex.links(html, "https://manga18.me/manga/the-ace/chapter-3")
        assertEquals(3, links.size)
        assertEquals(
            "https://manga18.me/manga/the-ace/chapter-4",
            WebChapterIndex.pickNextChapter("https://manga18.me/manga/the-ace/chapter-3", links)?.url,
        )
    }

    @Test
    fun `a page title loses the site suffix and stays one line`() {
        assertEquals(
            "The Ace of the Physical Education Department - Chapter 3",
            WebChapterIndex.cleanTitle(
                "The Ace of the Physical Education Department - Chapter 3 | Manga18.ME",
            ),
        )
        assertEquals("Chapter 4", WebChapterIndex.cleanTitle("  Chapter\n4  "))
        assertEquals("fallback", WebChapterIndex.cleanTitle("", "fallback"))
    }

    @Test
    fun `the series cover is read from the last open graph image`() {
        val html = """
            <html><head>
              <meta property="og:image" content="https://media.omegascans.org/preview-wide.jpg"/>
              <meta property="og:image:width" content="120"/>
              <meta property="og:image" content="https://media.omegascans.org/file/cover.webp"/>
              <meta name="twitter:image" content="https://media.omegascans.org/preview-wide.jpg"/>
            </head></html>
        """.trimIndent()
        assertEquals(
            "https://media.omegascans.org/file/cover.webp",
            WebChapterIndex.coverUrl(html, "https://omegascans.org/series/currently-filming/chapter-2"),
        )
    }

    @Test
    fun `the cover resolves a relative meta image and falls back to a cover img`() {
        assertEquals(
            "https://manga18fx.com/webtoon/ace-3905.jpg",
            WebChapterIndex.coverUrl(
                """<meta property="og:image" content="/webtoon/ace-3905.jpg">""",
                "https://manga18fx.com/manga/ace/chapter-147",
            ),
        )
        assertEquals(
            "https://cdn.example/covers/ace.png",
            WebChapterIndex.coverUrl(
                """<img class="series-cover" src="https://cdn.example/covers/ace.png">""",
                "https://site.example/manga/ace/chapter-1",
            ),
        )
        assertNull(
            WebChapterIndex.coverUrl(
                """<img class="site-logo" src="https://cdn.example/logo.png">""",
                "https://site.example/manga/ace/chapter-1",
            ),
        )
    }
}
