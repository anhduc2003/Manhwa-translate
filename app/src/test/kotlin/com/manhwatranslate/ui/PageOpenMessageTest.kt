package com.manhwatranslate.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageOpenMessageTest {
    @Test
    fun `names the plate when only the erased image is gone`() {
        val message = unreadablePageMessage(sourceThere = true, plateThere = false, freeBytes = 0)
        assertTrue("cleaned.png" in message)
        assertTrue("source.jpg" !in message)
    }

    @Test
    fun `names both files when the whole page folder is empty`() {
        val message = unreadablePageMessage(sourceThere = false, plateThere = false, freeBytes = 0)
        assertTrue("source.jpg" in message)
        assertTrue("cleaned.png" in message)
    }

    @Test
    fun `shows the free space so a full disk is visible`() {
        val message = unreadablePageMessage(
            sourceThere = false,
            plateThere = false,
            freeBytes = 42L * 1024 * 1024,
        )
        assertTrue("42 MB" in message)
    }

    @Test
    fun `does not claim a missing file when both are present`() {
        val message = unreadablePageMessage(
            sourceThere = true,
            plateThere = true,
            freeBytes = 0,
            detail = "Bitmap too large",
        )
        assertTrue("dù cả hai tệp vẫn còn" in message)
        assertTrue("(Bitmap too large)" in message)
        assertEquals(false, "thiếu" in message)
    }
}
