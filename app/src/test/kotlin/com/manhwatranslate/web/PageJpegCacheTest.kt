package com.manhwatranslate.web

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PageJpegCacheTest {

    @TempDir
    lateinit var temp: File

    @Test
    fun `a stored page is read back from the cache directory`() {
        val cache = PageJpegCache(File(temp, "pages"), 1024)
        val jpeg = ByteArray(64) { it.toByte() }

        cache.put("0-1.jpg", jpeg)

        assertArrayEquals(jpeg, cache.get("0-1.jpg"))
        assertEquals(1, cache.count())
        assertTrue(File(temp, "pages/0-1.jpg").isFile)
    }

    @Test
    fun `the oldest page is dropped when the disk limit is reached`() {
        val cache = PageJpegCache(File(temp, "pages"), 10)
        cache.put("old.jpg", ByteArray(8))
        cache.put("new.jpg", ByteArray(8))

        assertNull(cache.get("old.jpg"))
        assertArrayEquals(ByteArray(8), cache.get("new.jpg"))
        assertEquals(1, cache.count())
    }

    @Test
    fun `a failed disk write keeps the page in memory`() {
        val notADirectory = File(temp, "blocked").apply { writeText("x") }
        val cache = PageJpegCache(notADirectory, 1024)
        val jpeg = byteArrayOf(1, 2, 3)

        cache.put("0-1.jpg", jpeg)

        assertArrayEquals(jpeg, cache.get("0-1.jpg"))
        assertEquals(1, cache.count())
    }

    @Test
    fun `failed disk writes do not grow the heap past their own small limit`() {
        val notADirectory = File(temp, "blocked").apply { writeText("x") }
        val cache = PageJpegCache(notADirectory, 1024, memoryLimitBytes = 10)
        cache.put("old.jpg", ByteArray(8))
        cache.put("new.jpg", ByteArray(8))

        assertNull(cache.get("old.jpg"))
        assertArrayEquals(ByteArray(8), cache.get("new.jpg"))
        assertEquals(1, cache.count())
    }

    @Test
    fun `clear removes the cached files`() {
        val directory = File(temp, "pages")
        val cache = PageJpegCache(directory, 1024)
        cache.put("0-1.jpg", ByteArray(8))

        cache.clear()

        assertEquals(0, cache.count())
        assertTrue(directory.listFiles().isNullOrEmpty())
    }
}
