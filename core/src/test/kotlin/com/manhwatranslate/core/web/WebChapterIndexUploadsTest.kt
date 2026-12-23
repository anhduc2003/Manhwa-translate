package com.manhwatranslate.core.web

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WebChapterIndexUploadsTest {

    @Test
    fun `a cdn path containing uploads is not mistaken for an ad`() {
        val html = """
            <html><body>
              <img src="https://media.omegascans.org/file/zFSsXt/uploads/series/the-milfs-in-the-complex/01-page.jpg">
              <img src="https://media.omegascans.org/file/zFSsXt/uploads/series/the-milfs-in-the-complex/02-page.jpg">
              <img src="https://cdn.example/ads/banner.jpg">
              <img src="https://cdn.example/logo.png" width="48" height="48">
              <img src="https://media.omegascans.org/file/zFSsXt/avatar.png" class="rounded h-full w-[35px]">
            </body></html>
        """.trimIndent()

        val urls = WebChapterIndex.imageUrls(
            html,
            "https://omegascans.org/series/the-milfs-in-the-complex/chapter-1",
        )

        assertEquals(2, urls.size)
        assertTrue(urls.any { it.contains("/uploads/series/") })
        assertFalse(urls.any { it.contains("/ads/") })
        assertFalse(urls.any { it.contains("logo") })
        assertFalse(urls.any { it.contains("avatar") })
    }
}
