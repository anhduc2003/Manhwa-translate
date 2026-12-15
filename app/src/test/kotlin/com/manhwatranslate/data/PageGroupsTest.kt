package com.manhwatranslate.data

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PageGroupsTest {

    private fun page(
        id: String,
        groupId: String,
        index: Int,
        createdAt: Long,
        title: String = "trang-$id.jpg",
    ) = SavedPage(
        id = id,
        groupId = groupId,
        pageIndex = index,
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
    fun `a library saved before groups existed gets named after its first page`() {
        val pages = listOf(
            page("a", "g1", 0, 100, "chuong-1-trang-1.jpg"),
            page("b", "g1", 1, 150),
        )
        val groups = reconcileGroupRecords(emptyList(), pages)
        assertEquals(1, groups.size)
        assertEquals("chuong-1-trang-1", groups.single().title)
        assertEquals(100L, groups.single().createdAt)
    }

    @Test
    fun `a stored name survives a restart and empty groups are dropped`() {
        val pages = listOf(page("a", "g1", 0, 100))
        val stored = listOf(
            PageGroup("g1", "Chương 7", createdAt = 5),
            PageGroup("ghost", "Nhóm đã xoá hết", createdAt = 6),
        )
        val groups = reconcileGroupRecords(stored, pages)
        assertEquals(listOf(PageGroup("g1", "Chương 7", createdAt = 5)), groups)
    }

    @Test
    fun `every group keeps its own zero-based pages and count`() {
        val pages = listOf(
            page("a", "g1", 4, 100),
            page("b", "g1", 9, 200),
            page("c", "g2", 7, 300),
        )
        val ordered = normalizePageOrder(pages).associateBy { it.id }
        assertEquals(0, ordered.getValue("a").pageIndex)
        assertEquals(2, ordered.getValue("a").pageCount)
        assertEquals(1, ordered.getValue("b").pageIndex)
        assertEquals(2, ordered.getValue("b").pageCount)
        assertEquals(0, ordered.getValue("c").pageIndex)
        assertEquals(1, ordered.getValue("c").pageCount)
    }

    @Test
    fun `pages that share an index keep the order they arrived in`() {
        val pages = listOf(
            page("late", "g1", 3, createdAt = 900),
            page("early", "g1", 3, createdAt = 100),
        )
        val ordered = normalizePageOrder(pages)
        assertEquals(listOf("early", "late"), ordered.sortedBy { it.pageIndex }.map { it.id })
    }

    @Test
    fun `one-image groups from an older library become loose images`() {
        val pages = listOf(page("a", "g1", 0, 1), page("b", "g2", 0, 2))
        assertEquals(setOf("g1", "g2"), groupsToLoosen(emptyList(), pages))
    }

    @Test
    fun `a renamed one-image group stays a group`() {
        val pages = listOf(page("a", "g1", 0, 1, title = "trang.jpg"))
        val stored = listOf(PageGroup("g1", "Bìa chương 3"))
        assertEquals(emptySet<String>(), groupsToLoosen(stored, pages))
    }

    @Test
    fun `a one-image group the user created keeps the name the library would invent`() {
        // "Tạo nhóm" from one loose image pre-fills the page's own name, so the stored title is
        // identical to defaultGroupTitle: the record's flag is what keeps it from dissolving.
        val pages = listOf(page("a", "g1", 0, 1, title = "trang-7.jpg"))
        val stored = listOf(PageGroup("g1", "trang-7", userNamed = true))
        assertEquals(emptySet<String>(), groupsToLoosen(stored, pages))
    }

    @Test
    fun `an auto-made one-image record still becomes a loose image`() {
        val pages = listOf(page("a", "g1", 0, 1, title = "trang-7.jpg"))
        val stored = listOf(PageGroup("g1", "trang-7", userNamed = false))
        assertEquals(setOf("g1"), groupsToLoosen(stored, pages))
    }

    @Test
    fun `a record written before the flag existed is treated as a group the user owns`() {
        val pages = listOf(page("a", "g1", 0, 1, title = "trang-7.jpg"))
        val stored = listOf(PageGroup("g1", "trang-7"))
        assertTrue(stored.single().userNamed)
        assertEquals(emptySet<String>(), groupsToLoosen(stored, pages))
    }

    @Test
    fun `a group with several pages is never loosened`() {
        val pages = listOf(page("a", "g1", 0, 1), page("b", "g1", 1, 2))
        assertEquals(emptySet<String>(), groupsToLoosen(emptyList(), pages))
    }

    @Test
    fun `loose pages are never numbered like part of a chapter`() {
        val pages = listOf(page("a", "", 0, 3), page("b", "", 0, 1))
        val ordered = normalizePageOrder(pages).associateBy { it.id }
        assertEquals(0, ordered.getValue("a").pageIndex)
        assertEquals(1, ordered.getValue("a").pageCount)
        assertEquals(1, ordered.getValue("b").pageCount)
    }

    @Test
    fun `loose pages do not produce a group record`() {
        val groups = reconcileGroupRecords(emptyList(), listOf(page("a", "", 0, 1)))
        assertEquals(emptyList<PageGroup>(), groups)
    }

    @Test
    fun `a group card is titled after its first page when the name is blank`() {
        assertEquals("Nhóm ảnh", defaultGroupTitle(emptyList()))
        assertEquals("Nhóm 1 ảnh", defaultGroupTitle(listOf(page("a", "g1", 0, 1, " .jpg"))))
    }
}
