package com.manhwatranslate.ui

import com.manhwatranslate.data.PageGroup
import com.manhwatranslate.data.SavedPage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LibraryGroupsTest {

    private fun page(id: String, groupId: String, createdAt: Long, title: String = "$id.jpg") = SavedPage(
        id = id,
        groupId = groupId,
        pageIndex = 0,
        pageCount = 1,
        createdAt = createdAt,
        title = title,
        width = 800,
        height = 1200,
        regions = emptyList(),
        translations = emptyList(),
        targetLanguage = "vi",
        providerName = "Test",
        durationMs = 0,
    )

    @Test
    fun `a single translated image stays loose and never becomes a group of one`() {
        val pages = listOf(page("solo", "", 200), page("a", "g1", 100), page("b", "g1", 150))
        val groups = libraryGroups(pages, listOf(PageGroup("g1", "Chương 1")))
        assertEquals(listOf("g1"), groups.map { it.groupId })
        assertEquals(listOf("solo"), looseLibraryPages(pages).map { it.id })
    }

    @Test
    fun `loose images are listed newest first`() {
        val pages = listOf(page("old", "", 10), page("new", "", 90), page("mid", "", 50))
        assertEquals(listOf("new", "mid", "old"), looseLibraryPages(pages).map { it.id })
    }

    @Test
    fun `a group keeps its stored name and reports its pages`() {
        val pages = listOf(page("a", "g1", 10), page("b", "g1", 20))
        val group = libraryGroups(pages, listOf(PageGroup("g1", "Mùa 2"))).single()
        assertEquals("Mùa 2", group.title)
        assertEquals(2, group.totalPages)
        assertEquals(20L, group.latestTimestamp)
    }
}
