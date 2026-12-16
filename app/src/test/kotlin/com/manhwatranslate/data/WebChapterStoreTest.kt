package com.manhwatranslate.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class WebChapterStoreTest {

    private val context = RuntimeEnvironment.getApplication()
    private val store = WebChapterStore(context)
    private val jpeg = ByteArray(128) { (it * 7).toByte() }
    private val url = "https://example.com/manga/ace/chapter-4?utm_source=feed"

    @Test
    fun `a translated page is written under a stable token and read back`() {
        store.clearHistory()

        val page = store.putPage(url, 0, "https://cdn.example.com/4/1.jpg", jpeg, 2, "Ace - Chương 4", "Ace", "4", "variant-a")

        assertNotNull(page)
        assertEquals(32, page!!.token.substringBefore('-').length)
        assertTrue(page.token.endsWith(".jpg"))
        assertArrayEquals(jpeg, store.pageBytes(page.token))
        assertEquals(listOf(page.token), store.reusablePages(url, "variant-a").map { it.token })
    }

    @Test
    fun `history keeps the chapter, its progress and the last session`() {
        store.clearHistory()

        store.putPage(url, 0, "https://cdn.example.com/4/1.jpg", jpeg, 3, "Ace - Chương 4", "Ace", "4", "variant-a")
        store.touch(url, title = "Ace - Chương 4", series = "Ace", chapter = "4", total = 3, variant = "variant-a", read = true)
        store.saveScroll(url, 640)

        val record = store.history().single()
        assertEquals("Ace - Chương 4", record.title)
        assertEquals(1, record.pages.size)
        assertEquals(640, store.load(url)?.scrollY)
        assertEquals("https://example.com/manga/ace/chapter-4", store.lastSessionUrl())
        assertEquals(1, store.historyFlow.value.size)
    }

    @Test
    fun `a chapter is found again when the site re-signs its page URL`() {
        store.clearHistory()
        val first = "https://example.com/manga/ace/chapter-4?token=first"
        val later = "https://example.com/manga/ace/chapter-4?token=second"

        store.putPage(first, 0, "https://cdn.example.com/4/1.jpg", jpeg, 1, variant = "variant-a")

        assertEquals(1, store.load(later)?.pages?.size)
        assertEquals(1, store.allPages(later).size)
        assertEquals("https://example.com/manga/ace/chapter-4?token=first", store.lastSessionUrl())
    }

    @Test
    fun `pages translated with another variant are not reused`() {
        store.clearHistory()
        store.putPage(url, 0, "https://cdn.example.com/4/1.jpg", jpeg, 2, variant = "variant-a")

        assertTrue(store.reusablePages(url, "variant-b").isEmpty())
        assertEquals(1, store.reusablePages(url, "variant-a").size)
    }

    @Test
    fun `a chapter can be restored even after the translation settings changed`() {
        store.clearHistory()
        store.putPage(url, 0, "https://cdn.example.com/4/1.jpg", jpeg, 2, variant = "variant-a")

        assertEquals(1, store.allPages(url).size)
        assertTrue(store.reusablePages(url, "variant-b").isEmpty())
    }

    @Test
    fun `deleting a chapter removes its pages and session`() {
        store.clearHistory()
        val page = store.putPage(url, 0, "https://cdn.example.com/4/1.jpg", jpeg, 1, variant = "variant-a")!!
        store.touch(url, variant = "variant-a", read = true)

        store.delete(url)

        assertNull(store.pageBytes(page.token))
        assertTrue(store.history().isEmpty())
        assertNull(store.lastSessionUrl())
        assertFalse(store.reusablePages(url, "variant-a").isNotEmpty())
    }

    @Test
    fun `clearing the history also closes the last session`() {
        store.clearHistory()
        store.putPage(url, 0, "https://cdn.example.com/4/1.jpg", jpeg, 1, variant = "variant-a")
        store.touch(url, variant = "variant-a", read = true)

        store.clearHistory()

        assertTrue(store.history().isEmpty())
        assertNull(store.lastSessionUrl())
    }

    @Test
    fun `a series cover is cached beside the pages and survives later writes`() {
        store.clearHistory()
        val png = ByteArray(16) { if (it < 4) byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)[it] else it.toByte() }
        store.putPage(url, 0, "https://cdn.example.com/4/1.jpg", jpeg, 2, "Ace", "Ace", "4", "variant-a")

        assertEquals("cover.png", store.putCover(url, png))
        store.putPage(url, 1, "https://cdn.example.com/4/2.jpg", jpeg, 2, "Ace", "Ace", "4", "variant-a")
        store.touch(url, title = "Ace", series = "Ace", chapter = "4", read = true)

        val record = store.history().single()
        assertEquals("cover.png", record.cover)
        assertArrayEquals(png, store.coverFile(record)!!.readBytes())
        assertNotNull(WebChapterStore.coverFile(context, record))

        store.delete(url)
        assertNull(store.coverFile(record))
        assertNull(store.putCover(url, "<html>not an image</html>".toByteArray()))
    }
}
