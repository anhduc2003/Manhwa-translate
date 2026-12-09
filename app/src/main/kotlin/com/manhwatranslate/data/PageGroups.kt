package com.manhwatranslate.data

/**
 * Group bookkeeping kept free of Android so the library's rules can be tested directly: which
 * group a page belongs to, the order inside it, and the name the library shows.
 */
internal fun reconcileGroupRecords(stored: List<PageGroup>, pages: List<SavedPage>): List<PageGroup> {
    val known = stored.associateBy { it.id }
    val result = ArrayList<PageGroup>()
    pages.filter { it.groupId.isNotBlank() }.groupBy { it.groupId }.forEach { (groupId, groupPages) ->
        val existing = known[groupId]
        result += PageGroup(
            id = groupId,
            title = existing?.title?.takeIf { it.isNotBlank() } ?: defaultGroupTitle(groupPages),
            createdAt = existing?.createdAt ?: groupPages.minOf { it.createdAt },
        )
    }
    return result.toList()
}

/**
 * One-image groups from an older library become loose images again, unless the user renamed the
 * group — a name that differs from the page it holds is a decision to keep it as a group.
 */
internal fun groupsToLoosen(stored: List<PageGroup>, pages: List<SavedPage>): Set<String> {
    val storedTitles = stored.associate { it.id to it.title }
    return pages
        .filter { it.groupId.isNotBlank() }
        .groupBy { it.groupId }
        .filterValues { it.size == 1 }
        .filter { (groupId, groupPages) ->
            val storedTitle = storedTitles[groupId]
            storedTitle == null || storedTitle == defaultGroupTitle(groupPages)
        }
        .keys
}

internal fun defaultGroupTitle(pages: List<SavedPage>): String {
    val first = pages.minByOrNull { it.pageIndex } ?: return "Nhóm ảnh"
    val name = first.title.substringBeforeLast('.').trim()
    return name.ifBlank { "Nhóm ${pages.size} ảnh" }
}

/** Within a group, `pageIndex` wins; pages that arrived together keep their order by time. */
internal fun normalizePageOrder(pages: List<SavedPage>): List<SavedPage> {
    val placed = HashMap<String, SavedPage>(pages.size)
    pages.groupBy { it.groupId }.forEach { (groupId, groupPages) ->
        if (groupId.isBlank()) {
            // A loose image is nobody's page 1 of 1.
            groupPages.forEach { placed[it.id] = it.copy(pageIndex = 0, pageCount = 1) }
            return@forEach
        }
        val ordered = groupPages.sortedWith(compareBy({ it.pageIndex }, { it.createdAt }))
        ordered.forEachIndexed { index, page ->
            placed[page.id] = page.copy(pageIndex = index, pageCount = ordered.size)
        }
    }
    return pages.map { placed.getValue(it.id) }
}
