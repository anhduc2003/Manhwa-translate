package com.manhwatranslate.ai

import com.manhwatranslate.core.edit.AiAssistantPlan
import com.manhwatranslate.core.edit.AiCommandAction
import com.manhwatranslate.core.edit.EditorTool
import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.image.ArgbImage
import com.manhwatranslate.core.image.Colors
import com.manhwatranslate.core.model.RegionTranslation
import com.manhwatranslate.core.model.TextLine
import com.manhwatranslate.core.model.TextRegion
import com.manhwatranslate.core.model.TranslationStatus
import com.manhwatranslate.data.SavedPage
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The assistant follows the marquee: a tool without explicit regions acts on every selected block,
 * and a select action earlier in the same plan retargets the tools after it.
 */
class AiCanvasExecutorSelectionTest {

    private fun region(id: Int, box: RectI) = TextRegion(
        id = id,
        box = box,
        lines = listOf(TextLine(box, "line $id")),
        text = "line $id",
    )

    private fun page(): SavedPage = SavedPage(
        id = "p",
        groupId = "g",
        pageIndex = 0,
        pageCount = 1,
        createdAt = 0L,
        title = "Test",
        width = 600,
        height = 600,
        regions = listOf(region(0, RectI(40, 40, 200, 120)), region(1, RectI(240, 40, 400, 120)), region(2, RectI(40, 240, 200, 320))),
        translations = listOf(
            RegionTranslation(0, "a", "A", TranslationStatus.DONE),
            RegionTranslation(1, "b", "B", TranslationStatus.DONE),
            RegionTranslation(2, "c", "C", TranslationStatus.DONE),
        ),
        targetLanguage = "vi",
        providerName = "test",
        durationMs = 0L,
    )

    private fun run(actions: List<AiCommandAction>, selectedIds: List<Int>): AiBatchExecutionResult {
        val page = page()
        val cleaned = ArgbImage.filled(page.width, page.height, Colors.opaque(250, 250, 250))
        return AiCanvasExecutor.executeBatch(
            page = page,
            selectedRegionId = selectedIds.firstOrNull(),
            selectedRegionIds = selectedIds,
            cleaned = cleaned,
            source = cleaned.copy(),
            initialCleanedBackup = null,
            plan = AiAssistantPlan(reply = "", actions = actions),
        )
    }

    @Test
    fun `a tool without regions applies to the whole marquee`() {
        val result = run(listOf(AiCommandAction.RunTool(EditorTool.BOLD, null)), listOf(0, 1))
        val bolded = result.pageAfter.regions.filter { it.styleOverride?.fontWeight != null }.map { it.id }
        assertEquals(listOf(0, 1), bolded)
        assertEquals(listOf(0, 1), result.selectedRegionIds)
    }

    @Test
    fun `a select action retargets the tools that follow it`() {
        val result = run(
            listOf(
                AiCommandAction.SelectRegion(2),
                AiCommandAction.RunTool(EditorTool.BOLD, null),
            ),
            selectedIds = listOf(0, 1),
        )
        val bolded = result.pageAfter.regions.filter { it.styleOverride?.fontWeight != null }.map { it.id }
        assertEquals(listOf(2), bolded)
        assertEquals(listOf(2), result.selectedRegionIds)
    }

    @Test
    fun `select-all inside a plan retargets the tools after it`() {
        val result = run(
            listOf(
                AiCommandAction.RunTool(EditorTool.SELECT_ALL_REGIONS, null),
                AiCommandAction.RunTool(EditorTool.BOLD, null),
            ),
            selectedIds = listOf(0),
        )
        val bolded = result.pageAfter.regions.filter { it.styleOverride?.fontWeight != null }.map { it.id }
        assertEquals(listOf(0, 1, 2), bolded)
        assertEquals(listOf(0, 1, 2), result.selectedRegionIds)
    }

    @Test
    fun `a batch that deletes one block keeps the rest of the marquee selected`() {
        val result = run(listOf(AiCommandAction.DeleteRegions(listOf(0))), selectedIds = listOf(0, 1))
        assertEquals(listOf(1), result.selectedRegionIds)
        assertEquals("only block 0 is removed", 2, result.pageAfter.regions.size)
    }
}
