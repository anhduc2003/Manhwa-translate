package com.manhwatranslate.jcc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JccAdviceTest {

    private fun sampleComp(): JccComp = JccComp(
        id = "a",
        name = "爵士凯尔",
        nameVi = "Jazz Kayle",
        tier = "S",
        avgPlacement = 3.9,
        top4Rate = 60.0,
        winRate = 18.0,
        units = listOf(
            JccCompUnit(
                id = "1",
                name = "凯尔",
                nameVi = "Kayle",
                cost = 5,
                isCarry = true,
                row = 3,
                col = 6,
                items = listOf(JccName("无尽之刃", "Vô Cực Kiếm", listOf("Kiếm B.F.", "Găng Đấu Tập"))),
            ),
            JccCompUnit(
                id = "2",
                name = "约里克",
                nameVi = "Yorick",
                cost = 5,
                row = 0,
                col = 3,
                items = listOf(JccName("石像鬼石板甲", "Giáp Gargoyle", listOf("Giáp Lưới", "Áo Choàng Bạc"))),
            ),
            JccCompUnit(
                id = "3",
                name = "梅尔",
                nameVi = "Mel",
                cost = 5,
                isSubCarry = true,
                row = 3,
                col = 1,
            ),
            JccCompUnit(
                id = "4",
                name = "巴德",
                nameVi = "Bard",
                cost = 3,
                row = 3,
                col = 0,
            ),
        ),
        traits = listOf(JccName("爵士乐", "Nhạc Jazz"), JccName("护卫", "Vệ Sĩ")),
        augments = listOf(
            JccCompAugment("升级咯！", "Thăng Cấp!", pickRate = 7.7, pickCount = 1399),
            JccCompAugment("投资+", "Đầu Tư+", pickRate = 4.6, pickCount = 849),
        ),
    )

    private fun sampleSnapshot(): JccMetaSnapshot = JccMetaSnapshot(
        comps = listOf(sampleComp()),
        augments = listOf(
            JccAugment("3008", "升级咯！", "Thăng Cấp!", avgPlacement = 4.0, top4Rate = 60.0, winRate = 15.0, sampleCount = 1000),
            JccAugment("20009", "投资+", "Đầu Tư+", avgPlacement = 4.8, top4Rate = 45.0, winRate = 10.0, sampleCount = 800),
            JccAugment(
                "20855",
                "四喜临门",
                "May Mắn Nhân Bốn",
                avgPlacement = 4.2,
                top4Rate = 58.0,
                winRate = 14.0,
                sampleCount = 1200,
                roundStats = listOf(
                    JccAugmentRound("2-1", avgPlacement = 3.5, top4Rate = 66.0, winRate = 20.0, sampleCount = 500),
                ),
            ),
            JccAugment("999", "弱者标记", "Dấu Ấn Kẻ Yếu", avgPlacement = 5.0, top4Rate = 40.0, winRate = 8.0, sampleCount = 500),
        ),
    )

    @Test
    fun `board places front tanks back carries and falls back for missing cells`() {
        val comp = sampleComp().copy(
            units = sampleComp().units + JccCompUnit(name = "未知单位", nameVi = "Unknown", row = -1, col = -1),
        )
        val placements = JccBoard.placements(comp)
        assertEquals(5, placements.size)
        val carry = placements.first { it.unit.name == "凯尔" }
        assertEquals(3, carry.row)
        assertEquals(6, carry.col)
        val tank = placements.first { it.unit.name == "约里克" }
        assertEquals(0, tank.row)
        assertEquals(3, tank.col)
        val fallback = placements.first { it.unit.name == "未知单位" }
        assertTrue(fallback.fallback)
        assertTrue(fallback.row in 0 until 4 && fallback.col in 0 until 7)
        assertEquals(5, placements.map { it.row to it.col }.toSet().size)
    }

    @Test
    fun `positioning lines describe front back carries and items in Vietnamese`() {
        val lines = JccBoard.positioningLines(sampleComp())
        assertTrue(lines.any { it.startsWith("Hàng trước:") && it.contains("Yorick") })
        assertTrue(lines.any { it.startsWith("Hàng sau:") && it.contains("Kayle") })
        assertTrue(lines.any { it.startsWith("Chủ lực Kayle:") && it.contains("hàng 4 cột 7") && it.contains("Vô Cực Kiếm") })
        assertTrue(lines.any { it.startsWith("Chủ lực phụ Mel:") })
        assertTrue(lines.any { it.startsWith("Lên đồ:") && it.contains("Kayle ← Vô Cực Kiếm") })
        assertTrue(JccBoard.shortPositioning(sampleComp()).contains("Kayle (4,7)"))
    }

    @Test
    fun `item recipe lines show components and prioritise board units`() {
        val comp = sampleComp()
        val lines = JccBoard.itemRecipeLines(comp, boardUnitNames = setOf("Yorick"))
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.first().startsWith("Yorick:"))
        assertTrue(lines.first().contains("Giáp Gargoyle (Giáp Lưới + Áo Choàng Bạc)"))
        assertTrue(lines.any { it.startsWith("Kayle:") && it.contains("Vô Cực Kiếm (Kiếm B.F. + Găng Đấu Tập)") })
    }

    @Test
    fun `augment advice can return every recommended augment`() {
        val comp = sampleComp().copy(
            augments = sampleComp().augments + listOf(
                JccCompAugment("四喜临门", "May Mắn Nhân Bốn", pickRate = 2.0, pickCount = 10),
                JccCompAugment("弱者标记", "Dấu Ấn Kẻ Yếu", pickRate = 1.0, pickCount = 5),
            ),
        )
        val advice = JccAdvice.augmentAdvice(comp, sampleSnapshot(), limit = comp.augments.size)
        assertEquals(4, advice.size)
        assertEquals(listOf("升级咯！", "投资+", "四喜临门", "弱者标记"), advice.map { it.name })
    }

    @Test
    fun `comp recommended augments outrank global augments`() {
        val comp = sampleComp()
        val snapshot = sampleSnapshot()
        val advice = JccAdvice.augmentAdvice(comp, snapshot)
        assertEquals(listOf("升级咯！", "投资+"), advice.take(2).map { it.name })
        assertEquals(7.7, advice.first().pickRate, 0.001)
        assertEquals(4.0, advice.first().globalAvg!!, 0.001)
        assertTrue(advice.first().reason.contains("Chọn 7.7% trong đội hình"))

        val top = JccAdvice.scoreAugment("升级咯！", comp, snapshot)
        val global = JccAdvice.scoreAugment("四喜临门", comp, snapshot)
        val weak = JccAdvice.scoreAugment("弱者标记", comp, snapshot)
        assertTrue(top.score > global.score)
        assertTrue(global.score > weak.score)
        assertTrue(top.reason.contains("Lõi ưu tiên"))
        assertTrue(global.reason.contains("Không nằm trong gợi ý chính"))
    }

    @Test
    fun `stage specific augment stats are used when available`() {
        val comp = sampleComp()
        val snapshot = sampleSnapshot()
        val overall = JccAdvice.scoreAugment("四喜临门", comp, snapshot)
        val stage = JccAdvice.scoreAugment("四喜临门", comp, snapshot, stage = "2-1")
        assertNotNull(stage.globalAvg)
        assertEquals(3.5, stage.globalAvg!!, 0.001)
        assertTrue(stage.reason.contains("2-1"))
        assertTrue(stage.score > overall.score)

        val unknown = JccAdvice.scoreAugment("没有这个符文", comp, snapshot)
        assertEquals(0.0, unknown.score, 0.001)
        assertTrue(unknown.reason.contains("Chưa có dữ liệu"))
    }

    @Test
    fun `global augment ranking falls back to snapshot stats`() {
        val snapshot = sampleSnapshot()
        val top = JccAdvice.topGlobalAugments(snapshot, limit = 3)
        assertEquals(3, top.size)
        assertEquals("升级咯！", top.first().name)
        assertTrue(JccAdvice.augmentAdvice(null, snapshot).isNotEmpty())
    }
}
