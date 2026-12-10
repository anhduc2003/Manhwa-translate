package com.manhwatranslate.core.edit

import com.manhwatranslate.core.geometry.RectI
import com.manhwatranslate.core.layout.TextAlignment
import com.manhwatranslate.core.model.ComicTranslationStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AiAssistantPlannerTest {

    private fun sampleSnapshot(): AiPageSnapshot = AiPageSnapshot(
        pageWidth = 800,
        pageHeight = 1400,
        selectedRegionId = 0,
        activeTool = EditorTool.SELECT_MOVE,
        comicStyle = ComicTranslationStyle.NATURAL_CASUAL,
        targetLanguageLabel = "Tiếng Việt",
        regions = listOf(
            AiRegionSnapshot(0, RectI(80, 100, 320, 220), "뭐야?", "Cái gì vậy?", null, false, false, 0f, false),
            AiRegionSnapshot(1, RectI(420, 320, 680, 460), "조심해!", "Cẩn thận!", 24f, false, false, 0f, false),
            AiRegionSnapshot(2, RectI(150, 700, 380, 820), "쾅!", "", null, false, false, -8f, true),
        ),
    )

    @Test
    fun `a marquee selection becomes the default target of commands without a region`() {
        val snapshot = sampleSnapshot().copy(selectedRegionId = 0, selectedRegionIds = listOf(0, 2))
        val plan = AiAssistantPlanParser.parse(
            """{"reply":"Đã chọn xong","actions":[{"type":"run_tool","tool":23}]}""",
            snapshot,
        )
        assertNotNull(plan)
        val runTool = plan!!.actions.single() as AiCommandAction.RunTool
        // Omitted targets stay open so the executor follows a select_region earlier in the plan.
        assertEquals(null, runTool.regionIds)

        val prompt = AiAssistantPromptBuilder.userPrompt(
            snapshot = snapshot,
            recentHistory = emptyList(),
            userCommand = "làm đậm các khung đang chọn",
            includeDiagnostics = false,
        )
        assertTrue(prompt.contains("2 khung"), "the prompt must tell the model the whole selection is in play")
        assertTrue(prompt.contains("ids=0,2"))
    }

    @Test
    fun `parses fenced LLM JSON containing multiple tools styles and text edits`() {
        val raw = """
            <think>plan carefully</think>
            ```json
            {
              "reply": "Đã sửa chữ và đổi màu nổi bật cho 2 khung đầu.",
              "actions": [
                {"type":"set_text","regionId":0,"text":"CÁI QUÁI GÌ THẾ?!"},
                {"type":"set_style","regions":[0,1],"fontSizePx":28,"textColor":"#DC2626","alignment":"CENTER","bold":true},
                {"type":"run_tool","tool":51,"regions":[2]},
                {"type":"image_fx","fx":"WHITEN_PAPER","wholePage":true}
              ]
            }
            ```
        """.trimIndent()

        val plan = AiAssistantPlanParser.parse(raw, sampleSnapshot())
        assertNotNull(plan)
        assertEquals(4, plan!!.actions.size)
        val setText = plan.actions[0] as AiCommandAction.SetText
        assertEquals(0, setText.regionId)
        assertEquals("CÁI QUÁI GÌ THẾ?!", setText.text)

        val setStyle = plan.actions[1] as AiCommandAction.SetStyle
        assertEquals(listOf(0, 1), setStyle.regionIds)
        assertEquals(28f, setStyle.fontSizePx)
        assertEquals(TextAlignment.CENTER, setStyle.alignment)

        val runTool = plan.actions[2] as AiCommandAction.RunTool
        assertEquals(EditorTool.RESTORE_REGION_ORIGINAL, runTool.tool)
        assertEquals(listOf(2), runTool.regionIds)

        val fx = plan.actions[3] as AiCommandAction.ApplyImageFx
        assertEquals(ImageFxKind.WHITEN_PAPER, fx.fx)
        assertTrue(fx.wholePage)
    }

    @Test
    fun `offline rule planner executes compound Vietnamese directives instantaneously`() {
        val snap = sampleSnapshot()
        val plan = OfflineRuleAiPlanner.plan(
            "Tất cả khung cỡ 26 chữ đen viền trắng căn giữa rồi làm trắng giấy",
            snap,
        )
        assertNotNull(plan)
        assertTrue(plan!!.actions.any { it is AiCommandAction.SetStyle })
        assertTrue(plan.actions.any { it is AiCommandAction.ApplyImageFx && it.fx == ImageFxKind.WHITEN_PAPER })
        val style = plan.actions.filterIsInstance<AiCommandAction.SetStyle>().first()
        assertEquals(listOf(0, 1, 2), style.regionIds)
        assertEquals(26f, style.fontSizePx)
        assertEquals(TextAlignment.CENTER, style.alignment)
    }

    @Test
    fun `offline rule planner handles restore region and find replace`() {
        val snap = sampleSnapshot()
        val restorePlan = OfflineRuleAiPlanner.plan("Phục hồi vùng 2 về bản gốc", snap)
        assertNotNull(restorePlan)
        val restore = restorePlan!!.actions.first() as AiCommandAction.RestoreOriginalRegions
        assertEquals(listOf(1), restore.regionIds)

        val replacePlan = OfflineRuleAiPlanner.plan("Tìm 'Cẩn thận' thay bằng 'Coi chừng'", snap)
        assertNotNull(replacePlan)
        val replace = replacePlan!!.actions.first() as AiCommandAction.FindReplace
        assertEquals("Cẩn thận", replace.find)
        assertEquals("Coi chừng", replace.replace)
    }

    @Test
    fun `offline rule planner handles classic Vietnamese spelling and compound delete-restore`() {
        val snap = sampleSnapshot()
        val plan = OfflineRuleAiPlanner.plan("hãy xoá bỏ khung tôi đang chọn và khôi phục nó về gốc", snap)
        assertNotNull(plan)
        assertTrue(plan!!.actions.any { it is AiCommandAction.DeleteRegions })
        assertTrue(plan.actions.any { it is AiCommandAction.RestoreOriginalRegions })
    }

    @Test
    fun `offline rule planner handles greetings direct text edit and relative size`() {
        val snap = sampleSnapshot()
        val greet = OfflineRuleAiPlanner.plan("hello", snap)
        assertNotNull(greet)
        assertTrue(greet!!.actions.isEmpty())
        assertTrue(AiAssistantPlanParser.looksLikeConversationalQuery("hello"))

        val rewrite = OfflineRuleAiPlanner.plan("đổi chữ khung 1 thành Không thể nào!", snap)
        assertNotNull(rewrite)
        val setText = rewrite!!.actions.single() as AiCommandAction.SetText
        assertEquals(0, setText.regionId)
        assertEquals("Không thể nào!", setText.text)

        val bigger = OfflineRuleAiPlanner.plan("tăng cỡ chữ khung 2", snap)
        assertNotNull(bigger)
        val stepUp = bigger!!.actions.single() as AiCommandAction.RunTool
        assertEquals(EditorTool.FONT_SIZE_STEP_UP, stepUp.tool)
        assertEquals(listOf(1), stepUp.regionIds)
    }

    @Test
    fun `a half-written reply is shown as far as it has been written`() {
        val partial = """{"thinking":"xong","reply":"Khung 1 hơi chật, tôi đã nới"""
        assertEquals("Khung 1 hơi chật, tôi đã nới", AiAssistantPlanParser.partialReply(partial))
    }

    @Test
    fun `a reply that is already closed stops at its quote and decodes escapes`() {
        val raw = """{"reply":"dòng một\ndòng \"hai\"","actions":[]}"""
        assertEquals("dòng một\ndòng \"hai\"", AiAssistantPlanParser.partialReply(raw))
    }

    @Test
    fun `an output with no reply yet shows nothing rather than its json`() {
        assertEquals("", AiAssistantPlanParser.partialReply("""{"thinking":"đang nghĩ"""))
        assertEquals("", AiAssistantPlanParser.partialReply(""))
    }

    @Test
    fun `every region is named in the prompt even past the detailed cap`() {
        val snapshot = AiPageSnapshot(
            pageWidth = 800,
            pageHeight = 4000,
            selectedRegionId = null,
            activeTool = EditorTool.SELECT_MOVE,
            comicStyle = ComicTranslationStyle.NATURAL_CASUAL,
            targetLanguageLabel = "Tiếng Việt",
            regions = (0 until 45).map { id ->
                AiRegionSnapshot(
                    id = id,
                    box = RectI(40 + id * 10, 60 + id * 30, 240 + id * 10, 140 + id * 30),
                    originalText = "원문$id",
                    translatedText = "bản dịch $id",
                    fontSizePx = 22f,
                    locked = false,
                    hidden = false,
                    rotationDeg = 0f,
                    isSfx = false,
                )
            },
        )

        val prompt = AiAssistantPromptBuilder.userPrompt(snapshot, emptyList(), "sửa hết", maxRegionsInPrompt = 40)

        // The detailed lines stop at the cap, but the other five still have to be addressable.
        (0 until 45).forEach { id ->
            assertTrue(prompt.contains("id=$id"), "region $id must be named somewhere in the prompt")
        }
        assertTrue(prompt.contains("[CÒN LẠI 5 khung"), "the five past the cap are listed as an index")
    }

    @Test
    fun `a page inside the cap has no leftover index`() {
        val prompt = AiAssistantPromptBuilder.userPrompt(sampleSnapshot(), emptyList(), "sửa hết", maxRegionsInPrompt = 40)
        assertTrue(!prompt.contains("[CÒN LẠI"), "nothing is left over when every region is detailed")
    }

    @Test
    fun `the offline planner answers a directive the chat can fall back on`() {
        // What the rescue path needs: the rules engine must be able to act on an ordinary directive,
        // or a dead provider leaves the user with an error instead of an edit.
        assertNotNull(OfflineRuleAiPlanner.plan("làm chữ to hơn và căn giữa hết", sampleSnapshot()))
    }

    @Test
    fun `system prompt compact stays brief for offline mobile models`() {
        val full = AiAssistantPromptBuilder.systemPrompt(compact = false)
        assertTrue(full.contains("150:NEXT_PAGE"))
        assertTrue(full.contains("51:RESTORE_REGION_ORIGINAL"))
        val compact = AiAssistantPromptBuilder.systemPrompt(compact = true)
        assertTrue(compact.length < 1050)
        assertEquals("Chào", AiAssistantPlanParser.extractReplyFallback("""{"reply":"Chào","actions":["""))
    }

    @Test
    fun `reasoning engine extracts think trace, inspects defects, and verifies post-edit state`() {
        val raw = """
            <think>Phát hiện khung #1 bình thường, khung #3 bị sót dịch chưa có text.</think>
            {"thinking":"Đề xuất dịch khung 3","reply":"Đã sửa dấu và kiểm tra toàn trang.","actions":[{"type":"run_tool","tool":138}]}
        """.trimIndent()
        // While <think> is unclosed, streaming guard returns null
        assertEquals(null, AiAssistantPlanParser.extractCompletePlanJson("<think>abc {\"a\":1}"))
        assertNotNull(AiAssistantPlanParser.extractCompletePlanJson(raw))

        val snap = sampleSnapshot()
        val parsed = AiAssistantPlanParser.parse(raw, snap, externalReasoning = "API trace")
        assertNotNull(parsed)
        assertTrue(parsed!!.thinking.contains("API trace"))
        assertTrue(parsed.thinking.contains("Phát hiện khung #1"))
        assertTrue(parsed.thinking.contains("Đề xuất dịch khung 3"))

        val auditPlan = OfflineRuleAiPlanner.plan("kiểm tra và tự sửa hết lỗi trang này", snap, deepThinking = true)
        assertNotNull(auditPlan)
        assertTrue(auditPlan!!.thinking.contains("sót/chưa dịch"))
        assertTrue(auditPlan.actions.isNotEmpty())

        val afterSnap = snap.copy(
            regions = snap.regions.dropLast(1),
        )
        val verification = CanvasPostVerifier.verify(
            before = snap,
            after = afterSnap,
            userCommand = "xóa khung 3",
            plannedActions = listOf(AiCommandAction.DeleteRegions(listOf(2))),
            appliedLabels = listOf("✓ Xóa 1 khung"),
            pixelsModified = false,
        )
        assertTrue(verification.verifiedOk)
        assertTrue(verification.changesSummary.any { it.contains("xóa 1 khung") })
    }
}
